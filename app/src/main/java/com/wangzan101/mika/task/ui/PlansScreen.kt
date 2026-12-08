package com.wangzan101.mika.task.ui

import com.wangzan101.mika.i18n.ClockFormat
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.i18n.trPlural
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.ui.components.MikaDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.mika.core.trigger.CONDITION_COOLDOWN
import com.wangzan101.mika.core.run.PauseFlag
import com.wangzan101.mika.core.trigger.CONDITION_NOT_MET
import com.wangzan101.mika.core.trigger.CONDITION_PLAN_DISABLED
import com.wangzan101.mika.core.trigger.CONDITION_PLAN_EDITED
import com.wangzan101.mika.core.trigger.ConditionNotify
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerSource
import com.wangzan101.mika.core.trigger.TriggerSnapshot
import com.wangzan101.mika.core.trigger.TriggerWindow
import com.wangzan101.mika.core.trigger.TriggerWindowState
import com.wangzan101.mika.core.trigger.canToggle
import com.wangzan101.mika.core.trigger.toCopyPlanDraft
import com.wangzan101.mika.core.trigger.upcoming
import com.wangzan101.mika.task.ExactAlarmGuide
import com.wangzan101.mika.task.TriggerRuntime
import com.wangzan101.mika.ui.components.ActionSheet
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.SegmentedControl
import com.wangzan101.mika.ui.components.SheetAction
import com.wangzan101.mika.ui.components.StateCard
import com.wangzan101.mika.ui.components.SubPage
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import java.time.Instant
import com.wangzan101.mika.i18n.uiLocale
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import com.wangzan101.mika.chat.ui.draft
import com.wangzan101.mika.settings.ui.models.refresh

/**
 * Saved schedules: split into "running" and "stopped" segments, each entry has three lines (what it does, when and next run, last result) with a switch on the right.
 * Tapping a row raises an action sheet where the execution history can be viewed. New entries can be created manually from the top right; after saving the scheduler re-arms the system alarms.
 */
