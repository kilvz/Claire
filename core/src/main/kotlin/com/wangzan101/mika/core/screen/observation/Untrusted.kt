package com.wangzan101.mika.core.screen.observation

import com.wangzan101.mika.core.model.takeWhole

/**
 * Fixed markers wrapped around untrusted content (web page body text and script results, network responses, answers
 * from other AIs, what is said in channels) before it is handed to the model. Wrapped once only, where the capability
 * builds this observation and writes the tool result; later trimming and compaction never wrap it again; the meaning
 * of the markers is explained once in the system prompt. Closing markers inside the body are escaped, so the body
 * cannot close this layer early. The ledger records the original text with no markers wrapped.
 */
object Untrusted {
    const val OPEN = "<untrusted>"
    const val CLOSE = "</untrusted>"
    const val OVERHEAD = 2 + OPEN.length + CLOSE.length

    /** Wraps the text in the markers; an empty string is returned as is. */
    fun wrap(text: String): String = if (text.isEmpty()) text else "$OPEN\n" + text.replace(CLOSE, "<\\/untrusted>") + "\n$CLOSE"

    /**Put the source tag `<untrusted source="…">` (such as the query results of small applications); return the empty one as it is.*/
    fun wrap(text: String, source: String): String =
        if (text.isEmpty()) text else "<untrusted source=\"${source.replace("\"", "&quot;")}\">\n" + text.replace(CLOSE, "<\\/untrusted>") + "\n$CLOSE"

    /**The entire field after wrapping must still meet the maximum length declared by the tool; when the cut point falls in the middle of the emoji, one space is returned.*/
    fun wrapWithin(text: String, maxChars: Int): String {
        require(maxChars >= OVERHEAD)
        val escaped = text.replace(CLOSE, "<\\/untrusted>")
        return if (escaped.isEmpty()) escaped else "$OPEN\n${escaped.takeWhole(maxChars - OVERHEAD)}\n$CLOSE"
    }
}
