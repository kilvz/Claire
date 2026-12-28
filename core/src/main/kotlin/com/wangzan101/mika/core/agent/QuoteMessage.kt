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

    /** The numbered line "> 1. text" in the multi-item numbered format; the prefix of a note line. */
    private val ITEM = Regex("> (\\d+)\\. (.+)")
    private const val NOTE_MARK = "Note: "
    private const val USER_NOTE = ">$NOTE_MARK"
    /** Old indented note lines written before the English marker; kept byte-identical so stored messages still parse and round-trip. */
    private const val LEGACY_NOTE = ">    批注："
    /** Compact note lines written with the old Chinese marker; accepted on input and written back with the English marker. */
    private const val LEGACY_USER_NOTE = ">批注："
    private const val ESCAPED_CONTINUATION = ">| "

    data class Quote(val from: From, val text: String)

    /** A message split apart: [quote] is the quoted message (null when nothing is quoted), [words] are the user's words this time (the original text when nothing is quoted). */
    data class Parsed(val quote: Quote?, val words: String)

    /** One quoted passage selected within the same reply: [text] is the quoted original, [note] is the note the user wrote for it (empty string when none). */
    data class AnnotatedQuote(val text: String, val note: String = "", val legacyNote: Boolean = false) {
        /** Indented lines in the old format may also be part of the quote; only write back as a new note when the user changed it. */
        fun withNote(value: String) = if (value == note) this else copy(note = value, legacyNote = false)
    }

    /** Multiple quoted passages selected within the same reply (may also be just one). */
    data class Quotes(val from: From, val items: List<AnnotatedQuote>)

    /** A split message: [quotes] are the quoted passages (null when nothing is quoted), [words] are what the user said this time. */
    data class ParsedQuotes(val quotes: Quotes?, val words: String)

    private fun parsedItem(text: String, note: String, legacyNote: Boolean): AnnotatedQuote {
        val prefix = listOf(LEGACY_NOTE, LEGACY_USER_NOTE, USER_NOTE).firstOrNull { note.startsWith(it) } ?: USER_NOTE
        return AnnotatedQuote(text, note.removePrefix(prefix), legacyNote)
    }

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
     * Quoted passages first, words after: with a single passage and no note, use the old single-item format (byte-identical to the previous [compose]);
     * otherwise write a numbered block — one line "> index. text" per passage, continuation lines of a multi-line quote indented 4 spaces, note lines starting with ">Note: ".
     * Quotes are truncated cumulatively by [max]: the next passage only gets what the previous one left over.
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

    /** A split message: compatible with both the old single-item format and the multi-item numbered format. */
    fun parseQuotes(text: String): ParsedQuotes {
        val lines = text.lines()
        val from = From.entries.firstOrNull { it.header == lines.firstOrNull()?.trim() }
            ?: return ParsedQuotes(null, text)
        // Only recognise numbering within the contiguous quote lines at the start. Any ambiguity is treated as one single-item quote; the remaining lines must not be handed to the body.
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
            // At most one note per passage, and it must be at the end of the passage. On another note or continuation line, the next round falls back to a single-item quote.
            val next = lines.getOrNull(i).orEmpty()
            val legacy = next.startsWith(LEGACY_NOTE)
            val note = if (legacy || next.startsWith(USER_NOTE) || next.startsWith(LEGACY_USER_NOTE)) lines[i++] else ""
            items += parsedItem(passage.toString(), note, legacy)
        }
        if (items.isEmpty() || items.singleOrNull()?.note?.isBlank() == true) return single()
        return ParsedQuotes(Quotes(from, items), lines.drop(i).joinToString("\n").trim())
    }

    /** The words with the quote removed; without a quote the text is returned as-is. */
    fun words(text: String): String = parse(text).words
}
