package com.wangzan101.mika.setup

import com.wangzan101.mika.cap.phone.setup.BootRestoreHandler
import com.wangzan101.mika.task.TriggerRuntime
import android.content.Context
import android.content.Intent
import android.app.AlarmManager

/**
 *The entrance to the boot broadcast: the full name is registered in the list; it is implemented in the mobile phone capabilities。
 *After the App is updated ([Intent.ACTION_MY_PACKAGE_REPLACED]), the ancillary services will be restored just like booting up, see [BootRestoreHandler.isRestart]。
 */
class BootRestoreReceiver : BootRestoreHandler() {
    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val restart = isRestart(intent.action)
        if (restart || intent.action == Intent.ACTION_TIME_CHANGED ||
            intent.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED ||
            intent.action == Intent.ACTION_TIMEZONE_CHANGED) TriggerRuntime.rearm(context)
        // Timezone changed: local-time schedules that follow the device timezone are immediately recomputed for the new timezone (the alarms are re-armed internally); those explicitly pinned to another timezone are left alone
        if (intent.action == Intent.ACTION_TIMEZONE_CHANGED) TriggerRuntime.syncTimeZone(context)
        //After booting or updating, re-monitor if the LAN type computer connection is open (USB type does not restart: after changing the boot number, it has been turned off here, and the last connection information is also cleared)
        //Does not automatically pull up when the connection crashes (the interface will be replenished when the user opens Claire)
        if (restart && !com.wangzan101.mika.diag.CrashGuard.crashLoop) (context.applicationContext as com.wangzan101.mika.MikaApp).mcp.ensureRunning()
        //The AI phone has been set up before: pull up the call while it is running, and after the built-in assistant restores the connection, it will automatically redo the step that was lost after powering on.
        //The boot number will not be changed when updating: the settings already set for this boot must also be pulled up.
        if (restart) {
            val access = com.wangzan101.mika.calls.CallTelecomAccess(context.applicationContext)
            if (access.preparedOnEarlierBoot() || access.ready()) (context.applicationContext as com.wangzan101.mika.MikaApp).calls
        }
    }
}
