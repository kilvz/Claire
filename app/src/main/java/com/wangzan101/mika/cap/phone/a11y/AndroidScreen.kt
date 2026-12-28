package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.core.tool.StepTimer
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.SystemClock
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.wangzan101.mika.core.cap.phone.GesturePacing
import com.wangzan101.mika.core.cap.phone.TypingPacing
import com.wangzan101.mika.core.screen.words.UiWord
import com.wangzan101.mika.core.screen.words.UiWords
import com.wangzan101.mika.core.screen.uistate.ActionResult
import com.wangzan101.mika.core.screen.uistate.KeyInjectDenied
import com.wangzan101.mika.core.device.shell.KeyInjection
import com.wangzan101.mika.cap.phone.setup.ShellGrantHints
import com.wangzan101.mika.cap.phone.shell.AsciiTextKeys
import com.wangzan101.mika.core.workspace.runSuspendCatching
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.media.ShareableFile
import com.wangzan101.mika.core.screen.uistate.APP_IN_USE_BY_OTHER_TASK
import com.wangzan101.mika.core.screen.uistate.AppWait
import com.wangzan101.mika.core.screen.uistate.AppCopy
import com.wangzan101.mika.core.screen.uistate.AppProfiles
import com.wangzan101.mika.core.screen.uistate.LaunchChoice
import com.wangzan101.mika.core.screen.uistate.LaunchChooser
import com.wangzan101.mika.core.screen.uistate.OpenedElsewhere
import com.wangzan101.mika.core.screen.uistate.ScreenCheck
import com.wangzan101.mika.core.screen.uistate.ScreenPort
import com.wangzan101.mika.core.screen.uistate.ScreenEvent
import com.wangzan101.mika.core.screen.uistate.ScreenSnapshot
import com.wangzan101.mika.core.screen.uistate.VisibleTextLine
import com.wangzan101.mika.core.screen.uistate.SystemCommandResult
import com.wangzan101.mika.core.screen.uistate.SystemAction
import com.wangzan101.mika.core.screen.uistate.SystemActionResult
import com.wangzan101.mika.core.screen.uistate.WheelOutcome
import com.wangzan101.mika.core.screen.visual.FrameGrid
import com.wangzan101.mika.core.screen.uistate.Verification
import com.wangzan101.mika.cap.phone.display.FrameMath
import com.wangzan101.mika.cap.phone.display.LazyAgentDisplay
import com.wangzan101.mika.shell.IMikaShell
import com.wangzan101.mika.shell.shellCall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.locks.Lock
import java.util.concurrent.locks.ReentrantLock

/**
 * Android implementation of [ScreenPort]: reads the accessibility windows of the Agent's virtual display and operates on that screen.
 * After every action it waits for the UI to go quiet, verifies whether the action took effect using the control-tree fingerprint (assisted by the frame), and checks whether the foreground was switched away by another app.
 * The virtual display is created only when needed (the first launch_app, or system commands and event tools): before it exists, reading the screen returns an empty screen and other actions fail with [NO_APP_OPEN]; those actions never create the display themselves.
 * Having a display does not mean an app has been opened: for a task that only runs system commands, the screen is empty.
 */
