package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.TokenEstimate
import com.wangzan101.mika.core.run.trace.RunTrace
import com.wangzan101.mika.core.action.ConfirmDecision
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.ModelNeed
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.SingleToolCall
import com.wangzan101.mika.core.model.StreamingChatModel
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.model.Usage
import com.wangzan101.mika.core.run.record.Redactor
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.tool.ToolDispatcher
import com.wangzan101.mika.core.tool.parseArgs
import kotlinx.coroutines.CancellationException
import com.wangzan101.mika.core.model.usage.ConversationMeter
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * One model call: history is append-only; compaction runs once when the estimate crosses the trigger ([ContextCompressor], full history untouched); transient primary-model failures retry per [retry]; when the context is too long, compact harder and send again;
 * with a [router], work is split between the large and light models (a light-model error is not retried; this step asks the primary model instead). [reset] at the start of each task.
 *
 * Both the primary and light models may be model groups ([ModelPool]): a call picks one member by member capability
 * and policy, and on failure moves to the next per [FailoverPolicy]; each member has its own compaction state and
 * usage anchor, and on a member switch [viewFor] strips other models' private data.
 */
internal class ModelCaller(
    private val model: ChatModel,
    private val tools: ToolDispatcher,
    private val router: ModelRouter?,
    private val retry: RetryPolicy,
    private val emit: (RunEvent) -> Unit,
    private val now: () -> Long,
    private val autonomous: Boolean = false,
    private val trace: RunTrace? = null,
    /** Fallbacks for the primary model (item 3): when the primary model fails this step and [Failover] says to switch, they take over in order; none by default, behavior as before. */
    private val fallbacks: List<ChatModel> = emptyList(),
) {
    /**
     * Whether this request allows parallel tool calls is decided by the tools sent this time: if any tool acts on the screen (phone, web), keep one call per turn —
     * the main loop executes only the first screen action per turn and returns parallel_tool_call_skipped for the rest; if allowed, the model writes several actions at once, wasting them while thinking they ran;
     * only allow it when there are no screen tools and there are parallel-safe read-only tools, so the model can look things up and read files concurrently in one turn.
     */
    internal fun parallelToolCalls(specs: List<ToolSpec>): Boolean =
        specs.none { tools.surfaceOf(it.name) != null } && specs.any { tools.parallelSafe(it.name) }

    /** One compaction state per model: its own context and its own sent history, so a light-model compaction does not disturb the primary model's request prefix. */
    private val compressors = java.util.IdentityHashMap<ChatModel, ContextCompressor>()
    private fun compressorFor(m: ChatModel) =
        compressors.getOrPut(m) { ContextCompressor(tools.index,
            diffScreens = tools.inlineScreen, triggerOverride = m.capabilities.compactionTriggerTokens,
            foldEvery = m.capabilities.compactionEveryRounds, maxOutput = m.capabilities.maxOutputTokens) }
    private val compactions = java.util.IdentityHashMap<ChatModel, CompactionState>()
    /** Time already spent waiting for retries in this task (against [RetryPolicy.taskWaitBudgetMs]). */
    private var taskRetryWaitMs = 0L

    /** Primary model chain: [model] plus fallbacks. Once switched over, the rest of this task uses it (same idea as disabling the light model); [reset] returns to the primary. */
    private val chain: List<ChatModel> = listOf(model) + fallbacks
    private var chainIndex = 0

    /** The primary model's original error in this task, and the first error each chain model hit (used for the message when the whole chain fails, MK-1 batch 2); [reset] clears them. */
    private var headError: ModelError? = null
    private val trialLog = ArrayList<Pair<Int, ModelError>>()
    /** Chain indices skipped in this task due to rate-limit cooldown and not yet asked again ([ModelRetry.skipCooling]); [reset] clears it. */
    private val skippedCooling = ArrayList<Int>()

    /** Model actually used by the most recent primary-model call: the fallback after a switch; [routed] records against it. */
    var lastMainUsed: ChatModel = model
        private set

    /** This task's system prompt: assembled at start from the same tool list sent to the model ([SystemPrompt.assemble]), unchanged within the task. */
    var systemPrompt: String = ""

    /** Plugin prompt hook: the assembled system prompt passes through it before being sent to the model; when null it is sent as-is. */
    var promptTransform: (suspend (String) -> String)? = null

    /** Time the most recent call spent before its successful request (failed requests, backoff, member switches); measured from the first request actually sent. */
    var lastRetryWaitMs = 0L
        private set

    /** Which model produced each reply already in history (by message identity); used on model switches to strip other models' private data. Unrecorded replies (those in history before the task started) count as the primary model's. */
    private val producers = java.util.IdentityHashMap<Message, ChatModel>()

    /** Replies with real usage (by message identity) and the model that produced them, as anchors for measuring request size ([UsageMeter]); cleared after compaction rewrites the prefix. */
    private val anchors = java.util.IdentityHashMap<Message, Pair<ChatModel, UsageMeter.Anchor>>()
    /** Estimated fixed overhead of each model's most recent request; recorded into the anchor together with usage when a reply enters history. */
    private val lastOverhead = java.util.IdentityHashMap<ChatModel, Int>()

    fun reset(prompt: String) {
        systemPrompt = prompt
        compactions.clear()
        taskRetryWaitMs = 0
        chainIndex = 0
        headError = null
        trialLog.clear()
        skippedCooling.clear()
        lastMainUsed = model
        compressors.values.forEach { it.forget() }
        producers.clear()
        anchors.clear()
        lastOverhead.clear()
    }

    /** A reply entered history: record which model produced it; ones with real usage become anchors for context size. */
    fun noteReply(m: Message, used: ChatModel, usage: Usage?) {
        if (m.role == Role.Assistant) producers[m] = used
        val overhead = lastOverhead[used]
        if (usage != null && overhead != null) anchors[m] = used to UsageMeter.Anchor(usage, overhead)
    }

    /** How large the whole request sent to [using] is: anchor on the latest reply from it carrying real usage, otherwise estimate in full (see [UsageMeter]). */
    private fun requestTokens(messages: List<Message>, using: ChatModel, overhead: Int, scale: Double): Int =
        UsageMeter.of(messages, overhead, scale) { m -> anchors[m]?.takeIf { it.first === using }?.second }

    /** Whether routing is active in this task: the light model can take phone steps and has not been disabled by an unrecoverable error. */
    private val routing: Boolean get() = router?.active == true

    /** When routing exists, record the model and role of each call in the run log (also after it is disabled, for comparison). */
    val recordRoles: Boolean get() = router != null

    fun roleOf(m: ChatModel) = if (router?.isLight(m) == true) ROLE_LIGHT else ROLE_MAIN

    /** Which model group the member used by this call belongs to; null for a single model. Falls back to the primary pool when a subtask has no router. */
    fun groupOf(m: ChatModel): String? {
        router?.groupOf(m)?.let { return it }
        val mainPool = model.asPool()
        return if (mainPool === m || mainPool.owns(m)) mainPool.groupName else null
    }

    /**
     * Picks the model per [router]. When the light model errors, makes no tool call (a reply without a call is the
     * final answer and only comes from the primary model), or wants to give up, confirm, take over, ask back, or do
     * something irreversible, its reply is not executed (usage is recorded as [ROLE_LIGHT_REJECTED]), this step asks
     * the primary model instead, and [restarted] reports the new ask time before that.
     * Returns the reply and the model actually used.
     */
    suspend fun routed(
        history: List<Message>, specs: List<ToolSpec>, track: StepTrack, step: Int, restarted: (Long) -> Unit,
        onText: ((String) -> Unit)? = null,
    ): Pair<ModelReply, ChatModel> {
        val r = router?.takeIf { routing } ?: return askRouted(history, specs, step, onText = onText)
        val picked = r.pick(track.context(step, history.any { m -> m.parts.any { it is Part.Image } }).copy(userSpoke = userSpokeSinceReply(history)))
        if (!r.isLight(picked)) return askRouted(history, specs, step, onText = onText)
        // The light model's context may be smaller: its context-too-long report and how much it folded do not affect
        // the primary model (compaction state is tracked per model)
        val asked = now()
        val light = try {
            complete(history, specs, picked.asPool(), RetryPolicy.NONE, step, onText)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Key, quota, model name, or the request itself is wrong: retrying is useless, so the rest of this task's steps use the primary model
            if (e is ModelError.Auth || e is ModelError.IllegalHeader || e is ModelError.QuotaExceeded || e is ModelError.ModelNotFound ||
                e is ModelError.ModelNotAvailable || e is ModelError.ToolsUnsupported ||
                e is ModelError.ChatGptLimitReached || e is ModelError.ChatGptNotEligible || e is ModelError.SignInExpired || e is ModelError.AccountPlanNotAllowed ||
                e is ModelError.GroupUnavailable || e is ModelError.GroupExhausted ||
                (e is ModelError.Server && e.status in 400..499)) r.disable()
            null
        }
        val actions = light?.first?.parts?.actionCalls().orEmpty()
        val blocked = actions.firstOrNull(::needsMain)
        if (light != null && actions.isNotEmpty() && blocked == null) return light
        r.noteTrouble()
        val reply = light?.first
        val used = light?.second
        val text = reply?.parts?.filterIsInstance<Part.Text>()?.joinToString("") { it.text }?.trim().orEmpty()
        emit(RunEvent.ModelReply(
            now(), step, RunEvent.clip(Redactor.text(text)), blocked?.name, blocked?.let { Redactor.args(tools.verb(it.name), it.argsJson, secretField = true) },
            reply?.usage?.inputTokens, reply?.usage?.outputTokens, reply?.usage?.cachedInputTokens, now() - asked,
            used?.name ?: picked.name, ROLE_LIGHT_REJECTED, group = r.groupOf(picked),
        ))
        emit(RunEvent.State(now(), "light_to_main", blocked?.name ?: if (light == null) "light_error" else "no_tool"))
        onText?.invoke("")
        restarted(now())
        return askRouted(history, specs, step, onText = onText)
    }

    /** True when the user spoke (see [Author.User]) after the last model reply; the opening message before the first reply does not count. */
    private fun userSpokeSinceReply(history: List<Message>): Boolean {
        val last = history.indexOfLast { it.role == Role.Assistant }
        return last >= 0 && (last + 1 until history.size).any { history[it].author == Author.User }
    }

    private fun needsMain(call: Part.ToolCall): Boolean =
        ModelRouter.mainOnly(call.name, tools.verb(call.name)) ||
            (!autonomous && ConfirmDecision.mayBeIrreversible(tools, call.name, parseArgs(call.argsJson)))

    /**
     * Ask [using] (default: main model): what is sent is a compressed copy of the history it sees ([viewFor]).
     * Asking the main model goes through the main model chain: if [complete] gives up (retries exhausted or non-retryable) and [Failover] says switch, switch to the next in the chain and ask again;
     * When the chain is used up, or [Failover] says don't switch, rethrow as-is; the failure message is the same as without fallback. Asking other models is still a single call.
     * Models in the chain still in rate-limit cooldown are skipped and later ones asked first; the rule is shared with front desk [RetryingChatModel] via [ModelRetry.skipCooling].
     */
    suspend fun ask(history: List<Message>, specs: List<ToolSpec>, step: Int, using: ChatModel = model, onText: ((String) -> Unit)? = null): ModelReply =
        askRouted(history, specs, step, using, onText).first

    /** Like [ask], but returns the model that actually answered (may be any member of a group). Asking the primary model likewise goes through the primary chain. */
    suspend fun askRouted(
        history: List<Message>, specs: List<ToolSpec>, step: Int, using: ChatModel = model, onText: ((String) -> Unit)? = null,
    ): Pair<ModelReply, ChatModel> {
        if (using !== model) return complete(viewFor(history, using), specs, using.asPool(), retry, step, onText)
        // The message when the whole chain fails (MK-1 batch 2): led by the primary model's original error, with
        // where each fallback failed attached (see [terminalError]); if only one model was tried it is handed out
        // as-is, the same as without fallbacks. Each step first records its error into [trialLog]: after a switch,
        // later steps start from the fallback and the primary model's error is no longer at hand, so only that
        // record can reconstruct the whole-chain message.
        while (true) {
            val current = chain[chainIndex]
            // Same rule as front desk ([ModelRetry.skipCooling]): it is still in rate-limit cooldown and the wait exceeds the switch-model threshold,
            // and among later untried ones there is one that doesn't wait as long, ask the later ones first; if none of them answer, come back to it
            val untried = (chainIndex + 1 until chain.size).filter { i -> trialLog.none { it.first == i } }
            if (ModelRetry.skipCooling(current.name, untried.map { chain[it].name })) {
                skippedCooling += chainIndex
                emit(RunEvent.State(now(), "model_switch", "${current.name} -> ${chain[untried.first()].name} cooling"))
                chainIndex = untried.first()
                continue
            }
            try {
                val result = complete(
                    viewFor(history, current), specs, current.asPool(), retry, step, onText,
                    hasFallback = chainIndex + 1 < chain.size,
                )
                lastMainUsed = result.second
                return result
            } catch (e: ModelError) {
                if (trialLog.none { it.first == chainIndex }) trialLog += chainIndex to e
                if (chainIndex == 0 && headError == null) headError = e
                val next = Failover.nextIndex(e, chainIndex, chain.size)
                    // End of chain: go back to those skipped for cooling; switch to one only if this error allows switching to it
                    ?: skippedCooling.firstOrNull { Failover.nextIndex(e, it - 1, it + 1) == it }
                        ?.also { skippedCooling.remove(it) }
                    ?: throw terminalError(e)
                onText?.invoke("")
                emit(RunEvent.State(now(), "model_switch", "${current.name} -> ${chain[next].name} ${RetryPolicy.label(e)}"))
                chainIndex = next
            }
        }
    }

    /** No more switching on the chain; decide which error to hand out: if only one model was tried, as-is; if the whole chain was tried, wrap in [ModelError.ChainFailed]. */
    private fun terminalError(e: ModelError): ModelError {
        return if (trialLog.size < 2) e
        else ModelError.ChainFailed(headError ?: e, trialLog.map { (index, err) -> chain[index].name to err })
    }

    /**
     * History sent to [to]: replies not produced by [to] lose their thinking content and call-private data (those may
     * only be returned verbatim to the model that produced them).
     * Replies with no recorded source count as the primary model's: kept when sending to the primary model (or a group
     * containing it), stripped when sending to the light model or a fallback. Only field presence matters, regardless
     * of vendor.
     */
    private fun viewFor(history: List<Message>, to: ChatModel): List<Message> {
        if (producers.isEmpty() && to === model) return history
        return history.map { m ->
            val from = producers[m]
            val foreign = m.role == Role.Assistant && (from?.let { !belongsTo(to, it) } ?: !belongsTo(to, model))
            if (!foreign || m.parts.none { it is Part.Thinking || (it is Part.ToolCall && it.opaque != null) }) m
            else m.copy(parts = m.parts.mapNotNull { p ->
                when {
                    p is Part.Thinking -> null
                    p is Part.ToolCall && p.opaque != null -> p.copy(opaque = null)
                    else -> p
                }
            })
        }
    }

    /** Whether [from] is a member of the pool [to]; for a single model, object identity. */
    private fun belongsTo(to: ChatModel, from: ChatModel): Boolean =
        (to as? ModelPool)?.owns(from) ?: (to === from)

    /** When the first request was actually sent in one call; kept across member switches, and wait time is measured from it. */
    private class AttemptClock { var firstAttemptAt: Long? = null }

    /**
     *One call: Arrange the members according to the strategy and try them one by one; successfully return the reply and the actual model used。
     *When there are multiple candidates in the group, the same member can only retry once at most, leaving the opportunity to the next one; a single model maintains the original number of retries.。
   *If you have to wait a long time to limit the current ([ModelRetry]), if there are still members later, just change it directly; for the last member, see [hasFallback] (whether there is backup on the main model chain, given by [askRouted])。
     */
    private suspend fun complete(
        history: List<Message>, specs: List<ToolSpec>, pool: ModelPool, policy: RetryPolicy, step: Int,
        onText: ((String) -> Unit)? = null, hasFallback: Boolean = false,
    ): Pair<ModelReply, ChatModel> {
        lastRetryWaitMs = 0
        // A single-member pool ignores the selection criteria: no need to estimate the whole history for it (expensive in long conversations)
        val candidates = if (pool is SingleMemberPool) pool.members else pool.ordered(needOf(history, specs))
        if (candidates.isEmpty()) throw ModelError.GroupUnavailable(pool.groupName ?: "", "no available members")
        val clock = AttemptClock()
        var last: Throwable? = null
        for ((index, member) in candidates.withIndex()) {
            val using = member.model
            val memberBegan = now()
            try {
                val reply = attemptMember(
                    viewFor(history, using), specs, using, policy, step, onText, clock,
                    maxRetries = if (candidates.size > 1) minOf(policy.maxRetries, 1) else policy.maxRetries,
                    hasNext = index < candidates.lastIndex || hasFallback,
                )
                pool.noteResult(member, now() - memberBegan, null)
                return reply to using
            } catch (e: CancellationException) {
                throw e
            } catch (e: ModelError) {
                last = e
                pool.noteResult(member, now() - memberBegan, e)
                if (!FailoverPolicy.canFailover(e) || index == candidates.lastIndex) throw e
                onText?.invoke("")
                val next = candidates.getOrNull(index + 1)
                emit(RunEvent.State(
                    now(), "model_route",
                    "${pool.groupName ?: "group"} ${member.label} -> ${next?.label ?: "-"} ${RetryPolicy.label(e)}",
                ))
            } catch (e: Exception) {
                last = e
                pool.noteResult(member, now() - memberBegan, e)
                if (index == candidates.lastIndex) throw e
                onText?.invoke("")
            }
        }
        throw last ?: ModelError.GroupUnavailable(pool.groupName ?: "")
    }

    /**A complete attempt to [using]: compression, sending request, retrying with the same member, and re-pressing if it is too long. [hasNext]: After it gives up, the next member in the group or the backup in the chain can be replaced.*/
    private suspend fun attemptMember(
        history: List<Message>, specs: List<ToolSpec>, using: ChatModel, policy: RetryPolicy, step: Int,
        onText: ((String) -> Unit)?, clock: AttemptClock, maxRetries: Int, hasNext: Boolean,
    ): ModelReply {
        val retrier = ModelRetry(policy, maxRetries, hasNext)
        val overhead = TokenEstimate.of(systemPrompt) + specs.sumOf { TokenEstimate.of(it.name + it.description + it.parametersJsonSchema) }
        val contextTokens = using.capabilities.contextTokens
        val compressor = compressorFor(using)
        var compaction = compactions[using] ?: CompactionState()
        var overflowRetried = false
        var overflowRewrote = false
        while (true) {
            val current = ContextRecovery.ensure(history, compressor.current(history, contextTokens))
            val currentTokens = requestTokens(current, using, overhead, compressor.scale)
            val raw = compressor.compress(history, contextTokens, currentTokens, compaction.aggressive, overhead, using.capabilities.maxImages)
            if (raw.rewritten) anchors.clear()
            val restored = ContextRecovery.ensure(history, raw.messages)
            val sent = if (restored === raw.messages) raw else raw.copy(messages = restored, estimate = TokenEstimate.of(restored))
            val (next, report) = CompactionPolicy.sent(compaction, sent.foldedSteps)
            if (report) emit(RunEvent.Compressed(now(), sent.foldedSteps))
            compaction = next
            compactions[using] = compaction
            try {
                // When the diff base was trimmed or folded, the next write operation must send the full payload
                if (tools.inlineScreen) tools.setVisibleObservations(visibleReads(sent.messages))
                //If you hit 429, wait until the global cooling window has passed before sending again (return immediately if not in cooling, zero overhead)
                ModelRetry.beforeSend(using.name)
                //Counting from the first time a request is issued: failed requests, backoffs, and member changes are all counted as retry waiting, and preparations before the first time are not counted.
                val sentAt = now()
                lastRetryWaitMs = clock.firstAttemptAt?.let { sentAt - it } ?: 0L
                if (clock.firstAttemptAt == null) clock.firstAttemptAt = sentAt
                val mode = if (parallelToolCalls(specs)) kotlin.coroutines.EmptyCoroutineContext else SingleToolCall()
                suspend fun invokeModel(): ModelReply = withContext(mode) {
                    val prompt = promptTransform?.invoke(systemPrompt) ?: systemPrompt
                    if (onText == null) using.complete(prompt, sent.messages, specs)
                    else if (using is StreamingChatModel) using.completeStreaming(prompt, sent.messages, specs, onText)
                    else using.complete(prompt, sent.messages, specs).also { result ->
                        result.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                            .takeIf(String::isNotEmpty)?.let(onText)
                    }
                }
                suspend fun send(): ModelReply =
                    if (currentCoroutineContext()[ConversationMeter] != null && roleOf(using) == ROLE_MAIN)
                        withContext(ConversationMeter.MainRequest(step)) { invokeModel() }
                    else invokeModel()
                val reply = if (trace == null) send() else {
                    val change = when {
                        overflowRewrote -> "overflow_compaction folded=" + raw.foldedSteps
                        raw.rewritten && current != sent.messages -> "history_rewritten folded=" + raw.foldedSteps
                        else -> null
                    }
                    overflowRewrote = false
                    trace.modelCall(step, using, tools::verb, change, sent.messages) { send() }
                }
                return reply.also { r ->
                    ModelRetry.succeeded(using.name)
                    lastOverhead[using] = overhead
                    r.usage?.let { compressor.calibrate(sent.estimate + overhead, it.inputTokens) }
                }
            } catch (e: ModelError.ContextTooLong) {
                onText?.invoke("")
                val (after, again) = CompactionPolicy.overflow(compaction, overflowRetried) {
                    compressor.overflow(history, contextTokens, overhead)
                }
                compaction = after
                compactions[using] = compaction
                overflowRetried = true
                if (again) { anchors.clear(); overflowRewrote = true }
                if (!again) throw e
            } catch (e: ModelError) {
                onText?.invoke("")
                //The current limit is recorded in the global cooldown, and the rest are pushed back. The rules are shared with the front desk [ModelRetry]
                val wait = retrier.waitAfter(e, using.name, taskRetryWaitMs) ?: throw e
                taskRetryWaitMs += wait
                emit(RunEvent.State(now(), "model_retry", "${roleOf(using)} ${RetryPolicy.label(e)} #${retrier.retries} ${wait}ms"))
                //The task of canceling while waiting is over.
                retrier.pause(e, wait)
            }
        }
    }

    /** What this request requires of a member: tools or not, images or not, estimated size. */
    private fun needOf(history: List<Message>, specs: List<ToolSpec>): ModelNeed {
        val images = history.sumOf { m -> m.parts.count { it is Part.Image } }
        val overhead = TokenEstimate.of(systemPrompt) + specs.sumOf { TokenEstimate.of(it.name + it.description + it.parametersJsonSchema) }
        return ModelNeed(
            toolCalls = specs.isNotEmpty(), vision = images > 0, images = images,
            estimatedTokens = TokenEstimate.of(history) + overhead,
        )
    }

    companion object {
        /** Values for [RunEvent.ModelReply.role]; null when routing is not in effect. */
        const val ROLE_MAIN = "main"
        const val ROLE_LIGHT = "light"
        /** The light model's reply was not executed and this step asked the primary model instead; still a model call, and usage is recorded as usual. */
        const val ROLE_LIGHT_REJECTED = "light_rejected"
    }
}

/** Reads still fully visible in the sent history (by ID): tool results carrying element lists and action results carrying a screen object. */
internal fun visibleReads(messages: List<Message>): Set<String> {
    val out = HashSet<String>()
    for (m in messages) for (p in m.parts) {
        if (p !is Part.ToolResult) continue
        val obj = try { Json.parseToJsonElement(p.content) as? JsonObject } catch (e: SerializationException) { null } ?: continue
        val shown = (obj["screen"] as? JsonObject) ?: obj.takeIf(ScreenElementTable::hasRows) ?: continue
        (shown["snapshotId"] as? JsonPrimitive)?.contentOrNull?.let(out::add)
    }
    return out
}
