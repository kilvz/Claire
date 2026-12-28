package com.wangzan101.mika.cap.phone.skydive

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.util.DisplayMetrics
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.wangzan101.mika.cap.phone.a11y.AndroidScreen
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.cap.phone.display.AgentDisplay
import com.wangzan101.mika.cap.phone.display.LazyAgentDisplay
import com.wangzan101.mika.core.cap.phone.GesturePacing
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveCredentials
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveLauncher
import com.wangzan101.mika.core.cap.phone.skydive.SkydivePort
import com.wangzan101.mika.core.screen.uistate.ActionResult
import com.wangzan101.mika.core.screen.uistate.CHORD_UNSUPPORTED
import com.wangzan101.mika.core.screen.uistate.DOUBLE_TAP_GAP_MS
import com.wangzan101.mika.core.screen.uistate.KeyModifier
import com.wangzan101.mika.core.screen.uistate.ScreenPort
import com.wangzan101.mika.core.screen.uistate.ScreenSnapshot
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.shell.IMikaShell
import com.wangzan101.mika.shell.shellCall
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import kotlin.math.roundToInt

/**
 * A virtual screen owned by the live control page: created via the built-in assistant, first showing Claire's "desktop" page (lists the apps on the phone);
 * Skydive commands and the user's touches on the page are injected directly into this screen by the built-in assistant, bypassing the task flow that verifies each step and waits for the screen to settle.
 * Typing and multi-finger gestures are the exception: they go through the task path ([mainPath]), so read-back verification after writing and result confirmation after pasting are the same implementation.
 * Only one is open at a time ([current]); on leaving the page [close] releases the screen and restores the clipboard.
 */
