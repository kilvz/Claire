package com.wangzan101.mika

import android.app.Activity
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.calls.CallStandbyRecoveryJob
import com.wangzan101.mika.cap.sandbox.RuntimePreparer
import com.wangzan101.mika.mcp.McpService
import com.wangzan101.mika.miniapp.NoticeFeedListener
import com.wangzan101.mika.sandbox.SandboxService
import com.wangzan101.mika.settings.ChatGptSignInService
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.task.TriggerRuntime

/**
 * Fully quit Claire: when the user swipes away the UI or the process is reclaimed by the system, the accessibility
 * service is still running, so the floating capsule and background tasks would stay alive.
 * This does a real exit when the user explicitly taps "Quit":
 * it records the quit flag ([FeatureFlags.quitRequested]), hides the overlay, stops tasks, the computer connection and
 * the several foreground services, clears notifications, and finally kills the process.
 * The accessibility service itself is not turned off (that is the user's own system setting, and it will be needed next
 * time Claire is opened); when the system rebinds it, the process stays quiet according to the quit flag,
 * not drawing the capsule, not re-establishing the computer connection, and not restoring on the user's behalf, until
 * the user opens Claire again ([resume]).
 */
object MikaQuit {
    private val handler = Handler(Looper.getMainLooper())
    private var exit: Runnable? = null

    /**
     * Quit from here. Pass an Activity when the UI is in the foreground (closing that screen as well); from places
     * without a UI, such as the floating capsule, pass the application context.
     * First hide the capsule immediately and stop the services, then after [EXIT_DELAY_MS] clear notifications once more
     * and kill the process, leaving a little time for the services' shutdown cleanup to finish
     * (the task service marks interruptions and closes the page left in the background when it is destroyed).
     */
    fun quit(context: Context) {
        val app = context.applicationContext as MikaApp
        FeatureFlags.get(app).setQuitRequested(true)
        // First remove the system alarm clock and long tasks in the process, and then stop the foreground service; when the service is resubmitted by the system to start the request, it will also reject the work according to the exit mark.
        runCatching { TriggerRuntime.suspendAlarms(app) }
        stopAll(app)
        (context as? Activity)?.finishAndRemoveTask()
        // Each small application occupies its own task: if it stays in the recent task, it will be pushed to the front after the process ends, and the system will pull Mika up again for it.
        runCatching { closeAllTasks(app.getSystemService(ActivityManager::class.java).appTasks) { it.finishAndRemoveTask() } }
        runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
        scheduleExit(app, EXIT_DELAY_MS, clearNotifications = true)
    }

    /**
   * Automatically exit when the scheduled task is finished and there is nothing else at hand (set on the scheduled task page, off by default, #962). Like [quit], it stops the service and ends the process. Cheng,
   * However, the alarm clock of the scheduled task is still scheduled and will be restored by [resumeForSchedule] itself when the next time comes; the notification of the task result is also left。
     */
    fun exitAfterSchedule(app: MikaApp) {
        // The task ends in the background thread, and the phone's work and lock screen dialing status are managed by the main thread.
        handler.post {
            val flags = FeatureFlags.get(app)
            if (!flags.exitAfterScheduled() || flags.quitRequested() || hasWorkAfterSchedule(app)) return@post
            flags.setQuitRequested(true, keepSchedules = true)
            stopAll(app)
            scheduleExit(app, SCHEDULE_EXIT_DELAY_MS, clearNotifications = false) {
                if (!flags.quitRequested() || !flags.quitKeepsSchedules()) return@scheduleExit false
                if (!hasWorkAfterSchedule(app)) return@scheduleExit true
                resume(app)
                false
            }
        }
    }

    private fun hasWorkAfterSchedule(app: MikaApp): Boolean =
        app.foreground.visible.value || app.taskState.busy.value || app.taskState.runs.value.isNotEmpty() ||
            app.runningCalls?.let { it.work != null || it.lockedDial != null } == true

