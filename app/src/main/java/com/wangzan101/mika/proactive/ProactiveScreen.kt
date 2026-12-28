package com.wangzan101.mika.proactive

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.proactive.ui.ProactiveAppsScreen
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.phone.a11y.launchableApps
import com.wangzan101.mika.core.proactive.GrantResult
import com.wangzan101.mika.core.proactive.NoticeFilter
import com.wangzan101.mika.core.proactive.TriageConsent
import com.wangzan101.mika.core.proactive.TriageGate
import com.wangzan101.mika.core.proactive.TriageTarget
import com.wangzan101.mika.core.model.usage.ProactiveBudget
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.RowChevron
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Settings › Read notifications. Only what needs the user's decision:
 * status card (master switch, one line of current status; a "Grant" button when unauthorized) → worth-notifying (only when there are unseen) → which apps to read (one row showing how many; tap to
 * choose in [ProactiveAppsScreen]) → one footer line (who it's sent to, how long it's kept). Opens with the model chosen on the model page, no extra confirmation.
 * Derived topics, contacts and summaries at each level are not shown in the UI; Claire uses them itself (triage, querying notifications in tasks); deleted together when the switch is turned off.
 * Notifications can always be queried in tasks; no sensitive-category inference; the daily limit is set by Claire; diagnostics are in developer options ([ProactiveDiagScreen]).
 */
