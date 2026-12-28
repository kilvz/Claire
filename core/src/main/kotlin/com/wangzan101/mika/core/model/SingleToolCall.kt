package com.wangzan101.mika.core.model

import kotlinx.coroutines.currentCoroutineContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 * 调用方每轮只执行第一个工具调用时(任务主循环里这次请求带着屏幕工具,其余调用回 `parallel_tool_call_skipped`):放进协程上下文,
 *The adapter requests to turn off parallel tool calls on supported protocols to prevent the model from writing several calls that will not be executed.。
 *Chat Completions, Responses sent `parallel_tool_calls: false`, Anthropic sent `tool_choice.disable_parallel_tool_use`;
 *The Gemini does not have this switch. Only send on requests with tools。
 *Callers such as the front desk and personal assistant that execute all calls in one round are still allowed to run in parallel.。
 */
internal class SingleToolCall : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<SingleToolCall> {
        suspend fun active(): Boolean = currentCoroutineContext()[Key] != null
    }
}
