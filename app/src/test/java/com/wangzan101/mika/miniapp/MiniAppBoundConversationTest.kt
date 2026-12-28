package com.wangzan101.mika.miniapp

import com.wangzan101.mika.core.miniapp.ActionResult
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.IndexApp
import com.wangzan101.mika.core.miniapp.PageCaller
import com.wangzan101.mika.core.miniapp.MiniAppEntry
import com.wangzan101.mika.core.miniapp.MiniAppPort
import com.wangzan101.mika.core.miniapp.SaveOutcome
import com.wangzan101.mika.core.miniapp.SaveRequest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Mini-app bound conversation (design doc §11.2) in the desk conversation: the mini-app is bound to the child conversation that created it; "Modify" opens the desk conversation it belongs to,
 * and what the user says there is handled by the desk opening a new child conversation. That new child conversation must also start as a bound conversation (pre-expanded, with a card).
 */
class MiniAppBoundConversationTest {
    private fun entry(id: String, conversation: String?) = MiniAppEntry(id, id, 1, 0L, 0L, 0L, AppOrigin.Own, conversation)

    // child conversation → desk conversation
    private val parents = mapOf("child-1" to "desk", "child-2" to "desk", "other-child" to "other")

    @Test fun aNewDeskChildFindsTheAppBoundToItsSibling() {
        val entries = listOf(entry("ledger-3f9a", "child-1"))
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "child-2", parents::get))
        // the desk conversation itself is also recognized (when "Send Claire to do it" or the suggested "OK" starts a task directly in the bound conversation)
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "desk", parents::get))
    }

    @Test fun aNewDeskChildFindsTheAppBoundToItsDesk() {
        // not yet bound when "Modify" is used: open a new conversation and bind it; what the user says there is also handed to the child conversation via the desk
        val entries = listOf(entry("ledger-3f9a", "desk"))
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "child-1", parents::get))
    }

    @Test fun otherConversationsStayUnbound() {
        val entries = listOf(entry("ledger-3f9a", "child-1"), entry("price-8c21", null))
        assertNull(MiniApps.boundInDesk(entries, "other-child", parents::get))
        assertNull(MiniApps.boundInDesk(entries, "plain", parents::get))
    }

    @Test fun ownBindingWinsThenTheLatestInTheDesk() {
        val entries = listOf(entry("ledger-3f9a", "child-2"), entry("price-8c21", "child-1"))
        // Bindings on the child itself take priority
        assertEquals("ledger-3f9a", MiniApps.boundInDesk(entries, "child-2", parents::get))
        // All belong to the same foreground conversation: take the last one in the registry (most recently created or bound)
        assertEquals("price-8c21", MiniApps.boundInDesk(entries, "desk", parents::get))
    }

    @Test fun theTaskPortAnswersBoundToThroughTheDesk() {
        val base = object : MiniAppPort {
            override fun list(): List<IndexApp> = emptyList()
            override fun card(id: String): String? = null
            override fun file(id: String, path: String): String? = null
            override fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult = error("unused")
            override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult = error("unused")
            override fun undo(id: String, batch: Long, source: String): ActionResult = error("unused")
            override fun batchOf(id: String, table: String, row: Long): Long? = null
            override suspend fun save(req: SaveRequest): SaveOutcome = error("unused")
            override fun boundTo(conversationId: String): String? = null
            override fun signals(id: String, signals: Set<String>) {}
        }
        val port = MiniAppTaskPort(base, { null }, { }, bound = { if (it == "child-2") "ledger-3f9a" else null })
        assertEquals("ledger-3f9a", port.boundTo("child-2"))
        assertNull(port.boundTo("plain"))
    }
}
