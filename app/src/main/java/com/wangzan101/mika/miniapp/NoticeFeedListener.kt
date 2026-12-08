package com.wangzan101.mika.miniapp

import android.content.Context
import android.os.Build
import android.service.notification.NotificationListenerService
import android.util.Log
import com.wangzan101.mika.core.miniapp.MiniAppStore
import com.wangzan101.mika.proactive.ListenerComponent
import com.wangzan101.mika.proactive.NoticeListenerService
import com.wangzan101.mika.settings.FeatureFlags

/**
 *Notify the data source whether to notify the monitoring connection (Design Draft §9.2 "It does not depend on whether the active ability is turned on or not; the notification usage rights are the same")。
 *
 *Important: Not in "Complete Exit", there is an open notification data source. Now enable the listening component ([ListenerComponent]，
 *When the active ability is running), please bind the system; ask [keepBound] on the active ability side, and if it is true, do not ask the system to unbind (it will be unbound when it is turned off and the screen is locked)，
 *It still doesn’t read itself (closes it, skips it when the screen is locked)。
 *No more: please unbind the system when the active capability is turned off (Android 14 and later has an interface to unbind by component name, and earlier systems will unbind the active capability the next time they are connected)；
 *When the active ability is on, it governs according to its own rules. Component is not deactivated (see [ListenerComponent])。
 *
 *"Is there an open notification data source" requires reading the registration and list and recording it in the memory; it is recalculated by [sync] after switching data sources, deleting small applications, and changing versions.。
 */
object NoticeFeedListener {
    private const val TAG = "MiniAppNotice"

    /**Is there any open notification data source? It is null if it has not been calculated yet.*/
    @Volatile private var feedsOn: Boolean? = null
    /**Whether to connect the last [sync].*/
    @Volatile private var wanted = false

    /**Do you want to notify the monitoring connection at this time (ask before unbinding the active ability). Read the registration once when you first ask.*/
    fun keepBound(context: Context): Boolean {
        val app = context.applicationContext
        if (FeatureFlags.get(app).quitRequested()) return false
        return feedsOn ?: recompute(app)
    }

    /**
     *Recalculate and align listening: enable the component if required, and ask the system to bind it (this request will do nothing if it is already tied)；
     *Please unbind the system when it changes from being necessary to not wanting it, and the active ability is turned off again. Read the market and make adjustments in the background; don’t throw out any mistakes。
     *Switching data sources and exiting back may be adjusted at the same time, only one at a time ([wanted]'s read first and then write cannot be interleaved)。
     */
    @Synchronized
    fun sync(context: Context) {
        val app = context.applicationContext
        runCatching {
            recompute(app)
            val want = keepBound(app)
            val before = wanted
            wanted = want
            if (want) {
                ListenerComponent.enable(app)
                runCatching { NotificationListenerService.requestRebind(ListenerComponent.of(app)) }
                    .onFailure { Log.i(TAG, "rebind refused: ${it.javaClass.simpleName}") }
            } else if (before && !FeatureFlags.get(app).proactive() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                runCatching { NotificationListenerService.requestUnbind(ListenerComponent.of(app)) }
                    .onFailure { Log.i(TAG, "unbind refused: ${it.javaClass.simpleName}") }
            }
        }.onFailure { Log.w(TAG, "could not sync the notification listener", it) }
    }

    /**
     *"Complete exit" time adjustment ([keepBound] is already false at this time): When the active ability is turned off and the monitoring is connected to the data source, please unbind the system -—
     *It unbinds itself when the active ability is on. Don’t read the tape; don’t throw out any mistakes. When you come back [sync] reconnect as usual。
     */
    @Synchronized
    fun release(context: Context) {
        val app = context.applicationContext
        runCatching {
            if (FeatureFlags.get(app).proactive()) return
            if (NoticeListenerService.current?.unbindQuietly() == true) return
            if (wanted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                runCatching { NotificationListenerService.requestUnbind(ListenerComponent.of(app)) }
                    .onFailure { Log.i(TAG, "unbind refused: ${it.javaClass.simpleName}") }
            }
        }.onFailure { Log.w(TAG, "could not release the notification listener", it) }
    }

    private fun recompute(app: Context): Boolean =
        runCatching { anyNoticeFeedOn(MiniApps.get(app).store) }.getOrDefault(false).also { feedsOn = it }

    /**Is there any small application that has a notification data source enabled (see the type according to the current version of the list); a small application whose list cannot be read is not counted.*/
    internal fun anyNoticeFeedOn(store: MiniAppStore): Boolean = store.list().any { e ->
        val on = e.feeds.filterValues { it.enabled }.keys
        on.isNotEmpty() && runCatching { store.manifest(e.id).feeds.any { it.id in on && it.on.notification != null } }.getOrDefault(false)
    }
}
