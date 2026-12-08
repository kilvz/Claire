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
        // 先撤掉系统闹钟和进程内的长任务,再停前台服务;服务被系统重交启动请求时也会按退出标记拒绝工作
        runCatching { TriggerRuntime.suspendAlarms(app) }
        stopAll(app)
        (context as? Activity)?.finishAndRemoveTask()
        // 小应用各占一格任务:留在最近任务里的话,进程结束后它顶到最前,系统会为它把 Mika 又拉起来
        runCatching { closeAllTasks(app.getSystemService(ActivityManager::class.java).appTasks) { it.finishAndRemoveTask() } }
        runCatching { app.getSystemService(NotificationManager::class.java)?.cancelAll() }
        scheduleExit(app, EXIT_DELAY_MS, clearNotifications = true)
    }

    /**
     * 定时任务跑完、手上没别的事时自动退出(设置在定时任务页,默认关,#962)。和 [quit] 一样停掉服务、结束进程,
     * 但定时任务的闹钟照排,下一个到点时由 [resumeForSchedule] 自己恢复;任务结果的通知也留着。
     */
    fun exitAfterSchedule(app: MikaApp) {
        // 任务收尾在后台线程，电话的 work 和锁屏拨号状态由主线程管理。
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

    /** 自动退出后定时任务到点:清掉退出标记,补上退出时略过的事,接着开跑。 */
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
        // 浮层挂在无障碍服务上,进程结束前也可能还活着:先当场拆掉,别等进程
        runCatching { app.capsule.stopNow() }
        // 来电待命的周期检查一并撤掉;重新打开 Mika 时按原授权再排上
        CallStandbyRecoveryJob.reconcile(app, authorized = false)
        runCatching { RuntimePreparer.stop(app) }
        // 每个远程渠道停下监听、停掉保活服务
        runCatching { app.channels.stopAll { app.stopService(Intent(app, it)) } }
        // 主动能力开着时不再读通知:请系统解绑监听,免得系统为了它把进程又拉起来
        runCatching { if (FeatureFlags.get(app).proactive()) app.proactive.pause() }
        // 主动能力关着、监听只为小应用的通知数据来源连着时,也一样请系统解绑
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
            // 服务停下来时可能又发了一条「任务已中断」;收干净再走
            if (clearNotifications) app.getSystemService(NotificationManager::class.java)?.cancelAll()
            Process.killProcess(Process.myPid())
        }
        exit = r
        handler.postDelayed(r, delayMs)
    }

    /** Leaves a little time for stopping services and writing conversations; to the user it looks like quitting on tap, with no noticeable pause. */
    private const val EXIT_DELAY_MS = 800L

    /** 自动退出没人等着:多留几秒让任务的善后(对话、结果、定时账本)写完。 */
    private const val SCHEDULE_EXIT_DELAY_MS = 5_000L
}

/** 退出时把 Mika 的每一格任务([tasks])都用 [close] 收掉;某一格收不掉(已经没了)也接着收后面的。 */
internal fun <T> closeAllTasks(tasks: List<T>, close: (T) -> Unit) {
    tasks.forEach { runCatching { close(it) } }
}
