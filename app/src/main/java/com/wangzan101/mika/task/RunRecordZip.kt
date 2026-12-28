package com.wangzan101.mika.task

import com.wangzan101.mika.about.Diagnostics
import com.wangzan101.mika.core.remote.RunExportRecord
import com.wangzan101.mika.core.remote.RunRecordExport
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.run.record.RunSummary
import com.wangzan101.mika.record.RunRecordStore
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 「Export this record」 in 「View process」: first take a snapshot with [RunRecordStore.copyTo] (so a task that is still running never reads a half-written directory),
 *Then press the computer to pull the set of running records ([RunRecordExport]) to desensitize it, and make it into a zip together with Claire's own logs and crash records (the set of diagnostic information desensitized).。
 *Without screenshots。
 */
object RunRecordZip {
    const val RECORD = "run.jsonl"

    /**
     *Write into [out]. [staging] is a temporary directory, delete it after use; [logs] is a log file to be brought with you, [crashes] is a crash record,
     *Place them under logs/ and crash/ in the zip. The record is no longer thrown [IOException]。
     */
    fun write(store: RunRecordStore, runId: String, staging: File, out: OutputStream, logs: List<File> = emptyList(), crashes: List<File> = emptyList()) {
        staging.deleteRecursively()
        try {
            if (!store.copyTo(runId, staging)) throw IOException("Run is unavailable")
            val summary = runCatching {
                RunEvent.json.decodeFromString(RunSummary.serializer(), File(staging, RunRecordStore.RUN_JSON).readText())
            }.getOrNull()
            val eventsFile = File(staging, RunRecordStore.EVENTS)
            val events = if (eventsFile.isFile) eventsFile.readLines().filter { it.isNotBlank() }
                .mapNotNull { runCatching { RunEvent.decode(it) }.getOrNull() } else emptyList()
            val payload = RunRecordExport.of(RunExportRecord(null, null, summary?.let { runId }, summary, events))
            ZipOutputStream(out).use { zip ->
                zip.text(RECORD, payload.jsonl)
                logs.filter { it.isFile }.forEach { zip.text("logs/${it.name}", Diagnostics.sanitize(it.readText())) }
                crashes.filter { it.isFile }.forEach { zip.text("crash/${it.name}", Diagnostics.sanitize(it.readText())) }
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun ZipOutputStream.text(name: String, text: String) {
        putNextEntry(ZipEntry(name))
        write(text.toByteArray(Charsets.UTF_8))
        closeEntry()
    }
}