@Composable
fun PlansScreen(context: Context, onBack: () -> Unit, onOpenConversation: (String) -> Unit) {
    BackHandler(onBack = onBack)
    var snapshot by remember { mutableStateOf(TriggerRuntime.snapshot(context)) }
    var creating by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<TriggerDefinition?>(null) }
    var copying by remember { mutableStateOf<TriggerDefinition?>(null) }
    var deleting by remember { mutableStateOf<TriggerDefinition?>(null) }
    var acting by remember { mutableStateOf<TriggerDefinition?>(null) }
    var viewingHistory by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var segment by rememberSaveable { mutableIntStateOf(0) }
    val deviceAccess = remember(context) {
        (context.applicationContext as? com.wangzan101.mika.MikaApp)?.deviceAccess?.settings
    }
    // Re-read when returning from system settings: the prompt should disappear as soon as the permission was just granted
    var exact by remember { mutableStateOf(TriggerRuntime.canScheduleExactly(context)) }
    LifecycleResumeEffect(Unit) {
        exact = TriggerRuntime.canScheduleExactly(context)
        snapshot = TriggerRuntime.snapshot(context)
        onPauseOrDispose {}
    }
    fun refresh() { snapshot = TriggerRuntime.snapshot(context) }
    //The task service writes back execution status in the background. Reread it when the plan is up, and then follow up with the "Executing" and "Results to be confirmed" windows.
    LaunchedEffect(Unit) {
        val runs = PlanRunsInFlight()
        while (true) {
            delay(PLAN_POLL_MS)
            if (runs.check(snapshot, System.currentTimeMillis())) refresh()
        }
    }
    fun act(block: () -> Unit = {}): Boolean =
        runCatching { block(); refresh(); error = null }
            .onFailure { error = it.message ?: tr(R.string.op_failed) }
            .isSuccess

    //See [planSection] in three sections: A plan with an in-transit window is considered running even if enabled is set to false (when the one-time plan is claimed).
    val nowMs = System.currentTimeMillis()
    val bySection = snapshot.triggers.sortedBy { it.nextAtMs }.groupBy { planSection(it, snapshot.windows, nowMs) }
    val running = bySection[PlanSection.Running].orEmpty()
    val completed = bySection[PlanSection.Completed].orEmpty()
    val stopped = bySection[PlanSection.Stopped].orEmpty()
    val shown = when (segment) {
        0 -> running
        2 -> completed
        else -> stopped
    }
    //The project target of the mini application data source "belongs to <name>": the name is checked by miniappId (it is correct even after the name is changed), but the id cannot be found
    val miniAppNames = remember(snapshot) { miniAppNames(context, snapshot.triggers) }
    val feedTitles = remember(snapshot) { feedPlanTitles(context, snapshot.triggers) }

    SubPage(
        tr(R.string.drawer_plans), onBack,
        right = {
            BarIconButton(MikaIcons.Plus, tr(R.string.plans_add), {
                creating = ConversationStore.shared(context).newConversation()
            })
        },
    ) {
        if (!exact) {
            StateCard(
                MikaIcons.Alarm, ExactAlarmGuide.TITLE, tr(R.string.plans_alarm_body),
                tone = TileTone.Warn,
            ) { MikaButton(tr(R.string.turn_on_go), { act { context.startActivity(TriggerRuntime.exactAlarmSettings(context)) } }, kind = ButtonKind.Primary, size = ButtonSize.Small) }
        }
        SegmentedControl(
            listOf(
                tr(R.string.plans_running_n, running.size),
                tr(R.string.plans_stopped_n, stopped.size),
                tr(R.string.plans_completed_n, completed.size),
            ),
            segment, { segment = it },
            tags = listOf("plans-segment-running", "plans-segment-stopped", "plans-segment-completed"),
        )
        error?.let { Text(it, Modifier.padding(top = 8.dp), style = MikaType.Caption, color = MikaTheme.colors.bad) }
        if (shown.isEmpty()) {
            GroupLabel("")
            EmptyNote(
                when {
                    snapshot.triggers.isEmpty() -> tr(R.string.plans_empty)
                    segment == 0 -> tr(R.string.plans_none_running)
                    segment == 2 -> tr(R.string.plans_none_completed)
                    else -> tr(R.string.plans_none_stopped)
                },
            )
        } else {
            GroupLabel(trPlural(R.plurals.settings_count_tasks, shown.size))
            GroupCard(note = tr(R.string.plans_footer)) {
                shown.forEachIndexed { i, plan ->
                    val last = latestPlanWindow(snapshot.windows, plan.id)
                    //Expired one-time plans cannot be toggled (see [canTogglePlan]): users should use "Copy as new plan" to reschedule instead.
                    val canToggleHere = canTogglePlan(plan, snapshot.windows, nowMs)
                    PlanRow(plan, feedTitles[plan.id] ?: plan.reminderText ?: plan.goal, last, first = i == 0, canToggle = canToggleHere,
                        miniApp = plan.miniappId?.let { miniAppNames[it] ?: it },
                        onClick = { acting = plan }, onToggle = { on -> act { TriggerRuntime.setEnabled(context, plan.id, on) } })
                }
            }
        }
        //Exit Mika after the scheduled task is finished (#962): Off by default, alarm clock is scheduled as usual
        var exitAfter by remember { mutableStateOf(com.wangzan101.mika.settings.FeatureFlags.get(context).exitAfterScheduled()) }
        GroupLabel("")
        GroupCard {
            ListRow(null, tr(R.string.plans_exit_after_title), tr(R.string.plans_exit_after_sub), first = true) {
                MikaSwitch(exitAfter, { on ->
                    com.wangzan101.mika.settings.FeatureFlags.get(context).setExitAfterScheduled(on)
                    exitAfter = on
                })
            }
        }
        //When the accurate alarm clock is not turned on, there is a reminder card on the top. Only battery and unlock are listed here.
        if (deviceAccess != null) ScreenOffSetupCard(deviceAccess, showAlarm = false)
    }

    acting?.let { plan ->
        ActionSheet(
            feedTitles[plan.id] ?: plan.reminderText ?: plan.goal,
            listOf(
                SheetAction(tr(R.string.plans_open_chat)) { onOpenConversation(plan.threadId) },
                SheetAction(tr(R.string.plans_run_history)) {
                    if (act()) viewingHistory = plan.id
                },
                SheetAction(tr(R.string.plans_run_now)) {
                    if (act { TriggerRuntime.runNow(context, plan.id) }) {
                        Toast.makeText(context, tr(R.string.plans_started_toast), Toast.LENGTH_SHORT).show()
                    }
                },
                SheetAction(tr(R.string.plans_edit_time)) { editing = plan },
                SheetAction(tr(R.string.plans_copy)) { copying = plan },
                SheetAction(tr(R.string.confirm_delete), destructive = true) { deleting = plan },
            ),
            onDismiss = { acting = null },
        )
    }

    viewingHistory?.let { id ->
        PlanRunHistoryDialog(snapshot, id, onDismiss = { viewingHistory = null })
    }

    creating?.let { threadId ->
        PlanEditorDialog(
            original = null,
            newThreadId = threadId,
            onDismiss = { creating = null },
            onSave = { plan ->
                if (act { TriggerRuntime.schedule(context, plan) }) creating = null
            },
            deviceAccess = deviceAccess,
        )
    }

    copying?.let { plan ->
        val draft = remember(plan.id) { plan.toCopyPlanDraft(System.currentTimeMillis()) }
        PlanEditorDialog(
            original = null,
            newThreadId = plan.threadId,
            onDismiss = { copying = null },
            onSave = { copy ->
                if (act { TriggerRuntime.schedule(context, copy) }) {
                    segment = if (copy.enabled) 0 else 1
                    copying = null
                }
            },
            initialDraft = draft,
            deviceAccess = deviceAccess,
        )
    }

    editing?.let { plan ->
        PlanEditorDialog(
            original = plan,
            newThreadId = plan.threadId,
            onDismiss = { editing = null },
            onSave = { updated ->
                if (act { TriggerRuntime.schedule(context, updated, replaceExisting = true) }) editing = null
            },
            deviceAccess = deviceAccess,
        )
    }
    deleting?.let { plan ->
        MikaDialog(onDismissRequest = { deleting = null }, title = { Text(tr(R.string.plans_delete_title)) },
            text = { Text(feedTitles[plan.id] ?: plan.goal) },
            confirmButton = { TextButton(onClick = { act { TriggerRuntime.remove(context, plan.id) }; deleting = null }) {
                Text(tr(R.string.confirm_delete), color = MikaTheme.colors.bad)
            } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text(tr(R.string.cancel)) } })
    }
}

