package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.core.learn.memory.MemoryIndex
import com.wangzan101.mika.core.learn.memory.MemoryItem
import com.wangzan101.mika.core.model.takeWhole
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

/** Total maximum number of characters of related memories placed into the front desk context. */
const val DESK_MEMORY_MAX_CHARS = 1_500

/** Maximum number of related memories taken per utterance. */
private const val DESK_MEMORY_ITEMS = 5

/** Maximum wait for one memory lookup; if reading the memory file stalls, only this section is dropped and the front desk keeps talking. */
const val DESK_MEMORY_TIMEOUT_MS = 3_000L

/**
 * Relevant memories for each user utterance at the front desk: retrieved by that utterance, one per line, total length not exceeding [DESK_MEMORY_MAX_CHARS];
 * null when nothing is retrieved or reading takes longer than [timeoutMs]. Reads local memory only, no network.
 */
class AppDeskMemory(
    private val items: () -> List<MemoryItem>,
    private val timeoutMs: Long = DESK_MEMORY_TIMEOUT_MS,
) {
    suspend fun recall(text: String): String? {
        return withTimeoutOrNull(timeoutMs) {
            runInterruptible(Dispatchers.IO) { render(MemoryIndex(items()).search(text, DESK_MEMORY_ITEMS).map { it.first }) }
        }
    }

    private fun render(found: List<MemoryItem>): String? {
        val out = StringBuilder()
        for (item in found) {
            val line = "- " + item.content
            val next = if (out.isEmpty()) line else "\n$line"
            if (out.length + next.length > DESK_MEMORY_MAX_CHARS) {
                // If the first entry is already too long, truncate it and use it; anything else that does not fit is dropped.
                if (out.isEmpty()) out.append(line.takeWhole(DESK_MEMORY_MAX_CHARS))
                break
            }
            out.append(next)
        }
        return out.toString().ifBlank { null }
    }
}
