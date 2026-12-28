package com.wangzan101.mika.core.frontdesk

/** One task dispatched by the front desk: [words] is the user's original words, [at] the dispatch time. */
data class DeskTaskEntry(val taskId: String, val title: String, val words: String, val at: Long)

/** Tasks dispatched by the front desk in this conversation, in dispatch order; used to prevent duplicates and verify task ids. Thread-safe. */
class DeskLedger {
    private val entries = mutableListOf<DeskTaskEntry>()

    @Synchronized
    fun add(entry: DeskTaskEntry) {
        entries += entry
    }

    @Synchronized
    fun all(): List<DeskTaskEntry> = entries.toList()

    @Synchronized
    fun get(taskId: String): DeskTaskEntry? = entries.firstOrNull { it.taskId == taskId }

    /** The most recent task dispatched at or after [since] with the same words (ignoring leading/trailing whitespace); null if none. */
    @Synchronized
    fun find(words: String, since: Long): DeskTaskEntry? {
        val key = words.trim()
        return entries.lastOrNull { it.at >= since && it.words.trim() == key }
    }
}
