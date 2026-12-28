package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.device.HomeApps
import com.wangzan101.mika.device.SystemPackages
import com.wangzan101.mika.diag.MikaLog
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.accessibilityservice.InputMethod
import android.app.Notification
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import com.wangzan101.mika.core.device.access.AppAccessState
import com.wangzan101.mika.core.screen.uistate.ScreenEvent
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map

/**
 * Claire's accessibility service: actions and events are forwarded to the currently connected instance, so a
 * task holding an old instance can recover after a reconnect.
 */
open class ScreenAccessibility : AccessibilityService() {
    /** Subscribers to raw events, see [addEventListener]. */
    fun interface EventListener {
        fun onEvent(service: ScreenAccessibility, event: AccessibilityEvent)
    }


    private class DisplayEvent(val displayId: Int, val event: AccessibilityEvent)

    internal val editorState = A11yInputMethodState()

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onCreateInputMethod(): InputMethod {
        editorState.finish()
        return MikaInputMethod(this)
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Many apps mark the text views that display results as "not important for accessibility"; without reading
        // them the result cannot be seen. It is already declared in the config file, and is added again at runtime
        // here so the system cannot keep using an old service config
        serviceInfo?.let { info ->
            val inputMethodFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                AccessibilityServiceInfo.FLAG_INPUT_METHOD_EDITOR
            } else {
                0
            }
            val flags = info.flags or AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS or inputMethodFlag
            if (flags != info.flags) {
                info.flags = flags
                serviceInfo = info
            }
        }
        eventTexts.clear()
        uiEvents.incrementAndGet()
        gestureWindows.changed(Display.INVALID_DISPLAY)
        eventClocks.resetAll()
        windowDisplays.invalidate()
        _instance.value?.editorState?.finish()
        _instance.value = this
        splash = MainSplashSkip(this) { pkg ->
            val app = application as? com.wangzan101.mika.MikaApp
            app != null && com.wangzan101.mika.settings.FeatureFlags.get(this).splashSkip() &&
                app.appAccess.current().denial(pkg) == null
        }
        // Look at it when reading codes and checking on the boot page during pairing; write down one sentence each for connection and disconnection to troubleshoot "it is clearly on but pretending it is not on"
        Log.i(TAG, "accessibility service connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Log.i(TAG, "accessibility service unbound")
        clearInstance()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        clearInstance()
        super.onDestroy()
    }

    private fun clearInstance() {
        editorState.finish()
        if (_instance.compareAndSet(this, null)) eventTexts.clear()
        eventClocks.resetAll()
        windowDisplays.invalidate()
        overlayHost?.closeAll()
        overlayHost = null
        splash?.close()
        splash = null
    }

    /** Display ads when users open the app themselves.*/
    private var splash: MainSplashSkip? = null

    private var overlayHost: OverlayHost? = null
    private val gestureWindows = GestureWindows()

    /** Clicking on the home screen will open the package where the App is located: system interface (notification bar) and desktop (including recent tasks).*/
    private fun isLaunchSurface(pkg: String?): Boolean =
        pkg != null && pkg != packageName && (pkg == SystemPackages.SYSTEM_UI || pkg in HomeApps.handlers(packageManager))

