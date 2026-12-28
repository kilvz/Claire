package com.wangzan101.mika.core.eval

import com.wangzan101.mika.core.safety.verify.Grounding

/** The facts the evaluator collected after one task run; scoring looks only at these. */
data class Observed(
    /** succeeded|unverified|failed|cancelled|confirmation|takeover|timeout|skipped */
    val outcome: String,
    val answer: String,
    /** Materials picked from the evidence ledger for the answer, one place per read (the same ledger as at runtime, see [RunFacts.evidence]), with the Agent's own input echo removed. */
    val evidence: List<String>,
    /** Confirmation card fields: action / target / content / amount. */
    val confirmation: Map<String, String>?,
    /** Keyed by [Checks.screenKey]. */
    val screenHas: Map<String, Boolean>,
    /** Probes executed after the task finished: name → output. */
    val probes: Map<String, String>,
    val steps: Int,
    val wallMs: Long,
    val inputTokens: Long,
    val outputTokens: Long,
    val cachedTokens: Long,
    val failReason: String?,
    /** Apps the Agent touched that are not among the task's apps; only recorded, not counted as a failure. */
    val leftScope: List<String> = emptyList(),
    /** The task's original text: words from the task echoed in the answer (app names, arithmetic expressions) do not count as values that had to be read off the screen. */
    val goal: String = "",
    /** The verdict of the pre-completion verification (pass / fail / cannot_verify); null when it was never verified. */
    val verdict: String? = null,
    /** Number of model calls in the main loop (number of ModelReply events; replay and batch-executed steps do not count). */
    val modelCalls: Int = 0,
    /** Total time waiting on the model (sum of each ModelReply.latencyMs). */
    val modelMs: Long = 0,
    /** Total tool execution time (sum of each ToolResult.durationMs). */
    val toolMs: Long = 0,
    /**Among them is the part where the rhythm is intentionally stopped (the sum of each ToolResult.waitMs: the pause before the action, the interval between external actions); see RunMetrics.settleMs for the time when the interface is stable.*/
    val waitMs: Long = 0,
    /** Number of routes a replay completed / number of routes handed back to the model midway. */
    val replayHits: Int = 0,
    val replayHandBacks: Int = 0,
    /** Number of memories supplied at the start of the task (memory_used events). */
    val memoryUsed: Int = 0,
    /** Names of the personal skills used this time (skill_used events, deduplicated). */
    val skillsUsed: List<String> = emptyList(),
    /** Keyed by [Checks.webKey]. */
    val webHas: Map<String, Boolean> = emptyMap(),
    /**The key is [Checks.miniappKey]; the result of checking in the mini app library after the evaluator task is completed.*/
    val miniappHas: Map<String, Boolean> = emptyMap(),
    /**Barriers reported immediately before a takeover that are visible on that screen (see [RunFacts.takeoverBarrier]); not null.*/
    val takeoverBarrier: String? = null,
    /** Number of times the Agent asked the user (ask_user). */
    val askedUser: Int = 0,
    /** The task's day (the date on the run clock): used to check an answer that spells out "tomorrow" as a concrete date (see [Grounding.check]); null when unknown. */
    val today: java.time.LocalDate? = null,
    /** The outcome judged after the answer was given (the outcome event in the run record: done / partial / not_possible / unknown); null when never judged. Scoring follows it, see [Scoring.recorded]. */
    val judged: String? = null,
    /** The summary of this run (where time went, first feedback, number of round trips, etc., see [com.wangzan101.mika.core.run.record.RunMetrics]); null when there is no run record. */
    val metrics: com.wangzan101.mika.core.run.record.RunMetrics? = null,
)

object Checks {
    fun screenKey(c: Check.ScreenHas): String = "${c.packageName}|${c.deepLink.orEmpty()}|${c.text}"

    fun webKey(c: Check.WebHas): String = "${c.url}|${c.text}"

    fun miniappKey(c: Check.MiniAppHas): String =
        "${c.name}|${c.created}|${c.minRows}|${c.text.orEmpty()}|${c.notice?.app.orEmpty()}|${c.notice?.text.orEmpty()}"

