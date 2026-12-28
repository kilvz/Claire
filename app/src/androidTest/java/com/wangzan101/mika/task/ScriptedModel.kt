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

    // 窗口给足:这里测的是任务流程,不测压缩;64K 时工具说明加上整屏读取会越过压缩触发点,连最新的读屏也被裁掉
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
        // 后台另问的一次(起标题、写交代、判意图、判分、任务阶段……)不占脚本,见 [SideCalls]
        if (!SideCalls.isMain(system)) {
            fun text(t: String) = ModelReply(listOf(Part.Text(t)), StopReason.EndTurn, null)
            when {
                SideCalls.isRole(system, "stop_summary") -> { summaryRequests.incrementAndGet(); return text(stopSummary) }
                // intent 设为 null 时判意图那一问交给测试来喂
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

    /** 不带调用的回复:交给用户的最终回答,任务就此结束。 */
    fun answer(text: String) = replies.trySend(listOf(Part.Text(text)))

    fun awaitCall(): Call = runBlocking {
        withTimeoutOrNull(30_000) { calls.receive() } ?: error("model not called; task state ${DeviceTaskState.state.value}")
    }
}
