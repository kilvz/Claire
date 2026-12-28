package com.wangzan101.mika.capsule

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.CurrentChat
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * Which conversation the card continues when the idle icon is tapped: the one the user is currently in inside the App ([CurrentChat]); when there is no record, the most recent one (the fallback read by the caller),
 * A newly started conversation with no messages yet is a new-conversation card. Pure logic, no disk access; only [CapsuleIdle.started] reads and writes the conversation record in the temp directory.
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

    /** A conversation started or continued in the capsule is recorded as the current conversation (reading and writing the real conversation directory): tapping the idle icon again resumes it, not the one last opened in the App. */
    @Test fun aConversationStartedInTheCapsuleBecomesCurrent() {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.setCurrent(CurrentChat.Open("c-app"))
        CapsuleIdle.started(store, "c-capsule")
        assertEquals("c-capsule", CapsuleIdle.chat(store.currentChat(), recent).target)
        // Persisted on disk: after a process restart, this is still the one read back
        assertEquals(CurrentChat.Open("c-capsule"), ConversationStore(dir).currentChat())
    }
}
