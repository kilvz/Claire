package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.core.agent.QuoteMessage
import com.wangzan101.mika.core.agent.AttachedPage
import com.wangzan101.mika.core.miniapp.PageValues
import com.wangzan101.mika.core.screen.user.UserScreenMessage

/**
 * Whether turn [turn] (0-based) can be used as a branch point right now: the turn is in range, that turn has finished, and the conversation is not blocked ([blocked]: a task is running or queued,
 * deletion is in progress, the composer is busy, etc., computed by the caller). Whether the menu shows "Branch from here" and whether tapping it does anything both depend only on this.
 */
internal fun canBranchAt(exchanges: List<Exchange>, turn: Int, blocked: Boolean): Boolean =
    !blocked && turn in exchanges.indices && exchanges[turn].status.branchable

/** In the [turn] round, can we "ask again from here", can we edit in place, and resend after editing: can we branch ([canBranchAt]), and what the user said in this round is not empty. Just look at it for menus and actions.*/
internal fun canRetryAt(exchanges: List<Exchange>, turn: Int, blocked: Boolean): Boolean =
    canBranchAt(exchanges, turn, blocked) && exchanges[turn].goal.isNotBlank()

/** The turn number in a message key `<prefix><turn>`; null for messages of another kind. */
private fun turnOf(key: String, prefix: String): Int? =
    if (key.startsWith(prefix)) key.removePrefix(prefix).toIntOrNull() else null

/** Only trusts this reply's own completion status, so it can be read even while later tasks are still running. */
internal fun readableReply(exchanges: List<Exchange>, key: String): Boolean {
    val turn = turnOf(key, "r") ?: return false
    val done = exchanges.getOrNull(turn)?.status as? ExchangeStatus.Done ?: return false
    return done.answer.isNotBlank()
}

/**
 * Whether the long-pressed message can be a branch point: returns the turn only for a Claire reply (`r<turn>`) when [canBranchAt] holds, otherwise null.
 * The user's own messages, steers, status cards and progress lines do not count.
 */
internal fun branchableTurn(exchanges: List<Exchange>, key: String, blocked: Boolean): Int? =
    turnOf(key, "r")?.takeIf { canBranchAt(exchanges, it, blocked) }

/** This turn has finished (succeeded, failed or was stopped all count); running, waiting for you and queued do not. */
internal val ExchangeStatus.branchable: Boolean
    get() = when (this) {
        is ExchangeStatus.Done, is ExchangeStatus.Failed, is ExchangeStatus.Cancelled -> true
        else -> false
    }

/** Result of "Ask again from here": the new conversation id, the prefilled text, and whether the original message carried attachments/screen that must be re-added. */
data class BranchRetry(
    val conversationId: String,
    val prefill: String,
    val needsReattach: Boolean,
    val failures: List<com.wangzan101.mika.chat.RetryAttachmentResult> = emptyList(),
    val screenNeedsReattach: Boolean = false,
)

/**
 * Which of the user's own messages was long-pressed to "Ask again from here": returns the turn for `u<turn>` when [canRetryAt] holds, otherwise null.
 * Steers (`m…`), replies and status cards do not count.
 */
internal fun retryableTurn(exchanges: List<Exchange>, key: String, blocked: Boolean): Int? =
    turnOf(key, "u")?.takeIf { canRetryAt(exchanges, it, blocked) }

/** The text from the original message that can be asked again: strips the page note, quotes, attachment lines and the screen line; empty when only attachments/screen were sent. */
internal fun retryText(raw: String): String =
    UserScreenMessage.parse(AttachmentMessage.parse(QuoteMessage.words(AttachedPage.words(PageValues.plain(raw)))).words).words.trim()

/** The original message carried attachments or screen content: they are not carried over when asking again, so the UI uses this to prompt for re-adding them. */
internal fun needsReattach(raw: String): Boolean {
    val attached = AttachmentMessage.parse(QuoteMessage.words(AttachedPage.words(raw)))
    return attached.hasAttachments || UserScreenMessage.parse(attached.words).hasScreen
}

/**
 * Decomposes a sent user message `goal` into its editable text + quote and any attached
 * web-page / attachment / screen metadata that must be preserved across in-place edits.
 */
internal data class EditableMessageParts(
    val page: AttachedPage.Page?,
    val quote: QuoteMessage.Quotes?,
    val files: List<Pair<String, String>>,
    val screens: List<String>,
    val words: String,
) {
    val hasNonTextPayload: Boolean
        get() = page != null || files.isNotEmpty() || screens.isNotEmpty()

    fun canSave(newWords: String): Boolean = newWords.trim().isNotEmpty() || hasNonTextPayload

    /**
     * The edit screen keeps quotes in the pending list (annotations allowed, multiple segments allowed): reassemble them using the multi-segment form of [QuoteMessage.compose],
     * so the saved text can be read back; with a single segment and no annotation it is byte-identical to the single-quote form.
     */
    fun compose(newWords: String, newQuotes: QuoteMessage.Quotes?): String {
        var body = screens.foldRight(PageValues.plain(newWords).trim()) { id, acc -> UserScreenMessage.compose(id, acc) }
        if (files.isNotEmpty()) body = com.wangzan101.mika.core.agent.AttachmentLines.compose(body, files)
        body = if (newQuotes != null) QuoteMessage.compose(newQuotes, body) else body
        if (page != null) body = AttachedPage.compose(page, body)
        return body
    }

    /** This sentence does not include the attachment line (when resending, the attachment will be sent separately with the attachment, which will pick up the file line).*/
    fun withoutFiles(): String = copy(files = emptyList()).compose(words, quote)

    companion object {
        fun canSave(rawGoal: String, newWords: String): Boolean = parse(rawGoal).canSave(newWords)

        fun parse(raw: String): EditableMessageParts {
            val paged = AttachedPage.parse(raw)
            val quoted = QuoteMessage.parseQuotes(paged.words)
            val attached = com.wangzan101.mika.core.agent.AttachmentLines.parse(quoted.words)
            val screened = UserScreenMessage.parse(attached.words)
            return EditableMessageParts(
                page = paged.page,
                quote = quoted.quotes,
                files = attached.files,
                screens = screened.screens,
                words = PageValues.plain(screened.words),
            )
        }
    }
}
