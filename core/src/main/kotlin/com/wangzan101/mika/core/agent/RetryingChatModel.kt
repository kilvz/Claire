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
 *After giving up, the error can be transferred to the next one ([FailoverPolicy.canFailover], even if no one in the group is available)。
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
        var last: Throwable? = null
        var waited = 0L
        for ((index, model) in models.withIndex()) {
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
                    last = e
                    onText?.invoke("")
                    val wait = (e as? ModelError)?.let { again.waitAfter(it, model.name, waited) }
                    if (wait != null) {
                        waited += wait
                        again.pause(e as ModelError, wait)
                        continue
                    }
                    if (index == models.lastIndex || !canFailover(e)) throw e
                    break
                }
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
