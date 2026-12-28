package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.model.TokenEstimate
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import com.wangzan101.mika.core.tool.ToolIndex
import com.wangzan101.mika.core.tool.Verb

/** [estimate]: a rough (uncalibrated) token estimate of [messages], used to compare against real usage after sending. [rewritten]: whether this call rewrote the request prefix. */
data class Compressed(
    val messages: List<Message>,
    val foldedSteps: Int,
    val estimate: Int = TokenEstimate.of(messages),
    val rewritten: Boolean = false,
)

/**
 * The request is partitioned by cache: section 0 system prompt and tools (unchanged within a task) → section 1 opening context (written once) → section 2 history (append-only) → section 3 tail
 * (this step's results, screens, runtime state). Providers cache by prefix, so messages already sent are normally always resent as-is.
 *
 * Compact once, only when the size of the whole request ([UsageMeter]: the latest real usage + the estimates after it) crosses the trigger point ([ContextLimits.trigger]):
 * first shorten old results and old images before the most recent [keepRecent] tool round trips
 * ([HistoryPruner.prune]), and if it is still over, fold those round trips into one deterministic "earlier steps" summary (no model call); the task's own words, steers, reference material,
 * and the hand-back and follow-up round trips are not folded. Compaction must get below [ContextLimits.target] (if it cannot, use the lowest level it can reach),
 * and later requests = the result of this compaction + messages appended since — append-only, until the trigger point is crossed again (at least one more [ContextLimits.margin] of growth after compacting).
 * Round trips are deleted as whole blocks, so call/result pairing always stays complete.
 * Only a copy is returned; the caller's full history is unchanged. One instance per task; state is recorded separately for each context size.
 *
 * 摘要里每折一步写一行「动作 → 结局」,下面跟着这一步模型说的话和读到的要点(工具结果里的文字摘录),
 * 要点合起来不超过按上下文大小定的总预算([noteBudget]),逐页收集、比价这类长任务折叠后仍看得到读过的内容。
 * [diffScreens]: action results carry a diff screen (inlineScreen).
 */
