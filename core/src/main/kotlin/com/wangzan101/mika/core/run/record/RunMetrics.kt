package com.wangzan101.mika.core.run.record

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.model.usage.TaskCost
import kotlinx.serialization.Serializable

/**
 * Summary of one run, computed entirely from the events in the run record (a pure function, see [of]); once persisted it is not lost when events are pruned (see [RunMetricsStore]).
 * All times are measured from [RunEvent.TaskStarted]: earlier preparation (loading knowledge, connecting the phone) is not counted.
 *
 *- [totalMs]: start to [RunEvent.TaskEnded]; not ended ([ended] is false) to the last event。
 *- [firstFeedbackMs]: From the first time the user sees the actual progress of this run - the earliest model reply that is actually executed is received ([RunEvent.ModelReply.repliedAtMs],
 *The old record uses its [RunEvent.atMs]): At this time, the interface displays its progress description, things to do or answers; or the earliest activity (when playing back without going through the model, the first step is completed)。
 *Replies from the reassigned lightweight model are not counted (cannot be seen by the user); when the reply is displayed paragraph by paragraph, the first paragraph will appear earlier and is not recorded, so it is not counted. Neither is null。
 *- [modelCalls]: The number of model response events, that is, the number of requests in the main loop (including the dispatched lightweight model responses, [lightCalls] is the lightweight model among them);
 *[callsWithoutUsage] is one in which the service provider did not report the usage. token is the sum of the usage of these replies ([inputTokens] includes [cachedTokens])。
 *- [allCalls], etc.: All outer logic calls measured during runtime ([RunEvent.ModelCalls], including bypass calls and outer retries);
 *[allHttpCalls] is the actual number of HTTP requests (including adapter internal resends), it is null if the old record does not have this item。
 *- [modelMs]: The sum of the request time of each reply (from the last request sent to the completion); previous failed requests and backoffs are recorded separately in [retryWaitMs]。
 * - [observeMs] / [actMs]: The execution time of top-level tool calls (direct model adjustment, playback), divided according to the type of activity given by the execution entry: the risk is read-only
 *(Read the screen, read the web page, list elements, take screenshots, look up information...), and the rest are operations (click, input, slide, open the app...). In the outer calls of a batch of actions and page scripts,
 *Reads in sub-steps are counted as reads, and the rest are counted as operations, and are not counted repeatedly; control class calls with no activity (waiting, asking the user, please confirm, handing it to the user, saying it cannot be done) are not counted as reads or operations.。
 *[uiWaitMs] is the time when the rhythm is intentionally stopped for each call (ToolResult.waitMs, a batch of actions are recorded in the outer layer; the name remains the old one), not counting operations;
 *Wait for the interface to stabilize [settleMs]。
 *- [settleMs] / [typeMs] / [paceMs] / [readMs] / [shotMs] / [ocrMs] / [gestureMs]: Wait for the interface to stabilize or change in each step (including sub-steps, remember each without repetition)、
 *The sum of the time of typing paragraph by paragraph, deliberately stopping for rhythm, reading the control tree, taking screenshots to the model, recognizing text on the screen, and the action itself (see [StepTiming]); are all included in the time spent reading and operating.,
 *They do not overlap each other and are used to see where the slowness is. The old record does not have these items and is 0。
 *- [otherMs]: The total time is minus the model, reading, and operations, and the rest is waiting for the user, retry backoff, control class calling, verification, and other overhead。
 *- [steps]: Which round does the main loop go to (the largest step number in the response that is actually executed); [observeCalls] / [actCalls] is how many times the reading and operation have been performed (including sub-steps)。
 *- [outcome]:[RunEvent.TaskEnded.outcome], unfinished if not ended; [failKind] is the category of failure; [judged] is the outcome of another judgment after handing in the answer。
 */
@OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)
@Serializable
data class RunMetrics(
    val runId: String = "",
    val goal: String = "",
    val startedAtMs: Long = 0,
    val totalMs: Long = 0,
    val ended: Boolean = false,
    val firstFeedbackMs: Long? = null,
    val modelCalls: Int = 0,
    val lightCalls: Int = 0,
    val callsWithoutUsage: Int = 0,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    val cachedTokens: Long = 0,
    val allCalls: Int? = null,
    val allHttpCalls: Int? = null,
    val allInputTokens: Long? = null,
    val allOutputTokens: Long? = null,
    val modelMs: Long = 0,
    val retryWaitMs: Long = 0,
    val observeMs: Long = 0,
    val actMs: Long = 0,
    val uiWaitMs: Long = 0,
    val settleMs: Long = 0,
    val typeMs: Long = 0,
    val paceMs: Long = 0,
    val readMs: Long = 0,
    val shotMs: Long = 0,
    val ocrMs: Long = 0,
    val gestureMs: Long = 0,
    val observeCalls: Int = 0,
    val actCalls: Int = 0,
    val steps: Int = 0,
    val outcome: String = UNFINISHED,
    val failKind: String? = null,
    val judged: String? = null,
    @kotlinx.serialization.json.JsonNames("deepSeekCost") val cost: TaskCost? = null,
) {
    val otherMs: Long get() = (totalMs - modelMs - observeMs - actMs).coerceAtLeast(0)

    /** Input plus output (cache hits are included in input). */
    val tokens: Long get() = inputTokens + outputTokens

    /** Succeeded: it reported success (including success that could not be verified), and the judgment after handing over the answer did not find it only partly done or impossible. */
    val succeeded: Boolean get() = outcome in SUCCESS && judged !in NOT_DONE

    /**
     * Accumulates in event order; [build] may be called at any time. The run record's writer thread uses it to compute while writing, without re-reading the whole record at wrap-up.
     * Only a few numbers per tool result are kept, never the original text.
     */
    class Builder(private val runId: String = "") {
        private class Tool(val step: Int, val source: String, val callId: String?, val durationMs: Long, val waitMs: Long)

        private var goal = ""
        private var started: Long? = null
        private var last = 0L
        private var ended: RunEvent.TaskEnded? = null
        private var firstFeedback: Long? = null
        private var calls = 0
        private var light = 0
        private var noUsage = 0
        private var input = 0L
        private var output = 0L
        private var cached = 0L
        private var all: RunEvent.ModelCalls? = null
        private var modelMs = 0L
        private var retryMs = 0L
        private var steps = 0
        private var judged: String? = null
        private val tools = mutableListOf<Tool>()
        private var parts = StepTiming()
        /**(source, step, call id) → activity type (observe / act).*/
        private val kinds = HashMap<Triple<String, Int, String?>, String>()

        fun add(e: RunEvent) {
            last = maxOf(last, e.atMs)
            when (e) {
                is RunEvent.TaskStarted -> if (started == null) { started = e.atMs; goal = e.goal.takeWhole(GOAL_MAX) }
                is RunEvent.ModelReply -> {
                    calls++
                    if (e.role == ROLE_LIGHT || !e.acted) light++
                    if (e.inputTokens == null && e.outputTokens == null) noUsage++
                    input += e.inputTokens ?: 0
                    output += e.outputTokens ?: 0
                    cached += e.cachedTokens ?: 0
                    modelMs += e.latencyMs.coerceAtLeast(0)
                    retryMs += e.retryWaitMs.coerceAtLeast(0)
                    if (e.acted) {
                        steps = maxOf(steps, e.step)
                        feedback(e.repliedAtMs ?: e.atMs)
                    }
                }
                is RunEvent.ToolResult -> {
                    tools += Tool(e.step, e.source, e.callId, e.durationMs.coerceAtLeast(0), e.waitMs.coerceAtLeast(0))
                    e.timing?.let { parts = parts.plus(it) }
                }
                is RunEvent.Activity -> {
                    kinds[Triple(e.source, e.step, e.callId)] = e.kind
                    feedback(e.atMs)
                }
                is RunEvent.TaskEnded -> if (ended == null) ended = e
                is RunEvent.ModelCalls -> all = e
                is RunEvent.OutcomeJudged -> judged = e.outcome
                else -> Unit
            }
        }

        private fun feedback(at: Long) {
            if (firstFeedback == null || at < firstFeedback!!) firstFeedback = at
        }

        /** Null when there is no start event (the record was opened but the run never got going). */
        fun build(): RunMetrics? {
            val start = started ?: return null
            val end = ended
            val kindOf = { t: Tool -> kinds[Triple(t.source, t.step, t.callId)] }
            val (top, nested) = tools.partition { it.source !in NESTED }
            var observe = 0L
            var act = 0L
            for (t in top) {
                val kind = kindOf(t)
                val inner = nested.filter { it.step == t.step }
                // The outer call's duration already includes its sub-steps: reads in sub-steps count as observe, the remainder counts as act
                val innerObserve = inner.filter { kindOf(it) == OBSERVE }.sumOf { it.durationMs }.coerceAtMost(t.durationMs)
                when {
                    kind == OBSERVE -> observe += t.durationMs
                    // The waitMs recorded on the outer call is conditional UI waiting after the sub-steps; it is not inside the sub-steps and does not count as act
                    inner.isNotEmpty() -> { observe += innerObserve; act += (t.durationMs - innerObserve - t.waitMs).coerceAtLeast(0) }
                    // Pauses added for pacing (waitMs) count as waiting, not as act
                    kind != null -> act += (t.durationMs - t.waitMs).coerceAtLeast(0)
                    else -> Unit
                }
            }
            val counted = kinds.values
            return RunMetrics(
                runId = runId,
                goal = goal,
                startedAtMs = start,
                totalMs = ((end?.atMs ?: last) - start).coerceAtLeast(0),
                ended = end != null,
                firstFeedbackMs = firstFeedback?.let { (it - start).coerceAtLeast(0) },
                modelCalls = calls,
                lightCalls = light,
                callsWithoutUsage = noUsage,
                inputTokens = input,
                outputTokens = output,
                cachedTokens = cached,
                allCalls = all?.calls,
                allHttpCalls = all?.httpCalls,
                allInputTokens = all?.inputTokens,
                allOutputTokens = all?.outputTokens,
                modelMs = modelMs,
                retryWaitMs = retryMs,
                observeMs = observe,
                actMs = act,
                uiWaitMs = top.sumOf { it.waitMs },
                settleMs = parts.settleMs,
                typeMs = parts.typeMs,
                paceMs = parts.paceMs,
                readMs = parts.readMs,
                shotMs = parts.shotMs,
                ocrMs = parts.ocrMs,
                gestureMs = parts.gestureMs,
                observeCalls = counted.count { it == OBSERVE },
                actCalls = counted.count { it == ACT },
                steps = steps,
                outcome = end?.outcome ?: UNFINISHED,
                failKind = end?.kind,
                judged = judged,
                cost = all?.cost,
            )
        }
    }

    companion object {
        const val UNFINISHED = "unfinished"
        const val GOAL_MAX = 80
        private const val OBSERVE = "observe"
        private const val ACT = "act"
        private const val ROLE_LIGHT = "light"
        /** Sub-steps wrapped inside an outer call: one step of a batch of actions, one action of a page script. */
        private val NESTED = setOf("batch", "script")
        private val SUCCESS = setOf("succeeded", "unverified")
        private val NOT_DONE = setOf("partial", "not_possible")

        /** The summary of one run; null when there is no start event. */
        fun of(events: List<RunEvent>, runId: String = ""): RunMetrics? = Builder(runId).apply { events.forEach(::add) }.build()
    }
}

