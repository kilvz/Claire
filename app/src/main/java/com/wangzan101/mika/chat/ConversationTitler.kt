package com.wangzan101.mika.chat

import java.lang.Character.UnicodeScript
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
 * If it can't produce one (no model, error, timeout, reply doesn't look like a title, see [clean]), try the next model; if none work, record nothing and the UI keeps using the first sentence.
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
        return (RoleCall(models.distinct(), timeoutMs).call("conversation_title", systemPrompt, messages, parse = { raw -> clean(raw)?.takeUnless { scriptsDiffer(words, it) } }) as? RoleCall.Reply.Ok)?.value
    }

    /** True when one text has CJK characters and the other has none, so a title never changes the message's language. */
    private fun scriptsDiffer(input: String, title: String): Boolean = hasCjk(title) != hasCjk(input)

    private val TAG = Regex("</?\\s*message\\s*>", RegexOption.IGNORE_CASE)

    /** Whether a reply is accepted as a title, rules in [ModelName]: too long (answering, explaining, refusing instead of titling) or empty gives null; no truncating a chunk to make do. */
    fun clean(raw: String): String? = ModelName.accept(raw, ModelName.Title)

    /** Identifies scripts by code point, including compatibility Han characters and Han characters outside the BMP. */
    private fun hasCjk(text: String): Boolean {
        var index = 0
        while (index < text.length) {
            val codePoint = Character.codePointAt(text, index)
            when (UnicodeScript.of(codePoint)) {
                UnicodeScript.HAN, UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA, UnicodeScript.HANGUL -> return true
                else -> Unit
            }
            index += Character.charCount(codePoint)
        }
        return false
    }
}
