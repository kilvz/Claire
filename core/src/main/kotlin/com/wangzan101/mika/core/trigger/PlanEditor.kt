package com.wangzan101.mika.core.trigger

import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

/** Repeat modes shared by the manual editor and model editing. */
enum class PlanRepeat { Once, Interval, Daily, Weekly }

enum class PlanExecutionWindow { Anytime, DeepSeekOffPeak, Custom }

enum class PlanValidation {
    MissingContent,
    ContentTooLong,
    ConditionTooLong,
    ReminderWithCondition,
    InvalidFirstTime,
    TimeNotFuture,
    InvalidInterval,
    InvalidClock,
    InvalidZone,
    InvalidWeekdays,
    InvalidCooldown,
    InvalidExecutionWindow,
    InvalidCallNumber,
}

private val CALL_NUMBER_SEPARATORS = Regex("[ ().-]")
private val CALL_NUMBER = Regex("\\+?[0-9]{7,15}")

/** Canonical form of a pre-authorized number: after removing spaces, parentheses, dots and dashes it is 7–15 digits (optionally with a leading +); null when it is not a number. */
fun normalizedCallNumber(value: String): String? =
    value.trim().replace(CALL_NUMBER_SEPARATORS, "").takeIf(CALL_NUMBER::matches)

class PlanValidationException(val reason: PlanValidation) : IllegalArgumentException(reason.name)

/** The raw input from the page is collected here; preview and final save must go through the same single conversion rule. */
data class PlanDraft(
    val content: String,
    val reminder: Boolean = false,
    val condition: String = "",
    val repeat: PlanRepeat = PlanRepeat.Once,
    val firstAt: String,
    val intervalMinutes: String = "60",
    val clock: String = "09:00",
    val zone: String,
    val executionZone: String = zone,
    val weekdays: Set<Int> = emptySet(),
    val whenIdle: Boolean = false,
    /** Only used when creating and copying; editing does not touch the switch, on/off goes through [TriggerEngine.setEnabled]. */
    val enabled: Boolean = true,
    val notifyWhen: ConditionNotify = ConditionNotify.BecomesMet,
    val cooldownMinutes: String = "",
    val executionWindow: PlanExecutionWindow = PlanExecutionWindow.Anytime,
    val windowStart: String = "22:00",
    val windowEnd: String = "02:00",
    val preauthorizedCallNumber: String = "",
    /** When the copied first run falls exactly on a clock time repeated after a fall-back, keep its offset; if the time field text and time zone are unchanged, save this exact instant, regardless of the repeat mode. */
    val copiedFirstAt: ZonedDateTime? = null,
)

private val EDIT_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
    .withResolverStyle(ResolverStyle.STRICT)

fun formatPlanEditorTime(atMs: Long, zone: String): String =
    EDIT_TIME.format(Instant.ofEpochMilli(atMs).atZone(ZoneId.of(zone)))

fun formatPlanEditorTime(at: LocalDateTime): String = EDIT_TIME.format(at)

/** Converts the "first run" from the edit field into a local date-time; ISO times written by the model are also accepted, and null is returned when parsing fails. */
fun parsePlanEditorTime(text: String, zone: String): LocalDateTime? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    val zoneId = runCatching { ZoneId.of(zone.trim()) }.getOrNull() ?: return null
    runCatching { Instant.parse(trimmed) }.getOrNull()?.let { return it.atZone(zoneId).toLocalDateTime() }
    return runCatching { LocalDateTime.parse(trimmed, EDIT_TIME) }.getOrNull()
}

private val PLAN_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)

/** Local times from the edit field; returns null as soon as one entry is malformed, so the page keeps letting the user fix the raw text. */
fun planClockEntries(text: String): List<LocalTime>? = runCatching {
    normalizedCalendarTimes(text.split(',', '，', '、', ';', '；', '،', '\n')).map(LocalTime::parse)
}.getOrNull()

fun formatPlanClock(time: LocalTime): String = PLAN_CLOCK.format(time)

/** Writes the time picker back into the edit field: zero-pad, de-duplicate and sort, matching the clock rules used on save. */
fun normalizedClockText(times: List<LocalTime>): String =
    times.map(::formatPlanClock).distinct().sorted().joinToString(", ")

fun newPlanDraft(nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): PlanDraft {
    val first = Instant.ofEpochMilli(nowMs).atZone(zone).plusHours(1).withSecond(0).withNano(0)
    return PlanDraft(
        content = "",
        firstAt = EDIT_TIME.format(first),
        zone = zone.id,
        weekdays = setOf(first.dayOfWeek.value),
    )
}

