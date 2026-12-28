package com.wangzan101.mika.task

import com.wangzan101.mika.core.run.ChildPhase
import com.wangzan101.mika.core.run.ChildRecord
import com.wangzan101.mika.core.run.ChildRunStore
import com.wangzan101.mika.core.workspace.AtomicFiles
import java.io.File
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/**An independent account book for sub-runs; when restarting, the sub-run in progress becomes unknown and will never be automatically re-run or delivered to the user individually.*/
class FileChildRunStore(
    private val file: File,
    /**The maximum number of sub-runs that have ended; all those in progress are retained.*/
    private val maxEnded: Int = LEDGER_MAX_ENDED,
) : ChildRunStore {
    private val records = linkedMapOf<String, ChildRecord>()

    init {
        if (file.isFile) runCatching { Json.decodeFromString<List<ChildRecord>>(file.readText()) }.onSuccess { loaded ->
            loaded.forEach { records[it.id] = if (it.phase == ChildPhase.Running) it.copy(phase = ChildPhase.Unknown) else it }
            if (loaded.any { it.phase == ChildPhase.Running }) persist()
        }.onFailure { AtomicFiles.quarantine(file, AtomicFiles.Quarantine.CopyCorrupt) }
    }

    @Synchronized override fun save(record: ChildRecord) {
        // Write to disk first, then update memory (same as the run ledger and delivery ledger): if the write fails, memory still matches disk
        val next = LinkedHashMap(records).apply { put(record.id, record) }
        //Don’t throw away what’s in progress; keep only the most recent ones that have ended, so that the ledger won’t grow infinitely with use.
        val retained = retainRecent(next, maxEnded, listOf(record.id)) { it.phase != ChildPhase.Running }
        persist(retained.values.toList())
        records.clear()
        records.putAll(retained)
    }
    @Synchronized override fun get(id: String) = records[id]
    @Synchronized override fun all() = records.values.toList()

    private fun persist(all: List<ChildRecord> = records.values.toList()) {
        file.parentFile?.mkdirs()
        val ok = AtomicFiles.write(file, Json.encodeToString(all), durable = true, move = AtomicFiles.Move.Rename)
        check(ok) { "child run store rename failed" }
    }
}
