package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.miniapp.PageValues
import com.wangzan101.mika.core.screen.user.UserScreenMessage
import com.wangzan101.mika.core.tool.ToolDispatcher

/**
 *The user's own words in one sentence (the same caliber for opening, interjecting, answering follow-up questions, and checking orders at the front desk). The language prompt and answer language check only looks at the words he typed this time ([typed]);
 * 记忆、技能的引文、前台派单时核对的原话还认用户写的批注和引的自己说过的话([said]),引的 Mika 的回答不算。
 *The values ​​([PageValues]) filled in the dispatch target on the small application page are all removed here, and it is the same for any caller (in the task, in the front desk, in the self-introduction section)。
 */
object UserWords {
    /**
     * [text] is the utterance with the screen description removed (see [UserScreenTurns]); then, in order, the browser page description ([ToolDispatcher.userWords]),
     * the quoted passage at the front ([QuoteMessage]), and the attachment lines at the end ([AttachmentLines]) are removed. When none of these apply, it is the original utterance; when only a passage was quoted, only text was selected, or only attachments were attached, it is empty.
     */
    fun typed(text: String, tools: ToolDispatcher): String = typed(tools.userWords(text))

    /** [typed] 之外,还认用户引的自己的话和亲手写的批注。旧批注和 Mika 原文的缩进行无法区分。 */
    fun said(text: String, tools: ToolDispatcher): String = said(tools.userWords(text))

    /**
     * The front-desk rule: the front desk has no tool dispatcher, so screen notes ([UserScreenMessage]) and browser page notes ([AttachedPage]) are stripped first, then the same as [said].
     * A quoted answer from Claire and attachment lines do not count as the user's words and fail front-desk dispatch checks.
     */
    fun saidToDesk(text: String): String = said(AttachedPage.words(UserScreenMessage.parse(text).words))

    /**[text] The description of each ability has been removed.*/
    private fun typed(text: String): String = AttachmentLines.words(QuoteMessage.words(PageValues.ownWords(text)))

    private fun said(text: String): String {
        val words = PageValues.ownWords(text)
        val parsed = QuoteMessage.parseQuotes(words)
        val quotes = parsed.quotes
        return buildList {
            if (quotes != null) {
                val own = quotes.from == QuoteMessage.From.You
                for (item in quotes.items) {
                    if (own) add(item.text)
                    if (own || !item.legacyNote) add(item.note)
                }
            }
            add(AttachmentLines.words(parsed.words))
        }.filter { it.isNotBlank() }.joinToString("\n")
    }
}