fun TriggerDefinition.toPlanDraft(): PlanDraft {
    val executionWindow = when {
        reminderText != null || executionWindows.isEmpty() -> PlanExecutionWindow.Anytime
        executionWindowZone == DEEPSEEK_OFF_PEAK_ZONE && executionWindows == DEEPSEEK_OFF_PEAK_WINDOWS -> PlanExecutionWindow.DeepSeekOffPeak
        else -> PlanExecutionWindow.Custom
    }
    val zone = calendarZone ?: executionWindowZone.takeIf { executionWindow == PlanExecutionWindow.Custom }
        ?: ZoneId.systemDefault().id
    val custom = executionWindows.firstOrNull().takeIf { executionWindow == PlanExecutionWindow.Custom }
    return PlanDraft(
        content = reminderText ?: goal,
        reminder = reminderText != null,
        condition = conditionGoal.orEmpty(),
        repeat = when {
            calendarTime != null && calendarDays.isEmpty() -> PlanRepeat.Daily
            calendarTime != null -> PlanRepeat.Weekly
            intervalMs != null -> PlanRepeat.Interval
            else -> PlanRepeat.Once
        },
        firstAt = formatPlanEditorTime(nextAtMs, zone),
        intervalMinutes = intervalMs?.let { (it / 60_000).toString() } ?: "60",
        clock = calendarClocks().takeIf { it.isNotEmpty() }?.joinToString(", ") ?: "09:00",
        zone = zone,
        executionZone = executionWindowZone.takeIf { executionWindow == PlanExecutionWindow.Custom } ?: zone,
        weekdays = calendarDays.toSet(),
        whenIdle = idleOnly,
        enabled = enabled,
        notifyWhen = notifyWhen,
        cooldownMinutes = cooldownMs?.let { (it / 60_000).toString() }.orEmpty(),
        executionWindow = executionWindow,
        windowStart = custom?.let { formatExecutionWindowMinute(it.startMinute) } ?: "22:00",
        windowEnd = custom?.let { formatExecutionWindowMinute(it.endMinute) } ?: "02:00",
        preauthorizedCallNumber = preauthorizedCallNumber.orEmpty(),
    )
}

fun TriggerDefinition.toCopyPlanDraft(nowMs: Long): PlanDraft {
    // The edit page has no enabled switch: a copied new task is on, just like a newly created one
    val draft = toPlanDraft().copy(enabled = true)
    return when {
        draft.repeat == PlanRepeat.Daily || draft.repeat == PlanRepeat.Weekly -> draft
        nextAtMs > nowMs -> draft.withCopiedFirstAt(nextAtMs)
        intervalMs != null -> {
            // The first time advances along the original schedule; execution windows only apply when computing the actual run time.
            val schedule = copy(executionWindowZone = null, executionWindows = emptyList())
            draft.withCopiedFirstAt(upcoming(schedule, nowMs + 1, 1).single())
        }
        else -> draft.copy(firstAt = newPlanDraft(nowMs, ZoneId.of(draft.zone)).firstAt)
    }
}

/**
 * When copying, round a "first run" that carries seconds up to the next minute,
 * so that truncating the seconds does not land before the current instant and get rejected at save time as "time is not in the future".
 */
private fun roundedCopyFirstAt(atMs: Long, zone: String): ZonedDateTime {
    val time = Instant.ofEpochMilli(atMs).atZone(ZoneId.of(zone))
    return if (time.second == 0 && time.nano == 0) time else time.withSecond(0).withNano(0).plusMinutes(1)
}

/**
 * The copied first-run instant: the next one still in the future (one-shot and fixed interval), and the next shift of an expired interval, all go through here.
 * The page only writes the local clock time; when it is exactly a clock time repeated after a fall-back (that time occurs twice that day), parsing by clock time lands on the earlier one,
 * and if the earlier one has already passed it cannot be saved, so record its offset ([PlanDraft.copiedFirstAt]) and restore it from that on save.
 */
private fun PlanDraft.withCopiedFirstAt(atMs: Long): PlanDraft {
    val firstAt = roundedCopyFirstAt(atMs, zone)
    val local = firstAt.toLocalDateTime()
    return copy(
        firstAt = formatPlanEditorTime(local),
        copiedFirstAt = firstAt.takeIf { it.offset != local.atZone(it.zone).offset },
    )
}

