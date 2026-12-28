package com.wangzan101.mika.voicecall

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.Turn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VoiceCallConversationTest {
    @get:Rule val tmp = TemporaryFolder()
    private val parents = mapOf("task-1" to "main")

    @Test fun `the chat page shows an ordinary conversation and the call attaches to it`() {
        assertEquals("main", VoiceCallConversation.pick("main", parents::get) { error("must not open a new one") })
    }

    @Test fun `the chat page sits in a front-desk task conversation, the call attaches back to its front-desk conversation, and the earlier call stays`() {
        assertEquals("main", VoiceCallConversation.pick("task-1", parents::get) { error("must not open a new one") })
    }

    @Test fun `the chat page is a blank new conversation, it claims the next one, the chat page moves onto it too, and reopening shows the same one`() {
        var showing: String? = null
        val claim = { "fresh".also { showing = it } }
        val first = VoiceCallConversation.pick(showing, parents::get, claim)
        assertEquals("fresh", first)
        assertTrue(showing == "fresh")
        assertEquals(first, VoiceCallConversation.pick(showing, parents::get) { error("must not open another one the second time") })
    }

    @Test fun `父对话删掉后在保留子对话里发起通话,落在子对话且不复活父对话`() {
        val store = ConversationStore(tmp.newFolder())
        store.setDeskParent("child", "parent")
        // Before the parent conversation's first turn is persisted, tasks dispatched within this process still belong to the parent conversation
        assertEquals("parent", VoiceCallConversation.pick("child", store::availableDeskParent) { error("不该新开") })

        store.append("parent", Turn("帮我查车次", "已派后台处理", "succeeded"))
        store.append("child", Turn("查明早车次", "七点发车", "succeeded"))
        store.delete("parent")

        val picked = VoiceCallConversation.pick("child", store::availableDeskParent) { error("不该新开") }
        assertEquals("child", picked)
        store.append(picked, Turn("改查后天的", "已查好", "succeeded"))
        assertFalse(store.exists("parent"))
        assertEquals(listOf("child"), store.list().map { it.id })
    }
}
