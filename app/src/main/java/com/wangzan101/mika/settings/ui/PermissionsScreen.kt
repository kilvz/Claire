package com.wangzan101.mika.settings.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.settings.PermissionLevel
import com.wangzan101.mika.settings.PermissionRow
import com.wangzan101.mika.settings.SystemPermission
import com.wangzan101.mika.settings.SystemPermissions
import com.wangzan101.mika.settings.SystemStatus
import com.wangzan101.mika.task.TriggerRuntime
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.ValueTone
import com.wangzan101.mika.ui.components.focusHighlightTarget
import com.wangzan101.mika.ui.theme.MikaIcons
import kotlinx.coroutines.launch

/**
 * Settings › Permissions: the system permissions Claire must always have live on this page; each row says what it's for and whether it's on, tap to enable.
 * When the built-in assistant is connected it grants them for Claire ([SystemPermissions.grantViaHelper]); if it can't, show the system request dialog or open the matching system settings page.
 * When a feature page lacks a permission, it shows only a one-line hint; tapping it jumps to the matching row here (SettingsScreen's openPermission).
 */
@Composable
internal fun PermissionsScreen(
    status: SystemStatus, onBack: () -> Unit, scrollState: ScrollState? = null,
    /** Notifications use the same fix as the settings home page (request permission, open the system settings for the notification type that was turned down), see [notificationsFix]. */
    onFix: (Fix) -> Unit = {},
) {
    val context = LocalContext.current
    var reads by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { reads++; onPauseOrDispose {} }
    val rows = remember(reads, status) { SystemPermissions.read(context, status) }
    var busy by remember { mutableStateOf<SystemPermission?>(null) }
    val scope = rememberCoroutineScope()
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        reads++
        // When the system no longer shows the dialog (denied twice) the request just returns "not granted": open the app info page so the user can enable it
        if (result.isNotEmpty() && result.values.any { !it }) openFirst(context, appDetails(context))
    }

    fun fallback(p: SystemPermission, row: PermissionRow) {
        when (p) {
            SystemPermission.Accessibility -> openFirst(context, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            SystemPermission.Notifications -> onFix(notificationsFix(status))
            // Restricted must be changed in the battery page of app details; the rest go to the standard system "Battery optimization" list
            SystemPermission.Battery ->
                if (row.level == PermissionLevel.Off) openFirst(context, appDetails(context))
                else openFirst(context, Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appDetails(context))
            SystemPermission.ExactAlarm -> openFirst(context, TriggerRuntime.exactAlarmSettings(context), appDetails(context))
            SystemPermission.NotificationAccess -> openFirst(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            SystemPermission.Phone -> request.launch(SystemPermissions.PHONE.toTypedArray())
            SystemPermission.Contacts -> request.launch(SystemPermissions.CONTACTS.toTypedArray())
        }
    }

    fun open(row: PermissionRow) {
        val p = row.permission
        // Tapping an enabled one opens that system page, where it can be turned off; for notifications, if some types are suppressed, open the type that was turned down
        if (row.level == PermissionLevel.On) return fallback(p, row)
        busy = p
        scope.launch {
            val done = when (p) {
                SystemPermission.NotificationAccess -> {
                    (context.applicationContext as MikaApp).proactive.grantViaHelper()
                    (context.applicationContext as MikaApp).proactive.authorized()
                }
                else -> SystemPermissions.grantViaHelper(context, p)
            }
            busy = null
            reads++
            if (!done) fallback(p, row)
        }
    }

    PageScaffold(stringResource(R.string.settings_permissions), onBack, scrollState = scrollState) {
        FooterNote(stringResource(R.string.perm_intro))
        GroupLabel(stringResource(R.string.perm_group_work))
        GroupCard {
            rows.filter { it.permission.always && (it.used || it.permission != SystemPermission.Accessibility) }
                .forEachIndexed { i, row -> PermissionListRow(row, i == 0, busy == row.permission) { open(row) } }
        }
        GroupLabel(stringResource(R.string.perm_group_features))
        GroupCard(note = stringResource(R.string.perm_unused_foot).takeIf { rows.any { !it.used && it.level != PermissionLevel.On } }) {
            rows.filter { !it.permission.always }
                .forEachIndexed { i, row -> PermissionListRow(row, i == 0, busy == row.permission) { open(row) } }
        }
    }
}

@Composable
private fun PermissionListRow(row: PermissionRow, first: Boolean, busy: Boolean, onClick: () -> Unit) {
    val p = row.permission
    ListRow(
        p.icon(), stringResource(p.title()), subtitle = stringResource(p.purpose()), first = first,
        onClick = if (busy) null else onClick,
        modifier = Modifier.testTag("perm-" + p.name.lowercase()).focusHighlightTarget(p.focusKey),
    ) {
        when {
            row.lowered > 0 -> RowValue(pluralStringResource(R.plurals.notif_lowered, row.lowered, row.lowered), ValueTone.Warn)
            !row.used && row.level != PermissionLevel.On -> RowValue(stringResource(R.string.perm_unused))
            row.level == PermissionLevel.On -> RowValue(stringResource(R.string.state_on), ValueTone.Ok)
            row.level == PermissionLevel.Partly -> RowValue(stringResource(R.string.plans_screen_off_battery_optimized))
            p == SystemPermission.Battery -> RowValue(stringResource(R.string.plans_screen_off_battery_restricted), ValueTone.Bad)
            else -> RowValue(stringResource(R.string.state_off), ValueTone.Warn)
        }
        RowChevron()
    }
}

/** Right side of the "Permissions" row on the settings home page: "All enabled" when all are on, otherwise how many need attention. */
@Composable
internal fun permissionsSummary(status: SystemStatus): Pair<String, ValueTone> {
    val context = LocalContext.current
    var reads by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { reads++; onPauseOrDispose {} }
    val missing = remember(reads, status) { SystemPermissions.missing(context, status).size }
    return if (missing == 0) stringResource(R.string.perm_all_on) to ValueTone.Plain
    else pluralStringResource(R.plurals.perm_missing, missing, missing) to ValueTone.Warn
}

private fun SystemPermission.icon(): ImageVector = when (this) {
    SystemPermission.Accessibility -> MikaIcons.Eye
    SystemPermission.Notifications -> MikaIcons.Bell
    SystemPermission.Battery -> MikaIcons.Leaf
    SystemPermission.ExactAlarm -> MikaIcons.Alarm
    SystemPermission.NotificationAccess -> MikaIcons.Ripple
    SystemPermission.Phone -> MikaIcons.Handset
    SystemPermission.Contacts -> MikaIcons.Book
}

private fun SystemPermission.title(): Int = when (this) {
    SystemPermission.Accessibility -> R.string.settings_a11y
    SystemPermission.Notifications -> R.string.perm_notifications
    SystemPermission.Battery -> R.string.perm_battery
    SystemPermission.ExactAlarm -> R.string.plans_screen_off_alarm
    SystemPermission.NotificationAccess -> R.string.perm_listener
    SystemPermission.Phone -> R.string.perm_phone
    SystemPermission.Contacts -> R.string.perm_contacts
}

private fun SystemPermission.purpose(): Int = when (this) {
    SystemPermission.Accessibility -> R.string.perm_a11y_sub
    SystemPermission.Notifications -> R.string.perm_notifications_sub
    SystemPermission.Battery -> R.string.perm_battery_sub
    SystemPermission.ExactAlarm -> R.string.perm_alarm_sub
    SystemPermission.NotificationAccess -> R.string.perm_listener_sub
    SystemPermission.Phone -> R.string.perm_phone_sub
    SystemPermission.Contacts -> R.string.perm_contacts_sub
}

private fun appDetails(context: Context) =
    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

/** Try the standard system settings pages in order; stop at the first one that opens. */
private fun openFirst(context: Context, vararg intents: Intent) {
    for (intent in intents) {
        try {
            context.startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
        }
    }
}
