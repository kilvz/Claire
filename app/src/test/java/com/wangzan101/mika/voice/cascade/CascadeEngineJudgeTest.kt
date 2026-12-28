package com.wangzan101.mika.voice.cascade

import android.content.ContextWrapper
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.frontdesk.LlmBrain
import com.wangzan101.mika.core.frontdesk.ReplyContext
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.voice.model.MemoryVoiceCatalogBackend
import com.wangzan101.mika.voice.model.VoiceCatalogStore
import com.wangzan101.mika.voice.model.voiceTestEnvironment
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

/** Foreground of a standard call: which model is asked to check "promised but never started" (after #1345 the chat page uses the light model; the call path never passed it before and used the thinking model). */
class CascadeEngineJudgeTest {
    private val engine = CascadeEngine(
        ContextWrapper(null),
        voiceTestEnvironment(VoiceCatalogStore(MemoryVoiceCatalogBackend(), migrated = true)),
    )
    private val deskTools = listOf(ToolSpec(DeskTools.DISPATCH, "start work", "{}"))
    private val promise = listOf(Part.Text("好的，我这就去打开它处理。"))
    private val dispatch = listOf(Part.ToolCall("c1", DeskTools.DISPATCH, """{"words":"打开它","title":"处理"}"""))

    // In an in-app call the thinking model only promises and never dispatches: the verdict is requested from the light model; the three rounds where the thinking model is asked (promise, dispatch after being sent back, wrap-up after dispatch) are not asking for a verdict
    @Test fun promiseWithoutStartingIsJudgedByTheLightModel() = runBlocking {
        val think = Scripted(promise, dispatch, listOf(Part.Text("")))
        val light = Judge("STARTED_NOTHING")
        engine.standardBrain(think, "rules", deskTools, background = null, judge = light, recordRequest = true)
            .reply("打开它把上面的事做了", ToolRecorder())
        assertEquals(1, light.asked)
        assertEquals(3, think.seen.size)
        assertEquals(LlmBrain.NOT_STARTED_NOTE, think.seen[1].last().parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
    }

    // No light model configured: the thinking model judges by itself, same as before the change (four rounds: promise, verdict, dispatch, wrap-up)
    @Test fun withoutALightModelTheThinkModelJudgesItself() = runBlocking {
        val think = Scripted(promise, listOf(Part.Text("STARTED_NOTHING")), dispatch, listOf(Part.Text("")))
        val ctx = ToolRecorder()
        engine.standardBrain(think, "rules", deskTools, background = null, judge = null, recordRequest = true)
            .reply("打开它把上面的事做了", ctx)
        assertEquals(4, think.seen.size)
        assertEquals(LlmBrain.NOT_STARTED_NOTE, think.seen[2].last().parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
        assertEquals(listOf(DeskTools.DISPATCH), ctx.calls)
    }

    /** Fake model that returns several rounds of replies in order (non-streaming); repeats the last round once exhausted. */
    private class Scripted(vararg val replies: List<Part>) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8000, reasoning = false)
        val seen = mutableListOf<List<Message>>()
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            seen += messages
            return ModelReply(replies[minOf(seen.size - 1, replies.size - 1)], StopReason.EndTurn, null)
        }
    }

    /** Fake model for judging "promised but never started work": records how many times it was asked and returns a fixed verdict. */
    private class Judge(val verdict: String) : ChatModel {
        override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8000, reasoning = false)
        var asked = 0
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            asked++
            return ModelReply(listOf(Part.Text(verdict)), StopReason.EndTurn, null)
        }
    }

    private class ToolRecorder : ReplyContext {
        val calls = mutableListOf<String>()
        override suspend fun say(delta: String) {}
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            calls += name
            return buildJsonObject { put("status", "started"); put("task_id", "t1") }
        }
    }
}
