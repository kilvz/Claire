package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StreamingChatModel
import com.wangzan101.mika.core.model.ToolSpec
import kotlinx.coroutines.CancellationException

/**
 *A series of models arranged in order (the main one is in front, followed by backup; only one is fine), for the front desk (chat and call): they do not go through [ModelCaller],
 *It also doesn’t have model groups and health records like [GroupPool] does. Failures are handled in the same way as the task main loop: temporary failures (current limiting, 5xx, network, flow interruption, bad frames in the flow)
 *First press [retry] on the same model and try again (wait for as long as you want, and use [ModelRetry] for current limiting and cooling, which is the same as [ModelCaller]),
 * After giving up, if the error is failover-able, switch to the next one ([FailoverPolicy.canFailover]; also switch if nobody in the group is available). Every call starts by asking the main model,
 * If the main model is still rate-limit cooling and the wait exceeds the model-switch threshold, while a later model doesn't need to wait that long, ask the later one first ([ModelRetry.skipCooling]);
 * If none of the later ones answer, come back and wait for the skipped model to finish cooling, then ask it.
 *[RetryPolicy.taskWaitBudgetMs] manages the total time spent waiting for retries in a call。
 *
 *When changing models, remove the thinking content and tool call private fields of other models ([stripForeignPrivate]); words have been spoken in the stream, use onText("") to clear them before retrying or changing models.。
 */
class RetryingChatModel(
    private val models: List<ChatModel>,
    private val retry: RetryPolicy = RetryPolicy(),
) : StreamingChatModel {
    init {
        require(models.isNotEmpty()) { "RetryingChatModel requires at least one model" }
    }

    override val capabilities: Capabilities
        get() = models.first().capabilities

    override val name: String
        get() = models.first().name

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
        attempt(system, messages, tools, onText = null)

    override suspend fun completeStreaming(
        system: String,
        messages: List<Message>,
        tools: List<ToolSpec>,
        onText: (String) -> Unit,
    ): ModelReply = attempt(system, messages, tools, onText)

    private suspend fun attempt(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply {
        var waited = 0L
        // Retry on the model at index per [ModelRetry]; when giving up, throw its last error
        suspend fun ask(index: Int): ModelReply {
            val model = models[index]
            //The main model looks as it is above; when it is switched to the backup model, it cannot read other people’s private fields, and it is often directly rejected when sent as it is.
            val view = if (index == 0) messages else stripForeignPrivate(messages)
            val again = ModelRetry(retry, hasNext = index < models.lastIndex)
            while (true) {
                try {
                    ModelRetry.beforeSend(model.name)
                    return send(model, system, view, tools, onText).also { ModelRetry.succeeded(model.name) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onText?.invoke("")
                    val wait = (e as? ModelError)?.let { again.waitAfter(it, model.name, waited) } ?: throw e
                    waited += wait
                    again.pause(e as ModelError, wait)
                }
            }
        }
        var last: Throwable? = null
        val skipped = ArrayList<Int>()
        for (index in models.indices) {
            // This model is still rate-limit cooling and the wait exceeds the switch threshold, while a later one doesn't wait that long: ask the later one first
            if (ModelRetry.skipCooling(models[index].name, models.drop(index + 1).map { it.name })) {
                skipped += index
                continue
            }
            try {
                return ask(index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                if (index == models.lastIndex || !canFailover(e)) break
            }
        }
        // None of the later ones answered: come back and wait for the skipped models to finish cooling, then ask them, so every model is asked as if none were skipped
        for (index in skipped) {
            try {
                return ask(index)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                if (!canFailover(e)) break
            }
        }
        throw last ?: IllegalStateException("RetryingChatModel has no models")
    }

    private suspend fun send(model: ChatModel, system: String, view: List<Message>, tools: List<ToolSpec>, onText: ((String) -> Unit)?): ModelReply =
        if (onText != null && model is StreamingChatModel) {
            model.completeStreaming(system, view, tools, onText)
        } else {
            model.complete(system, view, tools).also { r ->
                if (onText != null) {
                    r.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                        .takeIf { it.isNotEmpty() }?.let(onText)
                }
            }
        }

    private fun canFailover(e: Throwable): Boolean =
        FailoverPolicy.canFailover(e) ||
            e is ModelError.GroupExhausted ||
            e is ModelError.GroupUnavailable
}
