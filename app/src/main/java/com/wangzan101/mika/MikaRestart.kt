package com.wangzan101.mika

import android.app.Activity
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.Process
import com.wangzan101.mika.calls.CallStandbyRecoveryJob
import com.wangzan101.mika.cap.sandbox.RuntimePreparer
import com.wangzan101.mika.mcp.McpService
import com.wangzan101.mika.miniapp.NoticeFeedListener
import com.wangzan101.mika.sandbox.SandboxService
import com.wangzan101.mika.settings.ChatGptSignInService
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.task.TaskService

/**
 * "Close Claire" after importing a backup: restored data only takes effect once the process restarts. Here we collapse the capsule, stop tasks, the computer connection, channels and a few foreground services,
 * close every Claire task, clear notifications, and finally end the process. No markers are left behind; the next launch is a normal start.
 */
object MikaRestart {
    private val handler = Handler(Looper.getMainLooper())

    /** Pass an Activity when the UI is in the foreground (it also closes that screen). After [EXIT_DELAY_MS] clear notifications again and end the process, leaving a little time for services to finish their cleanup. */
    fun closeForRestore(context: Context) {
        val app = context.applicationContext as MikaApp
        stopAll(app)
        (context as? Activity)?.finishAndRemoveTask()
        // Each mini app occupies its own task: if left in recents, it comes to the front after the process ends and the system pulls Claire back up for it
        runCatching { closeAllTasks(app.getSystemService(ActivityManager::class.java).appTasks) { it.finishAndRemoveTask() } }
        runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
        handler.postDelayed({
            // Stopping services may post another "task interrupted" notification; clear them all before leaving
            runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
            Process.killProcess(Process.myPid())
        }, EXIT_DELAY_MS)
    }

    private fun stopAll(app: MikaApp) {
        // The overlay hangs off the accessibility service and may still be alive before the process ends: tear it down right now, don't wait for the process
        runCatching { app.capsule.stopNow() }
        CallStandbyRecoveryJob.reconcile(app, authorized = false)
        runCatching { RuntimePreparer.stop(app) }
        runCatching { app.channels.stopAll { app.stopService(Intent(app, it)) } }
        runCatching { if (FeatureFlags.get(app).proactive()) app.proactive.pause() }
        runCatching { NoticeFeedListener.release(app) }
        runCatching { app.mcp.stopServer() }
        runCatching { app.chatGptSignIn.cancel() }
        runCatching { app.stopService(Intent(app, TaskService::class.java)) }
        runCatching { app.stopService(Intent(app, McpService::class.java)) }
        runCatching { app.stopService(Intent(app, SandboxService::class.java)) }
        runCatching { app.stopService(Intent(app, ChatGptSignInService::class.java)) }
    }

    /** Leaves a little time for stopping services and writing conversations; to the user it looks instant, with no noticeable pause. */
    private const val EXIT_DELAY_MS = 800L
}

/** Close every Claire task ([tasks]) with [close]; if one can't be closed (already gone), keep closing the rest. */
internal fun <T> closeAllTasks(tasks: List<T>, close: (T) -> Unit) {
    tasks.forEach { runCatching { close(it) } }
}
