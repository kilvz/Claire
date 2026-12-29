package com.wangzan101.mika.cap.phone.shell

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.graphics.PixelFormat
import android.media.ImageReader
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.WindowManager
import androidx.annotation.ChecksSdkIntAtLeast
import com.wangzan101.mika.BuildConfig
import com.wangzan101.mika.diag.MikaLog

private const val FOCUS_DISPLAY = "mika-screen-off-focus"

/** Provides only a blank window on the temporary screen: no content shown, no touch input. */
class ScreenOffFocusActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ScreenOffFocus.needed(Build.VERSION.SDK_INT) || display?.name != FOCUS_DISPLAY) {
            finishAndRemoveTask()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or WindowManager.LayoutParams.FLAG_SECURE)
    }
}

/**
 * After the main screen turns off there may be no top-level focus window. AOSP AccessibilityController then skips window updates for all screens (true in Android 13 to 16 sources).
 * The task screen must not steal focus (the user still needs to keep working after turning the screen on), so during screen-off a temporary small screen provides the focus window.
 * Shared by all tasks; destroyed when the main screen turns on or the last task screen closes. State changes are handled serially on the assistant main thread.
 *
 * Main screen on/off is polled here every [POLL_MS] instead of using [com.wangzan101.mika.device.MainScreen.watch]: since Android 14 the system
 * withholds display events from uids with cached state, and the assistant runs under shell (uid 2000), usually exactly that state, so screen-off and screen-on notifications may never arrive.
 */
internal class ScreenOffFocus(private val shell: ShellService) {
    private val main = Handler(Looper.getMainLooper())
    private val active = mutableSetOf<Int>()
    private var focus: AutoCloseable? = null
    /** Whether the main screen was on at the last check; only act when it changes, so a temporary screen that cannot be created is not retried repeatedly. */
    private var mainOn = true
    private val poll = object : Runnable {
        override fun run() {
            if (shell.mainScreen.on != mainOn) update()
            if (active.isNotEmpty()) main.postDelayed(this, POLL_MS)
        }
    }

    fun add(id: Int) = main.post {
        if (!shell.ownDisplay(id)) return@post
        active.add(id)
        update()
        main.removeCallbacks(poll)
        main.postDelayed(poll, POLL_MS)
    }

    fun remove(id: Int) = main.post { if (active.remove(id)) update() }
    fun clear() = main.post { active.clear(); update() }

    private fun update() {
        mainOn = shell.mainScreen.on
        if (active.isEmpty() || mainOn) {
            val old = focus
            focus = null
            old?.close()
        } else if (focus == null) {
            // When extra virtual screens are unsupported, keep the original task screen; compatibility is judged by actual screen reading results.
            focus = runCatching { open() }
                .onFailure { MikaLog.w(ShellService.TAG, "screen-off focus unavailable", it) }.getOrNull()
        }
    }

    private fun open(): AutoCloseable {
        val reader = ImageReader.newInstance(120, 160, PixelFormat.RGBA_8888, 2)
        try {
            val flags = ShellService.displayFlags(Build.VERSION.SDK_INT, trusted = true, focusWindow = true)
            val vd = shell.displayManager.createVirtualDisplay(FOCUS_DISPLAY, 120, 160, 160, reader.surface, flags)
            try {
                val id = vd.display.displayId
                check(id > Display.DEFAULT_DISPLAY && !shell.mainScreen.on)
                val page = Intent().setClassName(BuildConfig.APPLICATION_ID, ScreenOffFocusActivity::class.java.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
                val options = ActivityOptions.makeBasic().setLaunchDisplayId(id)
                check(shell.startAsShell(page, null, options.toBundle(), shell.myUser, "screen-off focus"))
                return AutoCloseable { try { vd.release() } finally { reader.close() } }
            } catch (t: Throwable) {
                vd.release()
                throw t
            }
        } catch (t: Throwable) {
            reader.close()
            throw t
        }
    }

    companion object {
        private const val POLL_MS = 300L

        /** From Android 14 on, the task screen has STEAL_TOP_FOCUS_DISABLED (see [ShellService.displayFlags]), so top focus cannot be regained after screen-off; earlier task screens can get it themselves. */
        @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
        fun needed(sdk: Int): Boolean = sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
    }
}
