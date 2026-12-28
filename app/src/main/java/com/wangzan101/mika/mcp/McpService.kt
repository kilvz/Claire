package com.wangzan101.mika.mcp

import com.wangzan101.mika.diag.MikaLog
import android.app.Notification
import android.app.Service
import android.content.Intent
import android.os.IBinder
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.enterForeground
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.task.TaskService

/**
 * Foreground service that runs while computer access is on: it only keeps the process alive in the background and the port open; incoming tasks are still handed to [TaskService] to run.
 * 任务服务没任务时会自己退出,所以监听不放在它里面。常驻通知只显示「Mika 正常运行」,不塞技术细节。
 * 被系统回收后会重建(START_STICKY);开关都关了就当场退出。清单里 stopWithTask=false:从最近任务滑掉
 * Mika 只结束界面,不跟着停掉监听(电脑连接要在后台一直可连,滑掉窗口不能等于关掉电脑连接)。
 *
 * Turning the USB mode on and off from the computer over USB debugging also starts this service: it is exported in the manifest, but the caller must hold
 * INTERACT_ACROSS_USERS_FULL. The shell has this permission, ordinary apps cannot get it (it is only granted to system signatures and the installer, and adb cannot grant it either),
 * so only a start issued as the shell, such as `adb shell am start-foreground-service`, can bring it up; Claire starting it itself is not restricted.
 * Started as a foreground service: since Android 12 background apps generally cannot start foreground services themselves, but starts issued by the shell are exempt.
 */
class McpService : Service() {
    private val runtime get() = (application as MikaApp).mcp

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TaskService.ensureChannels(this)
        val applied = runCatching { McpModes.apply(intent?.action, runtime.settings, runtime.usb, runtime.relaySettings, runtime.tailscaleSettings) }
            .onFailure { MikaLog.w("MikaMcp", "could not update computer access settings", it) }.isSuccess
        // After startForegroundService we must enter the foreground quickly, even if we are about to exit; when the system refuses, exit here instead of crashing the process
        val foreground = enterForeground(
            NOTIFICATION_ID,
            onFailure = { MikaLog.w("MikaMcp", "computer access service could not enter the foreground", it) },
        ) { notification() }
        val ready = foreground && applied && runCatching { runtime.sync() }
            .onFailure { MikaLog.w("MikaMcp", "could not start computer access", it) }.getOrDefault(false)
        if (!ready) {
            runtime.stopServer()
            runtime.usb.unpublish()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runtime.stopServer()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val open = TaskService.openApp(this)
        return Notification.Builder(this, TaskService.CHANNEL_COMPUTER)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr(R.string.mcp_notif_title))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        /** Kept clear of the task notifications (slot numbers, result ID ranges). */
        private const val NOTIFICATION_ID = 30_001
    }
}