@Composable
fun ProactiveScreen(
    onBack: () -> Unit,
    /** When notification access is missing, jump to the Settings › Permissions row; when null, grant in place (built-in assistant or system page). */
    onOpenPermission: ((String) -> Unit)? = null,
) {
    val context = LocalContext.current
    val app = context.applicationContext as MikaApp
    val runtime = app.proactive
    val enabled by runtime.enabled.collectAsState()
    val connected by runtime.isConnected.collectAsState()
    val allowed by runtime.allowed.state.collectAsState()
    val appsAuto by runtime.appsAuto.collectAsState()
    val inbox by runtime.inbox.state.collectAsState()
    val triage by runtime.triageState.collectAsState()
    val learnState by runtime.learnState.collectAsState()
    val limit = ProactiveBudget.DEFAULT_DAILY_LIMIT
    // The provider and model the decision pass and learning will actually use: fetched only while the feature is on (off, the model config is untouched; turning the switch on fetches it separately); re-read when returning to this page
    var target by remember { mutableStateOf<TriageTarget?>(null) }
    var targetRead by remember { mutableStateOf(0) }
    LaunchedEffect(enabled, targetRead) { target = if (enabled) runtime.triageTarget() else null }
    // Turning on uses the chosen model (if no model is configured, it still collects but sends nothing); turning off just turns off and deletes what was read
    val toggle: (Boolean) -> Unit = { on -> runtime.setEnabled(on) }
    var authorized by remember { mutableStateOf(runtime.authorized()) }
    // Selectable apps (package name → name); null until loaded
    var apps by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    // Changing "read or not" wasn't saved (storage full, etc.): prompt to choose again. Keep prompting as long as the list still has an unwritten "don't read"
    // (including ones left from the last run), not just the most recent one — changes to other apps in between succeeded, so they must not clear the prompt
    var unsaved by remember { mutableStateOf(runtime.allowed.dirty) }
    val setReading: (String, Boolean) -> Unit = { pkg, read ->
        unsaved = !runtime.setAppReading(pkg, read) || runtime.allowed.dirty
    }
    // "Grant": if the built-in assistant is usable, it turns on notification access for you; if not usable or it fails, open the system notification access page. Shows a spinner while running and can't be tapped again
    val phone = remember { PhoneServices.of(context) }
    val shellStatus by phone.shellControl.status.collectAsState()
    val helperShell by phone.hub.shell.collectAsState()
    val helperUsable = helperShell != null || shellStatus != BuiltinShellStatus.NotPaired
    var granting by remember { mutableStateOf(false) }
    val uiScope = rememberCoroutineScope()
    val openSystemAccess = {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        Unit
    }
    val grant: () -> Unit = {
        if (onOpenPermission != null) onOpenPermission(com.wangzan101.mika.settings.ui.SettingsFocusKey.PERM_NOTIFICATION_ACCESS)
        else if (!helperUsable) openSystemAccess()
        else {
            granting = true
            uiScope.launch {
                val r = runtime.grantViaHelper()
                authorized = runtime.authorized()
                granting = false
                if (r != GrantResult.Granted && !authorized) openSystemAccess()
            }
        }
    }
    // After a timeout the command may still take effect: re-read authorization when the listener connects
    LaunchedEffect(connected) { authorized = runtime.authorized() }
    // Re-read authorization and model when returning from system settings or the model page
    LifecycleResumeEffect(Unit) {
        authorized = runtime.authorized()
        targetRead++
        onPauseOrDispose {}
    }
    LaunchedEffect(Unit) {
        // Claire's own packages (release, .dev, etc.) are not offered for selection
        apps = withContext(Dispatchers.IO) {
            runCatching { launchableApps(app.packageManager, app.packageName) }.getOrDefault(emptyList())
                .filterNot { NoticeFilter.isSelf(it.first) }
        }
    }
    // The model config and usage ledger are touched only while the proactive capability is on
    var usageTick by remember { mutableStateOf(0) }
    if (enabled) {
        val version by remember { runtime.usageVersion() }.collectAsState()
        LaunchedEffect(version) { usageTick++ }
    }
    val (tokens, calls) = remember(enabled, usageTick, triage, learnState) { if (enabled) runtime.triageUsage() else 0L to 0L }
    val budgetOut = enabled && ProactiveBudget.exhausted(tokens, calls, limit) != null
    // "Which apps to read" is the next page; placed after all remembers so this page's state survives coming back
    var appsOpen by rememberSaveable { mutableStateOf(false) }
    if (appsOpen) return ProactiveAppsScreen(
        apps, allowed, auto = appsAuto, unreadable = !runtime.allowed.readable, unsaved = unsaved,
        onReading = setReading, onBack = { appsOpen = false },
    )
    val gate = TriageGate.of(true, target?.let(TriageConsent::of), target)

    PageScaffold(stringResource(R.string.proactive_title), onBack) {
        // ---- Status card: switch and one line of current status; a button when unauthorized ----
        GroupCard {
            ListRow(null, stringResource(R.string.proactive_switch), first = true, onClick = { toggle(!enabled) }) {
                MikaSwitch(enabled, toggle, Modifier.testTag("proactive-switch"))
            }
            if (enabled) when {
                !authorized -> ListRow(null, stringResource(R.string.proactive_unauthorized), onClick = if (granting) null else grant) {
                    if (granting) CircularProgressIndicator(Modifier.size(20.dp).testTag("proactive-helper-grant-busy"), strokeWidth = 2.dp)
                    else MikaButton(
                        stringResource(if (onOpenPermission != null) R.string.perm_go else R.string.proactive_grant), onClick = grant,
                        kind = ButtonKind.Tonal, size = ButtonSize.Small, modifier = Modifier.testTag("proactive-grant"),
                    )
                }
                gate == TriageGate.NoModel -> ListRow(null, stringResource(R.string.proactive_triage_no_model))
                budgetOut -> ListRow(null, stringResource(R.string.proactive_learn_state_budget))
                // The decision pass's model is unreachable and it is paused: do not say "working"
                triage.status == TriageStatus.Unreachable -> ListRow(null, stringResource(R.string.proactive_triage_state_unreachable))
                !connected -> ListRow(null, stringResource(R.string.proactive_listener, stringResource(R.string.proactive_state_unbound)))
                else -> ListRow(null, stringResource(R.string.proactive_status_working, inbox.received))
            }
        }
        // Entry to worth-notifying (used when the capsule can't show it): only appears when there are unseen
        val hints by runtime.hints.collectAsState()
        if (enabled && hints.unseen > 0) NoticeHintEntry(hints)

        // ---- Which apps to read: one row showing how many; tap to choose ----
        val reading = allowed.filterNot(NoticeFilter::isSelf)
        Spacer(Modifier.height(12.dp))
        GroupCard {
            ListRow(
                null, stringResource(R.string.proactive_apps_title),
                first = true, onClick = { appsOpen = true }, modifier = Modifier.testTag("proactive-apps"),
            ) {
                RowValue(pluralStringResource(R.plurals.proactive_apps_count, reading.size, reading.size))
                RowChevron()
            }
        }
        if (!runtime.allowed.readable || unsaved) FooterNote(stringResource(if (unsaved) R.string.proactive_apps_unsaved else R.string.proactive_apps_unreadable))

        // ---- Footer: one line on who it is sent to and how long it is kept ----
        FooterNote(stringResource(R.string.proactive_footer))
    }
}
