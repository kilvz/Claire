package com.wangzan101.mika.core.trigger

import java.time.ZoneId

/**
 * The part of a plan the user defines: what to do and by what rules it runs. Editing (plan page, the model's edit, time change, zone following) only produces a new config,
 * which [edited] applies to the stored plan; run state ([TriggerState]) never passes through the editor, so editing cannot lose it.
 * Every field of [TriggerDefinition] is either ownership (id, conversation, source, mini app, channel), here, or in [TriggerState].
 */
data class TriggerSpec(
    val goal: String,
    val conditionGoal: String? = null,
    val reminderText: String? = null,
    val idleOnly: Boolean = false,
    val intervalMs: Long? = null,
    val calendarTime: String? = null,
    val calendarTimes: List<String> = emptyList(),
    val calendarZone: String? = null,
    val calendarDays: List<Int> = emptyList(),
    val followsDevice: Boolean? = null,
    val notifyWhen: ConditionNotify = ConditionNotify.BecomesMet,
    val cooldownMs: Long? = null,
    val executionWindowZone: String? = null,
    val executionWindows: List<ExecutionWindow> = emptyList(),
    val executionWindowFollowsDevice: Boolean? = null,
    val preauthorizedCallNumber: String? = null,
) {
    /** Schedule rule: how it repeats, which zone the local clock time falls in, and whether that zone follows the device. */
    val schedule: ScheduleRule
        get() = ScheduleRule(intervalMs, calendarTime, calendarTimes, calendarZone, calendarDays, followsDevice)

    fun withSchedule(rule: ScheduleRule): TriggerSpec = copy(
        intervalMs = rule.intervalMs, calendarTime = rule.calendarTime, calendarTimes = rule.calendarTimes,
        calendarZone = rule.calendarZone, calendarDays = rule.calendarDays, followsDevice = rule.followsDevice,
    )

    /** Local zone used by custom execution windows; null when there are no windows, or when using the DeepSeek off-peak windows fixed at UTC. */
    val customWindowZone: String?
        get() = executionWindowZone.takeIf {
            executionWindows.isNotEmpty() &&
                !(executionWindowZone == DEEPSEEK_OFF_PEAK_ZONE && executionWindows == DEEPSEEK_OFF_PEAK_WINDOWS)
        }

    /** Whether the check rule is the same as [other]'s: if not, old check results can no longer serve as the baseline for the new rule. */
    internal fun sameCheckAs(other: TriggerSpec): Boolean =
        conditionGoal == other.conditionGoal && notifyWhen == other.notifyWhen &&
            cooldownMs == other.cooldownMs && reminderText == other.reminderText

    /**
     * "Follows device" is decided once at the moment the local zone is set, then the stored value wins: if the zone is the same as [previous]'s, reuse what it stored
     * (old data that never stored it stays null, waiting for [TriggerEngine.rezone] to decide once by the old heuristic); for a newly set or changed zone, it follows only if it equals the device's current zone.
     */
    fun withZoneFollowing(previous: TriggerSpec?, deviceZone: String = ZoneId.systemDefault().id): TriggerSpec {
        val calendar = calendarZone.takeIf { calendarTime != null }
        val window = customWindowZone
        return copy(
            followsDevice = calendar?.let {
                if (previous?.calendarTime != null && previous.calendarZone == it) previous.followsDevice else it == deviceZone
            },
            executionWindowFollowsDevice = window?.let {
                if (previous?.customWindowZone == it) previous.executionWindowFollowsDevice else it == deviceZone
            },
        )
    }
}

data class ScheduleRule(
    val intervalMs: Long?,
    val calendarTime: String?,
    val calendarTimes: List<String>,
    val calendarZone: String?,
    val calendarDays: List<Int>,
    val followsDevice: Boolean?,
)

/** The part written by scheduling and checks once a plan runs; editing never produces it, only the few rules spelled out in [edited] touch it. */
data class TriggerState(
    val nextAtMs: Long,
    val enabled: Boolean = true,
    val lastConditionMet: Boolean? = null,
    val lastValue: String? = null,
    val baselineValue: String? = null,
    val baselineAtMs: Long? = null,
    val lastFiredAtMs: Long? = null,
    val calendarNotBeforeMs: Long? = null,
) {
    fun withoutConditionHistory(): TriggerState = copy(
        lastConditionMet = null, lastValue = null, baselineValue = null, baselineAtMs = null, lastFiredAtMs = null,
    )
}

