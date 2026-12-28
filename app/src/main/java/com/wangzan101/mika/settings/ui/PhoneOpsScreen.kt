package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.cap.phone.setup.PhoneSetupCopy
import com.wangzan101.mika.ui.components.MikaSwitch
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import com.wangzan101.mika.R
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Box
import com.wangzan101.mika.ui.components.StateCard
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.padding
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.wangzan101.mika.core.device.shell.HelperRestart
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.settings.Problem
import com.wangzan101.mika.settings.SystemStatus
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.components.ValueTone
import com.wangzan101.mika.ui.components.focusHighlightTarget
import com.wangzan101.mika.ui.components.FoldRow
import com.wangzan101.mika.ui.components.LocalFocusTarget
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.memory.ui.Link
import com.wangzan101.mika.core.cap.phone.OperatingPace

/**
 * Settings › Phone operations: everything on one page, no more sub-pages; rows you don't need normally aren't always shown. From top to bottom:
 * - Status card: accessibility, built-in assistant and system version in one place; when ready, say which path it's connected through; when there's a problem, say what's broken and offer the same fix button as the settings home page.
 * - Connection method: one row showing which path is in use; tap to expand the paths in place — wireless debugging (shows pairing status, tap to re-pair), start via computer (tap to show the command),
 *   Shizuku (tap to grant or view the guide), root (only shown if the phone has root). Expanded by default when not connected, or when arriving from search for wireless debugging / Shizuku.
 *   Shizuku needs no choosing: if installed and authorized it's preferred, otherwise fall back to wireless debugging. Disconnecting is done in the system's wireless debugging or Shizuku, not here.
 * - While working: app access, folder access, operating pace; a line below mentions pocket mode (always on, no toggle).
 *   Payments always ask first; there is no "autonomous mode" any more.
 * - Screen off and locked: see ScreenOffSetup.kt.
 * - One card at the bottom: auto-skip splash ads (applies when you open an app yourself), compatibility self-check.
 * The stay-online items (turn on accessibility for me, ignore battery optimization, auto-restore after reboot, auto-enable wireless debugging) are always on, with no toggle;
 * Permissions for phone data are filled in automatically once connected, and don't take a row either.
 */
