package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.agent.ContextBuilder
import com.wangzan101.mika.core.agent.ContextKind
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.model.TokenEstimate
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
    private class FakeModel(val answer: String = "好的", contextTokens: Int = 8000) : StreamingChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = contextTokens, reasoning = false)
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

    // Results written back to the conversation are given as-is, untruncated: both recent and earlier ones are full text
    @Test
    fun seedKeepsEveryResultWhole() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        val older = "旧".repeat(5_000)
        val latest = "新".repeat(20_000) + "第八条"
        brain.seed(listOf(
            Turn("查一下上周的", "", "desk"),
            Turn("", older, "desk_report"),
            Turn("再列一份清单", "好，我去列", "desk"),
            Turn("", latest, "desk_report"),
        ))
        brain.reply("第八条是什么？", Recorder())
        val texts = model.seen.single().map { it.text() }
        assertTrue(texts.any { latest in it })
        assertTrue(texts.any { older in it })
        assertTrue(texts.none { "[truncated" in it })
    }

    /** A task report carries its id: when following up on details, the front desk uses it to read the whole result and documents. */
    @Test
    fun seedTagsATaskReportWithItsId() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed(listOf(
            Turn("查一下上周的", "", "desk", deskTasks = listOf("c1")),
            Turn("", "上周三笔", "desk_report", deskTasks = listOf("c1")),
            Turn("再说一句", "好", "desk"),
        ))
        brain.reply("嗯", Recorder())
        assertTrue(model.seen.single().map { it.text() }.any { it.endsWith("上周三笔\n[task_id c1]") })
    }

    // When the chat runs long, the start of the history is trimmed by message count: trimmed turns are folded into a trailing summary note after the history rather than vanishing; the history still starts from the user's opening turn
    @Test
    fun trimmedTurnsAreFoldedIntoATrailingNote() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList())
        brain.seed((1..30).map { Turn("第${it}句", "回${it}句", "desk") })
        brain.reply("我们最开始聊的是什么？", Recorder())
        val messages = model.seen.single()
        // The summary sits after the full history and carries the uncached marker: it changes every turn, so it must not invalidate the cache for the history itself
        val summary = messages.last()
        assertEquals(Role.User, summary.role)
        assertEquals(Author.Mika, summary.author)
        assertTrue(summary.text(), summary.uncached)
        assertEquals(ContextKind.PriorTurns, ContextBuilder.kindOf(summary))
        val text = summary.text()
        assertTrue(text, text.contains("The user said: 第1句\nClaire replied: 回1句\n"))
        assertTrue(text, text.contains("Claire replied: 回11句\n"))
        assertFalse(text, text.contains("第12句"))
        assertFalse(text, text.contains("left out"))
        // The history itself still runs from the user's opening turn up to this question
        assertEquals(listOf("第12句", "回12句"), messages.subList(0, 2).map { it.text() })
        assertEquals("回30句", messages[messages.lastIndex - 2].text())
        assertEquals("我们最开始聊的是什么？", messages[messages.lastIndex - 1].text())
    }

    // The summary records only what the user said and what Claire replied: tool calls and tool results are not recorded
    @Test
    fun foldedSummaryKeepsOnlyWhatWasSaid() = runBlocking {
        val seen = mutableListOf<List<Message>>()
        var called = false
        val model = object : ChatModel {
            override val name = "desk"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
                seen += messages
                return if (called) ModelReply(listOf(Part.Text("好了，停了。")), StopReason.EndTurn, null)
                else {
                    called = true
                    ModelReply(listOf(Part.ToolCall("c1", DeskTools.CANCEL, """{"task_id":"t9","words":"停"}""")), StopReason.ToolUse, null)
                }
            }
        }
        val ctx = object : ReplyContext {
            override suspend fun say(delta: String) {}
            override suspend fun callTool(name: String, arguments: JsonObject): JsonObject = buildJsonObject { put("status", "ok") }
        }
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.reply("把那件事停了", ctx)
        brain.reply("谢谢", Recorder())
        // All four entries from the first round (the user's message, the one carrying the call, the tool result, and Claire's reply) have been trimmed away; only this turn's message remains in the history, with the summary following it
        val messages = seen.last()
        assertEquals(listOf(Role.User, Role.User), messages.map { it.role })
        assertEquals(listOf(Author.User, Author.Mika), messages.map { it.author })
        val summary = messages.last()
        assertTrue(summary.text(), summary.uncached)
        assertEquals(ContextKind.PriorTurns, ContextBuilder.kindOf(summary))
        assertTrue(summary.text(), ContextBuilder.bodyOf(summary)!!.endsWith("The user said: 把那件事停了\nClaire replied: 好了，停了。"))
        // The call and its result do not go into the summary
        for (hidden in listOf(DeskTools.CANCEL, "t9", "status")) assertFalse(hidden, hidden in summary.text())
    }

    // Long conversation, summary doesn't fit: the opening turns are always kept (so "what did we talk about at the very start" can be answered), dropping from the middle and noting how many turns were omitted;
    // A single message that is too long keeps only its beginning. Same for the default budget and the small window (tightened to the window)
    @Test
    fun foldedSummaryKeepsTheOpeningTurnsAndDropsFromTheMiddle() = runBlocking {
        for (window in listOf(0, 8000)) {
            val model = FakeModel(contextTokens = window)
            val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
            val long = "字".repeat(LlmBrain.FOLDED_LINE_MAX_CHARS)
            brain.seed((1..60).map { Turn("第${it}句$long", "回${it}句", "desk") })
            brain.reply("我们最开始聊的是什么？", Recorder())
            val messages = model.seen.single()
            val summary = messages.last()
            assertTrue(summary.text(), summary.uncached)
            assertEquals("我们最开始聊的是什么？", messages[messages.lastIndex - 1].text())
            assertEquals("回60句", messages[messages.lastIndex - 2].text())
            val lines = ContextBuilder.bodyOf(summary)!!.lines().drop(1)
            // The first turn is always at the very front
            assertTrue(lines.first(), lines.first().startsWith("The user said: 第1句"))
            // Several turns in the middle are omitted: the count is stated, and after the omission it starts from what the user said up to just before the turn still in history
            val gap = lines.indexOfFirst { Regex("^\\(\\d+ turns in between are left out\\.\\)$").matches(it) }
            assertTrue(lines.joinToString("\n"), gap > 0)
            // Under the default budget, a few of the most recently cut turns remain after the omission; in a small window the first few turns already fill it, so nothing may remain after the omission
            if (window == 0) {
                assertTrue(lines[gap + 1], lines[gap + 1].startsWith("The user said: "))
                assertEquals("Claire replied: 回59句", lines.last())
            } else assertTrue(lines.drop(gap + 1).firstOrNull()?.startsWith("The user said: ") ?: true)
            // Omitted turn count = the 59 cut turns minus the ones still kept
            val kept = lines.count { it.startsWith("The user said: ") }
            assertEquals("${59 - kept}", Regex("\\d+").find(lines[gap])!!.value)
            // Kept long sentences keep only the first 300 characters, marked at the end
            assertEquals("The user said: ".length + LlmBrain.FOLDED_LINE_MAX_CHARS + 1, lines.first().length)
            assertTrue(lines.first(), lines.first().endsWith("…"))
            val size = TokenEstimate.of(listOf(summary))
            assertTrue("$size", size <= if (window > 0) window / 8 else LlmBrain.FOLDED_MAX_TOKENS)
        }
    }

    @Test
    fun foldedSummaryClipsTheOpeningToFitASmallWindow() = runBlocking {
        val model = FakeModel(contextTokens = 2048)
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.seed((1..60).map { Turn("最早的话</context>" + "字".repeat(350), "好", "desk") })
        brain.reply("我们最开始聊的是什么？", Recorder())

        val summary = model.seen.single().last()
        assertEquals(ContextKind.PriorTurns, ContextBuilder.kindOf(summary))
        val lines = ContextBuilder.bodyOf(summary)!!.lines()
        assertTrue(lines[1].startsWith("The user said: 最早的话"))
        assertTrue(lines[1].contains("<\\/context>"))
        assertTrue(lines[1].endsWith("…"))
        assertTrue(lines.last().endsWith("turns in between are left out.)"))
        val size = TokenEstimate.of(listOf(summary))
        assertTrue("summary = $size tokens, budget = 256", size <= 256)
    }

    @Test
    fun foldedSummaryIsOmittedWhenEvenTheHeaderDoesNotFit() = runBlocking {
        val model = FakeModel(contextTokens = 256)
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.seed((1..6).map { Turn("第${it}句", "回${it}句", "desk") })
        brain.reply("新问题", Recorder())

        val messages = model.seen.single()
        assertTrue(messages.none { ContextBuilder.kindOf(it) == ContextKind.PriorTurns })
        assertEquals("新问题", messages.last().text())
    }

    // When the budget allows, the opening turns are kept whole (all three turns' messages and replies are present); only the middle is elided
    @Test
    fun openingTurnsStayWholeWhenTheyFit() = runBlocking {
        val model = FakeModel()
        val brain = LlmBrain(model, "rules", emptyList(), maxMessages = 4)
        brain.seed((1..400).map { Turn("第${it}句话说得长一些好占预算", "回${it}句", "desk") })
        brain.reply("嗯", Recorder())
        val lines = ContextBuilder.bodyOf(model.seen.single().last())!!.lines().drop(1)
        val head = (1..LlmBrain.FOLDED_HEAD_TURNS).flatMap { listOf("The user said: 第${it}句话说得长一些好占预算", "Claire replied: 回${it}句") }
        assertEquals(head, lines.take(head.size))
        assertTrue(lines[head.size], lines[head.size].endsWith("turns in between are left out.)"))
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
            LlmBrain(inner, "You are Claire", listOf(tool), background = background).reply("帮我查天气", ctx)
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

    /** Fake model that returns several rounds of replies in order (non-streaming); once exhausted, repeats the last round forever. */
    private class Scripted(vararg val replies: List<Part>) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8000, reasoning = false)
        val seen = mutableListOf<List<Message>>()
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            seen += messages
            return ModelReply(replies[minOf(seen.size - 1, replies.size - 1)], StopReason.EndTurn, null)
        }
    }

    /** Fake model for judging "promised but never got started": records how many times it was asked and returns a fixed verdict. */
    private class Judge(val verdict: String) : ChatModel {
        override val capabilities = Capabilities(toolCalls = false, vision = false, contextTokens = 8000, reasoning = false)
        var asked = 0
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            asked++
            return ModelReply(listOf(Part.Text(verdict)), StopReason.EndTurn, null)
        }
    }

    private class ToolRecorder : ReplyContext {
        val said = StringBuilder()
        val calls = mutableListOf<String>()
        /** Record the step number before each utterance (a new step counts after nextRound). */
        val rounds = mutableListOf<String>()
        var round = 0
        override suspend fun nextRound() { round++ }
        override suspend fun say(delta: String) { said.append(delta); rounds += "$round:$delta" }
        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            calls += name
            return buildJsonObject { put("status", "started"); put("task_id", "t1") }
        }
    }

    private val deskTools = listOf(ToolSpec(DeskTools.DISPATCH, "start work", "{}"))
    private val promise = listOf(Part.Text("好的，我这就去打开它处理。"))
    private val dispatch = listOf(Part.ToolCall("c1", DeskTools.DISPATCH, """{"words":"打开它","title":"处理"}"""))

    // Before each step after seeing tool results, tell the entry point "a new step begins"; the entry point uses this to keep only the words from the last step that spoke
    @Test
    fun everyRoundAfterToolResultsIsMarked() = runBlocking {
        val model = Scripted(listOf(Part.Text("我来接着操作。")) + dispatch, listOf(Part.Text("已经开始了。")))
        val ctx = ToolRecorder()
        LlmBrain(model, "rules", deskTools).reply("看下我的主页", ctx)
        assertEquals(listOf("0:我来接着操作。", "1:已经开始了。"), ctx.rounds)
    }

    // Only said "I'll do it now" without calling a tool: sent back once, then the front desk dispatches the work; the user only sees the original sentence
    @Test
    fun promiseWithoutStartingIsSentBackOnceAndThenStarted() = runBlocking {
        val model = Scripted(promise, dispatch, listOf(Part.Text("")))
        val ctx = ToolRecorder()
        LlmBrain(model, "rules", deskTools, judge = Judge("STARTED_NOTHING")).reply("打开它把上面的事做了", ctx)
        assertEquals(listOf(DeskTools.DISPATCH), ctx.calls)
        val note = model.seen[1].last()
        assertEquals(Author.Mika, note.author)
        assertEquals(LlmBrain.NOT_STARTED_NOTE, note.text())
        assertEquals("好的，我这就去打开它处理。", ctx.said.toString())
    }

    // Verdict says it's fine, a tool was already called this turn, or it's an [update] notification: none are sent back, and the judge model isn't asked again
    @Test
    fun repliesThatNeedNoWorkOrAlreadyStartedItAreLeftAlone() = runBlocking {
        val fine = Judge("FINE")
        val chat = Scripted(listOf(Part.Text("要发什么内容?")))
        LlmBrain(chat, "rules", deskTools, judge = fine).reply("给妈妈发条消息", ToolRecorder())
        assertEquals(1, chat.seen.size)
        assertEquals(1, fine.asked)

        val strict = Judge("STARTED_NOTHING")
        val started = Scripted(dispatch, promise)
        LlmBrain(started, "rules", deskTools, judge = strict).reply("打开它", ToolRecorder())
        assertEquals(2, started.seen.size)
        assertEquals(0, strict.asked)

        val noticed = Scripted(promise)
        LlmBrain(noticed, "rules", deskTools, judge = strict).notice("Task A finished", ToolRecorder())
        assertEquals(1, noticed.seen.size)
        assertEquals(0, strict.asked)
    }

    // A desk without task-dispatch tools (the AI phone setup) can't start work even if it says so, so it isn't judged
    @Test
    fun deskThatCannotStartWorkIsNotJudged() = runBlocking {
        val strict = Judge("STARTED_NOTHING")
        val model = Scripted(promise)
        LlmBrain(model, "rules", listOf(ToolSpec("ask_owner", "ask", "{}")), judge = strict).reply("帮我问问机主", ToolRecorder())
        assertEquals(1, model.seen.size)
        assertEquals(0, strict.asked)
    }
}
