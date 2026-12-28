package com.wangzan101.mika.core.agent

/**
 * Text written alongside a tool call is shown in the UI only as a step's progress note and is replaced at the next step. The model sometimes writes a whole answer (tables, lists) here,
 * and the closing line only says "the table above lists...": the user, the answer check and the answer received in the channel all miss the body.
 * If text written alongside a call is a structured body ([isBody]: at least two table rows or list items), record it first;
 * when delivering the final answer, if its content is not in the answer ([merge]), prepend it to the answer and deliver them together.
 * Only structure counts, not line count or length: writing two or three progress lines alongside a call ("Opened settings. Now checking the result.") is common, and that is not part of the answer.
 */
internal object AnswerCarry {
    /** The body needs at least this many table rows or list items. */
    private const val MIN_ROWS = 2
    /** Markdown table row, or unordered / ordered list item. */
    private val ROW = Regex("^\\s*(\\|.*\\||[-*•]\\s+\\S|\\d+(\\.\\s+|[、)]\\s*)\\S)")
    /** When checking whether the answer contains that body, a line needs at least this many characters to be compared (too-short lines appear everywhere). */
    private const val MIN_LINE = 6
    private val NON_TEXT = Regex("[^\\p{L}\\p{N}]+")

    fun isBody(text: String?): Boolean = text.orEmpty().lines().count { ROW.containsMatchIn(it) } >= MIN_ROWS

    /** [carried] is the most recent body written alongside a call; when the answer already has more than half of its content lines, deliver [answer] as is. */
    fun merge(carried: String?, answer: String): String {
        val body = carried?.trim()?.takeIf { isBody(it) } ?: return answer
        val lines = body.lines().map { it.replace(NON_TEXT, "") }.filter { it.length >= MIN_LINE }
        val plain = answer.replace(NON_TEXT, "")
        if (lines.isEmpty() || lines.count { it in plain } * 2 >= lines.size) return answer
        return body + "\n\n" + answer.trim()
    }
}