@Composable
fun PhoneOpsScreen(
    status: SystemStatus,
    androidRelease: String,
    onProblem: (Problem) -> Unit,
    onBack: () -> Unit,
    onRefreshShizuku: () -> Unit = {},
    /** Wireless debugging row: tap to re-pair. */
    onRepair: () -> Unit = {},
    rootPresent: Boolean = false,
    /** Command shown and copied when "start via computer" is expanded. */
    usbCommand: String = "",
    onCopyUsbCommand: () -> Unit = {},
    onGrantShizuku: () -> Unit = {},
    onOpenShizukuGuide: () -> Unit = {},
    onOpenRoot: () -> Unit = {},
    /** "Auto-skip splash ads": when you open an app yourself, Claire taps skip for you via accessibility; hidden when null. */
    splashSkip: Boolean = true,
    onSplashSkip: ((Boolean) -> Unit)? = null,
    /** Selected folders; the entry is hidden when null is passed. */
    folders: List<String>? = null,
    onOpenFolders: () -> Unit = {},
    /** "Compatibility self-check" at the bottom: run it here when phone operations misbehave. */
    onOpenSelfCheck: () -> Unit = {},
    /** "App access" row: how many apps are disabled (0 is not shown); hidden when null. */
    blockedApps: Int? = null,
    onOpenAppAccess: () -> Unit = {},
    /** "Autonomous mode" under "While working" (on by default): when on, payments, calls, uninstall/clear don't ask first; hidden when null. Also shown below Android 12 (channels and scheduled tasks still use it). */
    autonomous: Boolean? = null,
    onAutonomous: (Boolean) -> Unit = {},
    /** Operating pace under "While working": shows the global level on the right, tap to open the operating pace page; hidden when null. */
    operatingPace: OperatingPace? = null,
    onOpenPace: () -> Unit = {},
    /** When the phone has proximity and light sensors, a line under "While working" mentions pocket mode (always on). */
    pocketAvailable: Boolean = false,
    /** The "Screen off and locked" group (auto-unlock, battery, exact alarms), placed below connection method; also shown below Android 12, since reminders still rely on it to fire on time. */
    screenOff: (@Composable () -> Unit)? = null,
    scrollState: ScrollState = rememberScrollState(),
) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { onRefreshShizuku() }
    val check = Prerequisites.check(status, hasMainModel = true)
    PageScaffold(stringResource(R.string.settings_phone_ops), onBack, scrollState = scrollState) {
        val modern = status.sdkInt >= Prerequisites.MIN_SDK
        PhoneOpsStatusCard(status, check.problems, onProblem)
        // Phone operations are unavailable below Android 12 (the status card says so); don't list connection method, app access or splash ads
        if (modern) {
            Spacer(Modifier.height(12.dp))
            ConnectionRows(status, rootPresent, usbCommand, onCopyUsbCommand, onRepair, onGrantShizuku, onOpenShizukuGuide, onOpenRoot)
        }
        WorkRows(
            blockedApps.takeIf { modern }, onOpenAppAccess, folders, onOpenFolders,
            autonomous, onAutonomous,
            operatingPace.takeIf { modern }, onOpenPace, modern && pocketAvailable,
        )
        screenOff?.invoke()
        // Combine the rarely changed items into one card, without a separate group title
        val splash = if (modern) onSplashSkip else null
        if (splash != null || modern) GroupCard(Modifier.padding(top = 12.dp)) {
            var first = true
            fun takeFirst(): Boolean = first.also { first = false }
            splash?.let { change ->
                val label = stringResource(R.string.settings_splash_skip)
                ListRow(
                    MikaIcons.TouchControl, label, stringResource(R.string.settings_splash_skip_sub), first = takeFirst(),
                    onClick = { change(!splashSkip) },
                    modifier = Modifier.focusHighlightTarget(SettingsFocusKey.SPLASH_SKIP),
                ) {
                    MikaSwitch(splashSkip, change, Modifier.semantics { contentDescription = label })
                }
            }
            if (modern) {
                ListRow(
                    MikaIcons.ListChecks, stringResource(R.string.selfcheck_title), first = takeFirst(),
                    onClick = onOpenSelfCheck, modifier = Modifier.testTag("phone-self-check"),
                ) { RowChevron() }
            }
        }
    }
}

/** The "While working" group: app access, folder access (which apps and folders on the phone Claire can touch), autonomous mode, operating pace; a line below mentions pocket mode. */
@Composable
private fun WorkRows(
    blockedApps: Int?, onOpenAppAccess: () -> Unit,
    folders: List<String>?, onOpenFolders: () -> Unit,
    autonomous: Boolean?, onAutonomous: (Boolean) -> Unit,
    operatingPace: OperatingPace?, onOpenPace: () -> Unit,
    pocketAvailable: Boolean,
) {
    if (blockedApps == null && folders == null && autonomous == null && operatingPace == null) return
    GroupLabel(stringResource(R.string.phone_ops_group_work))
    GroupCard(note = if (pocketAvailable) stringResource(R.string.pocket_mode_summary) else null) {
        var first = true
        fun takeFirst(): Boolean = first.also { first = false }
        blockedApps?.let { n ->
            ListRow(MikaIcons.Apps, stringResource(R.string.appaccess_title), first = takeFirst(), onClick = onOpenAppAccess, modifier = Modifier.testTag("phone-app-access")) {
                if (n > 0) RowValue(stringResource(R.string.appaccess_blocked_count, n))
                RowChevron()
            }
        }
        folders?.size?.let { count ->
            ListRow(
                MikaIcons.Folder, stringResource(R.string.device_dirs_entry), first = takeFirst(),
                onClick = onOpenFolders, modifier = Modifier.testTag("phone-folders"),
            ) {
                RowValue(if (count == 0) stringResource(R.string.settings_not_set) else pluralStringResource(R.plurals.device_dirs_count, count, count))
                RowChevron()
            }
        }
        autonomous?.let { on ->
            val label = stringResource(R.string.dev_autonomy)
            ListRow(
                MikaIcons.Route, label, stringResource(R.string.dev_autonomy_sub), first = takeFirst(),
                onClick = { onAutonomous(!on) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.AUTONOMOUS),
            ) {
                MikaSwitch(on, onAutonomous, Modifier.testTag("work-autonomous").semantics { contentDescription = label })
            }
        }
        operatingPace?.let { pace ->
            ListRow(
                MikaIcons.Clock, stringResource(R.string.settings_pace), first = takeFirst(),
                onClick = onOpenPace,
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.OPERATING_PACE).testTag("work-pace"),
            ) {
                RowValue(paceName(pace))
                RowChevron()
            }
        }
    }
}

