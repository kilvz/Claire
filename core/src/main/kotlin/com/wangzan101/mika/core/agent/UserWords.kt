package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.miniapp.PageValues
import com.wangzan101.mika.core.screen.user.UserScreenMessage
import com.wangzan101.mika.core.tool.ToolDispatcher

/**
 * 用户一句话里他自己的话(开局、插话、回答追问、前台核对派单的话一个口径)。语言提示和回答的语言检查只看他这次打的字([typed]);
 * 记忆、技能的引文、前台派单时核对的原话还认他引的自己说过的话([said]),引的 Mika 的回答不算。
 * 小应用页面填进派活目标的值([PageValues])在这里一律去掉,哪个调用方都一样(任务里、前台、引的自己那段里)。
 */
object UserWords {
    /**
     * [text] is the utterance with the screen description removed (see [UserScreenTurns]); then, in order, the browser page description ([ToolDispatcher.userWords]),
     * the quoted passage at the front ([QuoteMessage]), and the attachment lines at the end ([AttachmentLines]) are removed. When none of these apply, it is the original utterance; when only a passage was quoted, only text was selected, or only attachments were attached, it is empty.
     */
    fun typed(text: String, tools: ToolDispatcher): String = typed(tools.userWords(text))

    /** Beyond [typed], when the quote is the user's own earlier words the quoted passage counts too (the chat page quotes what he typed then) and goes first; when it quotes Claire's answer only [typed] counts. */
    fun said(text: String, tools: ToolDispatcher): String = said(tools.userWords(text))

    /**
     * The front-desk rule: the front desk has no tool dispatcher, so screen notes ([UserScreenMessage]) and browser page notes ([AttachedPage]) are stripped first, then the same as [said].
     * A quoted answer from Claire and attachment lines do not count as the user's words and fail front-desk dispatch checks.
     */
    fun saidToDesk(text: String): String = said(AttachedPage.words(UserScreenMessage.parse(text).words))

    /** [text] 已去掉各能力的说明。 */
    private fun typed(text: String): String = AttachmentLines.words(QuoteMessage.words(PageValues.ownWords(text)))

    private fun said(text: String): String {
        val words = PageValues.ownWords(text)
        val own = QuoteMessage.parse(words).quote?.takeIf { it.from == QuoteMessage.From.You }?.text
        return listOfNotNull(own, typed(words)).filter { it.isNotBlank() }.joinToString("\n")
    }
}
