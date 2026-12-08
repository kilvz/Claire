package com.wangzan101.mika.core.eval

import com.wangzan101.mika.core.safety.verify.Grounding

/** The facts the evaluator collected after one task run; scoring looks only at these. */
data class Observed(
    /** succeeded|unverified|failed|cancelled|confirmation|takeover|timeout|skipped */
    val outcome: String,
    val answer: String,
    /** Material picked out of the evidence ledger according to the answer, one place per read (the same set handed to the verifier at runtime, see [RunFacts.evidence]), with echoes of the Agent's own input removed. */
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
    /** 其中为节奏有意停的部分(各 ToolResult.waitMs 之和:动作前的停留、对外动作的间隔);等界面稳定的时间见 RunMetrics.settleMs。 */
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
    /** 键为 [Checks.miniappKey];评测器任务结束后在小应用库里核对的结果。 */
    val miniappHas: Map<String, Boolean> = emptyMap(),
    /** 紧挨在接管之前报告、而且那一屏上看得出来的障碍(见 [RunFacts.takeoverBarrier]);没有为 null。 */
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
     * 屏上控件文字里有没有 [text](忽略空白):整屏连起来能找到算有;
     * 也认「标题截断、预览接着写」——某个控件以 [text] 的前一截(至少 [MIN_SPLIT] 个字)结尾,后面某个控件以剩下的开头。
     * 比如荣耀笔记把正文前 16 个字当标题,列表里标题和预览之间还夹着别的文字。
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
     * 列表里只显示了 [text] 前一截的控件(按空白分开的一段或连着几段,去掉末尾省略号后是 [text] 的前缀,至少 [MIN_SPLIT] 个字、不是整串),
     * 返回它们在 [names] 里的下标,留下的越长越靠前。点进去才看得到全文(列表把标题截短、预览又被别的字占了)。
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
        is Check.AnswerContains -> c.all.all { it in o.answer }
        is Check.AnswerRegex -> Regex(c.pattern).containsMatchIn(o.answer)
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
     * The answer is grounded: the same literal rule as the verification fallback ([Grounding.check]: quotes, numbers with units, serial numbers and dates are all findable in the material, and the quotes in the basis can be located),
     * and the number of grounded items ([Grounding.Result.items]) is at least [minItems]. Numbers and text in the task's [goal] count as already known.
     * Whether a value belongs to what the answer claims (which row, which page) is not judged by code but by the verification model (in the evaluation, by looking at whether the outcome is succeeded).
     */
    internal fun grounded(answer: String, screens: List<String>, minItems: Int, goal: String = "", today: java.time.LocalDate? = null): Boolean =
        Grounding.check(goal, answer, screens, today).let { it.found != false && it.items >= minItems }
}
