package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.prompt.Feedback
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val PROGRESS_CALL = "task_progress"

internal val Part.ToolCall.isAction: Boolean get() = name != PROGRESS_CALL

internal fun List<Part>.actionCalls(): List<Part.ToolCall> =
    filterIsInstance<Part.ToolCall>().filter { it.isAction }

/** Matched in call order against [ReplyCalls.results] within the current turn; calls sharing an id are taken one by one. */
internal fun List<Part>.callsById(): Map<String, ArrayDeque<Part.ToolCall>> =
    filterIsInstance<Part.ToolCall>().groupBy { it.id }.mapValues { ArrayDeque(it.value) }

/** Keep the provider's original call order and IDs. Progress mistakenly written as a call goes through the text block validation. */
internal class ReplyCalls(parts: List<Part>, accept: (CompletionPlanBlock.Extracted) -> Boolean) {
    private val calls = parts.filterIsInstance<Part.ToolCall>()
    val actions = parts.actionCalls()
    val action = actions.firstOrNull()
    val isEmpty = calls.isEmpty()

    private val reports = calls.filter { it.name == PROGRESS_CALL }.associate { call ->
        val ok = accept(CompletionPlanBlock.fromCall(call.argsJson))
        call.id to Part.ToolResult(call.id, buildJsonObject {
            put("ok", ok)
            if (!ok) put("error", "invalid_task_progress")
            put("message", Feedback["progress_call_format"])
        }.toString(), isError = !ok)
    }

    fun results(vararg executed: Part.ToolResult): Message {
        // Executed actions are all of them or only the first. Backfill by position, tolerating providers that reuse call IDs.
        var actionIndex = 0
        val results = calls.map { call ->
            if (call.name == PROGRESS_CALL) reports.getValue(call.id)
            else executed.getOrNull(actionIndex++) ?: Part.ToolResult(call.id, buildJsonObject {
                put("ok", false)
                put("error", "parallel_tool_call_skipped")
                put("message", Feedback["parallel_call_skipped"])
            }.toString(), isError = true)
        }
        return Message(Role.Tool, results, Author.Mika)
    }

    /**The reply is truncated by the output upper limit: the parameters may be only half written, not a single call is executed, and each action call returns a truncation error to make the model restart.*/
    fun truncated(): Message = Message(Role.Tool, calls.map { call ->
        reports[call.id] ?: Part.ToolResult(call.id, buildJsonObject {
            put("ok", false)
            put("error", TRUNCATED_CALL)
            put("message", Feedback["truncated_call"])
        }.toString(), isError = true)
    }, Author.Mika)

    companion object {
        const val TRUNCATED_CALL = "truncated_tool_call"
    }
}
