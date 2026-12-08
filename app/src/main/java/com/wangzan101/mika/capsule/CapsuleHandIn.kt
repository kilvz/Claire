package com.wangzan101.mika.capsule

import com.wangzan101.mika.chat.UserScreenSend
import com.wangzan101.mika.core.screen.user.CapturedScreen
import kotlinx.coroutines.launch

/**
 * A word [words] handed in from elsewhere (default digital assistant) and the current screen [shot]: Same as the "send screen" on the capsule, send to [expand] and the conversation in the card will expand.
 *When free, continue the conversation the user is currently in (see [loadIdle]); then the card follows that conversation to see the answer. That card has no input box (you need to accept and agree),
 * Send the idle card to the next conversation. It will still be issued when the capsule is closed (which card to choose only depends on the task status, not whether the capsule is displayed or not))。
 * Pause Mika, do not send during teaching, prompt a sentence, return false; after sending, use this sentence to give it to whoever adjusts [sent]. Called in the main thread and run in the coroutine of the capsule (it will not be interrupted when the assistant panel is closed))。
 */
internal fun CapsuleController.handIn(shot: CapturedScreen?, words: String, sent: (CardInputKind) -> Unit): Boolean {
    if (sendBlocked()) return false
    scope.launch {
        val chat = loadIdle()
        val card = CapsuleCards.of(model.cardRuns(), follow, chat)
        val input = card?.let(CapsuleCards::input)?.kind
        val (target, kind) = if (card != null && input != null) card to input else chat to CardInputKind.Start
        if (shot == null) {
            submit(target, kind, words, CapsuleCards.conversationOf(target))
            refresh()
            sent(kind)
            return@launch
        }
        UserScreenSend.send(
            context, scope, shot, words,
            conversationId = { CapsuleCards.conversationOf(target) ?: com.wangzan101.mika.chat.ConversationStore.shared(context).newConversation() },
            onExpired = {},
        ) { text, conversationId ->
            submit(target, kind, text, conversationId)
            refresh()
            sent(kind)
        }
    }
    return true
}
