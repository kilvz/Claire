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
 * 放弃之后错误可转移的换下一个([FailoverPolicy.canFailover],组里没人可用也换)。每次调用都从主模型问起,
 * 主模型还在限流冷却、要等的超过换模型的门槛,而后面有不用等这么久的模型时,先问后面的([ModelRetry.skipCooling]);
 * 后面的都没答出来,再回头等跳过的模型冷却完问它。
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
        // 在第 index 个模型上按 [ModelRetry] 重试;放弃时抛出它最后的错误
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
            // 这个模型还在限流冷却、要等的超过换模型的门槛,后面有不用等这么久的:先问后面的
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
        // 后面的都没答出来:回头等跳过的模型冷却完再问,和没跳过时一样每个模型都问到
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