@Composable
private fun PlanRunHistoryDialog(snapshot: TriggerSnapshot, planId: String, onDismiss: () -> Unit) {
    val windows = remember(snapshot, planId) { snapshot.recentWindows(planId, 10) }
    val is24Hour = systemUses24Hour()
    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr(R.string.plans_run_history)) },
        text = {
            if (windows.isEmpty()) {
                Text(tr(R.string.plans_never_run))
            } else {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    windows.forEachIndexed { index, window ->
                        ListRow(
                            icon = null,
                            title = formatPlanTime(window.claimedAtMs, is24Hour),
                            subtitle = windowLabel(window),
                            first = index == 0,
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr(R.string.ok_got_it)) } },
    )
}

@Composable
private fun PlanRow(plan: TriggerDefinition, title: String, last: TriggerWindow?, first: Boolean, canToggle: Boolean,
    miniApp: String?, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    val status = when (planRowStatus(plan, last)) {
        PlanRowStatus.Running -> tr(R.string.drawer_running)
        PlanRowStatus.RunningNow -> tr(R.string.plans_running_now)
        PlanRowStatus.Done -> tr(R.string.plans_done)
        PlanRowStatus.Checked -> tr(R.string.plans_checked)
        PlanRowStatus.Failed -> tr(R.string.step_failed)
        PlanRowStatus.ResultPending -> tr(R.string.plans_result_pending)
        PlanRowStatus.Paused -> tr(R.string.chat_paused)
    }
    val repeat = when {
        plan.calendarTime != null -> {
            val days = if (plan.calendarDays.isEmpty()) tr(R.string.plans_every_day) else plan.calendarDays.joinToString(tr(R.string.list_sep)) {
                if (it in 1..7) java.time.DayOfWeek.of(it).getDisplayName(java.time.format.TextStyle.SHORT, uiLocale()) else "?"
            }
            "$days ${plan.calendarClocks().joinToString(tr(R.string.list_sep))} (${plan.calendarZone})"
        }
        plan.intervalMs != null -> trPlural(R.plurals.plans_every_minutes, (plan.intervalMs!! / 60_000).toInt())
        else -> tr(R.string.plans_once)
    }
    val is24Hour = systemUses24Hour()
    val nextMs = upcoming(plan, System.currentTimeMillis(), 1).firstOrNull() ?: plan.nextAtMs
    val when_ = if (plan.enabled) tr(R.string.plans_next, repeat, formatPlanTime(nextMs, is24Hour)) else "$repeat · $status"
    val subtitle = plan.conditionGoal?.let {
        tr(if (plan.notifyWhen == ConditionNotify.EachTimeMet) R.string.plans_condition_each else R.string.plans_condition, it, when_)
    } ?: when_
    val sourceSubtitle = listOfNotNull(planSourceLabel(plan.source), miniApp?.let { tr(R.string.miniapp_plan_belongs, it) }, subtitle)
        .joinToString(" · ")
    val c = MikaTheme.colors
    val detailColor = when {
        last?.state == TriggerWindowState.Delivered -> c.ok
        !plan.enabled && last?.state == TriggerWindowState.Failed -> c.bad
        !plan.enabled && last?.state == TriggerWindowState.Unknown -> c.warn
        else -> c.ink3
    }
    ListRow(
        null, title, sourceSubtitle, first = first,
        detail = last?.let { lastResult(plan, it, is24Hour) } ?: tr(R.string.plans_never_run),
        detailColor = detailColor,
        onClick = onClick,
    ) { MikaSwitch(plan.enabled, onToggle, enabled = canToggle) }
}