internal class SkydiveStage private constructor(
    val context: Context,
    private val shell: IMikaShell,
    val display: AgentDisplay,
    /** Class name of the desktop page Activity (supplied by the feature layer). */
    private val homeActivity: String,
) {
    val displayId: Int get() = display.displayId
    val frames: StateFlow<Bitmap?> get() = display.frames
    val width: Int get() = display.width
    val height: Int get() = display.height
    @Volatile private var clipSet = false

    /** Screen interface on this screen (Skydive commands are executed through it). */
    val screen: ScreenPort = object : ScreenPort {
        override suspend fun snapshot() = ScreenSnapshot("skydive", null, emptyList(), width, height)
        override suspend fun screenshotPng(): ByteArray? = display.latestFramePng()
        override suspend fun tapRef(ref: String, snapshotId: String) = ActionResult.Failed("unsupported")
        // Skydive taps: when tapping blank space near a tappable control, snap to it (see TapSnap)
        override suspend fun tapXY(x: Int, y: Int) = io {
            val (tx, ty) = snapped(x, y)
            shell.injectTap(displayId, tx, ty)
        }
        override suspend fun longPressXY(x: Int, y: Int, holdMs: Long) = stroke(listOf(x to y, x to y), holdMs)
        // Typing goes through the task path (continues at the cursor, read-back verification after writing, see TextInput.insertText); without accessibility only the paste key remains
        override suspend fun typeText(ref: String?, snapshotId: String?, text: String): ActionResult {
            val main = mainPath() ?: return io { pasteBlind(text) }
            return main.insertText(text).also { r ->
                android.util.Log.i(TAG, "type len=${text.length} top=${topPackage()} -> " +
                    ((r as? ActionResult.Failed)?.reason ?: "ok verification=${(r as? ActionResult.Ok)?.verification}"))
            }
        }
        override suspend fun clearText(ref: String?, snapshotId: String?) = io {
            shell.injectCtrlKey(displayId, KeyEvent.KEYCODE_A) >= 1 && shell.injectKey(displayId, KeyEvent.KEYCODE_DEL)
        }
        override suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean): ActionResult {
            val x = width / 2
            return if (down) swipe(x, height * 3 / 4, x, height / 4, 400) else swipe(x, height / 4, x, height * 3 / 4, 400)
        }
        override suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long) = stroke(listOf(x1 to y1, x2 to y2), durationMs)
        // Single-finger gestures are injected point by point by the built-in assistant (timing as given); the injection channel takes only one finger at a time, multi-finger ones use the task path's accessibility gesture
        override suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long): ActionResult = when {
            paths.isEmpty() -> ActionResult.Failed("invalid_gesture")
            paths.size == 1 -> stroke(paths.single(), durationMs)
            else -> mainPath()?.multiFingerNow(paths, durationMs) ?: stroke(paths.first(), durationMs)
        }
        override suspend fun back() = io { shell.injectKey(displayId, KeyEvent.KEYCODE_BACK) }.also { keepSomethingShown() }
        override suspend fun pressKey(keyCode: Int): ActionResult =
            // On a secondary screen the home key brings the desktop to the user's main screen: this screen's "home" is Claire's desktop page
            when (keyCode) {
                KeyEvent.KEYCODE_HOME -> io { showHome() }
                else -> io { shell.injectKey(displayId, keyCode) }.also { keepSomethingShown() }
            }
        override suspend fun pressChord(modifiers: Set<KeyModifier>, keyCode: Int): ActionResult =
            if (modifiers != setOf(KeyModifier.Control)) ActionResult.Failed(CHORD_UNSUPPORTED)
            else io { shell.injectCtrlKey(displayId, keyCode) >= 1 }
        override suspend fun doubleTapXY(x: Int, y: Int) = io {
            val (tx, ty) = snapped(x, y)
            shell.injectTap(displayId, tx, ty) && run { Thread.sleep(DOUBLE_TAP_GAP_MS); shell.injectTap(displayId, tx, ty) }
        }
        override suspend fun openApp(packageName: String, cold: Boolean) = io { openAppNow(packageName) }
        override suspend fun waitStable(timeoutMs: Long) = true
        override suspend fun listApps(): List<Pair<String, String>> = emptyList()
    }

    /**
     * When all apps on the screen have exited (back pressed all the way out, app closed itself), put the desktop page back: nothing can be tapped on an empty screen,
     * yet the last frame is still what gets pushed out, so Skydive thinks the screen hasn't changed and keeps tapping nothing.
     */
    private suspend fun keepSomethingShown() {
        kotlinx.coroutines.delay(400)
        val empty = withContext(Dispatchers.IO) { shellCall("topTaskId", false) { shell.topTaskId(displayId) < 0 } }
        if (empty) withContext(Dispatchers.IO) { showHome() }
    }

    private val lazyDisplay = LazyAgentDisplay(display.width, display.height) { display }
    @Volatile private var mainScreen: AndroidScreen? = null

    /**
     * The task screen implementation, mounted on this screen: typing and multi-finger gestures go through it, the same code as tasks.
     * It needs the accessibility service to read input fields; null when not enabled. Gestures get no human-like pacing (live control needs immediate movement).
     */
    private suspend fun mainPath(): AndroidScreen? {
        val a11y = ScreenAccessibility.instance.value ?: return null
        mainScreen?.takeIf { it.a11y === a11y }?.let { return it }
        lazyDisplay.get()
        return AndroidScreen(a11y, shell, lazyDisplay, pacing = GesturePacing.Instant).also { mainScreen = it }
    }

    /** When accessibility is off and input fields can't be read: put the text on the clipboard (restored on leaving the page) and send the paste key. */
    private fun pasteBlind(text: String): Boolean {
        clipSet = true
        return shell.setClipText(text) == 0 && shell.injectCtrlKey(displayId, KeyEvent.KEYCODE_V) >= 1
    }

    /** Snap radius: about half a finger wide (24dp). */
    private val snapRadius: Int = (24 * context.resources.displayMetrics.density).roundToInt()

    /** Snap the touch point to tappable controls on the screen; unchanged when accessibility is off and the tree can't be read. */
    private fun snapped(x: Int, y: Int): Pair<Int, Int> {
        val a11y = ScreenAccessibility.instance.value ?: return x to y
        val targets = runCatching {
            val out = mutableListOf<TapSnap.Box>()
            val r = android.graphics.Rect()
            fun walk(n: AccessibilityNodeInfo?, depth: Int) {
                if (n == null || depth > 40 || out.size > 400) return
                if (n.isVisibleToUser && n.isEnabled && (n.isClickable || n.isEditable || n.isCheckable || n.isLongClickable)) {
                    n.getBoundsInScreen(r)
                    // Too-large ones (whole screen, whole list) don't count as targets: snapping to them is no snap at all
                    if (r.width() > 0 && r.height() > 0 && r.width() * r.height() < width * height / 4) out += TapSnap.Box(r.left, r.top, r.right, r.bottom)
                }
                for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
            }
            a11y.windowsOn(displayId).forEach { walk(it.root, 0) }
            out
        }.getOrDefault(emptyList())
        val s = TapSnap.snap(x, y, targets, snapRadius) ?: return x to y
        android.util.Log.i(TAG, "tap snapped ($x,$y) -> $s")
        return s
    }

    /** One stroke: space each point's timestamp evenly over the duration, injected point by point by the built-in assistant. */
    private suspend fun stroke(points: List<Pair<Int, Int>>, durationMs: Long): ActionResult {
        if (points.isEmpty()) return ActionResult.Failed("invalid_gesture")
        // A two-point swipe gets intermediate points filled in, so the app sees continuous finger movement
        val pts = if (points.size == 2) (0..10).map { i ->
            val t = i / 10.0
            (points[0].first + (points[1].first - points[0].first) * t).roundToInt() to
                (points[0].second + (points[1].second - points[0].second) * t).roundToInt()
        } else points
        val times = LongArray(pts.size) { if (pts.size == 1) 0 else durationMs * it / (pts.size - 1) }
        return io { shell.injectStroke(displayId, IntArray(pts.size) { pts[it].first }, IntArray(pts.size) { pts[it].second }, times) }
    }

    private suspend fun io(block: suspend () -> Boolean): ActionResult = withContext(Dispatchers.IO) {
        // Note that this screen was just touched: the typing right after waits for the UI to settle before finding the input box (after tapping the input box, focus takes a moment to become readable)
        ScreenAccessibility.eventClock(displayId).mark()
        val ok = runCatching { block() }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it; MikaLog.w(TAG, "shell call failed: ${it.javaClass.simpleName}") }.getOrDefault(false)
        if (ok) ActionResult.Ok() else ActionResult.Failed("inject_failed")
    }

    /** Open an app on this screen (icon tapped on the home page, or named in the user's words); record it in "recently used" when opened. */
    fun openAppNow(packageName: String): Boolean =
        shellCall("startApp", false) { shell.startApp(displayId, packageName) == 0 }.also { if (it) SkydiveRecents.add(context, packageName) }

    /** Which app is on top of this screen; null if the screen is empty or unreadable. */
    fun topPackage(): String? = shellCall("topPackage", null) {
        val task = shell.topTaskId(displayId)
        if (task < 0) null else shell.packageOfTask(task)
    }

    /** Bring Claire's home page to the top of this screen; with [search], go straight into search (Skydive pressed Cmd+Space). */
    fun showHome(search: Boolean = false, searchId: Int = 0): Boolean = shellCall("runSystemCommand", false) {
        val component = "${context.packageName}/$homeActivity"
        val r = shell.runSystemCommand(displayId, homeStartCommand(displayId, component, search, searchId))
        r?.getInt("exitCode", -1) == 0
    }

    private val searchGate = SearchFocusGate(SEARCH_FOCUS_MS)

    /** The home page's search box has focus and can be typed into (the home page reports this itself). */
    fun onSearchReady(token: Int) { searchGate.notifyReady(token) }

    /** The home page for this screen. When entering search, wait until the search box really has focus before returning: typing often follows immediately, and typing too early loses characters. */
    private val launcher = SkydiveLauncher { search ->
        launchHome(search, searchGate) { isSearch, token ->
            withContext(Dispatchers.IO) {
                runCatching { showHome(search = isSearch, searchId = token) }
                    .onFailure {
                        if (it is kotlinx.coroutines.CancellationException) throw it
                        MikaLog.w(TAG, "showHome failed: ${it.javaClass.simpleName}")
                    }
                    .getOrDefault(false)
            }
        }
    }

    /** The user tapped on the page ([nx], [ny] are 0–1 ratios). */
    /** The user's own tap: wherever they tap is where it lands, no snapping. */
    suspend fun userTap(nx: Float, ny: Float) {
        val x = (nx * width).roundToInt().coerceIn(0, width - 1)
        val y = (ny * height).roundToInt().coerceIn(0, height - 1)
        io { shell.injectTap(displayId, x, y) }
    }

    /** The user drew a stroke on the page (ratio coordinates and milliseconds of each point relative to the first). */
    suspend fun userStroke(points: List<Triple<Float, Float, Long>>) {
        if (points.size < 2) return
        val xs = IntArray(points.size) { (points[it].first * width).roundToInt().coerceIn(0, width - 1) }
        val ys = IntArray(points.size) { (points[it].second * height).roundToInt().coerceIn(0, height - 1) }
        val ts = LongArray(points.size) { points[it].third }
        io { shell.injectStroke(displayId, xs, ys, ts) }
    }

    /** Entry point for Skydive: video comes from this screen. */
    fun port(http: OkHttpClient, credentials: suspend (Boolean) -> SkydiveCredentials, mic: Boolean): SkydivePort = object : SkydivePort {
        override val http = http
        override suspend fun credentials(fresh: Boolean) = credentials(fresh)
        override val launcher = this@SkydiveStage.launcher
        override val clientVersion get() = (context.applicationContext as MikaApp).skydiveVersions.current
        override suspend fun newerClientVersion() = (context.applicationContext as MikaApp).skydiveVersions.fetch()
        override suspend fun open() = SkydiveWebRtc.open(context, width, height, mic = mic) { w -> display.latestFrameScaled(w) }
    }

    fun close() {
        searchGate.close()
        if (current === this) current = null
        shellCall("restoreClip", Unit) { if (clipSet) shell.restoreClip() }
        runCatching { display.release() }
        PhoneServices.of(context).sharedShell.release()
    }

    companion object {
        private const val TAG = "SkydiveStage"
        /** Maximum time to wait for the search box to gain focus. */
        internal const val SEARCH_FOCUS_MS = 1_200L
        /** Home page intent extra: go straight into search on open. */
        const val EXTRA_SEARCH = "skydive_search"
        /** Home page intent extra: the focus request id for this search, so a late callback from an old request can't stand in for the next ready. */
        const val EXTRA_SEARCH_ID = "skydive_search_id"
        internal const val SEARCH_FOCUS_TIMEOUT = "search_focus_timeout"
        internal const val SEARCH_FOCUS_CANCELLED = "search_focus_cancelled"
        /** Reuse the single home instance and deliver the new search intent to onNewIntent, without stacking duplicate home pages. */
        internal val HOME_LAUNCH_FLAGS: Int =
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP

        /** Build the am start command that launches the home page on the virtual screen. */
        internal fun homeStartCommand(displayId: Int, component: String, search: Boolean, searchId: Int = 0): String {
            val flags = "0x${HOME_LAUNCH_FLAGS.toString(16)}"
            val extra = if (search) " --ez $EXTRA_SEARCH true --ei $EXTRA_SEARCH_ID $searchId" else ""
            return "am start --display $displayId -n $component -f $flags$extra"
        }

        /**
         * Perform one "switch to the virtual screen home page":
         * - Non-search mode only needs the launch command to succeed;
         * - Search mode must register a numbered waiter before launching, then wait for the focus-ready callback with the matching id; on timeout, cancellation or close, explicitly return failure.
         */
        internal suspend fun launchHome(
            search: Boolean,
            gate: SearchFocusGate,
            start: suspend (search: Boolean, token: Int) -> Boolean,
        ): ActionResult {
            if (!search) return if (start(false, 0)) ActionResult.Ok() else ActionResult.Failed("inject_failed")
            return when (gate.awaitFocus { token -> start(true, token) }) {
                SearchFocusGate.Outcome.Ready -> ActionResult.Ok()
                SearchFocusGate.Outcome.TimedOut -> {
                    MikaLog.w(TAG, "search focus timed out")
                    ActionResult.Failed(SEARCH_FOCUS_TIMEOUT)
                }
                SearchFocusGate.Outcome.Cancelled -> ActionResult.Failed(SEARCH_FOCUS_CANCELLED)
                null -> ActionResult.Failed("inject_failed")
            }
        }
        @Volatile var current: SkydiveStage? = null
            private set

        /** Connect to the built-in assistant, create the screen, put the home page on it; returns null if the assistant isn't running. */
        suspend fun open(context: Context, homeActivity: String): SkydiveStage? {
            val app = context.applicationContext
            val shared = PhoneServices.of(app).sharedShell
            val stage = openStageWithShell(shared::acquire, shared::release, SkydiveStage::close) { conn ->
                val shell = withTimeoutOrNull(10_000) { conn.shell.filterNotNull().first() }
                    ?: return@openStageWithShell null
                val dm = app.getSystemService(DisplayManager::class.java)
                val metrics = DisplayMetrics().also { @Suppress("DEPRECATION") dm.getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it) }
                val display = try {
                    AgentDisplay(shell, metrics.widthPixels, metrics.heightPixels, metrics.densityDpi, dm)
                } catch (e: Exception) {
                    MikaLog.w(TAG, "create display failed", e)
                    return@openStageWithShell null
                }
                SkydiveStage(app, shell, display, homeActivity).also { it.showHome() }
            } ?: return null
            // Publish the new screen only after returning to the caller; a cancelled connection must not replace the screen in use.
            current?.close()
            current = stage
            return stage
        }
    }
}

