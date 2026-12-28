package com.wangzan101.mika.voice

/*
 * Split text to be read aloud into segments: split while receiving during a call ([SentenceSplitter]), split by length when reading a whole reply ([splitForSpeech]).
 * The two splitting strategies differ (one to start speaking early, one to stay within a single request); sentence-end and clause punctuation is defined once here.
 * A period "." only counts as a sentence end when followed by whitespace (so 3.14 and URLs are not split).
 */

/** Sentence-ending punctuation (plus newline and "." followed by whitespace). */
private const val SENTENCE_END = "。！？!?…"

/** Clause-ending punctuation. */
private const val CLAUSE_END = "，,、：:"

/** Semicolons count as clause ends when reading a whole reply. */
private const val READ_CLAUSE_END = CLAUSE_END + "；;"

/**
 * Turns streaming reply text into speakable pieces: cut at sentence marks, and at commas once a piece is long
 * enough, so synthesis can start before the whole reply is written. Markdown decoration is dropped.
 */
class SentenceSplitter(private val minClause: Int = 8, private val maxPiece: Int = 120) {
    private val buffer = StringBuilder()

    fun push(delta: String): List<String> {
        buffer.append(delta)
        val out = mutableListOf<String>()
        while (true) {
            val cut = cutIndex() ?: break
            emit(buffer.substring(0, cut + 1))?.let(out::add)
            buffer.delete(0, cut + 1)
        }
        return out
    }

    /** What is left once the reply is complete. */
    fun flush(): String? {
        val rest = emit(buffer.toString())
        buffer.clear()
        return rest
    }

    private fun cutIndex(): Int? {
        for (i in buffer.indices) {
            val c = buffer[i]
            val strong = c in STRONG || (c == '.' && i + 1 < buffer.length && buffer[i + 1].isWhitespace())
            if (strong && clean(buffer.substring(0, i + 1)).isNotEmpty()) return i
            if (c in WEAK && clean(buffer.substring(0, i + 1)).length >= minClause) return i
        }
        if (buffer.length > maxPiece) {
            val space = buffer.lastIndexOf(" ", maxPiece).takeIf { it > maxPiece / 2 }
            return space ?: (maxPiece - 1)
        }
        return null
    }

    private fun emit(text: String): String? = clean(text).takeIf { it.isNotEmpty() }

    companion object {
        /** Semicolons also count as sentence ends when splitting while speaking: start speaking earlier in a call. */
        private const val STRONG = SENTENCE_END + "；;\n"
        private const val WEAK = CLAUSE_END
        private val DECORATION = Regex("""[*#`_~>|]+|\[(\d+)]""")
        private val SPACES = Regex("""\s+""")

        /** Removes markup a voice should not read out. */
        fun clean(text: String): String = text.replace(DECORATION, " ").replace(SPACES, " ").trim()
            .takeIf { it.any(Char::isLetterOrDigit) }.orEmpty()
    }
}

private val GRAPHEME = Regex("\\X")
private val PARAGRAPH_BREAK = Regex("(?:\\r?\\n[ \t]*){2,}")

// Budget for roughly 76 CJK characters or 228 Latin letters, with room for pauses.
private const val SPEECH_CHUNK_BUDGET = 228
private const val MIN_PARAGRAPH_WEIGHT = SPEECH_CHUNK_BUDGET * 2 / 3
private val CJK_SCRIPTS = setOf(
    Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA,
    Character.UnicodeScript.HANGUL, Character.UnicodeScript.BOPOMOFO,
)

private fun speechWeight(grapheme: String): Int {
    val codePoint = grapheme.codePointAt(0)
    val block = Character.UnicodeBlock.of(codePoint)
    val wide = Character.UnicodeScript.of(codePoint) in CJK_SCRIPTS ||
        block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION ||
        block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS
    return if (wide) 3 else 1
}

/**
 * Read a whole reply: when it exceeds a single request's length, split it into several parts, preferring paragraph, sentence and clause boundaries.
 * Prefer complete sentences and list lines when a request would be too long.
 */
internal fun splitForSpeech(text: String): List<String> {
    val graphemes = GRAPHEME.findAll(text).toList()
    val weights = graphemes.map { speechWeight(it.value) }
    if (weights.sum() <= SPEECH_CHUNK_BUDGET) return listOf(text)
    val paragraphEnds = PARAGRAPH_BREAK.findAll(text).map { it.range.last }.toSet()
    val parts = mutableListOf<String>()
    var start = 0
    while (start < graphemes.size) {
        var end = start
        var weight = 0
        var paragraphEnd = 0
        var sentenceEnd = 0
        var hasSpeech = false
        var clauseEnd = 0
        var wordEnd = 0
        while (end < graphemes.size) {
            val grapheme = graphemes[end].value
            weight += weights[end]
            if (weight > SPEECH_CHUNK_BUDGET) break
            hasSpeech = hasSpeech || grapheme.isNotBlank()
            end++
            if (hasSpeech && weight >= MIN_PARAGRAPH_WEIGHT && graphemes[end - 1].range.last in paragraphEnds) {
                paragraphEnd = end
            }
            // A boundary far from the budget can leave most of the request unused.
            if (weight < SPEECH_CHUNK_BUDGET / 2) continue
            when {
                grapheme.contains('\n') || grapheme.contains('\r') -> sentenceEnd = end
                grapheme in SENTENCE_END -> sentenceEnd = end
                grapheme == "." && graphemes.getOrNull(end)?.value?.isBlank() == true -> sentenceEnd = end
                grapheme in READ_CLAUSE_END -> clauseEnd = end
                grapheme.isBlank() -> wordEnd = end
            }
        }
        val boundary = when {
            // Keep a short closing paragraph in the same request when it fits.
            end == graphemes.size -> end
            paragraphEnd != 0 -> paragraphEnd
            sentenceEnd > start -> sentenceEnd
            clauseEnd > start -> clauseEnd
            wordEnd > start -> wordEnd
            else -> end
        }
        val part = text.substring(graphemes[start].range.first, graphemes[boundary - 1].range.last + 1)
        if (part.isNotBlank()) parts += part
        start = boundary
    }
    return parts
}
