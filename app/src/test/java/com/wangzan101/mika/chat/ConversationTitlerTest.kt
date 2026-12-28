package com.wangzan101.mika.chat

import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.model.ToolSpec
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConversationTitlerTest {
    @get:Rule val tmp = TemporaryFolder()

    /** A model that replies with fixed text; throws when [fail] is set and never replies when [hang] is set. */
    private class Titler(private val reply: String = "", private val fail: Boolean = false, private val hang: Boolean = false) : ChatModel {
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8_000, reasoning = false)
        val requests = mutableListOf<List<Message>>()
        var system: String? = null
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            this.system = system
            requests += messages
            if (fail) error("offline")
            if (hang) delay(60_000)
            return ModelReply(listOf(Part.Text(reply)), StopReason.EndTurn, null)
        }
    }

    private fun store() = ConversationStore(tmp.newFolder("c"))
    private fun text(m: Titler) = m.requests.single().flatMap { it.parts }.filterIsInstance<Part.Text>().joinToString("") { it.text }

    @Test fun titlesTheFirstMessageOnce() = runBlocking {
        val s = store()
        val id = s.newConversation()
        val m = Titler("附近的川菜")
        ConversationTitler.ensure(s, id, "帮我看看附近评分最高的川菜", models = { listOf(m) })
        assertEquals("附近的川菜", s.title(id))
        // A second attempt (the model puts it differently) changes nothing and makes no further request
        val again = Titler("别的名字")
        ConversationTitler.ensure(s, id, "第二句话", models = { listOf(again) })
        assertEquals("附近的川菜", s.title(id))
        assertTrue(again.requests.isEmpty())
    }

    @Test fun promptCarriesOnlyTheFirstMessage() = runBlocking {
        val m = Titler("订高铁票")
        ConversationTitler.generate(listOf(m), "订明天的高铁票")
        assertEquals("<message>\n订明天的高铁票\n</message>", text(m))
    }

    /** The first message asked on a browser page: the page description is not passed to the titling model, only what the user said. */
    @Test fun pageContextIsNotPartOfTheTitleInput() = runBlocking {
        val m = Titler("挑耳机")
        val first = com.wangzan101.mika.core.agent.AttachedPage.compose(
            com.wangzan101.mika.core.agent.AttachedPage.Page("https://shop.example.com/s", "搜索结果"), "挑一个评价最好的")
        assertEquals("挑耳机", ConversationTitler.generate(listOf(m), first))
        assertTrue(text(m).contains("挑一个评价最好的"))
        assertFalse(text(m).contains("shop.example.com"))
    }

    @Test fun notRegeneratedOnceTheConversationHasTurns() = runBlocking {
        val s = store()
        val id = s.newConversation()
        s.append(id, Turn("查天气", "晴", "succeeded"))
        val m = Titler("天气")
        ConversationTitler.ensure(s, id, "查天气", models = { listOf(m) })
        assertNull(s.title(id))
        assertTrue(m.requests.isEmpty())
        // An old conversation has no title, so the list still shows the first message
        assertEquals("查天气", s.list().single().title)
    }

    @Test fun failureLeavesNoTitle() = runBlocking {
        val s = store()
        val id = s.newConversation()
        ConversationTitler.ensure(s, id, "查天气", models = { listOf(Titler(fail = true)) })
        assertNull(s.title(id))
        s.append(id, Turn("查天气", "晴", "succeeded"))
        assertEquals("查天气", s.list().single().title)
    }

    @Test fun fallsBackToTheNextModelAndTimesOut() = runBlocking {
        assertEquals("天气", ConversationTitler.generate(listOf(Titler(fail = true), Titler("天气")), "查天气"))
        assertNull(ConversationTitler.generate(listOf(Titler(hang = true)), "查天气", timeoutMs = 50))
        assertNull(ConversationTitler.generate(emptyList(), "查天气"))
    }

    @Test fun screenOnlyMessageIsNotTitled() = runBlocking {
        val m = Titler("屏幕")
        val line = com.wangzan101.mika.core.screen.user.UserScreenMessage.line("abc")
        assertNull(ConversationTitler.generate(listOf(m), line))
        assertTrue(m.requests.isEmpty())
        // With a trailing remark only the remark is given to the model
        ConversationTitler.generate(listOf(m), line + "\n这是什么")
        assertEquals("<message>\n这是什么\n</message>", text(m))
    }

    @Test fun cleansTheReply() {
        assertEquals("附近的川菜", ConversationTitler.clean("「附近的川菜」"))
        assertEquals("附近的川菜", ConversationTitler.clean("标题：附近的川菜。"))
        assertEquals("Book train", ConversationTitler.clean("\"Book train\"\n多余的解释"))
        // Overly long replies are not titles (when answering, explaining, or refusing): reject them, don't truncate a piece to make do
        assertNull(ConversationTitler.clean("一".repeat(40)))
        assertNull(ConversationTitler.clean("抱歉，我无法直接打开您设备上的设置，但可以告诉你怎么看"))
        assertEquals("一".repeat(16), ConversationTitler.clean("一".repeat(16)))
        assertNull(ConversationTitler.clean("  \n "))
        assertNull(ConversationTitler.clean("「」"))
    }

    @Test fun titleInTheWrongScriptIsIgnoredAndTheNextModelIsTried() = runBlocking {
        val chinese = Titler("附近的川菜")
        val english = Titler("Nearby Sichuan restaurant")
        assertEquals("Nearby Sichuan restaurant",
            ConversationTitler.generate(listOf(chinese, english), "find a restaurant nearby"))
        assertNull(ConversationTitler.generate(listOf(Titler("附近的川菜")), "find a restaurant nearby"))
    }

    @Test fun titleCarriesLanguageDirective() = runBlocking {
        val s = store()
        val id = s.newConversation()
        val m = Titler("Open WhatsApp")
        ConversationTitler.ensure(s, id, "open whatsapp say hello to Ved", models = { listOf(m) }, language = "en")
        val capturedSystemPrompt = m.system!!
        assertTrue(capturedSystemPrompt.contains("Communication & Reasoning Language"))
        assertTrue(capturedSystemPrompt.contains("final replies in English"))
        assertEquals("Open WhatsApp", s.title(id))
    }

    @Test fun nullAndSystemMirrorUserPromptWithoutFabricatedTag() = runBlocking {
        for (language in listOf(null, "", "system")) {
            val m = Titler("Open WhatsApp")
            ConversationTitler.generate(listOf(m), "open whatsapp say hello to Ved", language = language)
            val capturedSystemPrompt = m.system!!
            assertTrue(capturedSystemPrompt.contains("Always mirror the language of the user's prompt"))
            assertFalse(capturedSystemPrompt.contains("final replies in English."))
            assertFalse(capturedSystemPrompt.contains("final replies in Chinese"))
        }
    }

    @Test fun cjkAndAlphabeticTitlesUseDifferentLimits() = runBlocking {
        assertEquals("界".repeat(16), ConversationTitler.generate(listOf(Titler("界".repeat(16))), "帮我起个标题", language = "zh"))
        assertNull(ConversationTitler.generate(listOf(Titler("界".repeat(17))), "帮我起个标题", language = "zh"))
        assertEquals("a".repeat(40), ConversationTitler.generate(listOf(Titler("a".repeat(40))), "name this", language = "en"))
        assertNull(ConversationTitler.generate(listOf(Titler("a".repeat(41))), "name this", language = "en"))
    }

    @Test fun mixedScriptTitleUsesDeterministicLimit() = runBlocking {
        for (cjk in listOf("界", "豈", "\uD840\uDC00")) {
            // Any CJK character counts as 16: reject if it exceeds the limit
            assertNull(cjk, ConversationTitler.generate(listOf(Titler("a".repeat(20) + cjk)), "帮我起个标题", language = "zh"))
            assertEquals(cjk, "a".repeat(10) + cjk, ConversationTitler.generate(listOf(Titler("a".repeat(10) + cjk)), "帮我起个标题", language = "zh"))
        }
    }

    /** When the lightweight model answers with a sentence (not a title), try the next model; if none look like a title, store nothing and let the UI use the first sentence. */
    @Test fun aReplyInsteadOfATitleFallsToTheNextModel() = runBlocking {
        val answering = Titler("抱歉，我无法直接打开您设备上的设置，不过你可以在设置里查看电池")
        assertEquals("查看电池状态", ConversationTitler.generate(listOf(answering, Titler("查看电池状态")), "打开设置看看电池"))
        assertNull(ConversationTitler.generate(listOf(answering), "打开设置看看电池"))
    }

    /** Legacy manual titles also lack a source marker; keep them when their length is exactly at the model limit. */
    @Test fun legacyAndRenamedTitlesAtTheLimitSurviveReopening() {
        val dir = tmp.newFolder("titles")
        val s = ConversationStore(dir)
        val legacy = s.newConversation()
        val renamed = s.newConversation()
        java.io.File(dir, "$legacy.title").writeText("项目".repeat(8))
        assertTrue(s.setTitle(renamed, "模型标题"))
        assertTrue(s.titleByModel(renamed))
        assertTrue(s.rename(renamed, "a".repeat(40)))

        val reopened = ConversationStore(dir)
        assertEquals("项目".repeat(8), reopened.title(legacy))
        assertEquals("a".repeat(40), reopened.title(renamed))
        assertFalse(reopened.titleByModel(renamed))
        assertFalse(reopened.setTitle(legacy, "新标题"))
    }

    @Test fun titleRoundTripsAndShowsInTheList() {
        val dir = tmp.newFolder("c")
        val a = ConversationStore(dir)
        val id = a.newConversation()
        assertFalse(a.setTitle(id, "  "))
        assertTrue(a.setTitle(id, "附近的川菜"))
        assertFalse(a.setTitle(id, "改一下"))
        a.append(id, Turn("帮我看看附近评分最高的川菜", "好", "succeeded"))
        val b = ConversationStore(dir)
        assertEquals("附近的川菜", b.title(id))
        assertEquals("附近的川菜", b.list().single().title)
        // The title does not go into the conversation file, and the turns still read back
        assertEquals(listOf("帮我看看附近评分最高的川菜"), b.turns(id).map { it.userText })
        assertNull(b.title("不存在"))
    }
}