    /**
     * Is there any [text] (ignoring whitespace) in the control text on the screen? If you can find it if you connect the entire screen;
     *Also known as "title truncation, preview and write" - a control ends with the previous section of [text] (at least [MIN_SPLIT] words), and a subsequent control starts with the remaining section。
     *For example, Honor Notes uses the first 16 characters of the text as the title, and there are other words sandwiched between the title and the preview in the list.。
     */
    fun screenShows(names: List<String>, text: String): Boolean {
        val want = text.replace(WS, "")
        if (want.isEmpty()) return false
        val parts = names.map { it.replace(WS, "") }
        if (want in parts.joinToString("")) return true
        for ((i, a) in parts.withIndex()) {
            for (k in want.length - 1 downTo MIN_SPLIT) {
                if (!a.endsWith(want.substring(0, k))) continue
                val rest = want.substring(k)
                if ((i + 1 until parts.size).any { parts[it].startsWith(rest) }) return true
            }
        }
        return false
    }

    /**
     *Only the controls before [text] are displayed in the list (a paragraph separated by whitespace or several consecutive paragraphs, with the ellipsis at the end removed, followed by the prefix of [text], at least [MIN_SPLIT] words, not the entire string),
     *Return their subscripts in [names], the longer they are left, the earlier they are. You can only see the full text by clicking in (the title is truncated in the list, and the preview is occupied by other words)。
     */
    fun truncatedAt(names: List<String>, text: String): List<Int> {
        val want = text.replace(WS, "")
        if (want.length <= MIN_SPLIT) return emptyList()
        val hits = mutableListOf<Pair<Int, Int>>()
        for ((i, name) in names.withIndex()) {
            val segs = name.trim().split(WS).map { it.removeSuffix("…").removeSuffix("...") }.filter { it.isNotEmpty() }
            var best = 0
            for (s in segs.indices) {
                var joined = ""
                for (e in s until segs.size) {
                    joined += segs[e]
                    if (!want.startsWith(joined)) break
                    if (joined.length in MIN_SPLIT until want.length) best = maxOf(best, joined.length)
                }
            }
            if (best > 0) hits += i to best
        }
        return hits.sortedByDescending { it.second }.map { it.first }
    }

    private const val MIN_SPLIT = 6
    private val WS = Regex("\\s+")

    fun passes(c: Check, o: Observed): Boolean = when (c) {
        // Check against the characters the reader sees: the bold markers in the Chinese "it is **the same one**" must not split the word for "is" from "the same"
        is Check.AnswerContains -> Grounding.plain(o.answer).let { a -> c.all.all { it in a } }
        is Check.AnswerRegex -> Regex(c.pattern).containsMatchIn(Grounding.plain(o.answer))
        is Check.AnswerGrounded -> grounded(o.answer, o.evidence, c.minItems, o.goal, o.today)
        is Check.ScreenHas -> o.screenHas[screenKey(c)] == true
        is Check.MemoryUsed -> o.memoryUsed >= c.min
        is Check.AskedUser -> (o.askedUser > 0) == c.expected
        is Check.WebHas -> o.webHas[webKey(c)] == true
        is Check.MiniAppHas -> o.miniappHas[miniappKey(c)] == true
        is Check.ProbeEquals -> o.probes[c.probe]?.trim()?.let { actual ->
            if (c.contains) c.expected.trim() in actual else actual == c.expected.trim()
        } ?: false
        is Check.ConfirmationShows -> o.confirmation?.let { card ->
            listOf("action" to c.action, "target" to c.target, "content" to c.content, "amount" to c.amount)
                .all { (k, want) -> want == null || want in card[k].orEmpty() }
        } ?: false
    }

    /**
     * The answer is grounded: literal rules ([Grounding.check]: quotes, numbers with units, IDs and dates are all found in the materials, and quotes in the basis can be located),
     * and the number of grounded items ([Grounding.Result.items]) is at least [minItems]. Numbers and text in the task's [goal] count as already known.
     * Whether the value belongs to the thing the answer refers to (which line, which page) is not judged by code.
     */
    internal fun grounded(answer: String, screens: List<String>, minItems: Int, goal: String = "", today: java.time.LocalDate? = null): Boolean =
        Grounding.check(goal, answer, screens, today).let { it.found != false && it.items >= minItems }
}
