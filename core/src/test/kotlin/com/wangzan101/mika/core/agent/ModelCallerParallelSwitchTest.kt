package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.SingleToolCall
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.search.WebSearch
import com.wangzan101.mika.core.search.WebSearchResult
import com.wangzan101.mika.core.testing.answerReply
import com.wangzan101.mika.core.tool.FakeScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The parallel tool-call switch is decided per request by the tools it carries: if screen-acting tools are present, keep one call per round (the main loop only executes the first screen action),
 * and only enable it when the tools are read-only and do not touch the screen.
 */
class ModelCallerParallelSwitchTest {
    private class Recording : ChatModel {
        override val name = "m"
        override val capabilities = Capabilities(toolCalls = true, vision = true, contextTokens = 32_000, reasoning = false)
        val single = mutableListOf<Boolean>()
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            single += SingleToolCall.active()
            return answerReply("ok")
        }
    }

    private val history = listOf(Message(Role.User, listOf(Part.Text("你好")), Author.User))
    private val search = object : WebSearch {
        override suspend fun search(query: String, count: Int): WebSearchResult = WebSearchResult.Success(emptyList())
    }

    @Test fun screenToolsInTheRequestKeepOneCallPerTurn() = runTest {
        val tools = toolDispatcher(FakeScreen(), webSearch = search)
        val all = tools.definitions()
        val screen = all.filter { tools.surfaceOf(it.name) != null }
        val reads = all.filter { tools.parallelSafe(it.name) }
        assertTrue("fixture has screen tools", screen.isNotEmpty())
        assertTrue("fixture has parallel reads", reads.any { it.name == "web_search" })
        assertTrue("screen tools are never parallel reads", screen.none { it in reads })

        val model = Recording()
        val caller = ModelCaller(model, tools, null, RetryPolicy.NONE, {}, { 0 }).also { it.reset("") }
        caller.ask(history, reads, step = 1)          // Read-only tools only: allow parallel
        caller.ask(history, reads + screen, step = 2) // Screen tools expanded: one per round
        caller.ask(history, all, step = 3)            // Full tool set: one per round
        caller.ask(history, screen, step = 4)         // Nothing parallelizable: one per round
        assertEquals(listOf(false, true, true, true), model.single)
    }
}