/**
 * Connection method: one row shows which path is connected right now; tapping expands the ways to start the built-in assistant in place, with each one's status on this phone on the right.
 * Expanded by default when not connected, or when arriving from search / a fix button for wireless debugging or Shizuku. root only appears when the phone has root.
 */
@Composable
private fun ConnectionRows(
    status: SystemStatus,
    rootPresent: Boolean,
    usbCommand: String,
    onCopyUsbCommand: () -> Unit,
    onRepair: () -> Unit,
    onGrantShizuku: () -> Unit,
    onOpenShizukuGuide: () -> Unit,
    onOpenRoot: () -> Unit,
) {
    var usbOpen by rememberSaveable { mutableStateOf(false) }
    val focusId = LocalFocusTarget.current?.current?.id
    var open by rememberSaveable {
        mutableStateOf(status.builtinShell != BuiltinShellStatus.Running || focusId == SettingsFocusKey.WIRELESS || focusId == SettingsFocusKey.SHIZUKU)
    }
    val helper = status.builtinShell
    val paired = status.wirelessPaired ?: (helper != BuiltinShellStatus.NotPaired)
    val shizuku = status.shizuku
    val installed = shizuku.installed || shizuku.running
    GroupCard {
        FoldRow(
            title = stringResource(R.string.phone_connection),
            expanded = open,
            onToggle = { open = !open },
            icon = MikaIcons.Globe,
            trailingText = if (helper == BuiltinShellStatus.Running) helperChannel(status) else null,
            first = true,
            bottomBreathingSpace = 0.dp,
            headerModifier = Modifier.testTag("phone-connection"),
        ) {
        // Tapping means re-pair: pairing status and re-pairing are the same thing, not two rows
        ListRow(
            MikaIcons.Globe, stringResource(R.string.phone_transport_wireless), onClick = onRepair,
            modifier = Modifier.testTag("phone-wireless").focusHighlightTarget(SettingsFocusKey.WIRELESS),
        ) {
            RowValue(
                when {
                    helper == BuiltinShellStatus.WirelessDebuggingOff -> stringResource(R.string.phone_wireless_off)
                    paired -> stringResource(R.string.phone_wireless_paired)
                    else -> stringResource(R.string.phone_wireless_not_paired)
                },
                // When the assistant is connected via another path (USB, Shizuku, root), wireless debugging not being paired is not a problem
                if (paired || helper == BuiltinShellStatus.Running) ValueTone.Plain else ValueTone.Bad,
            )
            RowChevron()
        }
        ListRow(
            MikaIcons.Desktop, stringResource(R.string.phone_start_usb),
            onClick = { usbOpen = !usbOpen }, modifier = Modifier.testTag("helper-start-usb"),
        ) { RowChevron() }
        if (usbOpen) {
            Box(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
                UsbStartCard(status.helperRestart, usbCommand, onCopyUsbCommand)
            }
        }
        // Only a problem when Shizuku is running but not ready (usually not authorized)
        val bad = !shizuku.ready && shizuku.running
        ListRow(
            MikaIcons.Shield, stringResource(R.string.phone_shizuku_group),
            tone = if (shizuku.ready) TileTone.Ok else if (bad) TileTone.Bad else TileTone.Neutral,
            // Grant if authorization is needed, open it if installed, show the guide if not installed
            onClick = if (installed) onGrantShizuku else onOpenShizukuGuide,
            modifier = Modifier.testTag("phone-shizuku-status").focusHighlightTarget(SettingsFocusKey.SHIZUKU),
        ) {
            RowValue(
                stringResource(
                    when {
                        !installed -> R.string.phone_shizuku_not_installed
                        !shizuku.running -> R.string.phone_shizuku_not_running
                        !shizuku.permissionGranted -> R.string.phone_shizuku_perm_needed
                        else -> R.string.phone_shizuku_ready
                    }
                ),
                when {
                    shizuku.ready -> ValueTone.Ok
                    bad -> ValueTone.Bad
                    else -> ValueTone.Plain
                },
            )
            RowChevron()
        }
        // root only appears when the phone has root
        if (rootPresent) ListRow(
            MikaIcons.Key, PhoneSetupCopy.ROOT_GROUP,
            onClick = onOpenRoot, modifier = Modifier.testTag("helper-start-root"),
        ) {
            RowValue(PhoneSetupCopy.ROOT_AVAILABLE)
            RowChevron()
        }
        }
    }
}

