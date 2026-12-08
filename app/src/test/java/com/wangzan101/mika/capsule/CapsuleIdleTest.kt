package com.wangzan101.mika.capsule

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.CurrentChat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 点开空闲图标时卡片接着哪个对话:用户在 App 里所在的那个([CurrentChat]),没有记录时接着最近那个(调用方读出来的兜底),
 * 新开还没说话的对话是一张新对话卡片。纯逻辑,不读盘;只有 [CapsuleIdle.started] 那条读写临时目录里的对话记录。
 */
class CapsuleIdleTest {
    @get:Rule val tmp = TemporaryFolder()

    private val recent = CardView.Chat("c-old", title = "订票")

    @Test fun noRecordFallsBackToTheMostRecentConversation() {
        assertEquals(recent, CapsuleIdle.chat(null, recent))
        // Not a single conversation: a new-chat card
        assertEquals(CardView.Chat(null), CapsuleIdle.chat(null, null))
    }

    @Test fun aBrandNewConversationIsAFreshCard() {
        val card = CapsuleIdle.chat(CurrentChat.Fresh, recent)
        assertEquals(CardView.Chat(null, fresh = true), card)
        // No ID: the caller opens a new one when something is said in the card
        assertEquals(null, card.target)
    }

    @Test fun theConversationOnScreenWins() {
        val asked = mutableListOf<String>()
        val card = CapsuleIdle.chat(CurrentChat.Open("c-new"), recent) { id -> asked += id; "查快递" }
        assertEquals(CardView.Chat("c-new", title = "查快递", current = true), card)
        // Only its title is looked up: the fallback's title is not needed
        assertEquals(listOf("c-new"), asked)
        // It records that this is "the one the user is in right now", which stops the card side from letting an old task override it
        assertEquals(true, card.current)
    }

    /** A conversation without a title (it has an ID but no name yet) is still continued, only no title is written at the top of the card. */
    @Test fun aConversationWithoutATitleIsStillContinued() {
        val card = CapsuleIdle.chat(CurrentChat.Open("c-new"), recent) { null }
        assertEquals(CardView.Chat("c-new", title = null, current = true), card)
        assertEquals("c-new", card.target)
    }

    /** 在胶囊里开始或接着说的对话记为当前对话(读写真实的对话目录):再点开空闲图标接着它,不回到 App 里上次打开的那个。 */
    @Test fun aConversationStartedInTheCapsuleBecomesCurrent() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.setCurrent(CurrentChat.Open("c-app"))
        CapsuleIdle.started(store, "c-capsule")
        assertEquals("c-capsule", CapsuleIdle.chat(store.currentChat(), recent).target)
        // 记在盘上:进程重启后读到的也是它
        assertEquals(CurrentChat.Open("c-capsule"), ConversationStore(dir).currentChat())
    }
}
