package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.model.takeWhole

/** 前台一条进度行最长这么多字,超出截断;一瞥/一听就懂,细节本来就不该上来。 */
const val DESK_LINE_MAX_CHARS = 40

/** Limit on task result text handed to the front desk: protocol frames cap tool results sent back to the realtime model, leaving room for the outer wrapper. */
const val DESK_RESULT_MAX_CHARS = 1_800

/**
 * 交给前台模型的一段任务结果:不超过 [max] 原样给;超了截短,末尾标出已截断、全文多长,[taskId] 不为 null 时再写明
 * 用 [DeskTools.READ_RESULT] 从哪里接着读(偏移就是截到的位置)。截好的连同标记不超过 [max]。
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
 * 垫历史时最近一条 Mika 的话(多半是刚写进对话的完整结果)最多带这么多字:用户看着全文追问「第 8 条是什么」时,
 * 回话的模型也得看得到,不然就像 Mika 忘了自己刚说的话。更早的照 [DESK_RESULT_MAX_CHARS] 截。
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
