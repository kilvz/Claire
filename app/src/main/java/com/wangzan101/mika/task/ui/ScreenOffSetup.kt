package com.wangzan101.mika.task.ui

import com.wangzan101.mika.ui.components.LocalFocusTarget
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.app.ActivityManager
import android.app.KeyguardManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.mika.R
import com.wangzan101.mika.device.CredentialUnlock
import com.wangzan101.mika.device.ui.DeviceAccessSection
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.i18n.trPlural
import com.wangzan101.mika.settings.DeviceAccessSettings
import com.wangzan101.mika.settings.ui.SettingsFocusKey
import com.wangzan101.mika.task.TriggerRuntime
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.ValueTone
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.components.focusHighlightTarget
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme

/**
 * The "Screen off and locked" group in Settings › Phone actions: screen-on and unlock (all sources share one switch; the switch and lock-screen credentials share one row, see [DeviceAccessSection]).
 * Controls whether Claire can still work while the screen is off or locked; shared by all tasks, not just scheduled tasks. Battery and exact alarms are system permissions, enabled in Settings › Permissions;
 * here we only show a hint row when restricted or not enabled; tapping it calls [onOpenPermission] to jump to that row on the permissions page.
 * The scheduled tasks page shows a [ScreenOffSummaryRow] only when there are items to handle; tapping it jumps here.
 */
@Composable
internal fun ScreenOffGroup(settings: DeviceAccessSettings, onOpenPermission: (String) -> Unit) {
    val readiness = rememberScreenOffReadiness(settings)
    val missing = buildList {
        if (readiness.battery == PlanBatteryPolicy.Restricted) add(SettingsFocusKey.SCREEN_OFF_BATTERY)
        if (!readiness.exactAlarm) add(SettingsFocusKey.SCREEN_OFF_ALARM)
    }

    GroupLabel(tr(R.string.plans_screen_off_title))
    GroupCard(note = tr(R.string.plans_screen_off_foot)) {
        DeviceAccessSection(settings)
        if (missing.isNotEmpty()) ListRow(
            MikaIcons.Exclaim, trPlural(R.plurals.perm_screen_off_hint, missing.size), tone = TileTone.Warn,
            onClick = { onOpenPermission(missing.first()) },
            modifier = Modifier.testTag("plan-screen-off-permissions"),
        ) {
            RowValue(tr(R.string.perm_go), ValueTone.Link)
            RowChevron()
        }
    }
}

/** Reads the three conditions; re-reads when returning from system settings so freshly changed permissions, battery policy and lock method show up immediately. */
@Composable
private fun rememberScreenOffReadiness(settings: DeviceAccessSettings): ScreenOffReadiness {
    val context = LocalContext.current
    val config by settings.config.collectAsState()
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumes++
        onPauseOrDispose {}
    }
    val system = remember(resumes) { readSystem(context) }
    return ScreenOffReadiness(
        system.exactAlarm, system.battery,
        unlockReadiness(config, system.deviceSecure, CredentialUnlock.supported()),
        config.virtualDisplayWhileLocked,
    )
}

/** A row at the bottom of the scheduled tasks page: how many items need handling while the screen is off; hidden when all are fine. Tapping it jumps to [ScreenOffGroup] in Phone actions. */
@Composable
internal fun ScreenOffSummaryRow(settings: DeviceAccessSettings, onClick: () -> Unit) {
    val pending = rememberScreenOffReadiness(settings).pending
    if (pending == 0) return
    GroupCard(Modifier.padding(top = 12.dp)) {
        ListRow(MikaIcons.Alarm, tr(R.string.plans_screen_off_row), first = true, onClick = onClick, modifier = Modifier.testTag("plan-screen-off")) {
            RowValue(trPlural(R.plurals.plans_screen_off_pending, pending), ValueTone.Warn)
            RowChevron()
        }
    }
}

private data class SystemState(val exactAlarm: Boolean, val battery: PlanBatteryPolicy, val deviceSecure: Boolean)

private fun readSystem(context: Context): SystemState {
    val battery = runCatching {
        val activity = context.getSystemService(ActivityManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        when {
            activity?.isBackgroundRestricted == true -> PlanBatteryPolicy.Restricted
            power == null -> PlanBatteryPolicy.Unknown
            power.isIgnoringBatteryOptimizations(context.packageName) -> PlanBatteryPolicy.Unrestricted
            else -> PlanBatteryPolicy.Managed
        }
    }.getOrDefault(PlanBatteryPolicy.Unknown)
    // If it cannot be read, assume a lock screen password is set: better to prompt once more to store credentials than to falsely report "ready"
    val secure = runCatching { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure }.getOrNull() ?: true
    return SystemState(TriggerRuntime.canScheduleExactly(context), battery, secure)
}