/**
 * Virtual screen home search box focus wait gate:
 * Each search is assigned an incrementing [token]; only a [notifyReady] with the same token matches;
 * On timeout, launch failure, coroutine cancellation, being superseded by a new request, or stage [close], pending waiters are cleaned up immediately and failure is returned explicitly.
 */
internal class SearchFocusGate(
    private val timeoutMs: Long = SkydiveStage.SEARCH_FOCUS_MS,
) {
    enum class Outcome { Ready, TimedOut, Cancelled }

    private class Pending(val token: Int, val ready: CompletableDeferred<Boolean>)

    private val lock = Any()
    private var nextToken = 0
    private var closed = false
    private var pending: Pending? = null

    internal val hasPending: Boolean
        get() = synchronized(lock) { pending != null }

    suspend fun awaitFocus(launch: suspend (token: Int) -> Boolean): Outcome? {
        val current = synchronized(lock) {
            if (closed) return Outcome.Cancelled
            val token = ++nextToken
            val p = Pending(token, CompletableDeferred())
            pending?.ready?.complete(false)
            pending = p
            p
        }
        try {
            if (!launch(current.token)) return null
            val ok = if (current.ready.isCompleted) {
                current.ready.await()
            } else {
                withTimeoutOrNull(timeoutMs) { current.ready.await() }
            }
            return when (ok) {
                true -> Outcome.Ready
                false -> Outcome.Cancelled
                null -> Outcome.TimedOut
            }
        } finally {
            synchronized(lock) {
                if (pending === current) pending = null
            }
            current.ready.complete(false)
        }
    }

    fun notifyReady(token: Int): Boolean {
        val target = synchronized(lock) {
            val p = pending
            if (p != null && p.token == token) {
                pending = null
                p
            } else {
                null
            }
        } ?: return false
        return target.ready.complete(true)
    }

    fun close() {
        val dropped = synchronized(lock) {
            closed = true
            pending.also { pending = null }
        }
        dropped?.ready?.complete(false)
    }
}