    /** After the automatic exit, the timed task reaches the point: clear the exit mark, make up for what was skipped when exiting, and then start running.*/
    fun resumeForSchedule(context: Context) {
        val app = context.applicationContext as MikaApp
        val flags = FeatureFlags.get(app)
        if (!flags.quitRequested() || !flags.quitKeepsSchedules()) return
        handler.post {
            exit?.let(handler::removeCallbacks)
            exit = null
            app.capsule.resume()
        }
        flags.setQuitRequested(false)
        app.resumeAfterQuit()
    }

    private fun stopAll(app: MikaApp) {
        // The floating layer is hung on the accessibility service and may still be alive before the end of the process: remove it on the spot first, don't wait for the process
        runCatching { app.capsule.stopNow() }
        // The cycle check of incoming call standby is also removed; when reopening Mika, it will be scheduled again according to the original authorization.
        CallStandbyRecoveryJob.reconcile(app, authorized = false)
        runCatching { RuntimePreparer.stop(app) }
        // Stop monitoring on each remote channel and stop the keep-alive service
        runCatching { app.channels.stopAll { app.stopService(Intent(app, it)) } }
        // No more notifications will be read when the active capability is on: Please unbind the monitor from the system to prevent the system from pulling up the process again for it.
        runCatching { if (FeatureFlags.get(app).proactive()) app.proactive.pause() }
        // When the active capability is turned off and the monitoring data source is connected only to the notification data of the small application, please unbind it from the system as well.
        runCatching { NoticeFeedListener.release(app) }
        runCatching { app.mcp.stopServer() }
        runCatching { app.chatGptSignIn.cancel() }
        runCatching { app.stopService(Intent(app, TaskService::class.java)) }
        runCatching { app.stopService(Intent(app, McpService::class.java)) }
        runCatching { app.stopService(Intent(app, SandboxService::class.java)) }
        runCatching { app.stopService(Intent(app, ChatGptSignInService::class.java)) }
    }

    /**
     * The user opened Claire again: cancel the not-yet-executed exit, clear the quit flag, and let the capsule and the
     * things skipped at startup (cleanup of unfinished runs, runtime environment preparation) proceed as usual.
     * This is also the path taken when the process was already killed and the system pulls it up again.
     */
    fun resume(context: Context) {
        exit?.let(handler::removeCallbacks)
        exit = null
        val app = context.applicationContext as MikaApp
        val flags = FeatureFlags.get(app)
        if (!flags.quitRequested()) return
        flags.setQuitRequested(false)
        app.capsule.resume()
        app.resumeAfterQuit()
    }

    private fun scheduleExit(app: MikaApp, delayMs: Long, clearNotifications: Boolean, shouldExit: () -> Boolean = { true }) {
        exit?.let(handler::removeCallbacks)
        val r = Runnable {
            exit = null
            if (!shouldExit()) return@Runnable
            // When the service stops, another message "Task has been interrupted" may be sent; clean it up before leaving.
            if (clearNotifications) app.getSystemService(NotificationManager::class.java)?.cancelAll()
            Process.killProcess(Process.myPid())
        }
        exit = r
        handler.postDelayed(r, delayMs)
    }

    /** Leaves a little time for stopping services and writing conversations; to the user it looks like quitting on tap, with no noticeable pause. */
    private const val EXIT_DELAY_MS = 800L

    /** Automatically exit and no one is waiting: Leave a few more seconds to finish writing the aftermath of the task (dialogue, results, scheduled ledger).*/
    private const val SCHEDULE_EXIT_DELAY_MS = 5_000L
}

/** When exiting, use [close] to close each of Mika's tasks ([tasks]); if a certain grid cannot be closed (it is gone), continue to close the following ones.*/
internal fun <T> closeAllTasks(tasks: List<T>, close: (T) -> Unit) {
    tasks.forEach { runCatching { close(it) } }
}
