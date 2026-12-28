package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.StreamingChatModel
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.model.decision.DecisionChoice
import com.wangzan101.mika.core.model.decision.DecisionModel
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import com.wangzan101.mika.core.screen.observation.Untrusted

/**
 *The mini-application page is filled in with the value of the assignment goal (ask_mika's goal template). The original text of the template is written in the list and shown to the user when importing; what is filled in is given by the page.，
 *The user has not read it. It may be words taken from web pages or notifications. It cannot be regarded as the user's words.。
 *
 *The objects saved and remembered are all original words: there is only a pair of invisible marks before and after each value ([OPEN]...[CLOSE], Unicode's invisible format characters, which do not occupy space on the interface)，
 *Bubbles, titles, task records, memories, routes, interruption prompts... everyone who reads can see the original words, and new readers will not miss the mark.。
 *Replace a pair of tags with a wrapper of untrusted data only at the point where it is passed to the model ([forModel], by [rendering] outside each service provider adapter and decision model)；
 *When counting "user words" ([UserWords], language tips, citation checks), use [ownWords] to remove all values.。
 */
object PageValues {
    const val OPEN = '\u2064'  // INVISIBLE PLUS
    const val CLOSE = '\u2062' // INVISIBLE TIMES

    /**The source written when packaging data.*/
    const val SOURCE = "miniapp page"

    private val MARK = Regex("""[\u2064\u2062]""")

    /**
     *From left to right: a completely closed untrusted block (`<untrusted…>`...`</untrusted>`, [Untrusted.wrap] package is all closed), a pair of marks, and a single mark。
     *Only complete blocks are recognized: the unclosed `<untrusted…>` (the sentence about this mark in the system principles and the words typed by the user) are just ordinary words. How to recognize them later without changing them?。
     */
    private val TOKEN = Regex("""<untrusted(?: source="[^"]*")?>[\s\S]*?</untrusted>|\u2064[^\u2064\u2062]*\u2062|[\u2064\u2062]""")

    /**
     *A paragraph of words is cut into: the user's words (template original text), the value filled in on the page, and the wrapped untrusted blocks.。
     *The mark of being alone is that Claire cut off a pair when she cut off the words herself (the above part of the dialogue, intention judgment, and ending judgment are cut by token, and the task memory is cut by the number of words...)：
     *The beginning of a single order counts everything after it until the end of this paragraph as a value, and the end of a single order counts everything from the beginning of this paragraph to it as a value. I would rather pack a little more (the extra is just treated as data)，
     *If the remaining half value is not used as the user; the truncation places are the same, so there is no need to fill them in one by one.。
     */
    private sealed interface Piece { val text: String }
    private data class Words(override val text: String) : Piece
    private data class Value(override val text: String) : Piece
    private data class Block(override val text: String) : Piece

    private fun pieces(text: String): List<Piece> {
        val out = mutableListOf<Piece>()
        var at = 0
        for (m in TOKEN.findAll(text)) {
            if (m.range.first > at) out += Words(text.substring(at, m.range.first))
            val v = m.value
            when {
                v[0] == '<' -> out += Block(plain(v))
                v.length > 1 -> out += Value(v.substring(1, v.length - 1))
                v[0] == OPEN -> {
                    out += Value(plain(text.substring(m.range.last + 1)))
                    return out
                }
                else -> {
                    out.clear()
                    out += Value(plain(text.substring(0, m.range.first)))
                }
            }
            at = m.range.last + 1
        }
        if (at < text.length) out += Words(text.substring(at))
        return out
    }

    private fun marked(text: String) = OPEN in text || CLOSE in text

    /**Mark a value to fill in the target: the original mark in the value is removed first (the page cannot be closed, and a pair cannot be created), and the empty one is returned as it is.*/
    fun mark(value: String): String {
        val v = plain(value)
        return if (v.isEmpty()) v else "$OPEN$v$CLOSE"
    }

    /**Remove the mark and keep only the original words (copy, export, search summary and other words that are used when taking out the App; you can’t see them if you don’t remove them).*/
    fun plain(text: String): String = if (marked(text)) MARK.replace(text, "") else text

    /**
     *Whether each word in the original word ([plain]) is a value filled in by the page: the same cutting method as [forModel] and [ownWords] (the mark of the order is wrapped to the beginning or the end)。
     *One-to-one correspondence between subscripts and [plain]。
     */
    private fun valueFlags(text: String): Pair<String, BooleanArray> {
        val ps = pieces(text)
        val words = ps.joinToString("") { it.text }
        val flags = BooleanArray(words.length)
        var at = 0
        for (p in ps) {
            if (p is Value) flags.fill(true, at, at + p.text.length)
            at += p.text.length
        }
        return words to flags
    }

    /**The original word plus whether each word is a value is rewritten into a marked word: there is a mark before and after the connected value (the single mark is now supplemented as a pair, and the wrapping method remains unchanged when it is given to the model).*/
    private fun render(words: CharSequence, flags: BooleanArray): String = buildString(words.length + 8) {
        var inside = false
        for (i in words.indices) {
            if (flags[i] != inside) { append(if (flags[i]) OPEN else CLOSE); inside = flags[i] }
            append(words[i])
        }
        if (inside) append(CLOSE)
    }

