package com.wangzan101.mika.memory.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.produceState
import com.wangzan101.mika.core.learn.memory.MemoryStatus
import com.wangzan101.mika.memory.MemoryRuntime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Numbers at the end of the "Memory" and "Skills" rows on the settings home page: how many entries (about you, preferences, practices) and how many skills. */
data class MemorySummary(val memories: Int, val skills: Int)

/** Read once in the background when entering the page (and when [refresh] changes); null until read. */
@Composable
fun rememberMemorySummary(runtime: MemoryRuntime, refresh: Any? = null): State<MemorySummary?> = produceState<MemorySummary?>(null, runtime, refresh) {
    value = withContext(Dispatchers.IO) { runCatching { runtime.summary() }.getOrNull() }
}

private fun MemoryRuntime.summary(): MemorySummary {
    val items = store().items.value
    return MemorySummary(
        memories = items.count { it.status == MemoryStatus.active },
        skills = skills().list().size,
    )
}
