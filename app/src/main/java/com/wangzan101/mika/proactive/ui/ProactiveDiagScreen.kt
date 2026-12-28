package com.wangzan101.mika.proactive.ui

import com.wangzan101.mika.proactive.LearnFeed
import com.wangzan101.mika.proactive.LearnState
import com.wangzan101.mika.proactive.LearnStatus
import com.wangzan101.mika.proactive.ProactiveRuntime
import com.wangzan101.mika.proactive.TriageState
import com.wangzan101.mika.proactive.TriageStatus

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.phone.a11y.launchableApps
import com.wangzan101.mika.core.proactive.NoticeFilter
import com.wangzan101.mika.core.proactive.NoticeRecord
import com.wangzan101.mika.core.proactive.TriageDecision
import com.wangzan101.mika.core.proactive.TriageConsent
import com.wangzan101.mika.core.proactive.TriageGate
import com.wangzan101.mika.core.proactive.TriageMark
import com.wangzan101.mika.core.proactive.TriageNote
import com.wangzan101.mika.core.proactive.TriageTarget
import com.wangzan101.mika.core.proactive.TriageVerdict
import com.wangzan101.mika.core.model.usage.ProactiveBudget
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.core.proactive.ObservedContact
import com.wangzan101.mika.core.proactive.NoticeInbox
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Maximum number of previous text segments shown under each notification in the inbox preview. */
private const val HISTORY_SHOWN = 5

/**
 * Developer options › Notification reading diagnostics: listener status, today's counts and usage, hint-worthy feedback count, triage and summarization status, per-app summarization counts,
 * recently received notifications and triage results. For troubleshooting; not placed on the notification reading page.
 */
@Composable
fun ProactiveDiagScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val runtime = (context.applicationContext as MikaApp).proactive
    val enabled by runtime.enabled.collectAsState()
    val connected by runtime.isConnected.collectAsState()
    val allowed by runtime.allowed.state.collectAsState()
    val inbox by runtime.inbox.state.collectAsState()
    val triage by runtime.triageState.collectAsState()
    val learnState by runtime.learnState.collectAsState()
    val contacts by runtime.learnContacts.collectAsState()
    val limit = ProactiveBudget.DEFAULT_DAILY_LIMIT
    val hints by runtime.hints.collectAsState()
    var target by remember { mutableStateOf<TriageTarget?>(null) }
    LaunchedEffect(enabled) { target = if (enabled) runtime.triageTarget() else null }
    var authorized by remember { mutableStateOf(runtime.authorized()) }
    LaunchedEffect(connected) { authorized = runtime.authorized() }
    var labels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(Unit) {
        labels = withContext(Dispatchers.IO) {
            runCatching { launchableApps(context.packageManager, context.packageName) }.getOrDefault(emptyList()).toMap()
        }
    }
    var usageTick by remember { mutableStateOf(0) }
    if (enabled) {
        val version by remember { runtime.usageVersion() }.collectAsState()
        LaunchedEffect(version) { usageTick++ }
    }
    val (tokens, calls) = remember(enabled, usageTick, triage, learnState) { if (enabled) runtime.triageUsage() else 0L to 0L }
    val budgetOut = enabled && ProactiveBudget.exhausted(tokens, calls, limit) != null
    val timeFormat = remember { android.text.format.DateFormat.getTimeFormat(context) }
    val dateFormat = remember { android.text.format.DateFormat.getMediumDateFormat(context) }
    PageScaffold(stringResource(R.string.proactive_diag_title), onBack) {
        Diagnostics(
            runtime, enabled, connected, authorized, TriageGate.of(true, target?.let(TriageConsent::of), target), inbox, triage, learnState, budgetOut, allowed,
            contacts,
            stringResource(R.string.proactive_triage_budget, tokenBudgetNumber(tokens), tokenBudgetNumber(limit), calls.toInt(), ProactiveBudget.callLimit(limit).toInt()),
            stringResource(R.string.notice_hint_feedback, hints.seenTotal, hints.dismissedUnseenTotal),
            { labels[it] ?: it }, timeFormat, dateFormat,
        )
    }
}