class AndroidScreen(
    internal val a11y: ScreenAccessibility,
    internal val shell: IMikaShell,
    internal val display: LazyAgentDisplay,
    /** True while the clipboard is temporarily replaced with Claire's text, false after it is restored; the task service records this and restores it on the next start after an unexpected process exit. */
    internal val clipHeld: (Boolean) -> Unit = {},
    /** The clipboard is global: when several tasks run at once, the paste fallback shares one lock. */
    internal val clipLock: Lock = ReentrantLock(),
    /** True for parallel tasks: before opening an app, check whether it is in use by another task on another Claire screen. */
    internal val checkOtherTasks: Boolean = false,
    /** For parallel tasks, reserves this package for the current task; returns false when another task already holds it (and is still using it). */
    internal val reserve: (String) -> Boolean = { true },
    /** Like [reserve], but reserves the copy installed under another user (user id): reserved separately from the original so two tasks can each use one. */
    internal val reserveCopy: (String, Int) -> Boolean = { _, _ -> true },
    /** After a successful clipboard swap, hands over the user's original text and the text Claire put in, for an encrypted record (used to restore after the process is killed). */
    internal val clipSaved: (original: String, ours: String) -> Unit = { _, _ -> },
    /** The app is currently in the user's hands (being taken over): whatever opens on the main screen then is the user's business, so it is left alone. */
    internal val handedOver: () -> Boolean = { false },
    /** Gesture pacing: pause before touching down, press duration, landing-point jitter, and the curve and speed of swipes (see [GesturePacing]). */
    internal val pacing: GesturePacing = GesturePacing.human(),
    /** Typing pace inside the app with this package name (see [TypingPacing]); by default the whole text is written at once. */
    internal val typing: (String?) -> TypingPacing = { TypingPacing.Instant },
    /** Before issuing startup: [packageName] (installed in the user's share of [user]; null is the original share) is to be opened. Accordingly, the task service starts quietly and is silent at the beginning. */
    internal val onBeforeOpen: (packageName: String, user: Int?) -> Unit = { _, _ -> },
    /** Startup rejected, not opened: withdraw [beforeOpen] done in advance.*/
    internal val notOpened: (packageName: String, user: Int?) -> Unit = { _, _ -> },
    override val appAccess: com.wangzan101.mika.core.device.access.AppAccessPolicy = com.wangzan101.mika.core.device.access.AppAccessPolicy.ALLOW,
    /** Turns audio in the workspace into a shareable content URI; when null, this screen does not support sharing audio. */
    internal val shareAudioFile: (suspend (path: String) -> ShareableFile?)? = null,
    /** Turns images in the workspace into a shareable content URI; when null, this screen does not support sharing images. */
    internal val shareImageFile: (suspend (path: String) -> ShareableFile?)? = null,
    /** Turns a video in the workspace into a shareable content URI; when null, this screen does not support video sharing. */
    internal val shareVideoFile: (suspend (path: String) -> ShareableFile?)? = null,
    /** During parallel tasks: looks up the occupancy registry to see whether this task can occupy this package right now (the [user] entry; null for the base entry). Check only, does not occupy. */
    internal val appFree: (packageName: String, user: Int?) -> Boolean = { _, _ -> true },
    /**
     * For parallel tasks: waits up to that long for another task to release this package; [free] is the complete check (it is not on another screen and nobody holds it in the registry).
     * The task service uses this to record 'who is waiting for whom', detect mutual waits, and while waiting show 'waiting for another task to finish with an app' in the UI.
     */
    internal val awaitApp: suspend (packageName: String, user: Int?, timeoutMs: Long, free: suspend () -> Boolean) -> AppWait =
        { _, _, _, _ -> AppWait.Unsupported },
) : ScreenPort {
    /** -1 when the display has not been created yet; only use after confirming the display exists. */
    internal val displayId get() = display.current?.displayId ?: -1
    /** The display has been created (which does not mean an app has been opened). */
    internal val hasDisplay get() = display.current != null
    internal val screenWidth get() = display.current?.width ?: display.width
    internal val screenHeight get() = display.current?.height ?: display.height
    internal val ids = NodeIds()

    /** The package the most recent successful launch_app opened, used to detect being switched away. */
    @Volatile internal var targetPackage: String? = null

    /** The latest startup package issued by the task (registered before startup, not waiting for it to be opened): when it appeared, it was opened by the task, not by the user.*/
    @Volatile internal var openingPackage: String? = null

    /** Called before starting: first register the package to be opened, and then hand it over to the task service (mute, etc.).*/
    internal fun beforeOpen(packageName: String, user: Int?) {
        openingPackage = packageName
        onBeforeOpen(packageName, user)
    }

    /** The time when the task last started changing the screen (uptime milliseconds); used to distinguish whether the newly popped up App on the screen was opened by the task or clicked by the user.*/
    @Volatile var agentActAt = 0L

    /**
   * The top of Claire's screen has been replaced with [t]. Did the user click on it on the home screen (clicked on notifications, desktop icons): The user's click is just after the previous action on the task.,
   * What popped up was not the app being used for the task, nor was it moved back from it, nor was it Claire herself. This kind of app should be opened on the user's home screen (see [sendToMain])。
     */
    fun openedByUser(t: TargetApp): Boolean {
        val tap = ScreenAccessibility.lastMainTapAt
        if (tap == 0L || tap < agentActAt || SystemClock.uptimeMillis() - tap > USER_OPEN_WINDOW_MS) return false
        val target = _target.value
        return t.packageName != a11y.packageName && t.packageName != targetPackage && t.packageName != openingPackage &&
            t.packageName != target?.packageName &&
            t.taskId != target?.taskId && t.taskId !in spill.adopted
    }

    /** Move the App that the user clicked on but landed on the Claire screen back to the user's home screen; if moved, it returns true.*/
    fun sendToMain(t: TargetApp): Boolean = t.taskId >= 0 && shellCall("moveTask", false) { shell.moveTask(t.taskId, Display.DEFAULT_DISPLAY) }

    /** The last time you opened the app, the system asked "Which one to open?"*/
    @Volatile internal var chooserPackage: String? = null

    /**
     * The app the Agent is using and its task id (-1 when it was not on top at open time); the task service uses this to mute audio and watch whether it gets moved away.
     * [userId] is the user that task belongs to (which copy it is when the app is installed twice); -1 when it cannot be read.
     */
    data class TargetApp(val packageName: String, val taskId: Int, val userId: Int = -1)

    internal val _target = MutableStateFlow<TargetApp?>(null)
    val target: StateFlow<TargetApp?> = _target.asStateFlow()

    internal val systemPickers: Set<String> by lazy { SystemPickers.resolve(a11y.packageManager) }

    /** The package that hosts system settings (resolved via Settings.ACTION_SETTINGS): settings pages the target app opens in its own task do not count as being switched away. */
    internal val settingsPackage: String? by lazy { SystemPickers.settingsPackage(a11y.packageManager) }

    // ---------- Screen reading / screenshots / events ----------

    /** Sub-object for screen reading / screenshots / events, see [ScreenCapture]. */
    internal val capture = ScreenCapture(this)

    internal fun windows() = capture.windows()
    internal fun read() = capture.read()
    internal fun treeHash() = capture.treeHash()

    suspend fun accessPackages(): List<String?> = capture.accessPackages()
    override suspend fun ensureDisplay(): ActionResult {
        capture.ensureDisplay()
        return ActionResult.Ok()
    }

    // The time taken to read the screen, take screenshots, and recognize words is recorded in the timing of this step (see StepTimer; do not record separately in other interfaces)
    override suspend fun snapshot(): ScreenSnapshot = StepTimer.measure(StepTimer.Part.Read) { capture.snapshot() }
    override suspend fun peek(): ScreenSnapshot = StepTimer.measure(StepTimer.Part.Read) { capture.peek() }
    internal fun foregroundTaskPackage(): String? = capture.foregroundTaskPackage()
    fun foregroundApps(): Flow<TargetApp> = capture.foregroundApps()
    override suspend fun screenshotPng(): ByteArray? = StepTimer.measure(StepTimer.Part.Shot) { capture.screenshotPng() }
    internal fun frameServable(): Boolean = capture.frameServable()
    internal suspend fun awaitFrameAfter(startedAt: Long) = capture.awaitFrameAfter(startedAt)
    override suspend fun readVisibleText(): List<VisibleTextLine>? = StepTimer.measure(StepTimer.Part.Ocr) { capture.readVisibleText() }
    override suspend fun frameGrid(): FrameGrid? = capture.frameGrid()
    private val splash = SplashScan(this)
    override suspend fun skipScan(thorough: Boolean, ids: List<String>): com.wangzan101.mika.core.screen.uistate.SkipScan? = splash.scan(thorough, ids)
    override val splashMemory: com.wangzan101.mika.core.screen.uistate.SplashMemory get() = SplashButtons.of(a11y)
    override suspend fun clickSkip(key: Int): Boolean = splash.click(key).also { if (it) markEventClock() }
    override suspend fun pageContent(cap: Int): Int? = splash.content(cap)
    override suspend fun tapSkip(x: Int, y: Int): Boolean = withContext(Dispatchers.IO) { hasDisplay && tapAt(x, y).sent.also { if (it) markEventClock() } }
    override fun uiChanges(): Flow<Unit> = kotlinx.coroutines.flow.flow {
        if (hasDisplay) emitAll(a11y.eventsFor(displayId).filter { it.eventType and IGNORED_EVENTS == 0 }.map { })
    }
    override suspend fun checkScreen(): ScreenCheck = capture.checkScreen()
    override suspend fun uiRevision(): Long? = if (hasDisplay) ScreenAccessibility.uiRevision() else null
    override suspend fun waitStable(timeoutMs: Long): Boolean = capture.waitStable(timeoutMs)
    /** Just opened, switched to, or moved an app: after seeing it on top, wait for the screen to settle, counted from now. The launch-time marker is already past the quiet window, so counting from it would read before the first screen has finished drawing. */
    internal suspend fun settleOpened() {
        eventClock().awaitQuiet(QUIET_MS, SETTLE_CAP_MS, fromNow = true)
    }
    override suspend fun awaitChange(timeoutMs: Long): Boolean = capture.awaitChange(timeoutMs)
    override suspend fun waitFor(condition: String, value: String?, timeoutMs: Long): Boolean = capture.waitFor(condition, value, timeoutMs)
    internal fun containsText(node: com.wangzan101.mika.core.screen.uistate.UiTreeNode, text: String): Boolean = capture.containsText(node, text)
    override suspend fun nextEvent(kind: String, packageName: String?, timeoutMs: Long): ScreenEvent? = capture.nextEvent(kind, packageName, timeoutMs)
    override suspend fun watchEvents(kind: String, packageName: String?, durationMs: Long, maxEvents: Int): List<ScreenEvent> = capture.watchEvents(kind, packageName, durationMs, maxEvents)


    /** Monotonic clock time (nanoseconds) at which the most recent launch started, compared against frame timestamps from the virtual-display producer. */
    @Volatile internal var frameGuardSince: Long? = null


    // ---------- Actions ----------

    /** Tap / swipe / scroll / back and other actions, see [ScreenActions]. */
    internal val actions = ScreenActions(this)

    override suspend fun systemCommand(command: String): SystemCommandResult? = actions.systemCommand(command)
    override suspend fun tapRef(ref: String, snapshotId: String): ActionResult = actions.tapRef(ref, snapshotId)
    override suspend fun tapXY(x: Int, y: Int): ActionResult = actions.tapXY(x, y)
    override suspend fun doubleTapRef(ref: String, snapshotId: String): ActionResult = actions.doubleTapRef(ref, snapshotId)
    override suspend fun doubleTapXY(x: Int, y: Int): ActionResult = actions.doubleTapXY(x, y)
    override suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long): ActionResult = actions.longPressRef(ref, snapshotId, holdMs)
    override suspend fun longPressXY(x: Int, y: Int, holdMs: Long): ActionResult = actions.longPressXY(x, y, holdMs)
    override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long): ActionResult = actions.swipe(x1, y1, x2, y2, durationMs)
    override suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long): ActionResult = actions.gesture(paths, durationMs)
    /** Multi-finger gestures are only dispatched, not verified (see [ScreenActions.multiFingerNow]). */
    internal suspend fun multiFingerNow(paths: List<List<Pair<Int, Int>>>, durationMs: Long): ActionResult = actions.multiFingerNow(paths, durationMs)
    override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean): ActionResult = actions.scroll(ref, snapshotId, down)
    override suspend fun idleScroll(fraction: Double): Boolean = actions.idleScroll(fraction)
    override suspend fun back(): ActionResult = keyed { actions.back() }
    override suspend fun pressKey(keyCode: Int): ActionResult = keyed { actions.pressKey(keyCode) }
    override suspend fun pressChord(modifiers: Set<com.wangzan101.mika.core.screen.uistate.KeyModifier>, keyCode: Int): ActionResult = keyed { actions.pressChord(modifiers, keyCode) }


    /** Typing / pasting / clearing, see [TextInput]. */
    internal val textInput = TextInput(this)

    override suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult = keyed { textInput.typeText(ref, snapshotId, text) }

    /** Keep typing at the cursor of the focused field, leaving existing text in place (see [TextInput.insertText]); virtual screen typing in live control goes through it. */
    internal suspend fun insertText(text: String): ActionResult = keyed { textInput.insertText(text) }

    override suspend fun clearText(ref: String?, snapshotId: String?): ActionResult = keyed { textInput.clearText(ref, snapshotId) }

    override suspend fun typeAt(x: Int, y: Int, text: String): ActionResult = keyed { textInput.typeAt(x, y, text) }

    override suspend fun clearAt(x: Int, y: Int): ActionResult = keyed { textInput.clearAt(x, y) }

    // ---------- Keys ----------
    // All key presses are injected via the built-in assistant (back, delete, Ctrl+A/V, keyboard typing). On some systems, when the debug security switch in developer options is off,
    // the assistant has no injection permission and every key press is rejected by the system (#1107). The entry points below ask the assistant for the reason when a key isn't delivered, and record it if denied;
    // at the end of the action, [keyed] rewrites the result into the one that explains the reason and the fix (see [KeyInjectDenied]).

    /** A key press in this action was rejected by the system for missing permission. */
    @Volatile internal var keyDenied = false

    internal fun injectKey(keyCode: Int): Boolean {
        markEventClock()
        return shellCall("injectKey", false) { shell.injectKey(displayId, keyCode) }.also { if (!it) noteKeyFailure() }
    }

    internal fun injectCtrlKey(keyCode: Int): Int {
        markEventClock()
        return shellCall("injectCtrlKey", AsciiTextKeys.UNCONFIRMED) { shell.injectCtrlKey(displayId, keyCode) }
            .also { if (it != AsciiTextKeys.DISPATCHED) noteKeyFailure() }
    }

    /** Called when a key press wasn't delivered: if the assistant says it was rejected by the system for missing permission, record it. */
    internal fun noteKeyFailure() {
        if (shellCall("keyInjectState", null) { shell.keyInjectState() } == KeyInjection.DENIED) keyDenied = true
    }

    private suspend fun keyed(action: suspend () -> ActionResult): ActionResult {
        keyDenied = false
        val r = action()
        return if (keyDenied) KeyInjectDenied.annotate(r, tr(ShellGrantHints.hintFor())) else r
    }

    fun keyboardUp(): Boolean = textInput.keyboardUp()




    /**
     * Launches onto the virtual display; with [cold], first kills the process so the app returns to its initial page. If the user is using this app on the main screen, neither launch nor kill it,
     * retry after a short wait, and if that still fails, leave it to the Agent to pause or ask the user to take over. The virtual display is created here on first use.
     */
    // ---------- Opening / sharing / links ----------

    /** Opening apps / sharing / links, see [AppOpening]. */
    internal val opening = AppOpening(this)

    override suspend fun openApp(packageName: String, cold: Boolean): ActionResult = opening.openApp(packageName, cold)
    private val handoff = UserAppHandoff(this)
    override suspend fun takeUserApp(): ActionResult = handoff.adopt()
    override suspend fun presentToUser(): ActionResult = handoff.present()
    override suspend fun openAppCopy(packageName: String, userId: Int, cold: Boolean): ActionResult = opening.openAppCopy(packageName, userId, cold)
    override suspend fun awaitAppFree(packageName: String, userId: Int?, timeoutMs: Long): AppWait = opening.awaitAppFree(packageName, userId, timeoutMs)
    override suspend fun shareText(packageName: String, text: String): ActionResult = opening.shareText(packageName, text)
    override suspend fun shareAudio(packageName: String, path: String, text: String?): ActionResult = opening.shareAudio(packageName, path, text)
    override val canShareAudio: Boolean get() = opening.canShareAudio
    override suspend fun shareImage(packageName: String, path: String, text: String?): ActionResult = opening.shareImage(packageName, path, text)
    override val canShareImage: Boolean get() = opening.canShareImage
    override suspend fun shareVideo(packageName: String, path: String, text: String?): ActionResult = opening.shareVideo(packageName, path, text)
    override val canShareVideo: Boolean get() = opening.canShareVideo
    suspend fun openOwnPage(intent: Intent): ActionResult = opening.openOwnPage(intent)

    /** Helper for opening links and system actions, see [LinkAndSystemActions]. */
    internal val links = LinkAndSystemActions(this)

    override suspend fun openLink(action: String?, uri: String?, packageName: String?): ActionResult = links.openLink(action, uri, packageName)

    /**
     * After a task is moved back to this screen, wait for its window to appear in the accessibility window list before letting the Agent read the screen;
     * otherwise the immediately following observe may read an empty screen. Returns anyway if the wait times out; the Agent's own screen read decides.
     */
    suspend fun awaitContent(): Boolean = withContext(Dispatchers.IO) {
        if (!hasDisplay) return@withContext false
        val deadline = SystemClock.uptimeMillis() + LAUNCH_WAIT_MS
        while (ScreenReader.topPackage(windows()) == null && SystemClock.uptimeMillis() < deadline) delay(POLL_MS)
        settleOpened()
        ScreenReader.topPackage(windows()) != null
    }

    override suspend fun listApps(): List<Pair<String, String>> = withContext(Dispatchers.IO) { launchableApps(a11y.packageManager, a11y.packageName) }

    override suspend fun systemAction(action: SystemAction): SystemActionResult = links.systemAction(action)

    override suspend fun bulkCalendarInsert(events: List<SystemAction.AddCalendarEvent>): SystemActionResult =
        withContext(Dispatchers.IO) { CalendarBulkWriter.insert(a11y, events) }

    // ---------- Scroll wheel ----------

    override suspend fun setWheel(ref: String, snapshotId: String, value: String): WheelOutcome = withContext(Dispatchers.IO) {
        if (!hasDisplay) return@withContext WheelOutcome(false, null, null, 0, "none", error = "no_app_open")
        val (node, _) = resolve(ref, snapshotId) ?: return@withContext WheelOutcome(false, null, null, 0, "none", error = "ref_expired")
        val driver = WheelDriver(
            screenWidth, screenHeight,
            quiet = { q, cap -> eventClock().let { it.mark(); it.awaitQuiet(q, cap) } },
            // Slow drag: when paced, decelerate to a stop at the end and release without flinging so it does not overshoot; when a slow drag does not move it, use a quick swipe instead
            drag = { points, slow -> drag(points, if (slow) WHEEL_DRAG_MS else WHEEL_SWIPE_MS, bow = false).sent },
            ocr = { readVisibleText() },
            imeShown = { textInput.imeBox() != null },
            back = { injectKey(KeyEvent.KEYCODE_BACK) },
        )
        driver.set(node, value)
    }

    // ---------- Which app to open ----------

    /** Package of the topmost readable window (any type: system choosers may be app windows or system windows). */
    internal fun topWindowPackage(): String? =
        ScreenReader.contentWindows(windows()).firstNotNullOfOrNull { it.root?.packageName?.toString() }

    /**
     * After opening [packageName], the system is asking which app to open: the top window became a window of another system package ([before] is the top package before opening) and the window's options mention this app's name.
     * Otherwise null. Only system packages count: a window of another app mentioning the name does not.
     */
    internal fun chooserOf(packageName: String, before: String?): LaunchChoice? {
        val w = ScreenReader.contentWindows(windows()).firstOrNull { it.root != null } ?: return null
        val pkg = w.root?.packageName?.toString() ?: return null
        if (pkg == packageName || pkg == before || !isSystemPackage(pkg)) return null
        val label = appLabel(packageName) ?: return null
        val elements = ScreenReader.read(listOf(w), screenWidth, screenHeight).entries.map { it.element }
        val options = LaunchChooser.options(label, elements, profiles?.get(packageName).orEmpty()) ?: return null
        return LaunchChoice(pkg, options)
    }

    /** The topmost readable window changed to a system package (not [packageName] and not the pre-launch [before]): that package; otherwise null. */
    internal fun systemPickerOf(packageName: String, before: String?): String? {
        val pkg = topWindowPackage() ?: return null
        return pkg.takeIf { it != packageName && it != before && isSystemPackage(it) }
    }

    internal val systemPackages = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

    /** Whether the package is a system package; for packages Claire cannot see itself (package visibility since Android 11), ask the built-in helper. */
    internal fun isSystemPackage(pkg: String): Boolean = pkg in systemPickers || systemPackages.getOrPut(pkg) {
        val flags = runCatching { a11y.packageManager.getApplicationInfo(pkg, 0).flags }.getOrNull()
        if (flags != null) flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        else shellCall("isSystemPackage", false) { shell.isSystemPackage(pkg) }
    }

    internal fun appLabel(pkg: String): String? = runCatching {
        val pm = a11y.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Apps also installed under other users (package name to names of those users); ask the built-in helper the first time, then reuse this. If it cannot be read, do not cache it and ask again next time. */
    @Volatile internal var profiles: Map<String, List<String>>? = null

    override suspend fun otherProfiles(): Map<String, List<String>> = withContext(Dispatchers.IO) {
        profiles ?: readProfiles()?.also { profiles = it }.orEmpty()
    }

    internal fun readProfiles(): Map<String, List<String>>? {
        val me = myUser
        val users = AppProfiles.parseUsers(shellCall("listUsers", null) { shell.listUsers() } ?: return null).filter { it.id != me && it.running }
        return AppProfiles.alsoIn(users.associateWith { u ->
            AppProfiles.parsePackages(shellCall("listPackages", null) { shell.listPackages(u.id) } ?: return null)
        })
    }

    /** Other copies of apps that can be opened (rules in [AppCopies]; the built-in helper decides which users are usable); asked fresh every time, empty when unavailable. */
    override suspend fun appCopies(): List<AppCopy> = withContext(Dispatchers.IO) {
        runSuspendCatching { AppCopyReader.read(shell, listApps()) }.getOrNull().orEmpty()
            .also { copies -> copiedPackages = copiedPackages + copies.map { it.packageName } }
    }

    /** Packages for which another copy has been listed: whether it switched to another copy ([switchedTo]) is only asked for these. */
    @Volatile internal var copiedPackages: Set<String> = emptySet()

    /** The user the task belongs to; -1 when the task does not exist or cannot be read. */
    internal fun userOf(task: Int): Int = if (task < 0) -1 else shellCall("userOfTask", -1) { shell.userOfTask(task) }

    // ---------- Verification ----------

    /**
     * Runs the action, waits for the UI to go quiet, then compares fingerprints before and after; next checks whether the foreground was switched away. Watch the main screen around the action: if the action opened the app onto the user's main screen, move it back,
     * and report opened in the result (see [takeSpill]). If the previous action opened something on the main screen only after a delay, do not perform this action and first say the screen changed.
     */
    internal suspend fun verified(
        relocatedTo: String? = null,
        fallback: (suspend (EventClock) -> GestureDelivery)? = null,
        retryWhenUnchanged: Boolean = true,
        /** The position (in pixels) where this drop falls on the screen; after the rough grid is judged to be "unchanged", compare it with a small area of ​​the screen around it (see [spotSettled]).*/
        spot: Pair<Int, Int>? = null,
        action: suspend () -> GestureDelivery,
    ): ActionResult {
        spill.lateSpill()?.let { return ActionResult.Failed("opened_elsewhere", spill.hintLateSpill(it.opened)) }
        val beforeTree = treeHash()
        val beforeFrame = frameSignature()
        val beforeSpot = spot?.let { (x, y) -> spotSignature(x, y) }
        // Only actions that are possible to add points need to remember the foreground package name and input method boundary before the action. Other actions do not need to read the window twice in vain.
        val backup = fallback?.takeIf { retryWhenUnchanged }
        val beforePkg = backup?.let { ScreenReader.topPackage(windows()) }
        val beforeIme = if (backup != null) textInput.imeBounds() else null
        val w = spill.armSpillWatch()
        val clock = eventClock()
        clock.mark()
        var delivery = StepTimer.measure(StepTimer.Part.Gesture) { action() }
        if (delivery == GestureDelivery.BLOCKED) return ActionResult.Failed("action_failed", "The window under the target changed before the touch landed, so nothing was touched. Read the screen again.")
        val changed = if (delivery.sent) {
            val retry: (suspend () -> Boolean)? = if (backup != null) {
                {
                    if (!handedOver() && ScreenReader.topPackage(windows()) == beforePkg && textInput.imeBounds() == beforeIme) {
                        delivery = backup(clock)
                        delivery.sent
                    } else false
                }
            } else null
            awaitChange(clock, beforeTree, beforeFrame, retry)
        } else if (fallback != null && delivery == GestureDelivery.NOT_SENT) {
            delivery = fallback(clock)
            if (delivery.sent) awaitChange(clock, beforeTree, beforeFrame) else null
        } else {
            null
        } ?: return ActionResult.Failed("action_failed")
        // Small changes that cannot be seen in the thick grid (check a checkbox): The area around the point you clicked has changed, and it remains the same after a while, which is considered a change.
        val settled = if (!changed && spot != null && beforeSpot != null) spotSettled(beforeSpot, spot) else false
        // Another one was opened from the task that was moved back, and it is included in the calculation.
        val profile = spill.adoptFromAdopted(w)
        val spilled = spill.takeSpill(w)
        val unconfirmed = delivery == GestureDelivery.UNCONFIRMED
        return ok(
            changed = changed || settled || spilled?.opened?.pulledBack == true, relocatedTo = relocatedTo, spill = spilled, inProfile = profile,
            verification = if (unconfirmed) Verification.UNKNOWN else null,
            hint = if (unconfirmed) "The gesture may have taken effect. Check the screen before trying again." else null,
        )
    }

    // ---------- Opened onto the user's main screen ----------

    /**
     * One occurrence of the system asking which app to open on the user's main screen and waiting for the user to choose: [taskId] is the task of the window that asked, [packageName] its package, [app] which app is being asked about,
     * [topBefore] the topmost task on the main screen before it appeared, [agentTop] the topmost task on Claire's screen at that time, [since] when it appeared.
     * The chooser is never moved: moving it requires rebuilding it on the new screen, and some close themselves when rebuilt; Claire also does not reopen it on behalf of another app (the opener must be the original app).
     */
    class UserPick(val taskId: Int, val packageName: String, val app: String?, val topBefore: Int, val agentTop: Int, val since: Long)

    /** After the user has chosen: the chosen app needs hands-on handling by the user ([NeedsUser], stays on the main screen); everything else is already handled (reported in the next screen read or action). */
    sealed interface PickResult {
        data object Settled : PickResult
        class NeedsUser(val taskId: Int, val packageName: String, val app: String?, val userId: Int) : PickResult
    }

    /** Sub-object for 'an app was opened onto the user's main screen': move back / wait for the user's choice, see [ScreenSpill]. */
    internal val spill = ScreenSpill(this)

    /** Currently waiting for the user to choose on the main screen; the task pauses on this and the capsule asks the user to choose. */
    val userPick: StateFlow<UserPick?> get() = spill.userPick

    /**
     * Called by a task before its next screen-changing action: waits for the user to finish choosing on the main screen (watching the main screen until then). After the choice, ordinary pages opened on the main screen are moved back to Claire's screen
     * (only moved; the original app still opened it); pages needing hands-on handling by the user (password entry, unreadable window, such as payments or fingerprints) stay on the main screen and return [PickResult.NeedsUser];
     * ones opened on Claire's screen count as well; if the user closed the prompt, report that truthfully. Null when not waiting.
     */
    suspend fun awaitUserPick(): PickResult? = spill.awaitUserPick()

    /** The user finished handling ([PickResult.NeedsUser]) and tapped continue: if it is still on the main screen, move it back to Claire's screen and continue; if it was closed, report that truthfully. */
    suspend fun afterUserStep(r: PickResult.NeedsUser) = spill.afterUserStep(r)

    /** Waits for the UI to settle, then compares fingerprints (rules in [ChangeWait]); returns true as soon as the change is confirmed. */
    internal suspend fun awaitChange(
        clock: EventClock,
        beforeTree: Long,
        beforeFrame: IntArray?,
        fallback: (suspend () -> Boolean)? = null,
    ): Boolean = StepTimer.settle {
        ChangeWait.awaitStableChange(
            now = SystemClock::uptimeMillis,
            sleep = { delay(it) },
            frame = ::frameSignature,
            quietForMs = clock::quietForMs,
            treeChanged = { treeHash() != beforeTree },
            beforeFrame = beforeFrame,
            fallback = fallback,
        )
    }

    /** When the foreground is not the target app, nor a system page or system chooser it launched, returns the current foreground package and whether the target app opened it. */
    internal fun switchedTo(): AppSwitch.Switch? {
        val target = _target.value
        return AppSwitch.switchedTo(
            targetPackage,
            ScreenReader.topPackage(windows()),
            // What was moved back from the user's main screen (and what was opened from those) was also opened along the target app's path
            sameTask = {
                val top = shellCall("topTaskId", -1) { shell.topTaskId(displayId) }
                top >= 0 && (target != null && target.taskId == top || top in spill.adopted)
            },
            partOfTask = chooserPackage?.let { systemPickers + it } ?: systemPickers,
            settingsPage = { it == settingsPackage },
            // The same app installed twice: the top changing to the copy under another user (not the target task, nor something moved back) also counts as being switched away
            // Only ask about the task when the target is another copy or this app has another copy listed (apps installed once do not get two extra task lookups per action)
            otherCopy = {
                target != null && target.userId >= 0 && (target.userId != myUser || target.packageName in copiedPackages) && run {
                    val top = shellCall("topTaskId", -1) { shell.topTaskId(displayId) }
                    top >= 0 && top != target.taskId && top !in spill.adopted && userOf(top).let { it >= 0 && it != target.userId }
                }
            },
        )
    }

    /**
     * The target app had not reached the foreground at open time (the system asked which app to open first, or startup was slow) and later came to the top: record its task id
     * so the task service can mute audio accordingly and watch whether it gets moved away.
     */
    internal suspend fun adoptTargetTask(): String? {
        val t = _target.value ?: return null
        if (t.taskId >= 0 || foregroundTaskPackage() != t.packageName) return null
        val task = shellCall("topTaskId", -1) { shell.topTaskId(displayId) }
        if (task < 0) return null
        val user = userOf(task)
        _target.value = TargetApp(t.packageName, task, user)
        // The system asked which app to open (installed twice): report which copy was opened
        return spill.inProfileOf(t.packageName, user)
    }

    /** Action result that includes 'whether it was switched away'; [spill] is the app this action opened onto the user's main screen, [inProfile] see [ActionResult.Ok.inProfile]. */
    internal suspend fun ok(
        changed: Boolean? = null, relocatedTo: String? = null, verification: Verification? = null,
        hint: String? = null, secret: Boolean = false, spill: ScreenSpill.Spill? = null, inProfile: String? = null,
    ): ActionResult.Ok {
        val adopted = adoptTargetTask()
        val shown = shownCopy()
        val profile = adopted ?: inProfile ?: shown?.first
        val sw = switchedTo()
        return ActionResult.Ok(
            changed = changed, appSwitched = sw?.packageName, switchedByTarget = sw?.byTarget == true,
            relocated = relocatedTo != null, relocatedTo = relocatedTo, verification = verification, hint = hint, secret = secret,
            chooser = spill?.chooser, opened = spill?.opened, inProfile = profile,
            profileUser = shown?.second, requestedUser = requestedUser.takeIf { shown != null },
        )
    }

    /** The user whose copy was requested when opening the app (the other copy); null when the original was requested or this is not an app open. */
    @Volatile internal var requestedUser: Int? = null

    /**
     * When the target app is installed twice (another copy was listed, the other copy was requested, or the other copy was opened), which copy is currently on Claire's screen: (inProfile, owning user).
     * Null when only one copy is installed, when it is not on top, or when it cannot be read; apps installed once are not asked about further.
     */
    internal fun shownCopy(): Pair<String, Int>? {
        val t = _target.value ?: return null
        if (requestedUser == null && t.packageName !in copiedPackages && (t.userId < 0 || t.userId == myUser)) return null
        if (foregroundTaskPackage() != t.packageName) return null
        val user = userOf(shellCall("topTaskId", -1) { shell.topTaskId(displayId) }).takeIf { it >= 0 } ?: return null
        return (if (user == myUser) OpenedElsewhere.MAIN_PROFILE else OpenedElsewhere.OTHER_PROFILE) to user
    }

    // ---------- Input fields ----------
    // Number parsing and field lookup are in FieldResolver.kt; writing into a field is in ClipboardInput.kt; taps, gestures and touch injection are in TouchInjector.kt

    internal sealed interface Field {
        /** [tapped]: the given element is not itself an input field; the real field appeared (or got focus) only after tapping it. */
        class Found(val node: AccessibilityNodeInfo, val tapped: Boolean = false, val relocatedTo: String? = null) : Field
        class Missing(val reason: String) : Field
    }

    /** Features that identify "the same input field": type, resource ID, position and size. */
    internal data class FieldShape(
        val pkg: String?, val windowId: Int, val cls: String?, val rid: String?, val rect: Rect,
    ) {
        companion object {
            fun of(n: AccessibilityNodeInfo) =
                FieldShape(n.packageName?.toString(), n.windowId, n.className?.toString(), n.viewIdResourceName,
                    Rect().also(n::getBoundsInScreen))
        }
    }

    /** The first node satisfying [test], starting at [node] and walking up to [MAX_ANCESTORS] levels. */
    internal fun ancestorOrSelf(node: AccessibilityNodeInfo, test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        node.selfAndAncestors(MAX_ANCESTORS).firstOrNull(test)

    /** The first node satisfying [test], starting at [node] and searching down (breadth-first, at most [MAX_DESCENDANTS] nodes). */
    internal fun descendant(node: AccessibilityNodeInfo, test: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? =
        node.breadthFirst(MAX_DESCENDANTS).firstOrNull(test)

    // ---------- Frames ----------

    /** Coarse luma grid of the preview frame; null when there is no frame. */
    internal fun frameSignature(): IntArray? {
        val bmp = display.current?.frames?.value ?: return null
        return runCatching { FrameMath.lumaGrid(bmp.width, bmp.height, bmp::getPixel) }.getOrNull()
    }

    /** The small piece of picture around (x, y) on the screen (the preview frame is smaller than the screen, and the position is converted proportionally); it is null when there is no picture.*/
    private fun spotSignature(x: Int, y: Int): IntArray? {
        val bmp = display.current?.frames?.value ?: return null
        return runCatching { FrameMath.spot(bmp.width, bmp.height, bmp::getPixel, x * bmp.width / screenWidth, y * bmp.height / screenHeight) }.getOrNull()
    }

    /** The two samples of [SPOT_SETTLE_MS] after the action are different from those before the action, and they are the same between the two times: the changes are retained, and the flashing of the cursor does not count.*/
    private suspend fun spotSettled(before: IntArray, at: Pair<Int, Int>): Boolean {
        val first = spotSignature(at.first, at.second) ?: return false
        if (!FrameMath.spotDiffers(before, first)) return false
        delay(SPOT_SETTLE_MS)
        val second = spotSignature(at.first, at.second) ?: return false
        return FrameMath.spotSettled(before, first, second)
    }

    /** Whether the screen is completely black; whether the security window and the virtual screen synthesis fail may produce this kind of frame, and you cannot rely on it alone to determine the cause.*/
    internal fun frameBlack(): Boolean? {
        val bmp = display.current?.frames?.value ?: return null
        return runCatching { FrameMath.isBlack(bmp.width, bmp.height, bmp::getPixel) }.getOrNull()
    }

    // ---------- Event clock ----------

    /** Persistent UI event clock for this screen; cross-action verification and attached screen reading time continuously instead of starting from zero each time. */
    internal fun eventClock(): EventClock = ScreenAccessibility.eventClock(displayId)

    /** Refresh this screen's event clock right after issuing an action that changes the UI, so the stability wait that follows does not skip the protection window. */
    internal fun markEventClock() {
        if (hasDisplay) eventClock().mark()
    }

    internal companion object {
        const val TAG = "MikaScreen"
        /** How long after an action starts a task appearing on the main screen still counts as opened by that action. */
        const val SPILL_WINDOW_MS = 6_000L
        /** How long after the user clicks on the home screen, the apps that pop up on the Claire screen are counted as clicked by the user.*/
        const val USER_OPEN_WINDOW_MS = 3_000L
        /**
         * A window counts as a full-screen page only when both its width and height are at least this fraction of the main screen; anything smaller is a dialog, bottom sheet, etc.
         * The threshold is kept loose: the status bar, navigation bar, and cutouts make even a full-screen app's window smaller than the screen, and in landscape the navigation bar is on the side.
         */
        const val FULL_SCREEN_SHARE = 0.8f
        /** A window that just appeared may still be in its opening animation: wait this long and look again to confirm whether it consistently fails to be full screen. */
        const val POPUP_SETTLE_MS = 300L
        const val MAX_USER_TAPS = 32
        /** After the user chooses in the main-screen chooser, the maximum time to wait for the chosen app to come up; and how often to check while waiting for the user to choose. */
        const val PICK_WAIT_MS = 3_000L
        const val PICK_POLL_MS = 300L
        /** Anything that appeared this long before the chooser closed also counts as chosen (whether the chooser has closed is checked at intervals). */
        const val PICK_SLACK_MS = 1_000L
        /** After the chosen app comes up, wait at most this long to read its window and see whether it needs hands-on handling by the user. */
        const val PICK_READ_MS = 2_000L
        val NO_APP_OPEN = ActionResult.Failed("no_app_open")
        const val NO_FOCUS = "no_focus"
        const val EDITOR_NOT_VISIBLE = "editor_not_visible"
        const val PER_USER_RANGE = 100_000
        /** The user Claire runs as: the original copy of an app lives here. */
        val myUser: Int get() = AppCopyReader.myUser
        const val COPY_NOT_FOUND = "copy_not_found"
        const val COPY_NOT_OPENED = "copy_not_opened"
        const val PASTE_UNAVAILABLE = "paste_unavailable"
        const val INPUT_NOT_SENT = "input_not_sent"
        const val HINT_PASTE_BLOCKED = "The clipboard could not be used safely right now. " +
            "Call hand_to_user so the user can type in this field."
        val IN_USE_BY_OTHER = ActionResult.Failed(APP_IN_USE_BY_OTHER_TASK)

        const val QUIET_MS = 500L

        /** When judging small changes at the click point, the interval between two samples is so long: the half period of the cursor flashing is about 500 milliseconds, so the two times are likely to fall on opposite phases.*/
        const val SPOT_SETTLE_MS = 450L

        /** The piece of scrollable content gently scrolling in Stay takes up at least this much of the screen.*/
        const val IDLE_MIN_AREA = 0.5

        /** A gentle idle scroll must move at least this many pixels (less is imperceptible). */
        const val IDLE_MIN_PX = 8

        /** Duration of a gentle idle scroll: slow enough to count as a slow drag, lifting the finger only after it has settled. */
        const val IDLE_SCROLL_MS = 900L
        const val CHECK_CAP_MS = 1_500L
        const val SECOND_LOOK_QUIET_MS = 300L
        const val SECOND_LOOK_CAP_MS = 800L
        const val SETTLE_CAP_MS = 2_000L
        const val READBACK_QUIET_MS = 200L
        const val READBACK_CAP_MS = 800L
        const val LAUNCH_WAIT_MS = 5_000L
        const val IN_USE_RETRY_MS = 3_000L
        const val IN_USE_POLL_MS = 500L
        const val POLL_MS = 100L
        /** After setting an alarm, wait this long at most for the system's next alarm to change, polling at this interval. */
        const val ALARM_WAIT_MS = 3_000L
        const val ALARM_POLL_MS = 150L
        const val SYSTEM_ACTION_REQUEST = 0x5A
        /** Duration of dragging a wheel: no shorter than the slow-drag duration in the pacing, so it has already stopped when the finger lifts. */
        const val WHEEL_DRAG_MS = 1_000L
        /** Duration of the quick swipe used when a slow drag does not move the wheel (like a hand flicking a wheel). */
        const val WHEEL_SWIPE_MS = 400L
        const val TYPE_ATTEMPTS = 2
        const val WEB_VIEW = "android.webkit.WebView"
        const val PASTE_WAIT_MS = 1_500L
        const val PASTE_MENU_MIN_HOLD_MS = 800L
        const val PASTE_MENU_WAIT_MS = 3_000L
        const val HINT_PASTE_UNAVAILABLE = "This field only receives real input (it needs a paste), but the clipboard could not be used safely, " +
            "so the text may only be displayed and the app may not have received it. Check that the app reacted (e.g. its save button became enabled) " +
            "before relying on it; if it did not, call hand_to_user so the user can type it."
        const val HINT_TAPPED_TO_FOCUS = "The element you gave is not a text field itself, so it was tapped first and the text went into the field that got focus after the tap (often a separate search page). Check which field holds your text before submitting."
        const val HINT_FIELD_REPLACED = "Tapping the field opened a new input in its place (often a separate search page), so the text went into the field that holds focus now. Check which field holds your text before submitting."
        const val HINT_FOCUS_UNCONFIRMED = "The field did not confirm input focus after both focus and tap, so the text was written directly. Trust the readback verification, not the focus state."
        const val FOCUS_WAIT_MS = 2_000L
        const val INPUT_BIND_WAIT_MS = 400L
        const val INPUT_BIND_POLL_MS = 50L
        const val SAME_FIELD_SIZE = 0.03
        /** Chinese and English: a match counts if the name contains it. */
        val SEARCH_WORDS = UiWords.of(UiWord.SEARCH, "zh", "en") + UiWords.of(UiWord.SEARCH_MORE)
        /** "Search" in other languages (word list [UiWords]), matched as whole words. */
        val SEARCH_WORDS_BEYOND = UiWords.beyond(UiWord.SEARCH)
        const val HINT_READBACK_FROZEN = "The field keeps reporting the same text, so what was typed could not be read back; " +
            "but new text containing it appeared on the screen after typing (e.g. suggestions), so the app seems to have received it. Observe to check before submitting."
        const val HINT_SHARE_PICKER = "The system is asking which of the app's share screens to use (the screen lists them). " +
            "Tap the one the task needs (for a message, the one that sends to a contact or chat); do not share again."
        const val HINT_COLD_IGNORED = "coldIgnored: app has a task outside Claire's screen, so it was not restarted (that would wipe the user's state there). It was opened as-is; navigate back to its start screen yourself if needed."
        const val MAX_ANCESTORS = 8
        const val MAX_DESCENDANTS = 500

        // Hover, touch exploration, gesture detection, and accessibility focus are not changes in screen content
        const val IGNORED_EVENTS = AccessibilityEvent.TYPE_VIEW_HOVER_ENTER or AccessibilityEvent.TYPE_VIEW_HOVER_EXIT or
            AccessibilityEvent.TYPE_TOUCH_EXPLORATION_GESTURE_START or AccessibilityEvent.TYPE_TOUCH_EXPLORATION_GESTURE_END or
            AccessibilityEvent.TYPE_GESTURE_DETECTION_START or AccessibilityEvent.TYPE_GESTURE_DETECTION_END or
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START or AccessibilityEvent.TYPE_TOUCH_INTERACTION_END or
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED or AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED
    }
}

/** Apps that can be opened from the launcher (package name, display name), excluding Claire itself; use only the package manager, not the built-in helper or accessibility. */
fun launchableApps(pm: android.content.pm.PackageManager, ownPackage: String): List<Pair<String, String>> {
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
        .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
        .filter { it.first != ownPackage }
        .distinctBy { it.first }
        .sortedBy { it.second }
}