/**There are three sections on the planning page: running, stopped, and completed.*/
internal enum class PlanSection { Running, Stopped, Completed }

/**Status in the subtitle: Running, Executing, Completed, Checked, Failed, Result Pending Confirmation, Paused.*/
internal enum class PlanRowStatus { Running, RunningNow, Done, Checked, Failed, ResultPending, Paused }

/**This time it has been dispatched but has not yet been decided: enabled will be set to false when the one-time plan is claimed, but this does not count as running.*/
private val RUN_IN_FLIGHT = setOf(TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched)

/**
 *Which section does the plan belong to. The latest one is still in transit even if it is running, even if enabled is false (this is the case when the one-time plan is claimed at the end of the time)。
 *Completed: The single plan (no interval, no calendar time) is turned off, it is not running this time and the time has passed - the scheduler will delete it after the run is completed and delivered.;
 *Stopped: The rest are closed, including the user's manual pause and single-time plans that have not yet reached the end (it can be opened again)。
 */
internal fun planSection(plan: TriggerDefinition, windows: List<TriggerWindow>, nowMs: Long): PlanSection = when {
    plan.enabled || latestPlanWindow(windows, plan.id)?.state in RUN_IN_FLIGHT -> PlanSection.Running
    plan.intervalMs == null && plan.calendarTime == null && plan.nextAtMs <= nowMs -> PlanSection.Completed
    else -> PlanSection.Stopped
}

/**Row status: Open and writing is running; closed but [last] is still running and writing this time and cannot be written as paused; the rest depends on the last result.*/
internal fun planRowStatus(plan: TriggerDefinition, last: TriggerWindow?): PlanRowStatus = when {
    plan.enabled -> PlanRowStatus.Running
    last != null && last.state in RUN_IN_FLIGHT -> PlanRowStatus.RunningNow
    last?.state == TriggerWindowState.Delivered -> PlanRowStatus.Done
    last?.state == TriggerWindowState.Skipped -> PlanRowStatus.Checked
    last?.state == TriggerWindowState.Failed -> PlanRowStatus.Failed
    last?.state == TriggerWindowState.Unknown -> PlanRowStatus.ResultPending
    else -> PlanRowStatus.Paused
}

/**Comparison of recent windows: first by claim time, then by expiration time, consistent with the sorting of [TriggerSnapshot.recentWindows].*/
private val LATEST_WINDOW_ORDER: Comparator<TriggerWindow> =
    compareBy<TriggerWindow> { it.claimedAtMs }.thenBy { it.dueAtMs }

