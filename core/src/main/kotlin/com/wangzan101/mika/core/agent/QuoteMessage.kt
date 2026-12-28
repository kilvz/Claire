package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.takeWhole

/**
 * How a user message that quotes an earlier message is written: the first line states whose words are quoted (fixed
 * English the model understands at a glance; the conversation page recognizes this line), then every line starting
 * with "> " is the quoted content, and after a blank line come the user's words this time. For example
 * ```
 * > [Quoting your earlier reply]
 * > Light rain tomorrow morning…
 *
 * Should I bring an umbrella?
 * ```
 * This text is stored in the conversation and handed to the task verbatim (new tasks and interjected messages alike),
 * so this is exactly what the model sees; the conversation page uses it to draw the quoted content as a small pale
 * block above the bubble. The quoted part: language hints and the reply language check do not count it; memory and
 * skill quotes count it only when what is quoted is the user's own words (see [UserWords]). Text in old conversations
 * has no such line and is shown as-is.
 */
object QuoteMessage {
    /** Whose words are quoted: Claire's reply, or something the user said. */
    enum class From(val header: String) {
        Mika("> [Quoting your earlier reply]"),
        You("> [Quoting my earlier message]"),
    }

    /** At most this many characters of quoted content are handed to the model; the rest is cut off and "…" is appended. */
    const val MAX_CHARS = 1000

    /** 多段编号格式里「> 1. 原文」的序号行;批注行的前缀。 */
    private val ITEM = Regex("> (\\d+)\\. (.+)")
    private const val NOTE_MARK = "批注："
    private const val USER_NOTE = ">$NOTE_MARK"
    private const val LEGACY_NOTE = ">    $NOTE_MARK"
    private const val ESCAPED_CONTINUATION = ">| "

    data class Quote(val from: From, val text: String)

    /** A message split apart: [quote] is the quoted message (null when nothing is quoted), [words] are the user's words this time (the original text when nothing is quoted). */
    data class Parsed(val quote: Quote?, val words: String)

    /** 同一条回复里选中的一段引文:[text] 是引的原文,[note] 是用户给这段写的批注(没有就是空串)。 */
    data class AnnotatedQuote(val text: String, val note: String = "", val legacyNote: Boolean = false) {
        /** 旧格式的缩进行也可能是引文的一部分，只有用户改过才按新批注写回。 */
        fun withNote(value: String) = if (value == note) this else copy(note = value, legacyNote = false)
    }

    /** 同一条回复里选中的多段引文(也可能只有一段)。 */
    data class Quotes(val from: From, val items: List<AnnotatedQuote>)

    /** 拆开的一句话:[quotes] 是多段引文(没引为 null),[words] 是用户这次说的话。 */
    data class ParsedQuotes(val quotes: Quotes?, val words: String)

    private fun parsedItem(text: String, note: String, legacyNote: Boolean): AnnotatedQuote =
        AnnotatedQuote(text, note.removePrefix(if (legacyNote) LEGACY_NOTE else USER_NOTE), legacyNote)

    /**Quoted content: remove leading and trailing blanks, truncate and add "..." if it exceeds [max].*/
    fun clip(text: String, max: Int = MAX_CHARS): String {
        val t = text.trim()
        return if (t.length <= max) t else t.takeWhole(max).trimEnd() + "…"
    }

    /**
     *The quotation comes first and the words follow; when there is no quotation or the quoted content is empty, it is the original words. The quoted content is cut off by [max] (the user quotes in the input box is [MAX_CHARS];
     *The front desk does not cut off when handing over the complete results of one task to another)。
     */
    fun compose(quote: Quote?, words: String, max: Int = MAX_CHARS): String {
        val body = quote?.let { clip(it.text, max) }?.takeIf { it.isNotEmpty() } ?: return words
        val block = (listOf(quote.from.header) + body.lines().map { if (it.isBlank()) ">" else "> $it" }).joinToString("\n")
        return if (words.isEmpty()) block else "$block\n\n$words"
    }

