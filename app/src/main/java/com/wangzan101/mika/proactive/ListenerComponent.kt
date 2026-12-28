package com.wangzan101.mika.proactive

import com.wangzan101.mika.diag.MikaLog
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 *Notification listening component [NoticeListenerService] is enabled. The notification data sources of active capabilities and small applications share this listener (same notification usage rights)，
 *Both parties can only enable it here, and no one can disable it: it is disabled by default in the list (for those who have not used these two, there is no Claire in the system's "Notification Rights" list)，
 *Enable it when you use it for the first time; do not deactivate it after that - as soon as the component is deactivated on the real machine (Android 16), the system will take back the right to use notifications，
 *Turning one side off will take away the right to use the other side, and turning it on again requires the user to reauthorize.。
 */
object ListenerComponent {
    private const val TAG = "MikaProactive"

    fun of(context: Context): ComponentName = ComponentName(context.applicationContext, NoticeListenerService::class.java)

    /**Enable it before it is enabled; only log if it fails.*/
    fun enable(context: Context) {
        val component = of(context)
        val pm = context.applicationContext.packageManager
        runCatching {
            if (pm.getComponentEnabledSetting(component) != PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                pm.setComponentEnabledSetting(component, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            }
        }.onFailure { MikaLog.w(TAG, "cannot enable the notification listener", it) }
    }
}
