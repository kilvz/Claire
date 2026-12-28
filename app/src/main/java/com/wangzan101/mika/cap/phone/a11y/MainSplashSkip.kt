package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.device.HomeApps
import com.wangzan101.mika.device.SystemPackages
import android.os.Build
import android.util.Log
import android.view.Display
import android.view.WindowManager
import com.wangzan101.mika.core.cap.phone.SplashAdSkipper
import com.wangzan101.mika.core.screen.uistate.SkipScan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 *When the user opens the app, the opening screen advertisement pops up: when switching to a new app on the home screen (cold start or coming back from the background), just stare at [WATCH_MS], and check it when the interface changes.,
 *Use the same directional search ([SplashScan]) and rules ([SplashAdSkipper.watch]) as on Claire's screen, and click the "Skip" point。
 * [allowed] Tells whether this package can be touched (the switch is turned off, the user has banned the app, and the verification code is being filled in).)。
 */
internal class MainSplashSkip(private val service: ScreenAccessibility, private val allowed: (String) -> Boolean) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val changed = Channel<Unit>(Channel.CONFLATED)
    private var last: String? = null
    private var watch: Job? = null

    /** Changing to these packages does not count as opening the App: Claire itself, the system interface, and the desktop.*/
    private val ignored: Set<String>
        get() = setOf(service.packageName, SystemPackages.SYSTEM_UI, "android") + HomeApps.handlers(service.packageManager)

    private val scan = SplashScan(
        windows = { service.windowsOn(Display.DEFAULT_DISPLAY) },
        size = ::mainSize,
        clickNode = { n ->
            val target = generateSequence(n) { it.parent }.take(CLICK_PARENTS).firstOrNull { it.isClickable && it.isEnabled }
            // watch already falls back to coordinate tapping when the node click fails.
            target?.injectClick(Display.DEFAULT_DISPLAY) == true
        },
    )

    private val port = object : SplashAdSkipper.Port {
        override suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan? = scan.scan(thorough, ids)
        override val memory = SplashButtons.of(service)
        override suspend fun clickSkip(key: Int) = scan.click(key)
        override suspend fun tap(x: Int, y: Int): Boolean =
            mainSplashTap(service.tapsResult(Display.DEFAULT_DISPLAY, x.toFloat(), y.toFloat(), 1, TAP_MS, 0))
        override suspend fun settle(ms: Long) = delay(ms)
        override fun changes() = service.eventsFor(Display.DEFAULT_DISPLAY).filter { it.eventType and AndroidScreen.IGNORED_EVENTS == 0 }.map { }
    }

    init {
        scope.launch {
            for (u in changed) {
                val top = ScreenReader.topPackage(service.windowsOn(Display.DEFAULT_DISPLAY)) ?: continue
                if (top == last) continue
                last = top
                watch?.cancel()
                if (top in ignored || !allowed(top)) continue
                watch = SplashAdSkipper.watch(scope, port, top, WATCH_MS) { Log.i(TAG, "skipped splash ad in $top: ${it.label}") }
            }
        }
    }

    /** The window on the home screen has changed (a new page has been opened, an app has been changed); it is just a signal, and the window is read in the background.*/
    fun onWindowState() { changed.trySend(Unit) }

    fun close() = scope.cancel()

    private fun mainSize(): Pair<Int, Int> {
        val wm = service.getSystemService(WindowManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) wm.maximumWindowMetrics.bounds.let { return it.width() to it.height() }
        val m = android.util.DisplayMetrics()
        @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
        return m.widthPixels to m.heightPixels
    }

    companion object {
        private const val TAG = "MikaSplash"
        /** How long to stare after switching to an app: Cold-start ads usually appear within three to four seconds, and some wait until the homepage appears. When the phone is busy on the home screen, it takes six to seven seconds (the same ten seconds as GKD).*/
        const val WATCH_MS = 10_000L
        private const val TAP_MS = 50L
        private const val CLICK_PARENTS = 5
    }
}

/** Only mark as tapped when completion is confirmed; if not sent (e.g. window changed before touch down) abandon this tap and keep watching; if the result is unconfirmed, stop the timer to prevent repeat taps. */
internal fun mainSplashTap(result: GestureDelivery): Boolean = when (result) {
    GestureDelivery.COMPLETED -> true
    GestureDelivery.BLOCKED, GestureDelivery.NOT_SENT -> false
    GestureDelivery.UNCONFIRMED -> throw CancellationException("Splash tap interrupted")
}
