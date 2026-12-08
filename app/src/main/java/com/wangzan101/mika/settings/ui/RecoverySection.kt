package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.i18n.ClockFormat
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.core.device.shell.AutoOnBlock
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.core.device.shell.HelperRestart
import com.wangzan101.mika.core.device.shell.PermissionResult
import com.wangzan101.mika.core.device.shell.RecoveryCapability
import com.wangzan101.mika.core.device.shell.RecoveryConsent
import com.wangzan101.mika.core.device.shell.RepairOutcome
import com.wangzan101.mika.core.device.shell.RestoreOutcome
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.phone.setup.ShellGrantHints
import kotlinx.coroutines.launch
import java.time.ZoneId
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.focusHighlightTarget
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.theme.MikaType

/**
 * Text for the phone-action permission switches under Settings › Recovery & repair (pure functions, easy to test). Like the onboarding page it uses plain language:
 * each item spells out what Claire will do once enabled and how to turn it off; the explanation always sits below the switch. All default to on, and Claire applies them herself once phone actions are set up.
 */
object RecoveryCopy {
    data class SwitchCopy(val title: String, val subtitle: String, val explain: String)

    fun switch(c: RecoveryCapability): SwitchCopy = when (c) {
        RecoveryCapability.Accessibility -> SwitchCopy(
            tr(R.string.rec_a11y),
            tr(R.string.rec_default_on),
            tr(R.string.rec_a11y_body),
        )
        RecoveryCapability.BatteryWhitelist -> SwitchCopy(
            tr(R.string.rec_battery),
            tr(R.string.rec_default_on),
            tr(R.string.rec_battery_body),
        )
        RecoveryCapability.RestoreAfterReboot -> SwitchCopy(
            tr(R.string.rec_boot),
            tr(R.string.rec_default_on),
            tr(R.string.rec_boot_body),
        )
        RecoveryCapability.AutoWirelessDebugging -> SwitchCopy(
            tr(R.string.rec_auto_wireless),
            tr(R.string.rec_default_on),
            tr(R.string.rec_auto_wireless_body),
        )
    }

    val NEED_SETUP: String get() = tr(R.string.rec_need_setup)
    val FAILED: String get() = tr(R.string.rec_failed)
    val WORKING: String get() = tr(R.string.rec_working)
    val LEARN: String get() = tr(R.string.rec_learn_what)

    /**
     *Instructions when the system does not allow Mika to authorize or change settings: first state that it cannot be completed, and then write down the reasons given by the system (write down if available),
     *Finally, according to the manufacturer's instructions, go to "Developer Options" to change which switch ([ShellGrantHints])。
     */
    fun failed(detail: String?, @StringRes hint: Int = ShellGrantHints.hintFor()): String = lines(FAILED, detail, hint)

    private fun lines(head: String, detail: String?, @StringRes hint: Int): String =
        listOfNotNull(head, detail?.takeIf { it.isNotBlank() }?.let { tr(R.string.rec_failed_reason, it) }, tr(hint)).joinToString("\n")

    /**Feedback after flipping the switch; not much to say when successful.*/
    fun result(r: PermissionResult, @StringRes hint: Int = ShellGrantHints.hintFor()): String? = when (r) {
        PermissionResult.Done -> null
        PermissionResult.NoRunner -> NEED_SETUP
        is PermissionResult.Failed -> failed(r.detail, hint)
    }

    /** The items that require paired wireless debugging: useless when the helper was started only via the USB start command. */
    private val NEEDS_PAIRING = setOf(RecoveryCapability.RestoreAfterReboot, RecoveryCapability.AutoWirelessDebugging)

    /**
     *The one that is turned on by default and has not yet taken effect is as follows: If the phone is not configured properly, it will prompt you to complete the settings first (it will automatically open after configuration).,
     *If the automatic opening is not successful, just tell the truth (bring the reason given by the system and where to change it); if it takes effect or the user has turned it off, don't say more.。
     *When the assistant is started using only the USB startup command ([HelperRestart.UsbCommand]), the two instructions for restarting the assistant through wireless debugging are clearly unavailable and the command must be run again after restarting.。
     */
    fun pending(
        c: RecoveryCapability, consent: RecoveryConsent, paired: Boolean, autoFailed: Map<RecoveryCapability, String>,
        restart: HelperRestart = HelperRestart.None,
        @StringRes hint: Int = ShellGrantHints.hintFor(),
    ): String? = when {
        !consent.wants(c) -> null
        (restart == HelperRestart.UsbCommand || restart == HelperRestart.LocalPort) && c in NEEDS_PAIRING -> tr(R.string.rec_needs_pairing)
        restart == HelperRestart.Shizuku && c in NEEDS_PAIRING -> tr(R.string.rec_shizuku_no_wireless)
        consent.isApplied(c) -> null
        !paired -> NEED_SETUP
        c in autoFailed -> failed(autoFailed[c], hint)
        else -> null
    }

