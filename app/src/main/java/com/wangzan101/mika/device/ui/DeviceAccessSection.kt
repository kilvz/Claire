package com.wangzan101.mika.device.ui

import android.app.KeyguardManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.CredentialKind
import com.wangzan101.mika.core.device.DeviceCredential
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.device.CredentialUnlock
import com.wangzan101.mika.settings.DeviceAccessSettings
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.MikaTextField
import com.wangzan101.mika.ui.components.RowActions
import com.wangzan101.mika.ui.components.SegmentedControl
import com.wangzan101.mika.settings.ui.SettingsFocusKey
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.components.focusHighlightTarget
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Topmost "Screen on and unlock" item in the "When screen off and locked" group on the phone operations page: one switch governs tasks from all sources (group and footnote come from ScreenOffGroup).
 * When on, the credential status is shown below this line; tapping this line saves or replaces credentials (tapping while off turns it on).
 * New credentials never enter a restorable state and existing credentials are not shown; screenshots are blocked while editing.
 */
@Composable
fun DeviceAccessSection(settings: DeviceAccessSettings) {
    val config by settings.config.collectAsState()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var kind by remember { mutableStateOf(CredentialKind.Pin) }
    var value by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val context = LocalContext.current
    fun change(action: () -> Unit, done: () -> Unit = {}) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try { withContext(Dispatchers.IO) { action() }; done() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }
    fun closeEditor() { value = ""; repeat = ""; editing = false }

    val on = config.enabled
    // Phones with swipe-to-unlock or no lock screen can be unlocked without credentials; only warn when a secure lock screen (PIN, password, pattern) is set. If it can't be read, assume it is set.
    val deviceSecure = runCatching { context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure }.getOrNull() ?: true
    // Below Android 13 with a lock screen password set: credentials can't be entered while locked; say so honestly and don't let unusable credentials be saved (existing ones can still be cleared)
    val unsupported = deviceSecure && !CredentialUnlock.supported()
    // If either flag is set, show "Paused": re-saving credentials clears both
    val blocked = config.localBlocked || config.blocked
    val missingRequiredCredential = on && deviceSecure && config.kind == null && !blocked && !unsupported
    fun openEditor() { if (!busy) { kind = config.kind ?: CredentialKind.Pin; editing = true } }
    // When on, the credential status sits under the switch row instead of its own row; with nothing to handle, show the normal description
    val sub = when {
        !on -> null
        unsupported -> R.string.device_access_unlock_unsupported
        blocked -> R.string.device_access_blocked
        config.kind == CredentialKind.Pin -> R.string.device_access_pin_saved
        config.kind == CredentialKind.Password -> R.string.device_access_password_saved
        missingRequiredCredential -> R.string.device_local_credential_missing
        else -> null
    }
    ListRow(
        MikaIcons.Lock, stringResource(R.string.device_local_title),
        subtitle = stringResource(sub ?: R.string.device_local_sub),
        first = true,
        tone = when {
            sub == null -> TileTone.Neutral
            blocked && !unsupported -> TileTone.Bad
            missingRequiredCredential || unsupported -> TileTone.Warn
            else -> TileTone.Neutral
        },
        onClick = if (on) { if (unsupported) null else ({ openEditor() }) } else ({ if (!busy) change({ settings.setEnabled(true) }) }),
        modifier = Modifier.focusHighlightTarget(SettingsFocusKey.LOCK_SCREEN_TASKS)
            // Searching for "lock screen credentials" also lands on this row
            .focusHighlightTarget(SettingsFocusKey.LOCK_SCREEN_CREDENTIAL),
    ) {
        MikaSwitch(on, { v -> change({ settings.setEnabled(v) }) }, Modifier.testTag("device-access-enabled"), enabled = !busy)
    }
    ListRow(
        MikaIcons.Screens, stringResource(R.string.device_virtual_display_title),
        subtitle = stringResource(R.string.device_virtual_display_sub),
        tone = TileTone.Neutral,
        modifier = Modifier.testTag("device-virtual-display-locked"),
    ) {
        MikaSwitch(config.virtualDisplayWhileLocked, { v -> change({ settings.setVirtualDisplayWhileLocked(v) }) },
            Modifier.testTag("device-access-virtual-display-enabled"), enabled = !busy)
    }
    if (on && config.kind != null) RowActions {
        MikaButton(stringResource(R.string.device_access_clear), { change({ settings.clearCredential() }) }, kind = ButtonKind.Tonal, size = ButtonSize.Small, enabled = !busy)
    }
    if (failed && !editing) FooterNote(stringResource(R.string.device_access_save_failed))
    if (editing) {
        val keyboard = if (kind == CredentialKind.Pin) KeyboardType.NumberPassword else KeyboardType.Password
        val mismatch = repeat.isNotEmpty() && value != repeat
        MikaDialog(
            onDismissRequest = { if (!busy) closeEditor() },
            title = { Text(stringResource(R.string.device_access_credential)) },
            text = {
                Column(
                    Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    SegmentedControl(
                        listOf(stringResource(R.string.device_access_pin), stringResource(R.string.device_access_password)),
                        if (kind == CredentialKind.Pin) 0 else 1,
                        onSelect = { idx ->
                            val next = if (idx == 0) CredentialKind.Pin else CredentialKind.Password
                            if (!busy && next != kind) { kind = next; value = ""; repeat = "" }
                        },
                        Modifier.fillMaxWidth(),
                    )
                    MikaTextField(
                        value = value,
                        onValueChange = { if (!busy) value = it.takeWhole(64) },
                        modifier = Modifier.fillMaxWidth().testTag("device-access-credential"),
                        enabled = !busy,
                        label = { Text(stringResource(R.string.device_access_value)) },
                        placeholder = { Text(stringResource(R.string.device_access_value_hint)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
                        singleLine = true,
                    )
                    MikaTextField(
                        value = repeat,
                        onValueChange = { if (!busy) repeat = it.takeWhole(64) },
                        modifier = Modifier.fillMaxWidth().testTag("device-access-repeat"),
                        enabled = !busy,
                        label = { Text(stringResource(R.string.device_access_repeat)) },
                        placeholder = { Text(stringResource(R.string.device_access_repeat_hint)) },
                        isError = mismatch,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
                        singleLine = true,
                    )
                    Text(
                        stringResource(if (kind == CredentialKind.Pin) R.string.device_access_pin_hint else R.string.device_access_password_hint),
                        style = MikaType.Hint,
                        color = MikaTheme.colors.ink3,
                    )
                    if (failed) {
                        Text(
                            stringResource(R.string.device_access_save_failed),
                            style = MikaType.Hint,
                            color = MikaTheme.colors.bad,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val k = kind; val v = value
                        change({ settings.setCredential(k, v) }, ::closeEditor)
                    },
                    enabled = !busy && value == repeat && DeviceCredential.valid(kind, value.toCharArray()),
                ) { Text(stringResource(R.string.save), maxLines = 1) }
            },
            dismissButton = {
                TextButton(onClick = ::closeEditor, enabled = !busy) { Text(stringResource(R.string.cancel), maxLines = 1) }
            },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        )
    }
}
