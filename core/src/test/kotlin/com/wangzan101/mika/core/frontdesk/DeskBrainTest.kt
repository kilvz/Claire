package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.model.StreamingChatModel
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.model.Usage
import com.wangzan101.mika.core.model.usage.ConversationMeter
import com.wangzan101.mika.core.model.usage.ConversationUsage
import com.wangzan101.mika.core.model.usage.UsagePurpose
import com.wangzan101.mika.core.model.usage.UsageSink
import com.wangzan101.mika.core.model.usage.UsageSource
import com.wangzan101.mika.core.model.usage.metered
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskBrainTest {
    /** Fake streaming model: records the messages it receives each time and replies with a fixed line. */
    private class FakeModel(val answer: String = "好的") : StreamingChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8000, reasoning = false)
        val seen = mutableListOf<List<Message>>()
        val systems = mutableListOf<String>()
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("unused")
        override suspend fun completeStreaming(
            system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
        ): ModelReply {
            seen += messages
            systems += system
            onText(answer)
            return ModelReply(listOf(Part.Text(answer)), StopReason.EndTurn, null)
        }
    }

    private class Recorder : ReplyContext {
        val said = StringBuilder()
        override suspend fun say(delta: String) { said.append(delta) }
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject? = null
    }

    private fun Message.text() = parts.filterIsInstance<Part.Text>().joinToString("") { it.text }

    @Test
    fun noticeIsAddedAsMikaNoteAndAnswered() = runBlocking {
        val model = FakeModel("订好了，七点。")
        val ctx = Recorder()
        LlmBrain(model, "rules", emptyList()).notice("Task A finished: booked", ctx)
        val last = model.seen.single().last()
        assertEquals(Role.User, last.role)
        assertEquals(Author.Mika, last.author)
        assertTrue(last.text().startsWith("[update] "))
        assertEquals("[update] Task A finished: booked", last.text())
        assertEquals("订好了，七点。", ctx.said.toString())
    }

    @Test
    fun checkIsAddedAsAMikaNoteAboutTheLastReply() = runBlocking {
        val model = FakeModel("")
        LlmBrain(model, "rules", emptyList()).check("Your last reply promised work", Recorder())
        val last = model.seen.single().last()
        assertEquals(Role.User, last.role)
        assertEquals(Author.Mika, last.author)
        assertEquals("[check] Your last reply promised work", last.text())
    }

    @Test
    fun seedPutsPriorTurnsBeforeFirstReply() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(Turn("订日料", "好，我让后面去订", "desk")))
        brain.reply("几点？", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("订日料", "好，我让后面去订", "几点？"), messages.map { it.text() })
        assertEquals(Author.User, messages[0].author)
    }

    @Test
    fun seedMergesSameRoleNeighboursAndDropsALeadingAssistantMessage() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        // The conversation starts with progress written back by the background (results only, no user's own words), with a user turn in the middle that got no reply
        brain.seed(listOf(
            Turn("", "任务开始了", "desk"),
            Turn("订日料", "", "desk"),
            Turn("七点的", "好，我让后面去订", "desk"),
            Turn("", "订好了", "desk"),
        ))
        brain.reply("几点？", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("订日料\n七点的", "好，我让后面去订\n订好了", "几点？"), messages.map { it.text() })
        assertEquals(Author.User, messages[0].author)
    }

    @Test
    fun seedEndingOnUnansweredUserTurnMergesTheNextUserMessage() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        // The previous front-desk turn only dispatched work and said nothing (or failed, or was stopped): the stored last line holds only the user's own words
        brain.seed(listOf(Turn("订日料", "好，我让后面去订", "desk"), Turn("再查下天气", "", "desk")))
        brain.reply("几点？", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User, Role.Assistant, Role.User), messages.map { it.role })
        assertEquals(listOf("订日料", "好，我让后面去订", "再查下天气\n几点？"), messages.map { it.text() })
        assertEquals(Author.User, messages.last().author)
    }

    @Test
    fun noticeAfterUnansweredUserTurnKeepsRolesAlternating() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(Turn("再查下天气", "", "desk")))
        brain.notice("Task A finished: sunny", Recorder())
        val messages = model.seen.single()
        assertEquals(listOf(Role.User), messages.map { it.role })
        assertEquals("再查下天气\n[update] Task A finished: sunny", messages.single().text())
        // The entry that carries the user's own words still counts as the user's; when history is truncated it is not dropped as a front-desk note
        assertEquals(Author.User, messages.single().author)
    }

    @Test
    fun seedAfterHistoryIsIgnored() = runBlocking {
        val model = FakeModel("你好")
        val brain = LlmBrain(model, "rules", emptyList())
        brain.reply("在吗", Recorder())
        brain.seed(listOf(Turn("订日料", "好，我让后面去订", "succeeded")))
        brain.reply("几点？", Recorder())
        assertEquals(listOf("在吗", "你好", "几点？"), model.seen.last().map { it.text() })
    }

    // A long result just written into the conversation, with the user looking at it and following up: the latest one keeps the full text, earlier ones are clipped as before
    @Test
    fun seedKeepsTheLatestResultWholeAndClipsOlderOnes() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        val older = "旧".repeat(DESK_RESULT_MAX_CHARS + 500)
        val latest = "新".repeat(DESK_RESULT_MAX_CHARS * 3) + "第八条"
        brain.seed(listOf(
            Turn("查一下上周的", "", "desk"),
            Turn("", older, "desk_report"),
            Turn("再列一份清单", "好，我去列", "desk"),
            Turn("", latest, "desk_report"),
        ))
        brain.reply("第八条是什么？", Recorder())
        val texts = model.seen.single().map { it.text() }
        assertTrue(texts.any { it.endsWith(latest) })
        assertTrue(texts.none { older in it })
        assertTrue(texts.any { older.take(DESK_RESULT_MAX_CHARS / 2) in it })
    }

    /** 截短的结果标出来:截到哪、全文多长;是一件任务的汇报时写明从哪儿接着读,连同标记不超过上限。 */
    @Test
    fun seedMarksAClippedResultWithWhereToReadOn() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        val older = "旧".repeat(DESK_RESULT_MAX_CHARS + 500)
        brain.seed(listOf(
            Turn("查一下上周的", "", "desk", deskTasks = listOf("c1")),
            Turn("", older, "desk_report", deskTasks = listOf("c1")),
            Turn("再说一句", "好", "desk"),
        ))
        brain.reply("嗯", Recorder())
        val clipped = model.seen.single().map { it.text() }.single { "旧" in it }
        assertTrue(clipped.length <= DESK_RESULT_MAX_CHARS)
        val shown = clipped.count { it == '旧' }
        assertTrue(clipped.endsWith("[truncated: showing $shown of ${older.length} chars; call ${DeskTools.READ_RESULT} with task_id c1 and offset $shown to read the rest]"))
    }

    @Test
    fun seedClipsEvenTheLatestResultAtItsOwnCap() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(Turn("列一份很长的", "长".repeat(DESK_SEED_LATEST_MAX_CHARS + 100), "desk")))
        brain.reply("还有吗？", Recorder())
        val text = model.seen.single()[1].text()
        assertTrue(text.length <= DESK_SEED_LATEST_MAX_CHARS)
        // 不是一件任务的汇报:只标截断,不给读剩下的办法
        assertTrue(text.endsWith("\n[truncated: showing ${text.count { it == '长' }} of ${DESK_SEED_LATEST_MAX_CHARS + 100} chars]"))
    }

    @Test
    fun backgroundIsTrailingNoteNotSystemNorHistory() = runBlocking {
        val model = FakeModel()
        val asked = mutableListOf<String>()
        var version = 0
        val background = DeskBackground { last -> asked += last; "BOARD v${++version}" }
        val brain = LlmBrain(model, "rules", emptyList(), background = background)
        brain.reply("订日料", Recorder())
        brain.notice("Task A started", Recorder())
        brain.reply("几点？", Recorder())

        // The system prompt is identical every time, so the cached prefix stays stable.
        assertEquals(listOf("rules", "rules", "rules"), model.systems)
        assertEquals(listOf("订日料", "订日料", "几点？"), asked)
        model.seen.forEachIndexed { i, messages ->
            val last = messages.last()
            assertEquals(Role.User, last.role)
            assertEquals(Author.Mika, last.author)
            assertTrue(last.uncached)
            assertTrue(last.text().startsWith(LlmBrain.BACKGROUND_PREFIX))
            assertTrue(last.text().endsWith("BOARD v${i + 1}"))
            // The background appears only on the last message; earlier ones (including the previous background) are absent.
            messages.dropLast(1).forEach { assertFalse(it.text().contains("BOARD")); assertFalse(it.uncached) }
        }
        // The next prefix is the previous history with the background removed, extended with the new turn.
        assertEquals(model.seen[0].dropLast(1), model.seen[1].take(model.seen[0].size - 1))
    }

    @Test
    fun noBackgroundKeepsSystemAsIs() = runBlocking {
        val model = FakeModel()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { null }).reply("在吗", Recorder())
        LlmBrain(model, "rules", emptyList()).reply("在吗", Recorder())
        assertEquals(listOf("rules", "rules"), model.systems)
        assertEquals(listOf(listOf("在吗"), listOf("在吗")), model.seen.map { m -> m.map { it.text() } })
    }

    @Test
    fun backgroundWithoutUserTurnGetsEmptyText() = runBlocking {
        val model = FakeModel()
        val asked = mutableListOf<String>()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { asked += it; null }).notice("Task A started", Recorder())
        assertEquals(listOf(""), asked)
    }

    // If the background cannot be produced (the task board or memory source throws), only this note is missing; the reply still finishes as usual.
    @Test
    fun throwingBackgroundDoesNotFailReply() = runBlocking {
        val model = FakeModel()
        val said = Recorder()
        val logged = mutableListOf<String>()
        LlmBrain(model, "rules", emptyList(), background = DeskBackground { error("board broke") }, log = { logged += it })
            .reply("在吗", said)
        assertEquals("好的", said.said.toString())
        assertTrue(logged.single().contains("board broke"))
        assertEquals(listOf(listOf("在吗")), model.seen.map { m -> m.map { it.text() } })
    }

    @Test
    fun meteredReplyWithBackgroundAndToolCallRecordsTokensAndComposition() = runBlocking {
        var call = 0
        val inner = object : StreamingChatModel {
            override val name = "desk-main"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 32_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("unused")
            override suspend fun completeStreaming(
                system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
            ): ModelReply = when (++call) {
                1 -> ModelReply(
                    listOf(Part.ToolCall("c1", "desk_dispatch", """{"words":"查天气"}""")),
                    StopReason.ToolUse, Usage(100, 15, 60, cacheReported = true),
                )
                else -> {
                    onText("好，在查。")
                    ModelReply(listOf(Part.Text("好，在查。")), StopReason.EndTurn, Usage(150, 20, 120, cacheReported = true))
                }
            }
        }.metered(UsageSource("p1", "Provider", "desk-main", UsagePurpose.Main), UsageSink { _, _ -> })
        val background = DeskBackground {
            "${DeskBackground.TASKS_HEADING}\n- child-1: running\n\n${DeskBackground.MEMORY_HEADING}\nUser likes tea"
        }
        val tool = ToolSpec("desk_dispatch", "Dispatch background work", "{}")
        var totals = ConversationUsage()
        val meter = ConversationMeter { change -> totals = change(totals) }
        val ctx = object : ReplyContext {
            override suspend fun say(delta: String) {}
            override suspend fun callTool(name: String, arguments: JsonObject): JsonObject =
                buildJsonObject { put("status", "started") }
        }

        withContext(meter) {
            LlmBrain(inner, "You are Mika", listOf(tool), background = background).reply("帮我查天气", ctx)
        }

        assertEquals(250L, totals.input)
        assertEquals(35L, totals.output)
        assertEquals(180L, totals.cached)
        assertEquals(250L, totals.cacheReportedInput)
        val latest = totals.latest!!
        assertEquals("desk-main", latest.model)
        assertEquals(2, latest.step)
        assertEquals(32_000, latest.window)
        assertTrue(latest.instructions > 0)
        assertTrue(latest.dialogue > 0)
        assertTrue(latest.references > 0)
        assertTrue(latest.runtime > 0)
        assertTrue(latest.toolsAndMedia > 0)
    }

    @Test
    fun noticeLateResultAndRecordRequestFlagClassifyAndRespectSetting() = runBlocking {
        val plain = object : ChatModel {
            override val name = "plain-desk"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 16_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) =
                ModelReply(listOf(Part.Text("收到")), StopReason.EndTurn, Usage(80, 10, 40, cacheReported = true))
        }.metered(UsageSource("p1", "Provider", "plain-desk", UsagePurpose.Main), UsageSink { _, _ -> })
        var totals = ConversationUsage()
        val meter = ConversationMeter { change -> totals = change(totals) }

        withContext(meter) {
            LlmBrain(plain, "rules", emptyList(), recordRequest = false).reply("你好", Recorder())
            assertEquals(80L, totals.input)
            assertEquals(10L, totals.output)
            assertNull(totals.latest)

            LlmBrain(plain, "rules", emptyList()).notice("Task A failed", Recorder())
            val noticeSnap = totals.latest!!
            assertEquals("plain-desk", noticeSnap.model)
            assertEquals(1, noticeSnap.step)
            assertEquals(16_000, noticeSnap.window)
            assertTrue(noticeSnap.runtime > 0)
            assertEquals(0L, noticeSnap.references)
            assertEquals(0L, noticeSnap.toolsAndMedia)

            LlmBrain(plain, "rules", emptyList()).lateResult("desk_dispatch", buildJsonObject { put("status", "ok") }, Recorder())
            assertTrue(totals.latest!!.toolsAndMedia > 0)
        }
    }
}