/**
 *The most recent window of the plan: priority is the in-transit window, and the rest are based on the claim time and then the expiration time to get the latest (consistent with [TriggerSnapshot.recentWindows])。
 *The in-transit window is normally the most recently claimed one (a new one will not be claimed if the end is confiscated). It will also be selected if the manual execution ends early and is claimed after the original period.;
 *However, an unfinished record that is earlier than the most recent record cannot cover a window that ends later, otherwise segmentation, row status, and polling will conflict with each other.。
 *You cannot select by expiration time: the expiration time of the original period is earlier, and the ended manual execution window will be selected.。
 */
internal fun latestPlanWindow(windows: List<TriggerWindow>, planId: String): TriggerWindow? {
    val mine = windows.filter { it.triggerId == planId }
    val latest = mine.maxWithOrNull(LATEST_WINDOW_ORDER) ?: return null
    return mine.filter { it.state in RUN_IN_FLIGHT && it.claimedAtMs >= latest.claimedAtMs }
        .maxWithOrNull(LATEST_WINDOW_ORDER) ?: latest
}

/**
 *Can the switch be flipped? Schedules that are deactivated, one-time (without interval and calendar time) and have passed nextAt cannot be reopened.:
 *It may be triggered accidentally because the manual execution is still "running", or the last failure/skip is left in "completed"; opening it will reset the alarm clock according to the expired nextAt。
 *The rest is left to [canToggle], the loop plan and the unreached plan maintain the original behavior。
 */
internal fun canTogglePlan(plan: TriggerDefinition, windows: List<TriggerWindow>, nowMs: Long): Boolean =
    if (!plan.enabled && plan.intervalMs == null && plan.calendarTime == null && plan.nextAtMs <= nowMs) false
    else plan.canToggle(windows)

/**Time in the list: date in medium format of the interface language, hour and system 12/24 hour format.*/
internal fun formatPlanTime(ms: Long, use24Hour: Boolean): String {
    val zdt = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault())
    val date = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(uiLocale()).format(zdt)
    return "$date ${ClockFormat.formatTime(zdt.toLocalTime(), use24Hour, uiLocale())}"
}

/**The id of the small application used in the list → name; if there is no plan for the small application, the registration will not be read, and the id will be used if it cannot be read out.*/
private fun miniAppNames(context: Context, plans: List<TriggerDefinition>): Map<String, String> {
    if (plans.none { it.miniappId != null }) return emptyMap()
    return runCatching { com.wangzan101.mika.miniapp.MiniApps.get(context).store.list().associate { it.id to it.name } }
        .getOrDefault(emptyMap())
}

/**
 *The plan id of the data source row → the title for people to see (the name of the data source, see [com.wangzan101.mika.core.miniapp.Feeds.planTitle])；
 *The planned goal is for unattended Run, with a fixed ending and a small application id. If there is no such plan, the list will not be read. If it cannot be read, it will not be in the list and the goal will still be displayed.。
 */
private fun feedPlanTitles(context: Context, plans: List<TriggerDefinition>): Map<String, String> {
    val feedPlans = plans.filter { it.miniappId != null && it.miniappFeed != null }
    if (feedPlans.isEmpty()) return emptyMap()
    val store = runCatching { com.wangzan101.mika.miniapp.MiniApps.get(context).store }.getOrNull() ?: return emptyMap()
    val manifests = feedPlans.mapNotNull { it.miniappId }.distinct().associateWith { id -> runCatching { store.manifest(id) }.getOrNull() }
    return feedPlans.mapNotNull { plan ->
        com.wangzan101.mika.core.miniapp.Feeds.planTitle(plan, manifests[plan.miniappId])?.let { plan.id to it }
    }.toMap()
}

