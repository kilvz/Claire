package com.wangzan101.mika.task

import com.wangzan101.mika.DeviceTaskState
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.model.ToolSpec
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/** Scripted model for device tests: on every complete it reports in first (call number, history received), then waits for the test to feed the next tool call. */
class ScriptedModel : ChatModel {
    class Call(val number: Int, val messages: List<Message>)

    // Generous window: this tests the task flow, not compaction; at 64K the tool specs plus a full-screen read would cross the compaction trigger and even the latest screen read would be trimmed
    override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 128_000, reasoning = false)
    private val calls = Channel<Call>(Channel.UNLIMITED)
    private val replies = Channel<List<Part>>(Channel.UNLIMITED)
    private val n = AtomicInteger()
    /** Number of requests to write the post-stop summary; answers with [stopSummary] (blank by default, since the summary is assembled straight from the record), which neither consumes scripted steps nor counts as a call. */
    val summaryRequests = AtomicInteger()
    @Volatile var stopSummary: String = ""
    /**
     * When a task started from the UI proposes its first tool call, it asks the model once more whether the user is discussing, wants to read, or wants to act; with no light model configured, this model is the one asked.
     * It answers ACT by default (the test scripts are all action tasks), which neither consumes scripted steps nor counts as a call; set it to READ / DISCUSS to test other judgments,
     * and set it to null to have the test feed this call like any other.
     */
    @Volatile var intent: String? = "ACT"

    override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
        // Separate background calls (title, stop summary, intent gate, grading, task stage, ...) don't consume the script, see [SideCalls]
        if (!SideCalls.isMain(system)) {
            fun text(t: String) = ModelReply(listOf(Part.Text(t)), StopReason.EndTurn, null)
            when {
                SideCalls.isRole(system, "stop_summary") -> { summaryRequests.incrementAndGet(); return text(stopSummary) }
                // When intent is null, the intent-gate call is fed by the test
                SideCalls.isRole(system, "intent_gate") -> intent?.let { return text(it) }
                else -> return text(SideCalls.reply(system))
            }
        }
        calls.send(Call(n.incrementAndGet(), messages))
        val parts = replies.receive()
        return ModelReply(parts, if (parts.any { it is Part.ToolCall }) StopReason.ToolUse else StopReason.EndTurn, null)
    }

    /** [say] is what the model says along with this step (shown under the step in the UI). */
    fun feed(name: String, args: String = "{}", say: String? = null) =
        replies.trySend(listOfNotNull(say?.let { Part.Text(it) }, Part.ToolCall("c${n.get()}", name, args)))

    /** Reply without a call: the final answer handed to the user; the task ends here. */
    fun answer(text: String) = replies.trySend(listOf(Part.Text(text)))

    fun awaitCall(): Call = runBlocking {
        withTimeoutOrNull(30_000) { calls.receive() } ?: error("model not called; task state ${DeviceTaskState.state.value}")
    }
}
