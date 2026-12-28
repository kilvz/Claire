package com.wangzan101.mika.settings

import android.Manifest
import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.os.Process
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.core.device.shell.PermissionCommands
import com.wangzan101.mika.core.workspace.runSuspendCatching
import com.wangzan101.mika.settings.AccessibilityState
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.settings.SystemStatus
import com.wangzan101.mika.settings.ui.SettingsFocusKey
import com.wangzan101.mika.task.TriggerRuntime

/**
 * System permissions listed on the Settings › Permissions page: the kind Claire must always have on (microphone, camera, gallery, location, install updates asked only when used are not here).
 * Feature pages no longer each show a permission row; when missing they just show a hint, and tapping it jumps to the matching row on this page ([focusKey]).
 */
enum class SystemPermission(val focusKey: String) {
    Accessibility(SettingsFocusKey.ACCESSIBILITY),
    Notifications(SettingsFocusKey.PERM_NOTIFICATIONS),
    Battery(SettingsFocusKey.SCREEN_OFF_BATTERY),
    ExactAlarm(SettingsFocusKey.SCREEN_OFF_ALARM),
    NotificationAccess(SettingsFocusKey.PERM_NOTIFICATION_ACCESS),
    Phone(SettingsFocusKey.PERM_PHONE),
    Contacts(SettingsFocusKey.PERM_CONTACTS);

    /** Always needed for Claire to work; the rest are only needed when a feature is turned on. */
    val always: Boolean get() = this in listOf(Accessibility, Notifications, Battery, ExactAlarm)
}

/** On, partly on (battery "optimized": can work, just may be deferred by the system), off. */
enum class PermissionLevel { On, Partly, Off }

/**
 * State of a row: when [used] is false the feature is off and not needed, so it doesn't count as missing.
 * [lowered] is only for notifications: on, but some categories of "needs your attention" and "task results" are set not to pop up, which also needs handling.
 */
data class PermissionRow(val permission: SystemPermission, val level: PermissionLevel, val used: Boolean, val lowered: Int = 0) {
    val missing: Boolean get() = used && (level == PermissionLevel.Off || lowered > 0)
}

object SystemPermissions {
    val PHONE = listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.CALL_PHONE)
    val CONTACTS = listOf(Manifest.permission.READ_CONTACTS)

    fun read(context: Context, status: SystemStatus): List<PermissionRow> {
        val app = context.applicationContext as MikaApp
        val callsOn = app.calls.settings.state.value.enabled
        val modern = status.sdkInt >= Prerequisites.MIN_SDK
        return SystemPermission.entries.map { p ->
            val level = when (p) {
                SystemPermission.Accessibility -> on(status.accessibility == AccessibilityState.On)
                SystemPermission.Notifications -> on(notificationsOn(context))
                SystemPermission.Battery -> battery(context)
                SystemPermission.ExactAlarm -> on(TriggerRuntime.canScheduleExactly(context))
                SystemPermission.NotificationAccess -> on(app.proactive.authorized())
                SystemPermission.Phone -> on(granted(context, PHONE))
                SystemPermission.Contacts -> on(granted(context, CONTACTS))
            }
            val used = when (p) {
                SystemPermission.Accessibility -> modern
                SystemPermission.NotificationAccess -> app.proactive.enabled.value
                SystemPermission.Phone, SystemPermission.Contacts -> callsOn
                else -> true
            }
            val lowered = if (p == SystemPermission.Notifications && level == PermissionLevel.On) {
                listOf(status.attentionLowered, status.resultLowered).count { it }
            } else 0
            PermissionRow(p, level, used, lowered)
        }
    }

    fun missing(context: Context, status: SystemStatus): List<SystemPermission> =
        read(context, status).filter { it.missing }.map { it.permission }

    fun notificationsOn(context: Context): Boolean = runCatching {
        val granted = Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        granted && context.getSystemService(NotificationManager::class.java)?.areNotificationsEnabled() != false
    }.getOrDefault(true)

    /** Restricted (blocked in background) counts as off; optimized can work, counts as partly on; unreadable counts as on, no false alarm. */
    fun battery(context: Context): PermissionLevel = runCatching {
        val activity = context.getSystemService(ActivityManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        when {
            activity?.isBackgroundRestricted == true -> PermissionLevel.Off
            power?.isIgnoringBatteryOptimizations(context.packageName) == false -> PermissionLevel.Partly
            else -> PermissionLevel.On
        }
    }.getOrDefault(PermissionLevel.On)

    fun granted(context: Context, permissions: List<String>): Boolean =
        permissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun on(b: Boolean) = if (b) PermissionLevel.On else PermissionLevel.Off

    /**
     * When the built-in assistant is connected, it grants them for Claire as shell: notifications (pm grant), battery (unrestricted background, whitelist), exact alarm (appops), phone, contacts.
     * Accessibility and notification access each have their own path (the fix on the settings home page, the authorization to read notifications), not here.
     * Returns false if the assistant is absent or the command fails; the caller falls back to the system settings page or request dialog.
     */
    suspend fun grantViaHelper(context: Context, p: SystemPermission): Boolean {
        val services = PhoneServices.of(context)
        if (services.shellControl.status.value != BuiltinShellStatus.Running) return false
        val pkg = context.packageName
        val user = Process.myUid() / 100_000
        val commands = when (p) {
            SystemPermission.Notifications ->
                if (Build.VERSION.SDK_INT >= 33) listOf("pm grant --user $user $pkg ${Manifest.permission.POST_NOTIFICATIONS}") else return false
            SystemPermission.Battery -> listOf("appops set --user $user $pkg RUN_ANY_IN_BACKGROUND allow", PermissionCommands.whitelistAdd(pkg))
            SystemPermission.ExactAlarm ->
                if (Build.VERSION.SDK_INT >= 31) listOf("appops set --user $user $pkg SCHEDULE_EXACT_ALARM allow") else return false
            SystemPermission.Phone -> PHONE.map { "pm grant --user $user $pkg $it" }
            SystemPermission.Contacts -> CONTACTS.map { "pm grant --user $user $pkg $it" }
            SystemPermission.Accessibility, SystemPermission.NotificationAccess -> return false
        }
        return runSuspendCatching {
            commands.all { cmd ->
                PermissionCommands.exitCode(services.shellManager.commandRunner.exec(PermissionCommands.checked(cmd))) == 0
            }
        }.getOrDefault(false)
    }
}