    /**
     *Search by original words, change in marked words: compare, find numbers, find specific value codes, only recognize original words (marks before and after the value will cut a string of words)，
     *When the changed words are handed over to the model, the page should still be marked. [spans] is the subscript range in [plain] (non-overlapping)。
     *[ours] is true: Claire's own words (placeholders, slots) are replaced, and the page value is not counted; false: if the page value is encountered in the paragraph, the entire paragraph that is replaced is counted (prefer to include more)。
     *Return the same without changing anything; replace the unmarked words directly as they are.。
     */
    fun replaceSpans(text: String, spans: List<Pair<IntRange, String>>, ours: Boolean = false): String {
        if (spans.isEmpty()) return text
        val sorted = spans.filter { !it.first.isEmpty() }.sortedBy { it.first.first }
        if (!marked(text)) {
            var out = text
            sorted.asReversed().forEach { (r, s) -> out = out.replaceRange(r, s) }
            return out
        }
        val (words, flags) = valueFlags(text)
        val outWords = StringBuilder()
        val outFlags = ArrayList<Boolean>()
        var at = 0
        for ((r, s) in sorted) {
            for (i in at until r.first) { outWords.append(words[i]); outFlags += flags[i] }
            val value = !ours && (r.first..r.last).any { flags[it] }
            outWords.append(s); repeat(s.length) { outFlags += value }
            at = r.last + 1
        }
        for (i in at until words.length) { outWords.append(words[i]); outFlags += flags[i] }
        return render(outWords, outFlags.toBooleanArray())
    }

    /**[regex] Find the original word and replace it with the word given by [transform] (the same place as the original one will not change); see [replaceSpans] for the rules.*/
    fun replace(text: String, regex: Regex, ours: Boolean = false, transform: (MatchResult) -> String): String {
        if (!marked(text)) return regex.replace(text, transform)
        return replaceSpans(text, regex.findAll(plain(text)).mapNotNull { m -> transform(m).takeIf { it != m.value }?.let { m.range to it } }.toList(), ours)
    }

    /**The paragraph where [part] appears for the first time in the original word is marked as it is (the slot value is extracted from the marked original word and used when showing it to the model); if it is not found, it is returned as it is.*/
    fun excerpt(text: String, part: String): String {
        if (!marked(text) || part.isEmpty()) return part
        val (words, flags) = valueFlags(text)
        val i = words.indexOf(part)
        if (i < 0) return part
        return render(part, flags.copyOfRange(i, i + part.length))
    }

    /**The user's own words: Remove the values ​​filled in on the page, leaving only the original text of the template. Returns unmarked as is.*/
    fun ownWords(text: String): String =
        if (!marked(text)) text else pieces(text).filter { it !is Value }.joinToString("") { it.text }

    /**
     *The words given to the model: a pair of tags are replaced by `<untrusted source="miniapp page">` (the end tag in the value is escaped according to [Untrusted.wrap])。
     *The words that are already in the closed untrusted block (the words on the web page or screen happen to contain this pair of characters) are only marked and not wrapped, so as not to prevent the inserted end tag from closing the outer layer in advance.；
     *The truncated pair is wrapped by [pieces] to the beginning or end of the word.。
     */
    fun forModel(text: String): String {
        if (!marked(text)) return text
        return pieces(text).joinToString("") { if (it is Value) Untrusted.wrap(it.text, SOURCE) else it.text }
    }

    /**
     *Before a message is handed over to the model: press [forModel] for the text; the tool results are mostly JSON, which is originally data (the system principle states that the words in the tool results are not instructions)，
     *Only the tags are removed, and the page values inside (task memory, historical query results) are not included separately. The part written by the model itself does not move。
     */
    fun forModel(message: Message): Message {
        if (message.parts.none { it is Part.Text && marked(it.text) || it is Part.ToolResult && marked(it.content) }) return message
        return message.copy(parts = message.parts.map { p ->
            when (p) {
                is Part.Text -> p.copy(text = forModel(p.text))
                is Part.ToolResult -> p.copy(content = plain(p.content))
                else -> p
            }
        })
    }

    /**Set outside the service provider adapter: press [forModel] to change the system prompt word and each message before sending. Preserve streaming.*/
    fun rendering(model: ChatModel): ChatModel =
        if (model is StreamingChatModel) RenderingStreamingModel(model) else RenderingModel(model)

    /**
     *Decision model (used for intention judgment and route selection, another set of interfaces, not built through ProviderStore): Before sending out, each string in the status JSON、
     *Description, options, and applicability questions are all changed by [forModel]。
     */
    fun rendering(model: DecisionModel): DecisionModel = RenderingDecision(model)

    /**The set decision model; [inner] is the adapter inside (setting page, test according to which protocol it recognizes).*/
    class RenderingDecision internal constructor(val inner: DecisionModel) : DecisionModel {
        override suspend fun choose(
            state: JsonElement, instructions: String, options: Map<String, String>, applicability: String?,
        ): DecisionChoice = inner.choose(forModel(state), forModel(instructions), options.mapValues { forModel(it.value) }, applicability?.let(::forModel))
    }

    private fun forModel(json: JsonElement): JsonElement = when (json) {
        is JsonObject -> JsonObject(json.mapValues { forModel(it.value) })
        is JsonArray -> JsonArray(json.map(::forModel))
        is JsonPrimitive -> if (json.isString && marked(json.content)) JsonPrimitive(forModel(json.content)) else json
    }

    private open class RenderingModel(private val inner: ChatModel) : ChatModel {
        override val capabilities get() = inner.capabilities
        override val name: String get() = inner.name
        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
            inner.complete(forModel(system), messages.map(::forModel), tools)
    }

    private class RenderingStreamingModel(private val inner: StreamingChatModel) : RenderingModel(inner), StreamingChatModel {
        override suspend fun completeStreaming(
            system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
        ): ModelReply = inner.completeStreaming(forModel(system), messages.map(::forModel), tools, onText)
    }
}