/**
 * Aggregate over multiple runs ([of]): success rate, median duration and first feedback, average round trips and tokens, and where the time went (each part's sum as a share of the total duration sum).
 * The first feedback median is taken only over runs that have this figure; null when no run has it.
 */
data class RunStats(
    val runs: Int,
    val succeeded: Int,
    val medianTotalMs: Long,
    val medianFirstFeedbackMs: Long?,
    val avgModelCalls: Double,
    val avgTokens: Double,
    val totalMs: Long,
    val modelMs: Long,
    val observeMs: Long,
    val actMs: Long,
    val otherMs: Long,
) {
    val successRate: Double get() = if (runs == 0) 0.0 else succeeded.toDouble() / runs

    companion object {
        fun of(runs: List<RunMetrics>): RunStats = RunStats(
            runs = runs.size,
            succeeded = runs.count { it.succeeded },
            medianTotalMs = median(runs.map { it.totalMs }) ?: 0,
            medianFirstFeedbackMs = median(runs.mapNotNull { it.firstFeedbackMs }),
            avgModelCalls = if (runs.isEmpty()) 0.0 else runs.sumOf { it.modelCalls }.toDouble() / runs.size,
            avgTokens = if (runs.isEmpty()) 0.0 else runs.sumOf { it.tokens }.toDouble() / runs.size,
            totalMs = runs.sumOf { it.totalMs },
            modelMs = runs.sumOf { it.modelMs },
            observeMs = runs.sumOf { it.observeMs },
            actMs = runs.sumOf { it.actMs },
            otherMs = runs.sumOf { it.otherMs },
        )

        /** Median; for an even count, the average of the two middle values (rounded down). Null for an empty list. */
        fun median(xs: List<Long>): Long? {
            if (xs.isEmpty()) return null
            val s = xs.sorted()
            val m = s.size / 2
            return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2
        }
    }
}