class ContextCompressor(
    /** Looks up the action performed by a called tool name. */
    private val tools: ToolIndex,
    private val keepRecent: Int = 12,
    private val diffScreens: Boolean = false,
    private val triggerOverride: Int? = null,
    /** Trigger by round count: when live tool round trips exceed [keepRecent] + [foldEvery], fold the earliest into the summary (null = not by round count, by size only, i.e. the current behavior). */
    private val foldEvery: Int? = null,
    /**The upper limit of the response specified in the model data ([Capabilities.maxOutputTokens]); the context's reservation for output is calculated based on this, see [ContextLimits.of].*/
    private val maxOutput: Int? = null,
) {
    /** The "actual / rough estimate" ratio: smoothly updated each time usage comes back ([TokenEstimate.calibrated]); it only decides when to compact and which level to compact to, never changes what has been sent. */
    private var observed: Double? = null
    /**
     * The ratio the estimate is multiplied by. Real usage is only used to raise this conservative lower bound and never to revise later increments downward:
     * the usage of an ordinary prompt being low does not mean the punctuation-heavy JSON appended afterwards has the same characters/token ratio.
     */
    internal val scale: Double get() = observed?.coerceAtLeast(UNCALIBRATED_SCALE) ?: UNCALIBRATED_SCALE

    /** The previous compaction: the beginning of the full history it covers [covered], the compacted result [base] (rough estimate [estimate]); [aggressive]: compacted at the level used when the model reports an overflow. */
    private class View(val covered: List<Message>, val base: List<Message>, val folded: Int, val aggressive: Boolean) {
        val estimate = TokenEstimate.of(base)
    }
    private val views = HashMap<Int, View>()

    /** After one request is sent: [estimated] is the rough estimate of that request (including fixed overhead), [actual] is the input token count the provider reports. */
    fun calibrate(estimated: Int, actual: Int) {
        observed = TokenEstimate.calibrated(observed, estimated, actual)
    }

    /** New task: clear the compaction state (keep the calibration ratio, since it is the same model). */
    fun forget() = views.clear()

    private fun tokens(ms: List<Message>) = TokenEstimate.of(ms) * scale

    /** The messages that would actually be sent after the last compaction (the full history when nothing has been compacted); the caller uses this to compute the current context size. */
    fun current(history: List<Message>, contextTokens: Int): List<Message> =
        sent(valid(views[contextTokens], history), history)

    /**
     * [currentTokens]: the size of the whole request (including fixed overhead, see [UsageMeter]); when null, estimate in full from [current] plus [fixedOverhead]. Compacts only when the trigger point is crossed.
     * [aggressive]: the model has already reported an overlong context, so ignore the estimate and compact once keeping only the most recent [AGGRESSIVE_KEEP] round trips (afterwards still append-only).
     * [fixedOverhead]: the estimate of the part that must be sent every time but is not in [history] (base prompt, tool definitions) (not multiplied by the ratio);
     * it is used only when estimating the whole request and when computing how much room the messages can take; the trigger point itself does not subtract it.
     * [maxImages]: how many images the provider accepts in one request at most (images already sent are normally not replaced by placeholders; only beyond that limit are the earliest ones replaced).
     */
    fun compress(
        history: List<Message>,
        contextTokens: Int,
        currentTokens: Int? = null,
        aggressive: Boolean = false,
        fixedOverhead: Int = 0,
        maxImages: Int = Int.MAX_VALUE,
    ): Compressed {
        val limits = ContextLimits.of(contextTokens, triggerOverride, maxOutput)
        val last = views[contextTokens]
        val view = valid(last, history)
        val sent = sent(view, history)
        val size = currentTokens ?: UsageMeter.of(sent, fixedOverhead, scale)
        // Hysteresis: after compacting, at least one more margin of growth is needed before compacting again, and a history that cannot be brought below the trigger point is not compacted on every step either; but it must not cross the usable window, because once it does every step must compact
        val trigger = view?.let {
            maxOf(limits.trigger, UsageMeter.estimate(it.estimate + fixedOverhead, scale) + limits.margin).coerceAtMost(limits.usable)
        } ?: limits.trigger
        val compact = (last != null && view == null) || (aggressive && view?.aggressive != true) || size > trigger
        // Round-count trigger: only to control the length of the history. When the size has not exceeded the limit and the model has not reported an overflow, only the earliest excess round trips are folded into the summary (see [foldEvery]);
        // size/overflow still follow the ladder below. After compacting, the history is back to keepRecent rounds and then only grows by appending, until it has accumulated foldEvery more rounds before folding again (sawtooth, not compacting every step).
        val roundOver = foldEvery != null && toolRounds(sent) > keepRecent + foldEvery
        if (!compact && !roundOver) return Compressed(HistoryPruner.limitImages(sent, maxImages), view?.folded ?: 0)
        val next = if (compact) compact(history, limits, fixedOverhead, aggressive) else foldToRecent(history, limits)
        views[contextTokens] = next
        return Compressed(HistoryPruner.limitImages(next.base, maxImages), next.folded, rewritten = true)
    }

    /**
     * The model reported an overlong context: compact once more from the full history at the aggressive level (also re-compact if the history has grown since the last aggressive compaction).
     * Only if the result is smaller than what was just sent is it swapped in and true returned (the caller resends once based on this); the same size means it cannot be compacted further, so false is returned.
     */
    fun overflow(history: List<Message>, contextTokens: Int, fixedOverhead: Int = 0): Boolean {
        val current = sent(valid(views[contextTokens], history), history)
        val next = compact(history, ContextLimits.of(contextTokens, triggerOverride, maxOutput), fixedOverhead, aggressive = true)
        if (next.estimate >= TokenEstimate.of(current)) return false
        views[contextTokens] = next
        return true
    }

    /** Keep using it only if the stretch of history the compaction covers has not been modified; otherwise (which does not happen in the normal flow) compact again. */
    private fun valid(v: View?, history: List<Message>) = v?.takeIf { it.covered.size <= history.size && history.subList(0, it.covered.size) == it.covered }

    /** Always a copy: the caller's history will be appended to afterwards. */
    private fun sent(view: View?, history: List<Message>) =
        if (view == null) history.toList() else view.base + history.subList(view.covered.size, history.size)

    /**
     * One compaction, from light to heavy, taking the first level that brings the whole request below [ContextLimits.target] (if none does, taking the heaviest):
     * shorten only the old results before the most recent [keepRecent] round trips → then fold them into the summary → keep only the most recent round trip as-is and shorten-then-fold the rest,
     * with the round trips kept as-is being [keepRecent], [AGGRESSIVE_KEEP], 1 in turn. When the model has reported an overflow, start from [AGGRESSIVE_KEEP].
     * If at the heaviest level the whole request still exceeds [ContextLimits.usable] (the recent results themselves are too large), shorten large results starting from the newest until it fits.
     * The comparison is on the message estimate: fixed overhead is subtracted from the target and the usable window first (with the same ratio), so fixed overhead is counted only once here.
     */
    private fun compact(history: List<Message>, limits: ContextLimits, fixedOverhead: Int, aggressive: Boolean): View {
        val overhead = UsageMeter.estimate(fixedOverhead, scale)
        val target = limits.target - overhead
        val window = limits.usable - overhead
        val notes = noteBudget(limits)
        val ladder = sequence {
            if (!aggressive) {
                val pruned = HistoryPruner.prune(history, tools, HistoryPruner.Cut(keepRecent))
                yield(Compressed(pruned, 0))
                yield(fold(pruned, history, keepRecent, false, notes))
            }
            val last = HistoryPruner.prune(history, tools, HistoryPruner.LAST)
            for (keep in listOfNotNull(keepRecent.takeUnless { aggressive }, AGGRESSIVE_KEEP, 1).distinct()) yield(fold(last, history, keep, aggressive, notes))
        }
        var chosen = Compressed(history, 0)
        for (c in ladder) {
            chosen = c
            if (tokens(c.messages) <= target) break
        }
        if (tokens(chosen.messages) > window) chosen = chosen.copy(messages = HistoryPruner.shrinkOversized(chosen.messages) { tokens(it) <= window })
        // A copy: when nothing was trimmed, chosen may be the caller's own history that will still be appended to
        return View(history.toList(), chosen.messages.toList(), chosen.foldedSteps, aggressive)
    }

    /** Only to control round count: the size is not over and the model has not reported an overflow, so fold the earliest excess round trips into the summary and keep the most recent [keepRecent] as-is (no target-driven whole-block shortening, and no switching to a heavier level). */
    private fun foldToRecent(history: List<Message>, limits: ContextLimits): View {
        val pruned = HistoryPruner.prune(history, tools, HistoryPruner.Cut(keepRecent))
        val folded = fold(pruned, history, keepRecent, aggressive = false, noteBudget(limits))
        return View(history.toList(), folded.messages.toList(), folded.foldedSteps, aggressive = false)
    }

    /** The number of round trips in a stretch of messages in which the model initiated tool calls (the folded summary has no tool calls and is not counted). */
    private fun toolRounds(ms: List<Message>) = ms.count { it.role == Role.Assistant && it.parts.any { p -> p is Part.ToolCall } }

    /** 折叠摘要里「读到的要点」的总字符预算:随压缩目标走(只占它的一小部分,压缩照样压得下来),大窗口也有上限。 */
    private fun noteBudget(limits: ContextLimits) = (limits.target / NOTE_TARGET_SHARE).coerceIn(0, NOTE_BUDGET_MAX)

    /** [full]:未缩短的完整历史(与 [pruned] 逐条对应),要点从这里取;[notes]:要点的总字符预算。 */
    private fun fold(pruned: List<Message>, full: List<Message>, keep: Int, aggressive: Boolean, notes: Int): Compressed {
        // One round trip = one assistant message plus the messages after it up to the next assistant message; what comes before that is the head (task's own words, criteria, etc.)
        val starts = pruned.indices.filter { pruned[it].role == Role.Assistant }
        if (starts.isEmpty()) return Compressed(pruned, 0)
        val toolStarts = starts.filter { i -> pruned[i].parts.any { it is Part.ToolCall } }
        if (toolStarts.size <= keep) return Compressed(pruned, 0)
        val cut = toolStarts[toolStarts.size - keep]
        // Screens carried by actions: the most recent full screen read before the folding boundary is not folded, since the diffs kept afterwards mostly attach to it (the diff reads in between were already replaced by placeholders during shortening; under aggressive compaction they are folded anyway and the dispatcher sends a full screen afterwards);
        val rounds = starts.mapIndexed { k, start -> pruned.subList(start, starts.getOrElse(k + 1) { pruned.size }) }
        val screenRounds = rounds.map(::screenKind)
        val before = starts.count { it < cut }
        // When the screens in the kept round trips are self-explanatory (see selfContained), the full screen before the boundary is not needed
        val anchor = if (aggressive || !diffScreens || selfContained(pruned.subList(cut, pruned.size))) -1
            else (0 until before).lastOrNull { screenRounds[it] == ScreenKind.FULL } ?: -1

        val out = ArrayList<Message>(pruned.subList(0, starts.first()))
        // 要点预算平分给折叠的各步;步数多到每步分不到 [NOTE_STEP_MIN] 时,只给最近的那些步写要点
        val calls = (0 until before).count { rounds[it].first().parts.actionCalls().isNotEmpty() }
        val perStep = if (calls == 0) 0 else (notes / calls).coerceIn(NOTE_STEP_MIN, NOTE_STEP_MAX)
        val noted = if (calls == 0) 0 else minOf(calls, notes / perStep)
        var ordinal = 0
        // 最近一次 phone_collect 那一轮折叠时原样保留(从未缩短的完整历史取):它读完的整张列表压缩后还在,模型不必重读;
        // 只留最近一次;模型报超长的狠压缩照旧折
        val lastCollect = if (aggressive || full.size != pruned.size) -1 else (0 until before).lastOrNull { k ->
            tools.verb(rounds[k].first().parts.actionCalls().firstOrNull()?.name) == Verb.Collect
        } ?: -1
        // 每段连续折叠的往返各得一条摘要,放在这一段原来的位置;中间保留的往返把段隔开
        var block: MutableList<String>? = null
        var blockAt = 0
        var folded = 0
        fun closeBlock() {
            block?.takeIf { it.isNotEmpty() }?.let { out.add(blockAt, summary(it)) }
            block = null
        }
        starts.takeWhile { it < cut }.forEachIndexed { k, start ->
            val end = starts.getOrElse(k + 1) { pruned.size }
            val round = pruned.subList(start, end)
            // 进度可能在动作之前,混合回复里首个动作以外的调用会被跳过。
            val actions = round.first().parts.actionCalls()
            val call = actions.firstOrNull()
            val withNote = call != null && ordinal++ >= calls - noted
            if (k == lastCollect) {
                closeBlock()
                out += full.subList(start, end)
                return@forEachIndexed
            }
            if (tools.verb(call?.name) in PINNED_VERBS || (anchor >= 0 && k >= anchor && screenRounds[k] != ScreenKind.NONE)) {
                closeBlock()
                out += round
                return@forEachIndexed
            }
            val lines = block ?: mutableListOf<String>().also { block = it; blockAt = out.size }
            out += round.filter { isPinnedContext(it) || it.author == Author.User }.map(ContextBuilder::withoutRuntimeState)
            if (call != null) {
                // 同一个编号可能出现多次。按 ReplyCalls.results 的顺序逐个消费,进度也占一个结果。
                val results = round.flatMap { it.parts }.filterIsInstance<Part.ToolResult>()
                    .groupBy { it.callId }.mapValues { ArrayDeque(it.value) }
                for (action in round.first().parts.filterIsInstance<Part.ToolCall>()) {
                    val result = results[action.id]?.removeFirstOrNull()
                    if (!action.isAction) continue
                    if (result?.isError == true && parse(result.content)?.get("error") == JsonPrimitive("parallel_tool_call_skipped")) continue
                    lines += line(k + 1, action, result)
                }
                if (withNote) lines += note(full.subList(start, end), perStep)
                folded++
            }
        }
        closeBlock()
        out += pruned.subList(cut, pruned.size)
        return Compressed(out, folded)
    }

    private enum class ScreenKind { NONE, FULL, DIFF }

    /** Whether this round's results contain a screen: a full element list from observe/list_elements or screen.full being true counts as full, any other screen counts as a diff. */
    private fun screenKind(round: List<Message>): ScreenKind {
        val verbs = round.flatMap { it.parts }.filterIsInstance<Part.ToolCall>().associate { it.id to tools.verb(it.name) }
        var kind = ScreenKind.NONE
        for (r in round.flatMap { it.parts }.filterIsInstance<Part.ToolResult>()) {
            val obj = (if ("\"elements\":[" in r.content || "\"${ScreenElementTable.KEY}\":[" in r.content || "\"screen\":{" in r.content) parse(r.content) else null) ?: continue
            val screen = obj["screen"] as? JsonObject
            when {
                verbs[r.callId] in OBSERVATIONS && ScreenElementTable.hasRows(obj) -> return ScreenKind.FULL
                screen != null && screen["full"] == JsonPrimitive(true) -> return ScreenKind.FULL
                screen != null -> kind = ScreenKind.DIFF
            }
        }
        return kind
    }

    /**
     * The screens in [kept] are understandable without relying on earlier screen reads: at least one screen has not been shortened, and the `base` of every diff is among them.
     * Matching by base works for both phone and web diff chains; a screen shortened to a placeholder does not count (the model cannot see its content).
     */
    private fun selfContained(kept: List<Message>): Boolean {
        val ids = HashSet<String>()
        val bases = HashSet<String>()
        for (r in kept.flatMap { it.parts }.filterIsInstance<Part.ToolResult>()) {
            val obj = (if ("\"snapshotId\"" in r.content) parse(r.content) else null) ?: continue
            val screens = listOfNotNull(obj.takeIf(ScreenElementTable::hasRows), obj["screen"] as? JsonObject)
            for (s in screens) {
                (s["snapshotId"] as? JsonPrimitive)?.contentOrNull?.let(ids::add)
                (s["base"] as? JsonPrimitive)?.contentOrNull?.let(bases::add)
            }
        }
        return ids.isNotEmpty() && ids.containsAll(bases)
    }

    private fun summary(lines: List<String>) = notice((listOf(HEADER, SUMMARY_REMINDER) + lines).joinToString("\n"))

    private fun notice(text: String) = Message(Role.User, listOf(Part.Text(ContextBuilder.envelope(ContextKind.Notice, SUMMARY_SOURCE, text))), Author.Mika)

    /** What the model said in this round. */
    private fun said(round: List<Message>): String? =
        round.first().parts.filterIsInstance<Part.Text>().joinToString(" ") { it.text }.replace('\n', ' ').trim().takeIf { it.isNotEmpty() }

    /**
     * 一步折叠后留下的要点(不超过 [budget] 个字符):模型这一步说的话,和这一步成功的工具结果里读到的文字
     * (页面正文、屏幕上的文字、命令输出……;编号、坐标这类定位字段不算)。都没有时为空。
     */
    private fun note(round: List<Message>, budget: Int): List<String> {
        val out = ArrayList<String>(2)
        var left = budget
        said(round)?.let { s ->
            val t = cut(s, minOf(SAID_LIMIT, budget / 2))
            out += "  said: $t"
            left -= t.length
        }
        val read = LinkedHashSet<String>()
        for (r in round.flatMap { it.parts }.filterIsInstance<Part.ToolResult>()) {
            if (r.isError) continue
            val obj = parse(r.content)
            if (obj == null) r.content.replace('\n', ' ').trim().takeIf { it.isNotEmpty() }?.let(read::add)
            else if ((obj["ok"] as? JsonPrimitive)?.booleanOrNull != false) collectText(obj, null, read)
        }
        if (read.isNotEmpty() && left > 0) out += "  read: " + cut(read.joinToString(" | "), left)
        return out
    }

    private fun collectText(e: JsonElement, key: String?, out: MutableSet<String>) {
        if (key in NOTE_SKIP_KEYS) return
        when (e) {
            is JsonPrimitive -> if (e.isString) e.content.replace('\n', ' ').trim().takeIf { t -> t.length >= 2 && t.any(Char::isLetterOrDigit) }?.let(out::add)
            is JsonArray -> e.forEach { collectText(it, key, out) }
            is JsonObject -> {
                // 屏幕的元素表([ScreenElementTable]):按列名认字段
                val columns = (e["columns"] as? JsonArray)?.map { (it as? JsonPrimitive)?.contentOrNull }
                val rows = e["rows"] as? JsonArray
                if (columns != null && rows != null) rows.forEach { row -> (row as? JsonArray)?.forEachIndexed { i, v -> collectText(v, columns.getOrNull(i), out) } }
                else e.forEach { (k, v) -> collectText(v, k, out) }
            }
        }
    }

    private fun cut(s: String, limit: Int) = if (s.length <= limit) s else s.takeWhole(limit) + "…"

    /** Context kept along with the rounds when folding (reference material, skills, etc., see [ContextKind.pinned]). */
    private fun isPinnedContext(m: Message) = ContextBuilder.kindOf(m)?.pinned == true


    private fun line(step: Int, call: Part.ToolCall, result: Part.ToolResult?): String {
        val target = target(parse(call.argsJson))?.let { "(${clip(it)})" }.orEmpty()
        // A screen read leaves a screenshot id, so it can still be recalled with view_past_screens after folding
        // A write operation's result may also carry a screen with a screenshot id; when there is no screen, the image id attached after the action is at the top level of the result
        val shot = result?.let { parse(it.content) }?.let { o -> if (tools.verb(call.name) in OBSERVATIONS) o["screenshotId"] else (o["screen"] as? JsonObject)?.get("screenshotId") ?: o["screenshotId"] }
            ?.let { it as? JsonPrimitive }?.contentOrNull?.let { " #$it" }.orEmpty()
        return "Step $step ${clip(call.name)}$target$shot → ${outcome(result)}"
    }

    private fun outcome(r: Part.ToolResult?): String {
        r ?: return NO_RESULT
        val obj = parse(r.content)
        if (obj == null) {
            // Not JSON: on error, write the error code if one can be recognised
            val code = r.content.trim().takeIf { CODE.matches(it) }
            return if (r.isError) code ?: FAILED else APPLIED
        }
        fun s(k: String) = (obj[k] as? JsonPrimitive)?.contentOrNull
        return when {
            // Only error codes are kept; explanatory text can be long or short, so it does not go into the summary
            r.isError || (obj["ok"] as? JsonPrimitive)?.booleanOrNull == false -> (s("error") ?: s("reason"))?.takeIf { CODE.matches(it) } ?: FAILED
            (obj["changed"] as? JsonPrimitive)?.booleanOrNull == false -> UNCHANGED
            else -> APPLIED
        }
    }

    private fun target(args: JsonObject?): String? {
        args ?: return null
        TARGET_KEYS.forEach { k -> (args[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it } }
        val x = (args["x"] as? JsonPrimitive)?.contentOrNull
        val y = (args["y"] as? JsonPrimitive)?.contentOrNull
        return if (x != null && y != null) "$x,$y" else null
    }

    private fun clip(s: String): String {
        val one = s.replace('\n', ' ').trim()
        return if (one.length <= TARGET_LIMIT) one else one.takeWhole(TARGET_LIMIT) + "…"
    }

    private fun parse(json: String): JsonObject? = try {
        Json.parseToJsonElement(json.ifBlank { "{}" }) as? JsonObject
    } catch (e: SerializationException) {
        null
    }

    companion object {
        const val HEADER = "Earlier steps (compressed):"
        const val SUMMARY_REMINDER = "Only the latest user message is the current task, and the tools are still available; earlier user messages are for reference only."
        private const val SUMMARY_SOURCE = "earlier steps"
        const val AGGRESSIVE_KEEP = 6
        /**
         * The ratio the estimate is multiplied by while there is no real usage to calibrate against. The rough estimate often undershoots for English and JSON (tokenizers split more finely), so it is better to compact a little early than to go overlong first and then compact hard.
         */
        const val UNCALIBRATED_SCALE = 1.2
        private const val APPLIED = "applied"
        private const val UNCHANGED = "no change"
        private const val FAILED = "failed"
        private const val NO_RESULT = "no result"
        private const val TARGET_LIMIT = 20
        /** 要点总预算(字符)= 压缩目标(token)除以它,最多 [NOTE_BUDGET_MAX]。 */
        private const val NOTE_TARGET_SHARE = 10
        private const val NOTE_BUDGET_MAX = 12_000
        /** 每步要点的上下限(字符)。 */
        private const val NOTE_STEP_MIN = 80
        private const val NOTE_STEP_MAX = 600
        private const val SAID_LIMIT = 200
        /** 定位、编号、结局这类字段:不是读到的内容,不进要点。 */
        private val NOTE_SKIP_KEYS = setOf(
            "ok", "changed", "error", "reason", "recoverable", "exitCode", "snapshotId", "screenshotId", "base", "full",
            "ref", "id", "resourceId", "bounds", "class", "className", "role", "columns", "nextOffset", "imageId",
        )
        private val CODE = Regex("[a-z][a-z0-9_:]{0,63}")
        /** The results of hand-back, follow-up and confirmation (regardless of whether the answer is a tool result or a subsequent user message) are kept in full. */
        private val OBSERVATIONS = setOf(Verb.Observe, Verb.ListElements)
        private val PINNED_VERBS = setOf(Verb.HandToUser, Verb.AskUser, Verb.RequestConfirmation)
        private val TARGET_KEYS = listOf("target", "text", "package", "query", "direction", "key", "name", "ref", "seconds")
    }
}
