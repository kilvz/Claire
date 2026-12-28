package com.wangzan101.mika.chat

import com.wangzan101.mika.core.model.RoleCall
import com.wangzan101.mika.core.agent.AttachedPage
import com.wangzan101.mika.core.agent.SystemPrompt
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelName
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.screen.user.UserScreenMessage

/**
 * The conversation title: the model is asked once when the first message is sent, and it is never changed afterwards. The model only gets the text of the first message
 * 起不出来(没模型、出错、超时、回得不像标题,见 [clean])就换下一个模型,都不行就什么都不记,界面照旧用第一句话。
 */
object ConversationTitler {
    const val TIMEOUT_MS = 8_000L
    private const val MAX_INPUT = 400

    /**
     * When conversation [id] has no title yet and no turn has been stored, generate one from [first] and record it. [models] are tried in order (lightweight models first, the main model as fallback).
     * Not generated when only a screen was sent and there is no text. Never throws (cancellation propagates as usual).
     */
    suspend fun ensure(
        store: ConversationStore,
        id: String,
        first: String,
        models: () -> List<ChatModel>,
        language: String? = null,
    ) {
        if (store.title(id) != null || store.turnCount(id) > 0) return
        val title = generate(models(), first, language = language) ?: return
        store.setTitle(id, title)
    }

    suspend fun generate(
        models: List<ChatModel>,
        first: String,
        timeoutMs: Long = TIMEOUT_MS,
        language: String? = null,
    ): String? {
        // A web-page description does not count as the first sentence; with only selected text and no typed words, title from the selected text
        val page = AttachedPage.parse(first)
        val said = page.words.ifBlank { page.page?.selection.orEmpty() }
        val words = UserScreenMessage.parse(said).words.takeWhole(MAX_INPUT)
        if (words.isBlank()) return null
        val input = "<message>\n" + words.replace(TAG, "") + "\n</message>"
        val messages = listOf(Message(Role.User, listOf(Part.Text(input)), Author.User))
        val systemPrompt = SystemPrompt.withLanguage(Prompts.role("conversation_title"), language)
        if (models.isEmpty()) return null
        return (RoleCall(models.distinct(), timeoutMs).call("conversation_title", systemPrompt, messages, parse = ::clean) as? RoleCall.Reply.Ok)?.value
    }

    /** True when one text has CJK characters and the other has none, so a title never changes the message's language. */
    private fun scriptsDiffer(input: String, title: String): Boolean = hasCjk(title) != hasCjk(input)

    private val TAG = Regex("</?\\s*message\\s*>", RegexOption.IGNORE_CASE)

    /** 回复当标题收不收,规则见 [ModelName]:超长(在回答、解释、拒绝而不是起标题)、空的为 null,不截一段凑数。 */
    fun clean(raw: String): String? = ModelName.accept(raw, ModelName.Title)
}