val TriggerDefinition.spec: TriggerSpec
    get() = TriggerSpec(
        goal = goal, conditionGoal = conditionGoal, reminderText = reminderText, idleOnly = idleOnly,
        intervalMs = intervalMs, calendarTime = calendarTime, calendarTimes = calendarTimes,
        calendarZone = calendarZone, calendarDays = calendarDays, followsDevice = followsDevice,
        notifyWhen = notifyWhen, cooldownMs = cooldownMs,
        executionWindowZone = executionWindowZone, executionWindows = executionWindows,
        executionWindowFollowsDevice = executionWindowFollowsDevice,
        preauthorizedCallNumber = preauthorizedCallNumber,
    )

val TriggerDefinition.state: TriggerState
    get() = TriggerState(nextAtMs, enabled, lastConditionMet, lastValue, baselineValue, baselineAtMs, lastFiredAtMs, calendarNotBeforeMs)

fun TriggerDefinition.withSpec(spec: TriggerSpec): TriggerDefinition = copy(
    goal = spec.goal, conditionGoal = spec.conditionGoal, reminderText = spec.reminderText, idleOnly = spec.idleOnly,
    intervalMs = spec.intervalMs, calendarTime = spec.calendarTime, calendarTimes = spec.calendarTimes,
    calendarZone = spec.calendarZone, calendarDays = spec.calendarDays, followsDevice = spec.followsDevice,
    notifyWhen = spec.notifyWhen, cooldownMs = spec.cooldownMs,
    executionWindowZone = spec.executionWindowZone, executionWindows = spec.executionWindows,
    executionWindowFollowsDevice = spec.executionWindowFollowsDevice,
    preauthorizedCallNumber = spec.preauthorizedCallNumber,
)

fun TriggerDefinition.withState(state: TriggerState): TriggerDefinition = copy(
    nextAtMs = state.nextAtMs, enabled = state.enabled, lastConditionMet = state.lastConditionMet,
    lastValue = state.lastValue, baselineValue = state.baselineValue, baselineAtMs = state.baselineAtMs,
    lastFiredAtMs = state.lastFiredAtMs, calendarNotBeforeMs = state.calendarNotBeforeMs,
)

/**
 * Everything one edit hands to storage: the new config, plus this edit's explicit decision about time.
 * A non-null [startAtMs] means this edit set the next time (the user changed the time, or the schedule rule changed and needs recomputing); null means untouched, and the stored next time is kept as is.
 * [keepsSchedule] means the edit did not touch the schedule rule: saving keeps the rule currently in storage, so schedule changes made elsewhere while the editor was open are not overwritten by the stale form.
 */
data class TriggerEdit(
    val spec: TriggerSpec, val startAtMs: Long? = null, val keepsSchedule: Boolean = false,
    val calendarNotBeforeMs: Long? = null,
)

/**
 * The single landing point for all edits, called on the latest stored plan: the config is replaced, run state is kept as is. State changes only in these three cases:
 * - the edit set the next time ([TriggerEdit.startAtMs]), so use it;
 * - the on/off switch is not the edit's business, a user-paused plan stays paused; only a one-shot plan auto-disabled when its run was claimed (this slot is already in the ledger, see [slotTaken])
 *   is re-enabled when its time is changed; [windows] is the execution ledger, used to tell these two kinds of "off" apart;
 * - the check rule changed, so old check results no longer serve as the comparison baseline.
 */
fun TriggerDefinition.edited(edit: TriggerEdit, windows: List<TriggerWindow>): TriggerDefinition {
    val current = spec
    val next = if (edit.keepsSchedule) edit.spec.withSchedule(current.schedule) else edit.spec
    var state = state
    edit.startAtMs?.let { at ->
        state = state.copy(nextAtMs = at, calendarNotBeforeMs = edit.calendarNotBeforeMs,
            enabled = state.enabled || (at != state.nextAtMs && slotTaken(windows)))
    }
    if (!next.sameCheckAs(current)) state = state.withoutConditionHistory()
    return withSpec(next).withState(state)
}