    /** A host used to draw floating layers on the user screen (only used in the main thread); when the service is disconnected, the windows it adds will be removed together.*/
    fun overlays(): OverlayHost = overlayHost ?: OverlayHost(this).also { overlayHost = it }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (instance.value !== this) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU &&
            (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED || event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED)
        ) {
            windowDisplays.invalidate()
        }
        var cachedDisplayId = UNRESOLVED_DISPLAY
        fun resolvedDisplayId(): Int {
            if (cachedDisplayId == UNRESOLVED_DISPLAY) cachedDisplayId = displayOf(event)
            return cachedDisplayId
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            event.eventType == AccessibilityEvent.TYPE_VIEW_FOCUSED && editorState.active) {
            val pkg = event.packageName?.toString()
            val owner = editorState.activeOwner()
            if (owner != null && event.displayId == owner.displayId && event.windowId == owner.windowId) {
                val source = runCatching { event.source }.getOrNull()
                val keeping = isContainerKeepingFocusedOwner(source, owner.node)
                editorState.focusChanged(event.displayId, event.windowId, source, pkg, keeping)
            } else if (owner == null && pkg != null && editorState.hasPendingFor(pkg)) {
                val source = runCatching { event.source }.getOrNull()
                val ownerNow = editorState.activeOwner()
                val keeping = if (ownerNow != null && event.displayId == ownerNow.displayId && event.windowId == ownerNow.windowId) {
                    isContainerKeepingFocusedOwner(source, ownerNow.node)
                } else false
                editorState.focusChanged(event.displayId, event.windowId, source, pkg, keeping)
            } else {
                editorState.focusChanged(event.displayId, event.windowId, null, pkg)
            }
        }
        // All screens share the counter. Events from other screens can at most make consecutive clicks wait one extra time; no need to query the screen id or duplicate events for this.
        if (event.eventType and AndroidScreen.IGNORED_EVENTS == 0) {
            uiEvents.incrementAndGet()
            // When any screen has an active tracker, update the persistent event clock by screen id and wake waiters; when no screen is active, don't query the screen id.
            if (eventClocks.hasActive()) {
                val id = resolvedDisplayId()
                if (id != Display.INVALID_DISPLAY) eventClocks.onEvent(id)
            }
        }
        // Only counts user interactions on the home screen, leaving no text or other content; the lockback task will use this to determine whether the user continues to use the phone.
        if (event.eventType in MAIN_INTERACTIONS && resolvedDisplayId() == Display.DEFAULT_DISPLAY) {
            mainInteractions.incrementAndGet()
            // The user clicks on the home screen where apps can be opened (notification bar, desktop, recent tasks): only the apps opened in these places will fall on the Claire screen where the focus is.
            // The user's clicking in his own App does not count, otherwise the App opened by the task will be regarded as opened by the user (moved to the home screen, unmuted)
            if (event.eventType in MAIN_TAPS && isLaunchSurface(event.packageName?.toString())) lastMainTapAt = android.os.SystemClock.uptimeMillis()
        }
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED || event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            windowGeneration.incrementAndGet()
            // On older systems the window-removed event may no longer resolve a display id, so all pending coordinates must be invalidated.
            val display = resolvedDisplayId()
            gestureWindows.changed(display)
            if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && splash != null && display == Display.DEFAULT_DISPLAY) splash?.onWindowState()
            if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) windowChanges.tryEmit(Unit)
        }
        val app = application as? com.wangzan101.mika.MikaApp
        // Do not copy local consent fields into teaching/observers.
        if (app != null && app.appAccess.sensitiveUi && event.packageName?.toString() == app.packageName) return
        val access = app?.appAccess?.current()
        if (access != null && access.denial(event.packageName?.toString()) != null) return
        // Only record screens Claire is operating; text the user types on other screens is not kept
        if (EventTextCache.isTrackedEvent(event.eventType) && eventClocks.hasActive() && eventClocks.tracks(resolvedDisplayId())) recordEventText(event, app, access)
        for (l in listeners) l.onEvent(this, event)
        if (event.eventType == AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED && notifications.subscriptionCount.value > 0) {
            val notification = event.parcelableData as? Notification
            val title = notification?.extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString()
            val body = notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()
            val text = listOfNotNull(title, body).joinToString(" ").ifBlank { event.text.joinToString(" ") }
            notifications.tryEmit(ScreenEvent("notification", event.packageName?.toString(), text.takeWhole(2_000)))
        }
        // With no subscribers, do not copy and do not look up the display id; events are very frequent
        if (events.subscriptionCount.value == 0) return
        val displayId = resolvedDisplayId()
        if (displayId == Display.INVALID_DISPLAY) return
        // Below API 33 the system recycles the event object after the callback returns, so copy it before subscribers read it asynchronously
        val copy = copyEvent(event)
        events.tryEmit(DisplayEvent(displayId, copy))
    }

    private fun recordEventText(
        event: AccessibilityEvent,
        app: com.wangzan101.mika.MikaApp?,
        access: AppAccessState?,
    ) {
        val pkg = event.packageName?.toString()
        if (!EventTextCache.shouldCapture(
                eventType = event.eventType,
                isPassword = event.isPassword,
                packageName = pkg,
                ownPackage = app?.packageName,
                sensitiveUi = app?.appAccess?.sensitiveUi == true,
                access = access,
            )
        ) return
        val extracted = EventTextCache.extractText(event.eventType, event.text, event.itemCount)
        val text = when (extracted) {
            is EventTextCache.Extraction.Update -> extracted.text
            EventTextCache.Extraction.Clear -> null
            EventTextCache.Extraction.Ignore -> return
        }
        val copy = runCatching { copyEvent(event) }.getOrNull() ?: return
        eventTexts.record(event.windowId, pkg, text, copy)
    }

    override fun onInterrupt() = gestureWindows.changed(Display.INVALID_DISPLAY)

    /** Windows on the given display; an empty list when that display has no windows (or does not exist). */
    fun windowsOn(displayId: Int): List<AccessibilityWindowInfo> {
        val service = instance.value ?: return emptyList()
        // getWindowsOnAllDisplays exists only from Android 11; older systems only have getWindows for the main display.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) return service.windowsOnAllDisplays[displayId].orEmpty()
        if (displayId != Display.DEFAULT_DISPLAY) return emptyList()
        @Suppress("DEPRECATION")
        val main = service.windows
        return main.orEmpty()
    }

    /** For callers that only care whether it was delivered. Use [gestureResult] when deciding whether a retry is possible. */
    suspend fun gesture(displayId: Int, path: Path, durationMs: Long): Boolean =
        gesture(displayId, listOf(path), durationMs)

    suspend fun gesture(displayId: Int, paths: List<Path>, durationMs: Long): Boolean =
        gestureResult(displayId, paths, durationMs).sent

    /**
     * Taken once before the pause prior to touch-down: when actually touching down, are the windows under [points] still the same?
     * If this screen has no window events there is no need to check again; when there are events (a toast, keyboard closing, windows toggled elsewhere), invalidate only if the window under the touch point actually changed,
     * don't skip the tap just because something moved on the screen. If windows can't be read, tap as usual.
     */
    internal fun gestureWindow(displayId: Int, points: List<Pair<Int, Int>>): () -> Boolean {
        val service = instance.value
        val quiet = service?.gestureWindows?.snapshot(displayId)
        val before = windowsUnder(displayId, points)
        return { (instance.value === service && quiet?.invoke() != false) || sameTarget(before, windowsUnder(displayId, points)) }
    }

    /** Topmost window id at each point; null if no window. Accessibility overlays let injected gestures pass through, so they don't count. */
    private fun windowsUnder(displayId: Int, points: List<Pair<Int, Int>>): List<Int?> {
        val rect = android.graphics.Rect()
        val windows = windowsOn(displayId).filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.sortedByDescending { it.layer }
        return points.map { (x, y) -> windows.firstOrNull { it.getBoundsInScreen(rect); rect.contains(x, y) }?.id }
    }

    internal suspend fun gestureResult(
        displayId: Int, paths: List<Path>, durationMs: Long, valid: () -> Boolean = { true },
    ): GestureDelivery = dispatch(displayId, paths.map { GestureDescription.StrokeDescription(it, 0, durationMs.coerceAtLeast(1)) }, valid)

    /** Tap [count] times at the same point (several strokes in one gesture). */
    suspend fun taps(displayId: Int, x: Float, y: Float, count: Int, holdMs: Long, gapMs: Long): Boolean =
        tapsResult(displayId, x, y, count, holdMs, gapMs).sent

    internal suspend fun tapsResult(
        displayId: Int, x: Float, y: Float, count: Int, holdMs: Long, gapMs: Long, valid: () -> Boolean = gestureWindow(displayId, listOf(x.toInt() to y.toInt())),
    ): GestureDelivery {
        val at = Path().apply { moveTo(x, y) }
        val strokes = (0 until count).map { i -> GestureDescription.StrokeDescription(at, i * (holdMs + gapMs), holdMs.coerceAtLeast(1)) }
        return dispatch(displayId, strokes, valid)
    }

    private suspend fun dispatch(
        displayId: Int, strokes: List<GestureDescription.StrokeDescription>, valid: () -> Boolean,
    ): GestureDelivery {
        if (displayId < 0 || !valid()) return GestureDelivery.BLOCKED
        val service = instance.value ?: return GestureDelivery.NOT_SENT
        val builder = GestureDescription.Builder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) builder.setDisplayId(displayId)
        else if (displayId != Display.DEFAULT_DISPLAY) return GestureDelivery.NOT_SENT
        val gesture = builder.apply { strokes.forEach(::addStroke) }.build()
        val waitMs = gestureResultWaitMs(strokes.map { it.startTime to it.duration })
        val result = awaitGesture(
            waitMs,
            valid = valid,
            isolate = { send ->
                if (displayId == Display.DEFAULT_DISPLAY) service.overlays().passInjectedGesturesThrough {
                    SelfInputWindow.main.during(displayId) { send() }
                } else send()
            },
        ) { done ->
            service.dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription) = done(true)
                override fun onCancelled(gestureDescription: GestureDescription) = done(false)
            }, null)
        }
        if (result != GestureDelivery.UNCONFIRMED) return result
        // No response at all, and the service was rebound in the meantime: the gesture was actually dropped by the system, report NOT_SENT so the caller can retry on another channel
        if (instance.value !== service) {
            MikaLog.w(TAG, "gesture dropped: accessibility service disconnected while dispatching")
            return GestureDelivery.NOT_SENT
        }
        MikaLog.w(TAG, "gesture delivery unconfirmed on display $displayId")
        return result
    }

    /** Result of taking one screenshot of the user's screen (the main screen): the picture, or a secure window on screen, or failure (error code). */
    sealed interface MainShot {
        class Ok(val bitmap: Bitmap) : MainShot
        data object Secure : MainShot
        data class Failed(val code: Int) : MainShot
    }

    /**
     * Takes one screenshot of the main screen (the screen the user is looking at, including Claire's own overlays:
     * whether to hide them is up to the caller). The system requires a minimum interval between screenshots, so when
     * taken too fast it waits one second and takes another. The picture is a software bitmap (pixels can be read,
     * encoded).
     */
    suspend fun takeMainScreenshot(): MainShot {
        val first = screenshotOnce()
        if (first !is MainShot.Failed || first.code != ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) return first
        kotlinx.coroutines.delay(SCREENSHOT_INTERVAL_MS)
        return screenshotOnce()
    }

    private suspend fun screenshotOnce(): MainShot {
        val service = instance.value ?: return MainShot.Failed(ERROR_TAKE_SCREENSHOT_NO_ACCESSIBILITY_ACCESS)
        // takeScreenshot is only available since Android 11; earlier systems treat it as unable to capture and prevent the capsule's screenshot path from collapsing.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return MainShot.Failed(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)
        // The system does not guarantee a certain response: if the margin is exceeded, the response will not be processed.
        val shot = awaitSystemCallback(SYSTEM_CALLBACK_GRACE_MS) { done ->
            service.takeScreenshot(Display.DEFAULT_DISPLAY, service.mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(result: ScreenshotResult) {
                    val bitmap = runCatching {
                        result.hardwareBuffer.use { buffer ->
                            val hw = Bitmap.wrapHardwareBuffer(buffer, result.colorSpace) ?: return@runCatching null
                            hw.copy(Bitmap.Config.ARGB_8888, false).also { hw.recycle() }
                        }
                    }.getOrNull()
                    val shot: MainShot = bitmap?.let(MainShot::Ok) ?: MainShot.Failed(ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)
                    // No one is using the screen that arrived after waiting (after the time limit). Please return it immediately.
                    if (!done(shot)) (shot as? MainShot.Ok)?.bitmap?.recycle()
                }

                override fun onFailure(errorCode: Int) {
                    // There is an anti-screenshot window on the screen: Android 14 and above has a special error code; earlier systems will show black screenshots, and the caller can judge by looking at the screen.
                    val secure = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                    done(if (secure) MainShot.Secure else MainShot.Failed(errorCode))
                }
            })
        }
        if (shot != null) return shot
        MikaLog.w(TAG, "screenshot result not reported within $SYSTEM_CALLBACK_GRACE_MS ms")
        return MainShot.Failed(SHOT_TIMED_OUT)
    }

    /**
     * Accessibility events that happen on the given display. The channel is kept across instances; only the currently
     * connected service publishes events.
     */
    fun eventsFor(displayId: Int): Flow<AccessibilityEvent> =
        events.filter { it.displayId == displayId }.map { it.event }

    fun notificationEvents(): Flow<ScreenEvent> = notifications

    /** Signal that windows changed (see [windowChanges]); the channel is kept across service instances. */
    fun windowChanges(): Flow<Unit> = windowChanges

    /**
     * The display the event happened on. From API 33 events carry their display id; older systems look the event's
     * window id up among the windows of each display, and drop it when not found (e.g. notification-type events with no
     * window id).
     */
    fun displayOf(event: AccessibilityEvent): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return event.displayId
        val windowId = event.windowId
        if (windowId == -1) return Display.INVALID_DISPLAY
        return windowDisplays.resolve(windowId, ::loadWindowDisplays)
    }

    private fun loadWindowDisplays(): Map<Int, Int> {
        val map = HashMap<Int, Int>()
        // "Windows on each display" exists only from Android 11; older systems have only the main display's copy, so look only there.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            @Suppress("DEPRECATION")
            for (w in windows.orEmpty()) map[w.id] = Display.DEFAULT_DISPLAY
            return map
        }
        val all = windowsOnAllDisplays
        for (i in 0 until all.size()) {
            val displayId = all.keyAt(i)
            for (w in all.valueAt(i).orEmpty()) map[w.id] = displayId
        }
        return map
    }

    companion object {
        private const val EVENT_BUFFER = 64
        private const val UNRESOLVED_DISPLAY = Int.MIN_VALUE
        /** Minimum interval the system requires between two screenshots (one second on stock Android). */
        private const val SCREENSHOT_INTERVAL_MS = 1_000L
        /** The code used when the screenshot result cannot be waited for: the system does not have a timeout error code, which is separate from its own error code. It can be seen in the log that there is no response.*/
        private const val SHOT_TIMED_OUT = -1

        // Keep the flow hot: callers subscribe with UNDISPATCHED before acting, so a service switch must not
        // introduce an asynchronous subscription window.
        // Events are observation only; when subscribers cannot keep up, drop the oldest and never block the system callback
        private val events = MutableSharedFlow<DisplayEvent>(
            extraBufferCapacity = EVENT_BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
        /**
         * Windows changed (added, removed, moved, including the input method appearing and disappearing): just
         * a signal, subscribers read the windows themselves.
         */
        private val windowChanges = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        private val uiEvents = java.util.concurrent.atomic.AtomicLong()
        internal fun uiRevision(): Long? = if (instance.value == null) null else uiEvents.get()

        private val eventClocks = DisplayEventClocks(android.os.SystemClock::uptimeMillis)
        private val windowDisplays = WindowDisplayCache(invalidDisplay = Display.INVALID_DISPLAY)
        /** Persistent UI event clock for the given display; kept across service instances by the channel. */
        internal fun eventClock(displayId: Int): EventClock = eventClocks.clockFor(displayId)
        /** Remove the persistent event clock when a virtual screen is released. */
        internal fun releaseDisplayClock(displayId: Int) {
            eventClocks.release(displayId)
            if (!eventClocks.hasActive()) eventTexts.clear()
            windowDisplays.invalidate()
        }

        private val windowGeneration = java.util.concurrent.atomic.AtomicLong()

        /**
         * Incremented every time a window is added, removed or changes page (on any display); only used to tell
         * "did windows change since last time", the value itself has no meaning.
         */
        fun windowGeneration(): Long = windowGeneration.get()

        /**
         * How many times the user interacted on the main screen (click, long click, scroll, text change, touch
         * start); no event content is kept, only the count.
         */
        private val mainInteractions = java.util.concurrent.atomic.AtomicLong()
        private val MAIN_INTERACTIONS = setOf(
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED, AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
        )

        /**
         * Current main-screen interaction count; only used to tell "did the user interact with the main screen
         * since last time", the value itself has no meaning.
         */
        fun mainInteractionCount(): Long = mainInteractions.get()

        private val MAIN_TAPS = setOf(
            AccessibilityEvent.TYPE_VIEW_CLICKED, AccessibilityEvent.TYPE_VIEW_LONG_CLICKED, AccessibilityEvent.TYPE_TOUCH_INTERACTION_START,
        )


        /** The last time the user clicked on the notification bar, desktop or recent tasks on the home screen (uptime milliseconds); if not clicked, it is 0.*/
        @Volatile var lastMainTapAt = 0L
            private set
        private val notifications = MutableSharedFlow<ScreenEvent>(
            extraBufferCapacity = EVENT_BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

        private val listeners = java.util.concurrent.CopyOnWriteArrayList<EventListener>()

        private val eventTexts = EventTextCache<AccessibilityEvent, AccessibilityNodeInfo>(
            resolve = { resolveEventTextSource(it) },
            dispose = { disposeEventCopy(it) },
        )

        /** When screen reading hits a non-password node with no text/description of its own, lazily resolve it per-window on a worker thread and query recent events to fill in blind text. */
        internal fun fallbackTextFor(node: AccessibilityNodeInfo): String? {
            if (eventTexts.isEmpty) return null
            val service = instance.value ?: return null
            if (node.secretEditor || node.isShowingHintText) return null
            val pkg = node.packageName?.toString()
            if (!isPackageAllowed(service, pkg)) return null
            return eventTexts.textFor(
                key = node,
                packageName = pkg,
                windowId = node.windowId,
                allowRead = { cachedPkg -> isPackageAllowed(service, cachedPkg) },
            )
        }

        private fun copyEvent(event: AccessibilityEvent): AccessibilityEvent =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) AccessibilityEvent(event)
            else @Suppress("DEPRECATION") AccessibilityEvent.obtain(event)

        private fun disposeEventCopy(event: AccessibilityEvent) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                @Suppress("DEPRECATION")
                runCatching { event.recycle() }
            }
        }

        private fun resolveEventTextSource(event: AccessibilityEvent): EventTextCache.ResolvedNode<AccessibilityNodeInfo>? {
            val service = instance.value ?: return null
            val source = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) event.getSource(0)
                else event.source
            }.getOrNull() ?: return null
            val pkg = source.packageName?.toString() ?: event.packageName?.toString()
            val windowId = source.windowId.takeIf { it != EventTextCache.NO_WINDOW } ?: event.windowId
            return EventTextCache.ResolvedNode(
                key = source,
                windowId = windowId,
                packageName = pkg,
                password = event.isPassword || source.secretEditor,
                allowed = isPackageAllowed(service, pkg),
            )
        }

        private fun isPackageAllowed(service: ScreenAccessibility, packageName: String?): Boolean {
            val app = service.application as? com.wangzan101.mika.MikaApp ?: return true
            if (app.appAccess.sensitiveUi && (packageName == null || packageName == app.packageName)) return false
            return app.appAccess.current().denial(packageName) == null
        }

        /**
         * Subscribe to raw events (call labels, teach Claire, and other features register separately): already filtered by the app access list to drop disallowed ones, called synchronously on the system callback thread,
         * the event object may be recycled after the callback returns, so read it fully inside the callback.
         */
        fun addEventListener(listener: EventListener) { listeners += listener }

        private const val TAG = "MikaA11y"
        private val _instance = MutableStateFlow<ScreenAccessibility?>(null)
        /** The connected service instance; null while the service is disabled or has disconnected. */
        val instance: StateFlow<ScreenAccessibility?> = _instance.asStateFlow()
    }
}