/**
 * Diagnostics: listener status, today's counts, triage and summarization status, retry for failures, per-app summarization counts, recently received notifications and triage results.
 * For troubleshooting; no need to look at it normally. Counts show no notification text; "Recent notifications" shows those still in memory.
 */
@Composable
private fun Diagnostics(
    runtime: ProactiveRuntime,
    enabled: Boolean,
    connected: Boolean,
    authorized: Boolean,
    gate: TriageGate,
    inbox: NoticeInbox.Snapshot,
    triage: TriageState,
    learn: LearnState,
    budgetOut: Boolean,
    allowed: Set<String>,
    contacts: List<ObservedContact>,
    /** How many tokens and requests used today (and the limits). */
    usage: String,
    /** Hint-worthy: counts of those seen and those handled without looking. */
    hintFeedback: String,
    label: (String) -> String,
    timeFormat: java.text.DateFormat,
    dateFormat: java.text.DateFormat,
) {
    GroupCard {
        val state = when {
            connected -> R.string.proactive_state_connected
            !authorized -> R.string.proactive_state_unauthorized
            else -> R.string.proactive_state_unbound
        }
        ListRow(null, stringResource(R.string.proactive_listener, stringResource(state)), first = true)
        ListRow(null, stringResource(R.string.proactive_counts, inbox.received, inbox.kept))
        ListRow(null, usage)
        ListRow(null, hintFeedback)
        if (enabled && gate == TriageGate.Ready) {
            val c = triage.counts
            val counts = stringResource(R.string.proactive_triage_counts, c.pending + c.sending, c.judged, c.failed, c.cooling)
            val line = when {
                triage.status == TriageStatus.TokensUsedUp -> stringResource(R.string.proactive_triage_state_tokens)
                triage.status == TriageStatus.CallsUsedUp -> stringResource(R.string.proactive_triage_state_calls)
                triage.status == TriageStatus.Busy -> stringResource(R.string.proactive_triage_state_busy)
                triage.status == TriageStatus.Unreachable -> stringResource(R.string.proactive_triage_state_unreachable)
                triage.status == TriageStatus.Sending -> counts + " · " + stringResource(R.string.proactive_triage_sending)
                else -> counts
            }
            ListRow(null, line, counts.takeIf { it != line && triage.status != TriageStatus.Sending })
            // Also offer this entry when stalled due to unreachable: that batch wasn't recorded as failed (failed count is 0); without it the user can only wait
            if (c.failed > 0 || triage.status == TriageStatus.Unreachable) {
                ListRow(null, stringResource(R.string.proactive_triage_retry), onClick = { runtime.retryTriage() })
            }
            val learnCounts = stringResource(R.string.proactive_learn_state, learn.pending, learn.buffered)
            val learnLine = when {
                budgetOut || learn.status == LearnStatus.BudgetUsedUp -> stringResource(R.string.proactive_learn_state_budget)
                learn.status == LearnStatus.Busy -> stringResource(R.string.proactive_triage_state_busy)
                learn.status == LearnStatus.StoreUnavailable -> stringResource(R.string.proactive_learn_state_store)
                learn.status == LearnStatus.Sending -> learnCounts + " · " + stringResource(R.string.proactive_learn_state_sending)
                else -> learnCounts
            }
            val last = learn.lastDistilledAtMs?.let {
                stringResource(R.string.proactive_learn_last, dateFormat.format(java.util.Date(it)) + " " + timeFormat.format(java.util.Date(it)))
            } ?: stringResource(R.string.proactive_learn_never)
            ListRow(null, learnLine, if (learnLine == learnCounts) last else "$learnCounts · $last")
        }
    }

    // How many summarizations per app (names not shown): far more contacts than names means the notification key isn't one per conversation
    val counted = allowed.filterNot(NoticeFilter::isSelf).sortedBy { label(it).lowercase() }
    if (counted.isNotEmpty()) {
        GroupLabel(stringResource(R.string.proactive_learn_apps))
        GroupCard {
            counted.forEachIndexed { i, pkg ->
                val f = learn.feed[pkg] ?: LearnFeed()
                val mine = contacts.filter { it.packageName == pkg }
                val reasons = f.contactDropped.entries.sortedBy { it.key.ordinal }.joinToString(", ") { "${it.key.name} ${it.value}" }
                ListRow(
                    null, label(pkg),
                    stringResource(R.string.proactive_learn_feed, f.captured, f.distilled, f.batches, f.failed, f.accepted, f.droppedTotal),
                    first = i == 0,
                    detail = stringResource(
                        R.string.proactive_learn_contacts_feed, mine.size, mine.map { it.name }.distinct().size, f.contactsAccepted, f.contactDroppedTotal,
                    ) + if (reasons.isEmpty()) "" else " ($reasons)",
                )
            }
        }
    }

    GroupLabel(stringResource(R.string.proactive_inbox))
    GroupCard {
        val latest = inbox.records.asReversed().take(20)
        if (latest.isEmpty()) EmptyNote(stringResource(R.string.proactive_inbox_empty))
        latest.forEach { r ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(
                    "${label(r.packageName)} · ${timeFormat.format(java.util.Date(r.postedAtMs))}",
                    style = MikaType.Hint, color = MikaTheme.colors.ink3,
                )
                if (r.title.isNotBlank()) Text(r.title, style = MikaType.Body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                // Text shown before the same notification was resent (the last segment is the body below, not repeated); only the most recent HISTORY_SHOWN segments are shown, earlier ones just get a count
                val earlier = inbox.history[r.key].orEmpty().dropLast(1)
                if (earlier.size > HISTORY_SHOWN) {
                    Text(stringResource(R.string.proactive_history_more, earlier.size - HISTORY_SHOWN), style = MikaType.Hint, color = MikaTheme.colors.ink3)
                }
                earlier.takeLast(HISTORY_SHOWN).forEach { line ->
                    Text(line.text, style = MikaType.Hint, color = MikaTheme.colors.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (r.said.isNotBlank()) Text(r.said, style = MikaType.Body, color = MikaTheme.colors.ink2, maxLines = 6, overflow = TextOverflow.Ellipsis)
                if (enabled) triageLabel(triage.marks, r)?.let { tag ->
                    Text(tag, style = MikaType.Hint, color = MikaTheme.colors.ink3, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("proactive-triage-label"))
                }
            }
        }
    }
}

/**
 * Triage label for a notification: verdict · reason (or built-in note); failures say failed; untriaged ones have no label. The reason is shown as plain text.
 * If new content arrives after triage (or a failed triage) (in cooldown, or cooldown passed and waiting to re-triage), still show the last result, followed by "new content, will triage later"
 * (placed before the reason, so it is not what gets clipped when the reason is long).
 */
@Composable
private fun triageLabel(marks: Map<String, TriageMark>, r: NoticeRecord): String? {
    val any = marks[r.key] ?: return null
    if (any.postedAtMs != r.postedAtMs) {
        val newer = stringResource(R.string.proactive_triage_newer)
        return when (any) {
            is TriageMark.Done -> verdictLabel(any.verdict, newer)
            is TriageMark.Failed -> stringResource(R.string.proactive_triage_failed) + " · " + newer
        }
    }
    if (any is TriageMark.Failed) return stringResource(R.string.proactive_triage_failed)
    return verdictLabel((any as TriageMark.Done).verdict, null)
}

/** Verdict · [hint] (if any) · reason (or built-in note). */
@Composable
private fun verdictLabel(v: TriageVerdict, hint: String?): String {
    val decision = stringResource(when (v.decision) {
        TriageDecision.Ignore -> R.string.proactive_triage_ignore
        TriageDecision.Remember -> R.string.proactive_triage_remember
        TriageDecision.Surface -> R.string.proactive_triage_surface
    })
    val why = when (v.note) {
        TriageNote.NoVerdict -> stringResource(R.string.proactive_triage_no_verdict)
        TriageNote.SurfaceCapped -> stringResource(R.string.proactive_triage_capped)
        null -> v.reason
    }
    return listOfNotNull(decision, hint, why.takeIf { it.isNotBlank() }).joinToString(" · ")
}

/** Show the full number so compact formatting doesn't round the budget to a different value. */
private fun tokenBudgetNumber(value: Long): String = java.text.NumberFormat.getIntegerInstance().format(value)