/**
 * The result of saving the form. When creating or copying, [plan] is the plan to store and [edit] is null;
 * when editing, what is handed to storage is [edit] (applied by storage onto the latest plan), and [plan] is just how it looks after saving, for preview.
 */
data class PlanSave(val plan: TriggerDefinition, val edit: TriggerEdit?)

fun planSave(
    draft: PlanDraft,
    original: TriggerDefinition?,
    newId: String,
    newThreadId: String,
    nowMs: Long,
    source: TriggerSource = TriggerSource.User,
    preserveFutureCalendarStart: Boolean = true,
): PlanSave {
    val edit = draftEdit(draft, original, nowMs, preserveFutureCalendarStart)
    if (original != null) return PlanSave(original.edited(edit, emptyList()), edit)
    val plan = TriggerDefinition(newId, newThreadId, edit.spec.goal, checkNotNull(edit.startAtMs), source = source)
        .withSpec(edit.spec)
    return PlanSave(plan.withState(plan.state.copy(enabled = draft.enabled)), null)
}

/** The plan as saved by [planSave]: used for saving on create and copy, and for preview on edit. */
fun editedTrigger(
    draft: PlanDraft,
    original: TriggerDefinition?,
    newId: String,
    newThreadId: String,
    nowMs: Long,
    source: TriggerSource = TriggerSource.User,
    preserveFutureCalendarStart: Boolean = true,
): TriggerDefinition = planSave(draft, original, newId, newThreadId, nowMs, source, preserveFutureCalendarStart).plan

/**
 * Turns the form editing [original] into an edit: only config and "whether the time moved", no run state (enabled flag, next-time seconds, check results all stay in storage).
 * When [preserveFutureCalendarStart] is false, the next time is recomputed from [nowMs] even if the clock rule is unchanged (used when the model submits schedule fields).
 */
fun planEdit(
    draft: PlanDraft,
    original: TriggerDefinition,
    nowMs: Long,
    preserveFutureCalendarStart: Boolean = true,
): TriggerEdit = draftEdit(draft, original, nowMs, preserveFutureCalendarStart)

