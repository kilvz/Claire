package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.model.takeWhole

/**The longest progress line in the front desk has so many words, which exceeds truncation; you can understand it at a glance/listen, and the details should not be included in the first place.*/
const val DESK_LINE_MAX_CHARS = 40

/** Limit on task result text handed to the front desk: protocol frames cap tool results sent back to the realtime model, leaving room for the outer wrapper. */
const val DESK_RESULT_MAX_CHARS = 1_800

/**
 * The result of a task handed to the front-end model: if it does not exceed [max], it will be given as is; if it exceeds, it will be truncated, and the length of the truncated and full text will be marked at the end. If [taskId] is not null, please indicate it.
 *Use [DeskTools.READ_RESULT] to continue reading from where (the offset is the intercepted position). The cropped form together with the mark does not exceed [max]。
 */
fun clipForDesk(text: String, max: Int, taskId: String?): String {
    if (text.length <= max) return text
    val shown = text.takeWhole((max - truncatedMark(max, text.length, taskId).length).coerceAtLeast(0))
    return shown + truncatedMark(shown.length, text.length, taskId)
}

private fun truncatedMark(shown: Int, total: Int, taskId: String?): String =
    if (taskId == null) "\n[truncated: showing $shown of $total chars]"
    else "\n[truncated: showing $shown of $total chars; call ${DeskTools.READ_RESULT} with task_id $taskId and offset $shown to read the rest]"

/**
 *When padding the history, the most recent Mika's words (mostly the complete result of the conversation that was just written) can contain at most this many words: when the user reads the full text and asks "What is Article 8?",
 *The model that replies must also be visible, otherwise it will be like Mika forgetting what she just said. Older photo [DESK_RESULT_MAX_CHARS] screenshot。
 */
const val DESK_SEED_LATEST_MAX_CHARS = 12_000

/** Coordinate shapes: [x,y], (x,y) and their full-width variants common in UI trees and tap positions; bounds are two adjacent pairs, stripped pair by pair. */
private val COORDINATE_PATTERN = Regex("""[\[\(（【]\s*\d+\s*[,，、]\s*\d+\s*[\]\)）】]""")

/**
 * Quoted passages: details such as calendar titles, contact names and message content are usually quoted, so the whole passage is stripped. 【】 is also treated as a quote (when not numeric).
 * The ASCII single quote is also the English apostrophe (don't, it's): it counts as a quote only when no letter or digit is adjacent on either side; inside a word it is left alone.
 */
private val QUOTED_PATTERN = Regex(
    """「[^」]*」|『[^』]*』|《[^》]*》|【[^】]*】|"[^"]*"|“[^”]*”|‘[^’]*’|(?<![\p{L}\p{N}])'[^']*'(?![\p{L}\p{N}])""",
)

private val WHITESPACE_RUN = Regex("""\s+""")

/** Strip coordinates and quoted details such as titles, then collapse the whitespace left behind. */
fun stripDetails(text: String): String =
    WHITESPACE_RUN.replace(COORDINATE_PATTERN.replace(QUOTED_PATTERN.replace(text, ""), ""), " ").trim()

/** Turn one progress description into a front-desk line: strip details and clip to [DESK_LINE_MAX_CHARS]; null when nothing is left. */
fun deskLine(narration: String?): String? =
    narration?.let { stripDetails(it).take(DESK_LINE_MAX_CHARS) }?.ifBlank { null }
