package com.wangzan101.mika.core.run

import java.util.Locale

/**
 * Whole-sentence commands the owner sends in a channel. Only a few exact whole-sentence spellings are recognized (leading and trailing whitespace stripped, case-insensitive);
 * ordinary messages containing these words still become new tasks, so a task like "stop playing music" is not mistaken for a command.
 * A bare "cancel" does not count: it is often an answer to one of Mika's options.
 */
object ChannelCommands {
    private val STOP = setOf("停止", "停止任务", "取消任务", "全部停止", "/停止", "stop", "/stop", "/cancel")

    fun isStop(text: String): Boolean = text.trim().lowercase(Locale.ROOT) in STOP

    /** Mika 在渠道里等同意(拨号、重置清空)时,只有回「1」算同意;别的回复、不回都算不同意。 */
    fun isApproval(text: String): Boolean = text.trim() in APPROVE

    private val APPROVE = setOf("1", "１", "١", "۱")
}
