package com.wangzan101.mika.proactive

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.miniapp.NoticeFeedDispatcher
import com.wangzan101.mika.miniapp.NoticeFeedListener
import com.wangzan101.mika.settings.FeatureFlags
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Notification listening shared by active capabilities and small application notification data sources. The component is disabled by default and is enabled when the active capability is turned on or the notification data source is enabled.
 *(See [ListenerComponent]; Claire is only available in the system "Notification Rights" list)。
 *Here only the system callback is transferred to [ProactiveRuntime]; the new notification is first handed over to the data source distribution of the small application (it does not depend on whether the active capability is turned on or not)。
 *Do not build it for these callbacks when the active capability is turned off and its runtime has not yet been built (see [runtimeOrNull])。
 */
class NoticeListenerService : NotificationListenerService() {
    private val app get() = application as MikaApp

    /**Give it when the active capability is on, or the runtime has been built (turned on and off); otherwise null - it will not read anything at this time.*/
    private fun runtimeOrNull(): ProactiveRuntime? =
        if (app.proactiveCreated || FeatureFlags.get(app).proactive()) app.proactive else null

    override fun onListenerConnected() {
        current = this
        val runtime = runtimeOrNull()
        if (runtime != null) {
            runtime.onConnected(this)
            return
        }
        //There is no runtime: It turns out that it asks the system to unbind when it sees that it is not guarding; now it only needs to notify the data source whether it should be connected (to read the registration, put it in the background)
        app.appScope.launch(Dispatchers.IO) {
            if (current === this@NoticeListenerService && !NoticeFeedListener.keepBound(app)) unbindQuietly()
        }
    }

    override fun onListenerDisconnected() {
        if (current === this) current = null
        //After disconnection, any method of this monitoring cannot be adjusted; after that, the system can only be rebind by [ProactiveRuntime] through static requestRebind.
        runtimeOrNull()?.onDisconnected(this)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?, rankingMap: RankingMap?) {
        //The data source of the small application: only join the team and do it in the background. Any errors will be swallowed without delay or blocking the active ability below.
        if (sbn != null) runCatching { NoticeFeedDispatcher.post(this, sbn) }
        if (sbn != null) runtimeOrNull()?.onPosted(sbn)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        //The user clicks on, crosses out, and clears: it has been viewed and removed from the inbox; the App's own withdrawal, timeout, etc. do not count
        if (sbn != null && reason in SEEN_REASONS) runtimeOrNull()?.onSeen(sbn.key, reason)
    }

    /** Ask the system to unbind; only valid while connected, calling it otherwise throws, and that is swallowed here. Returns whether the request went out. */
    fun unbindQuietly(): Boolean = runCatching { requestUnbind() }.isSuccess

    /**
     * The notifications currently in the shade; null when unreadable — the system may return null or throw (not connected yet, just
     * disconnected). Unreadable must be kept apart from "the shade is empty": for the former, this catch-up capture did nothing and must be retried.
     */
    fun activeOrNull(): Array<StatusBarNotification>? = runCatching { activeNotifications }.getOrNull()

    /** The importance the system assigned to this notification (NotificationManager.IMPORTANCE_*); null when unreadable (not connected yet, or the system did not provide it). */
    fun importanceOf(key: String): Int? = runCatching {
        val ranking = Ranking()
        if (currentRanking.getRanking(key, ranking)) ranking.importance else null
    }.getOrNull()

    companion object {
        val SEEN_REASONS = setOf(REASON_CLICK, REASON_CANCEL, REASON_CANCEL_ALL)

        /**
         *The one that is connected at the moment (when connected, it is recorded, when it is disconnected, it is clear). The running time of the active ability is later than the time it was built when it was connected and taken over from here.;
         * When Claire is closed, the system can still be asked to unbind through it even without a runtime.
         */
        @Volatile var current: NoticeListenerService? = null
            private set
    }
}