    /** Below "Turn on accessibility for me": the time the accessibility service was last restarted automatically and successfully; silent when it did not succeed, since the banner at the top of the screen still offers the manual fix. */
    fun restarted(o: RepairOutcome?, zone: ZoneId = ZoneId.systemDefault()): String? =
        o?.takeIf { it.restarted }?.let { tr(R.string.rec_restarted_at, ClockFormat.clock(it.atMillis, zone)) }

    /**Under "Turn on accessibility for me", write down the reason why the system settings failed to automatically restart the accessibility service last time and where to change them; it will not say when it succeeded or just failed to connect.*/
    fun restartFailed(o: RepairOutcome?, @StringRes hint: Int = ShellGrantHints.hintFor()): String? =
        o?.takeIf { !it.restarted }?.error?.let { lines(tr(R.string.rec_restart_failed), it, hint) }

    /**Under "Automatically turn on wireless debugging", we will tell you the reason why it failed to open and stopped first; when the system refuses to write, please bring the reason given by the system and where to change it. Didn't stop and said no more.*/
    fun autoOnBlocked(b: AutoOnBlock?, refusal: String? = null, @StringRes hint: Int = ShellGrantHints.hintFor()): String? = when (b) {
        null -> null
        AutoOnBlock.NotAllowedHere -> tr(R.string.rec_not_allowed_here)
        AutoOnBlock.Refused -> lines(tr(R.string.rec_refused), refusal, hint)
        AutoOnBlock.GaveUp -> tr(R.string.rec_gave_up)
    }

    /**Under "Automatic recovery after restart", the results of the last boot are listed; if the authorization is revoked or the write is rejected, attach where to change it. Not much to say since normalcy has returned.*/
    fun lastRestore(o: RestoreOutcome?, @StringRes hint: Int = ShellGrantHints.hintFor()): String? = when (o) {
        null, RestoreOutcome.Restored -> null
        RestoreOutcome.PermissionMissing -> lines(tr(R.string.rec_permission_missing), null, hint)
        RestoreOutcome.SettingUnavailable -> lines(tr(R.string.rec_setting_unavailable), null, hint)
        RestoreOutcome.NotRecovered -> tr(R.string.rec_not_recovered)
    }
}

/** The same switches wired to real state: the choice is stored in [com.wangzan101.mika.settings.RecoverySettings], execution goes through the paired connection. */
@Composable
fun RecoverySwitches() {
    val context = LocalContext.current
    val phone = remember { PhoneServices.of(context) }
    val settings = phone.recoverySettings
    val consent by settings.consent.collectAsState()
    val shell by phone.shellControl.status.collectAsState()
    val autoFailed by phone.recovery.permissions.autoFailed.collectAsState()
    val lastRestore by settings.lastRestore.collectAsState()
    val repaired by phone.recovery.accessibilityRepair.last.collectAsState()
    val autoOnBlocked by phone.shellManager.wirelessAutoOn.blocked.collectAsState()
    var busy by remember { mutableStateOf<RecoveryCapability?>(null) }
    var message by remember { mutableStateOf<Pair<RecoveryCapability, String>?>(null) }
    val notes = RecoveryCapability.entries.mapNotNull { cap ->
        val m = message
        (if (m?.first == cap) m.second else RecoveryCopy.pending(
            cap, consent, shell == BuiltinShellStatus.Running || phone.shellControl.paired, autoFailed, phone.shellControl.restart,
        ) ?: RecoveryCopy.restartFailed(repaired).takeIf { cap == RecoveryCapability.Accessibility && consent.wants(cap) })
            ?.let { cap to it }
    }.toMap()
    RecoverySection(
        consent = consent, busy = busy, notes = notes, lastRestore = lastRestore, restartNote = RecoveryCopy.restarted(repaired),
        autoOnNote = RecoveryCopy.autoOnBlocked(autoOnBlocked, phone.shellManager.wirelessAutoOn.refusal),
        onToggle = { cap, on ->
            busy = cap
            message = null
            // Not tied to the page: the command must still finish when the user leaves the settings page, so the choice stays consistent with the system
            phone.pairing.scope.launch {
                val r = phone.recovery.permissions.set(cap, on)
                message = RecoveryCopy.result(r)?.let { cap to it }
                busy = null
            }
        },
    )
}