/** Who created the plan; the list marks the source for traceability. */
private fun planSourceLabel(source: TriggerSource): String = when (source) {
    TriggerSource.User -> tr(R.string.plans_source_user)
    TriggerSource.Model -> tr(R.string.plans_source_model)
    TriggerSource.External -> tr(R.string.plans_source_external)
}
/** Last result: time and result; shown together with the value when that check recorded one (a failed or unknown check has no value, so do not fill in an earlier one). */
private fun lastResult(plan: TriggerDefinition, w: TriggerWindow, use24Hour: Boolean): String {
    val value = plan.lastValue?.takeIf { w.state in setOf(TriggerWindowState.Skipped, TriggerWindowState.ActionDispatched, TriggerWindowState.Delivered) }
    return if (value != null) tr(R.string.plans_last_value, formatPlanTime(w.dueAtMs, use24Hour), windowLabel(w), value)
    else tr(R.string.plans_last, formatPlanTime(w.dueAtMs, use24Hour), windowLabel(w))
}

private fun windowLabel(w: TriggerWindow): String = when (w.state) {
    TriggerWindowState.Delivered -> tr(R.string.plans_delivered)
    TriggerWindowState.Skipped -> when (w.reason) {
        CONDITION_NOT_MET -> tr(R.string.plans_not_met)
        CONDITION_COOLDOWN -> tr(R.string.plans_cooldown)
        CONDITION_PLAN_EDITED -> tr(R.string.trace_cancelled)
        CONDITION_PLAN_DISABLED -> tr(R.string.trace_cancelled)
        PauseFlag.REASON -> tr(R.string.plans_skipped_paused)
        else -> tr(R.string.plans_unchanged)
    }
    TriggerWindowState.Failed -> failedReason(w)?.let { tr(R.string.plans_failed_reason, it) } ?: tr(R.string.step_failed)
    TriggerWindowState.Unknown -> tr(R.string.plans_result_pending)
    TriggerWindowState.Claimed, TriggerWindowState.Dispatched, TriggerWindowState.ActionDispatched -> tr(R.string.plans_running_now)
}

/**Write down the reason for the failed attempt (Design Draft §17: The plan page displays the reason for failure), and press it into one line; if it is not recorded, only blank, or it is not a failure, it will be null, and just write "unsuccessful" as usual.*/
internal fun failedReason(w: TriggerWindow): String? =
    w.reason?.takeIf { w.state == TriggerWindowState.Failed }?.trim()?.replace(Regex("\\s*\\n\\s*"), " ")?.ifBlank { null }

/**
 *Enabled reread when schedule reaches point and enters executable window. Continue to read again even if the latest plan (the same as the "last time" in the list) has not yet been finalized.。
 *Only delivery, skip, and failure will not change (same as `TriggerStore.mark`)。
 *There are two types of "result pending confirmation": the task service is stopped first after the result is saved, and the result is changed to delivered or failed within a few seconds after the result is judged, and it needs to be reread.；
 *The kind where the process is restarted before dispatching and the error message is dispatched can never be fixed. I can't tell which one it is, so I count it from the first time I see it on the page until it is confirmed, and then re-read [pendingMaxMs] at most, and after that it is determined.。
 */
internal class PlanRunsInFlight(private val pendingMaxMs: Long = PENDING_POLL_MAX_MS) {
    private val pendingSince = mutableMapOf<String, Long>()

    fun check(snapshot: TriggerSnapshot, nowMs: Long): Boolean {
        val latest = snapshot.windows.groupBy { it.triggerId }.mapNotNull { (planId, ws) -> latestPlanWindow(ws, planId) }
        val pending = latest.filter { it.state == TriggerWindowState.Unknown }.map { it.key }.toSet()
        pendingSince.keys.retainAll(pending)
        return latest.any { w ->
            when (w.state) {
                in SETTLED -> false
                TriggerWindowState.Unknown -> nowMs - pendingSince.getOrPut(w.key) { nowMs } < pendingMaxMs
                else -> true
            }
        } || snapshot.triggers.any { it.enabled && it.nextAtMs <= nowMs && it.executionAtOrAfter(nowMs) <= nowMs }
    }
}

private val SETTLED = setOf(TriggerWindowState.Delivered, TriggerWindowState.Skipped, TriggerWindowState.Failed)

/**"Results to be confirmed" can only be reread for this long at most: judging the outcome (you may have to ask the model again) usually doesn't take that long.*/
private const val PENDING_POLL_MAX_MS = 3 * 60_000L

/**There are scheduled reread intervals at runtime.*/
private const val PLAN_POLL_MS = 2_000L
