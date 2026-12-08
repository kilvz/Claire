package com.wangzan101.mika.capsule

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.CurrentChat

/**
 * Which conversation the card will continue when the idle icon is clicked (pure logic): the one the user is in at the moment ([current], see [CurrentChat]; what was said in the capsule counts, see [started]); continue when there is no record
 *The most recent one read by the caller ([recent], only available when the process has just started and the old version has no records); if there is neither, it is a new dialogue card。
 *
 * [title] returns the title (user-given or the first sentence) of the conversation [CurrentChat.Open.id], or null when there is none yet.
 */
object CapsuleIdle {
    fun chat(current: CurrentChat?, recent: CardView.Chat?, title: (String) -> String? = { null }): CardView.Chat = when (current) {
        null -> recent ?: CardView.Chat(null)
        CurrentChat.Fresh -> CardView.Chat(null, fresh = true)
        // Remember that this is the one the user is in right now: results that ended in other conversations and are still lingering must not steal the card (see [CapsuleCards.of])
        is CurrentChat.Open -> CardView.Chat(current.id, title = title(current.id), current = true)
    }

    /**
   * When starting or continuing the conversation [conversationId] in the capsule, record it as the user's current conversation: click the idle icon next time to continue it,
   * Does not go back to the last opened app. If you can't write it, it won't affect your hair. Send。
     */
    fun started(store: ConversationStore, conversationId: String) {
        runCatching { store.setCurrent(CurrentChat.Open(conversationId)) }
    }
}