/**
 * Stateless switches, easy to test. A switch shows whether the user wants this item (on unless turned off by hand), toggling executes immediately with no further confirmation;
 * [notes] is a hint line below a given item (the toggle result, setup required first, automatic enabling failed);
 * [restartNote] is the note line below "Turn on accessibility for me" (the accessibility service was restarted automatically last time);
 * [autoOnNote] is the note line below "Turn on wireless debugging automatically" (turning it on for you failed and it stopped early).
 */
@Composable
fun RecoverySection(
    consent: RecoveryConsent,
    busy: RecoveryCapability?,
    notes: Map<RecoveryCapability, String>,
    lastRestore: RestoreOutcome?,
    onToggle: (RecoveryCapability, Boolean) -> Unit,
    restartNote: String? = null,
    autoOnNote: String? = null,
) {
    var showExplain by remember { mutableStateOf(false) }
    GroupCard {
        RecoveryCapability.entries.forEachIndexed { i, cap ->
            val copy = RecoveryCopy.switch(cap)
            val on = consent.wants(cap)
            val icon = iconOf(cap)
            ListRow(
                icon, copy.title, if (busy == cap) RecoveryCopy.WORKING else null, first = i == 0,
                modifier = Modifier.focusHighlightTarget(focusKeyOf(cap)),
            ) {
                MikaSwitch(on, { want -> onToggle(cap, want) }, Modifier.testTag("recovery-${cap.name}"), enabled = busy == null)
            }
            notes[cap]?.let { Note(it, MikaTheme.colors.bad) }
            if (cap == RecoveryCapability.Accessibility) restartNote?.let { Note(it, MikaTheme.colors.ink3) }
            if (cap == RecoveryCapability.RestoreAfterReboot && consent.isApplied(cap)) {
                RecoveryCopy.lastRestore(lastRestore)?.let { Note(it, MikaTheme.colors.warn) }
            }
            if (cap == RecoveryCapability.AutoWirelessDebugging && consent.wants(cap)) autoOnNote?.let { Note(it, MikaTheme.colors.warn) }
        }
        ListRow(MikaIcons.Info, RecoveryCopy.LEARN, onClick = { showExplain = !showExplain }) {
            RowChevron()
        }
        if (showExplain) {
            RecoveryCapability.entries.forEach { Note(RecoveryCopy.switch(it).explain, MikaTheme.colors.ink3) }
        }
    }
}

/** Recents visibility uses the same below-row error presentation as the recovery switches. */
@Composable
fun RecentsExclusionSection(excluded: Boolean, onSet: (Boolean) -> Boolean) {
    var current by remember(excluded) { mutableStateOf(excluded) }
    var failed by remember { mutableStateOf(false) }
    GroupCard {
        ListRow(
            MikaIcons.EyeOff,
            tr(R.string.rec_exclude_recents),
            tr(R.string.rec_exclude_recents_sub),
            first = true,
            modifier = Modifier.focusHighlightTarget(SettingsFocusKey.RECENTS_EXCLUSION),
        ) {
            MikaSwitch(
                current,
                { want ->
                    if (onSet(want)) {
                        current = want
                        failed = false
                    } else {
                        failed = true
                    }
                },
                Modifier.testTag("recents-exclusion"),
            )
        }
        if (failed) Note(tr(R.string.rec_exclude_recents_failed), MikaTheme.colors.bad)
    }
}

private fun iconOf(c: RecoveryCapability): ImageVector = when (c) {
    RecoveryCapability.Accessibility -> MikaIcons.Hand
    RecoveryCapability.BatteryWhitelist -> MikaIcons.Sun
    RecoveryCapability.RestoreAfterReboot -> MikaIcons.Wrench
    RecoveryCapability.AutoWirelessDebugging -> MikaIcons.Refresh
}

private fun focusKeyOf(c: RecoveryCapability): String = when (c) {
    RecoveryCapability.Accessibility -> SettingsFocusKey.RECOVERY_A11Y
    RecoveryCapability.BatteryWhitelist -> SettingsFocusKey.RECOVERY_BATTERY
    RecoveryCapability.RestoreAfterReboot -> SettingsFocusKey.RECOVERY_BOOT
    RecoveryCapability.AutoWirelessDebugging -> SettingsFocusKey.RECOVERY_AUTO_WIRELESS
}

@Composable
private fun Note(text: String, color: Color) {
    Text(text, Modifier.fillMaxWidth().padding(start = 60.dp, end = 16.dp, bottom = 10.dp), style = MikaType.Hint, color = color)
}
