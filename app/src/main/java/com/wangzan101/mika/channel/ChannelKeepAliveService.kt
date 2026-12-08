package com.wangzan101.mika.channel

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import android.util.Log
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.enterForeground
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.task.TaskService

/**
 *Keep-alive front-end service of remote channel: only keep the long connection of the channel in the foreground, and the task is still running in [TaskService]。
 *Each channel only gives the registration ID, notification number, closing action and three sentences of notification text; the start and stop rules are all here:
 * - During complete exit (quitRequested), it neither responds to "Close" on the notification nor remains in the foreground, returning START_NOT_STICKY,
 *The system will no longer pull it up and the notification will not hang up.;
 *- It will also stop when you cannot enter the front desk, the channel is not bound or not opened ([ChannelRuntime.sync] is false);
 *- Notifications use the application’s unified small icon and task progress notification channel. Click the notification to return to the application.。
 */
abstract class ChannelKeepAliveService : Service() {
    /** Channel id in [RemoteChannels].*/
    protected abstract val channelId: String
    /** A notification number that is staggered from other front-end services that may be open at the same time.*/
    protected abstract val notificationId: Int
    protected abstract val turnOffAction: String
    protected abstract val titleRes: Int
    protected abstract val bodyRes: Int
    protected abstract val turnOffRes: Int

    private val runtime: ChannelRuntime
        get() = checkNotNull((application as MikaApp).channels.runtimeFor(channelId)) { "Unregistered channel $channelId" }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        TaskService.ensureChannels(this)
        val quitting = FeatureFlags.get(this).quitRequested()
        if (intent?.action == turnOffAction && !quitting) runtime.setEnabled(false)
        val foreground = enterForeground(
            notificationId,
            onFailure = { Log.w(TAG, "$channelId service could not enter the foreground", it) },
        ) { notification() }
        if (!foreground || FeatureFlags.get(this).quitRequested() || !runtime.sync()) {
            runtime.stop()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runtime.stop()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val off = PendingIntent.getService(
            this,
            1,
            Intent(this, javaClass).setAction(turnOffAction),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, TaskService.CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(tr(titleRes))
            .setContentText(tr(bodyRes))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(TaskService.openApp(this))
            .addAction(Notification.Action.Builder(null, tr(turnOffRes), off).build())
            .build()
    }

    private companion object {
        const val TAG = "MikaChannelService"
    }
}