    /**
     * 多段引用在前,话在后:只有一段且没有批注时走旧的单条格式(与 [compose] 的旧版逐字节一致);
     * 否则写成编号块——每段一行「> 序号. 原文」,多行引文的续行缩进 4 格,批注行以「>批注：」开头。
     * 引文按 [max] 累计截断:前一段用剩的额度才给后一段。
     */
    fun compose(quotes: Quotes, words: String, max: Int = MAX_CHARS): String {
        val single = quotes.items.singleOrNull()
        if (single != null && single.note.isBlank()) {
            return compose(Quote(quotes.from, single.text), words, max)
        }
        var remaining = max
        val kept = mutableListOf<AnnotatedQuote>()
        for (item in quotes.items) {
            val t = item.text.trim()
            if (t.isEmpty()) continue
            if (remaining <= 0) break
            kept += item.copy(text = clip(item.text, remaining), note = item.note.trim().lines().joinToString(" "))
            remaining -= t.length
        }
        if (kept.isEmpty()) return words
        val block = buildString {
            append(quotes.from.header)
            var i = 0
            for (item in kept) {
                i++
                val lines = item.text.lines()
                append('\n').append("> ").append(i).append(". ").append(lines.first())
                for (l in lines.drop(1)) {
                    val line = if (l.isBlank()) ">" else ">    $l"
                    append('\n').append(if (line.startsWith(LEGACY_NOTE)) ESCAPED_CONTINUATION + l else line)
                }
                if (item.note.isNotBlank()) {
                    val prefix = if (item.legacyNote) LEGACY_NOTE else USER_NOTE
                    append('\n').append(prefix).append(item.note)
                }
            }
        }
        return if (words.isEmpty()) block else "$block\n\n$words"
    }

    fun parse(text: String): Parsed {
        val lines = text.lines()
        val from = From.entries.firstOrNull { it.header == lines.firstOrNull()?.trim() } ?: return Parsed(null, text)
        var i = 1
        val quoted = mutableListOf<String>()
        while (i < lines.size && lines[i].startsWith(">")) {
            quoted += lines[i].removePrefix(">").removePrefix(" ")
            i++
        }
        return Parsed(Quote(from, quoted.joinToString("\n").trim()), lines.drop(i).joinToString("\n").trim())
    }

    /** 拆开的一句话:兼容旧的单条格式和多段编号格式。 */
    fun parseQuotes(text: String): ParsedQuotes {
        val lines = text.lines()
        val from = From.entries.firstOrNull { it.header == lines.firstOrNull()?.trim() }
            ?: return ParsedQuotes(null, text)
        // 只在开头连续的引用行内识别编号。任何歧义都按整段单条引用处理，不能把剩余行交给正文。
        fun single(): ParsedQuotes {
            val parsed = parse(text)
            val item = AnnotatedQuote(parsed.quote?.text.orEmpty())
            return ParsedQuotes(Quotes(from, listOf(item)), parsed.words)
        }
        val items = mutableListOf<AnnotatedQuote>()
        var i = 1
        while (i < lines.size && lines[i].startsWith(">")) {
            val item = ITEM.matchEntire(lines[i]) ?: return single()
            if (item.groupValues[1] != (items.size + 1).toString()) return single()
            val passage = StringBuilder(item.groupValues[2])
            i++
            while (i < lines.size) {
                val line = lines[i]
                when {
                    line == ">" -> passage.append('\n')
                    line.startsWith(LEGACY_NOTE) -> break
                    line.startsWith(">    ") -> passage.append('\n').append(line.removePrefix(">    "))
                    line.startsWith(ESCAPED_CONTINUATION) -> passage.append('\n').append(line.removePrefix(ESCAPED_CONTINUATION))
                    else -> break
                }
                i++
            }
            // 每段最多一条批注，且必须在段尾。再次遇到批注或续行时，下一轮会退回单条引用。
            val next = lines.getOrNull(i).orEmpty()
            val legacy = next.startsWith(LEGACY_NOTE)
            val note = if (legacy || next.startsWith(USER_NOTE)) lines[i++] else ""
            items += parsedItem(passage.toString(), note, legacy)
        }
        if (items.isEmpty() || items.singleOrNull()?.note?.isBlank() == true) return single()
        return ParsedQuotes(Quotes(from, items), lines.drop(i).joinToString("\n").trim())
    }

    /** The words with the quote removed; without a quote the text is returned as-is. */
    fun words(text: String): String = parse(text).words
}