/** Validation and conversion of the form; shared by preview, create and edit. On create, [TriggerEdit.startAtMs] is always non-null. */
private fun draftEdit(
    draft: PlanDraft,
    original: TriggerDefinition?,
    nowMs: Long,
    preserveFutureCalendarStart: Boolean,
): TriggerEdit {
    val content = draft.content.trim()
    if (content.isEmpty()) invalid(PlanValidation.MissingContent)
    if (content.length > if (draft.reminder) 2_000 else 4_000) invalid(PlanValidation.ContentTooLong)
    val condition = draft.condition.trim().ifEmpty { null }
    if ((condition?.length ?: 0) > 2_000) invalid(PlanValidation.ConditionTooLong)
    if (draft.reminder && condition != null) invalid(PlanValidation.ReminderWithCondition)
    val zone = try { ZoneId.of(draft.zone.trim()) } catch (e: Exception) {
        invalid(PlanValidation.InvalidZone)
    }
    val execution = when {
        draft.reminder || draft.executionWindow == PlanExecutionWindow.Anytime -> null
        draft.executionWindow == PlanExecutionWindow.DeepSeekOffPeak ->
            DEEPSEEK_OFF_PEAK_ZONE to DEEPSEEK_OFF_PEAK_WINDOWS
        else -> try {
            ZoneId.of(draft.executionZone.trim()).id to listOf(customExecutionWindow(draft.windowStart, draft.windowEnd))
        } catch (e: Exception) {
            invalid(PlanValidation.InvalidExecutionWindow)
        }
    }
    /** The next time set by this edit; null means untouched, keep what is in storage as is. */
    val startAt: Long?
    /** The schedule rule (interval, clock, time zone, days) is the same as when the editor was opened. */
    val sameRule: Boolean
    var intervalMs: Long? = null
    var calendarTime: String? = null
    var calendarTimes: List<String> = emptyList()
    var calendarZone: String? = null
    var calendarDays: List<Int> = emptyList()
    when (draft.repeat) {
        PlanRepeat.Once, PlanRepeat.Interval -> {
            val firstAt = draft.firstAt.trim()
            val timed = original?.takeIf { it.calendarTime == null }
            // The form only shows down to the minute: if local time and time zone are unchanged, the time was untouched, don't rebuild from text.
            val untouched = timed != null && zone.id == timed.toPlanDraft().zone &&
                firstAt == formatPlanEditorTime(timed.nextAtMs, zone.id)
            val copiedTime = draft.copiedFirstAt?.takeIf {
                it.zone == zone && firstAt == formatPlanEditorTime(it.toLocalDateTime())
            }?.toInstant()?.toEpochMilli()
            val nextAt = if (untouched) timed!!.nextAtMs else copiedTime ?: try {
                // The model keeps ISO times to preserve seconds and offset; the page keeps using the local yyyy-MM-dd HH:mm form.
                runCatching { Instant.parse(firstAt).toEpochMilli() }.getOrElse {
                    LocalDateTime.parse(firstAt, EDIT_TIME).atZone(zone).toInstant().toEpochMilli()
                }
            } catch (e: Exception) {
                invalid(PlanValidation.InvalidFirstTime)
            }
            if (draft.repeat == PlanRepeat.Interval) {
                val minutes = draft.intervalMinutes.trim().toLongOrNull()
                if (minutes == null || minutes !in 1..525_600) invalid(PlanValidation.InvalidInterval)
                intervalMs = minutes * 60_000
            }
            val sameTime = timed != null && timed.nextAtMs == nextAt
            sameRule = sameTime && timed!!.intervalMs == intervalMs
            if (nextAt <= nowMs && !sameRule) invalid(PlanValidation.TimeNotFuture)
            startAt = nextAt.takeUnless { sameTime }
        }
        PlanRepeat.Daily, PlanRepeat.Weekly -> {
            val days = if (draft.repeat == PlanRepeat.Weekly) draft.weekdays.sorted() else emptyList()
            if (draft.repeat == PlanRepeat.Weekly && (days.isEmpty() || days.any { it !in 1..7 })) {
                invalid(PlanValidation.InvalidWeekdays)
            }
            val clocks = try {
                normalizedCalendarTimes(draft.clock.split(',', '，', '、', ';', '；', '،', '\n'))
            } catch (e: Exception) {
                invalid(PlanValidation.InvalidClock)
            }
            // Calendar plans only advance the schedule when claimed: if the rule is unchanged, don't touch the next time; this occurrence still waiting for its execution window or for idle is still recorded and still runs.
            sameRule = preserveFutureCalendarStart && original?.matchesCalendarRule(clocks, zone.id, days) == true
            // The execution window is also part of the timing: for this occurrence that is due and still waiting on the old window, if the window changed, reschedule from now per the new arrangement.
            val sameWindow = original?.executionWindowZone == execution?.first &&
                original?.executionWindows == execution?.second.orEmpty()
            startAt = if (sameRule && (sameWindow || original!!.nextAtMs > nowMs)) null
                else nextCalendarAt(clocks, zone.id, days, nowMs)
            calendarTime = clocks.first()
            calendarTimes = clocks.takeIf { it.size > 1 }.orEmpty()
            calendarZone = zone.id
            calendarDays = days
        }
    }
    val cooldownMs = if (condition != null && draft.cooldownMinutes.isNotBlank()) {
        val minutes = draft.cooldownMinutes.trim().toLongOrNull()
        if (minutes == null || minutes !in 1..525_600) invalid(PlanValidation.InvalidCooldown)
        minutes * 60_000
    } else null
    val preauthorizedCallNumber = if (draft.reminder) null else draft.preauthorizedCallNumber.trim().ifEmpty { null }
        ?.let { normalizedCallNumber(it) ?: invalid(PlanValidation.InvalidCallNumber) }
    val spec = TriggerSpec(
        goal = content,
        conditionGoal = condition,
        reminderText = content.takeIf { draft.reminder },
        idleOnly = draft.whenIdle,
        intervalMs = intervalMs,
        calendarTime = calendarTime,
        calendarTimes = calendarTimes,
        calendarZone = calendarZone,
        calendarDays = calendarDays,
        notifyWhen = draft.notifyWhen,
        cooldownMs = cooldownMs,
        executionWindowZone = execution?.first,
        executionWindows = execution?.second.orEmpty(),
        preauthorizedCallNumber = preauthorizedCallNumber,
    ).withZoneFollowing(original?.spec)
    return TriggerEdit(spec, startAt, keepsSchedule = sameRule)
}

private fun invalid(reason: PlanValidation): Nothing = throw PlanValidationException(reason)
