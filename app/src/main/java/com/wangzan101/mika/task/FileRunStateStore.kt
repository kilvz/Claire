package com.wangzan101.mika.task

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.RunPhase
import com.wangzan101.mika.core.run.RunStore
import com.wangzan101.mika.core.run.StoredRun
import com.wangzan101.mika.core.run.putTakingOver
import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File

/**The running ledger in the App's private directory; atomic replacement after each stage transition, and abnormal restarts will not treat half of the JSON as a record.*/
class FileRunStateStore(
    private val file: File,
    /**The maximum number of final records to be retained; all unfinished records are retained.*/
    private val maxEnded: Int = LEDGER_MAX_ENDED,
) : RunStore {
    private val records = linkedMapOf<RunId, StoredRun>()

    init {
        require(maxEnded >= 0) { "maxEnded must not be negative" }
        if (file.isFile) runCatching {
            Json.parseToJsonElement(file.readText()).jsonArray.forEach { item ->
                val o = item.jsonObject
                val id = RunId(o.getValue("id").jsonPrimitive.content)
                records[id] = StoredRun(
                    id, o.getValue("threadId").jsonPrimitive.content, o.getValue("goal").jsonPrimitive.content,
                    phase(o.getValue("phase").jsonPrimitive.content),
                    o["reply"]?.jsonPrimitive?.contentOrNull, o["deliveryId"]?.jsonPrimitive?.contentOrNull,
                    o["roundInProgress"]?.jsonPrimitive?.content == "true",
                    o["triggerWindowKey"]?.jsonPrimitive?.contentOrNull,
                    o["runSucceeded"]?.jsonPrimitive?.contentOrNull?.toBooleanStrictOrNull(),
                    channelPeer(o),
                    o["channelMessageId"]?.jsonPrimitive?.contentOrNull,
                    o["userText"]?.jsonPrimitive?.contentOrNull,
                    o["followUpId"]?.jsonPrimitive?.contentOrNull,
                    o["recordId"]?.jsonPrimitive?.contentOrNull,
                    //The old format has no generation: press 0 to read, which is consistent with the dialogue that has never been deleted.
                    o["epoch"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L,
                )
            }
        }.onFailure {
            MikaLog.e("MikaRunStore", "run store could not be read; preserving damaged file", it)
            AtomicFiles.quarantine(file, AtomicFiles.Quarantine.CopyCorrupt)
            records.clear()
        }
    }

    @Synchronized override fun save(record: StoredRun) {
        // Write to disk before updating memory (same as the delivery ledger): a failed write leaves memory consistent with disk
        // Newly registered scheduled runs replace records in the same slot that never started, within the same disk write (see RunStore.save)
        val next = LinkedHashMap(records).apply { putTakingOver(record) }
        //Unfinished records cannot be lost; only the most recent ones are retained in the final state, so that the ledger will not grow infinitely with use.
        val retained = retainRecent(next, maxEnded, listOf(record.id)) { it.phase.isTerminal() }
        file.parentFile?.mkdirs()
        val json = JsonArray(retained.values.map { r -> buildJsonObject {
            put("id", r.id.value); put("threadId", r.threadId); put("goal", r.goal)
            put("phase", code(r.phase)); put("reply", r.reply)
            put("deliveryId", r.deliveryId)
            put("roundInProgress", r.roundInProgress)
            put("triggerWindowKey", r.triggerWindowKey)
            put("runSucceeded", r.runSucceeded)
            r.channelPeer?.let { peer -> put("channelPeer", buildJsonObject {
                put("channelId", peer.channelId); put("peerId", peer.peerId); put("threadId", peer.threadId)
                peer.group?.let { put("group", it) }
                peer.replyReference?.let { put("replyReference", it) }
            }) }
            put("channelMessageId", r.channelMessageId)
            put("userText", r.userText)
            put("followUpId", r.followUpId)
            put("recordId", r.recordId)
            put("epoch", r.epoch)
        } }).toString()
        check(AtomicFiles.write(file, json, durable = true, move = AtomicFiles.Move.Rename)) { "run store rename failed" }
        //There is already a trimmed ledger on the disk, and the memory will be changed accordingly, so get/all will not get records that are not on the disk.
        records.clear()
        records.putAll(retained)
    }

    @Synchronized override fun get(id: RunId): StoredRun? = records[id]
    @Synchronized override fun all(): List<StoredRun> = records.values.toList()

    private fun channelPeer(o: JsonObject): ChannelPeer? {
        val peer = o["channelPeer"] as? JsonObject ?: return null
        return runCatching {
            ChannelPeer(peer.getValue("channelId").jsonPrimitive.content,
                peer.getValue("peerId").jsonPrimitive.content, peer.getValue("threadId").jsonPrimitive.content,
                peer["group"]?.jsonPrimitive?.contentOrNull, peer["replyReference"]?.jsonPrimitive?.contentOrNull)
        }.getOrNull()
    }

    private fun code(phase: RunPhase): String = when (phase) {
        RunPhase.Queued -> "queued"
        RunPhase.Preparing -> "preparing"
        RunPhase.Running -> "running"
        is RunPhase.WaitingUser -> "waiting_user"
        is RunPhase.Parked -> "parked"
        is RunPhase.Paused -> "paused"
        RunPhase.Finishing -> "finishing"
        RunPhase.Aftercare -> "aftercare"
        RunPhase.Ended -> "ended"
        RunPhase.Interrupted -> "interrupted"
    }

    private fun phase(code: String): RunPhase = when (code) {
        "queued" -> RunPhase.Queued
        "preparing" -> RunPhase.Preparing
        "running" -> RunPhase.Running
        "waiting_user" -> RunPhase.WaitingUser()
        "parked" -> RunPhase.Parked("")
        "paused" -> RunPhase.Paused("")
        "finishing" -> RunPhase.Finishing
        "aftercare" -> RunPhase.Aftercare
        "ended" -> RunPhase.Ended
        else -> RunPhase.Interrupted
    }
}

private fun RunPhase.isTerminal(): Boolean = this == RunPhase.Ended || this == RunPhase.Interrupted