/**
 * Status card at the top of the phone ops page: first the problems blocking phone operation (system too old, built-in assistant, accessibility), then the mere reminders (switching apps may steal focus);
 * if none, show "This phone can be operated" and which path is connected. The wording and fix buttons are the same as at the top of the settings home page ([StatusCopy.banner]).
 */
@Composable
private fun PhoneOpsStatusCard(status: SystemStatus, problems: List<Problem>, onProblem: (Problem) -> Unit) {
    val problem = problems.firstOrNull { it is Problem.SystemTooOld || it is Problem.PhoneHelper || it is Problem.Accessibility }
        ?: problems.firstOrNull { it == Problem.FocusMayLeak }
    if (problem == null) {
        val via = if (status.builtinShell == BuiltinShellStatus.Running) helperChannel(status) else null
        StateCard(
            MikaIcons.Check, stringResource(R.string.phone_ops_ready),
            via?.let { stringResource(R.string.phone_helper_via, it) }, TileTone.Ok, Modifier.testTag("phone-ops-status").focusHighlightTarget(SettingsFocusKey.ACCESSIBILITY),
        )
        return
    }
    val copy = StatusCopy.banner(problem)
    val calm = problem == Problem.FocusMayLeak ||
        (problem as? Problem.PhoneHelper)?.status == BuiltinShellStatus.Connecting
    StateCard(
        MikaIcons.Exclaim, copy.title, copy.detail, if (calm) TileTone.Neutral else TileTone.Bad,
        Modifier.testTag("phone-ops-status").focusHighlightTarget(SettingsFocusKey.ACCESSIBILITY),
    ) {
        MikaButton(copy.link, { onProblem(problem) }, kind = ButtonKind.Tonal, size = ButtonSize.Small)
    }
}

/** Which path the built-in assistant is connected through right now (for the phone ops status card): Shizuku if ready, otherwise how it was started; omit if unclear. */
@Composable
internal fun helperChannel(status: SystemStatus): String? = when {
    status.shizuku.ready -> stringResource(R.string.phone_transport_shizuku)
    status.helperRestart == HelperRestart.Wireless -> stringResource(R.string.phone_transport_wireless)
    status.helperRestart == HelperRestart.UsbCommand || status.helperRestart == HelperRestart.LocalPort -> stringResource(R.string.phone_via_usb)
    else -> null
}
