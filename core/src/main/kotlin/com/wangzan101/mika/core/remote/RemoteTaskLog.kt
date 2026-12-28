package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.run.record.Redactor
import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**Which path does the computer take to transfer the task to the mobile phone?*/
enum class RemoteTransport { Usb, Network, Relay }

/**One of the remote task records: when, which way, where it came from, and what to do; [taskId] is used to retrieve the record of this run.*/
@Serializable
data class RemoteTaskLogEntry(
    val atMs: Long,
    val transport: RemoteTransport,
    /**LAN/private network is the other party's IP; via gateway is the caller seen by the gateway (may be empty); USB is empty.*/
    val source: String,
    val summary: String,
    val taskId: String,
)

/**
 *Remote task record (#241, #315): The computer records one task every time it opens a task on the mobile phone, and only keeps the most recent [max] entries. It’s just a record for people to see, no requests will be blocked。
 *The target text is passed through [Redactor] and then truncated, and no string in the shape of a key is left like the running record.。
 */
class RemoteTaskLog(private val file: File, private val max: Int = MAX, private val clock: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(RemoteTaskLogEntry.serializer())

    /**New first.*/
    @Synchronized fun list(): List<RemoteTaskLogEntry> = read().asReversed()

    /**The same task (resent by computer with the same request_id) will only be remembered for the first time.*/
    @Synchronized fun record(transport: RemoteTransport, source: String, goal: String, taskId: String) {
        val all = read()
        if (all.any { it.taskId == taskId }) return
        val entry = RemoteTaskLogEntry(clock(), transport, source, summary(goal), taskId)
        write((all + entry).takeLast(max))
    }

    @Synchronized fun clear() { file.delete() }

    private fun read(): List<RemoteTaskLogEntry> =
        if (!file.exists()) emptyList() else runCatching { json.decodeFromString(serializer, file.readText()) }.getOrDefault(emptyList())

    private fun write(entries: List<RemoteTaskLogEntry>) {
        file.parentFile?.mkdirs()
        AtomicFiles.write(file, json.encodeToString(serializer, entries), durable = false,
            move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry)
    }

    companion object {
        const val MAX = 100
        const val SUMMARY_CHARS = 200
        const val FILE = "remote_task_log.json"

        fun summary(goal: String): String {
            val clean = Redactor.text(goal).replace(Regex("\\s+"), " ").trim()
            return if (clean.length <= SUMMARY_CHARS) clean else clean.takeWhole(SUMMARY_CHARS) + "…"
        }

        /**Identify the route via the request: there is no real peer address (0.0.0.0) via the gateway, the USB ownership is the loopback token, and the rest are LAN/private networks.*/
        fun origin(req: HttpRequest): Pair<RemoteTransport, String> = when {
            req.remote.isAnyLocalAddress -> RemoteTransport.Relay to req.source.removePrefix("relay|")
            req.accessOwner == RemoteOwnership.USB -> RemoteTransport.Usb to ""
            else -> RemoteTransport.Network to (req.remote.hostAddress ?: "")
        }
    }
}

/**Only record one when the task is successfully opened, and leave the rest to [delegate] as is.*/
internal class LoggedRemoteTasks(
    private val delegate: RemoteTasks,
    private val log: RemoteTaskLog,
    private val transport: RemoteTransport,
    private val source: String,
) : RemoteTasks by delegate {
    override fun start(goal: String, conversation: String?, requestId: String?, attachments: List<String>): StartOutcome {
        val outcome = delegate.start(goal, conversation, requestId, attachments)
        if (outcome is StartOutcome.Started) runCatching { log.record(transport, source, goal, outcome.task.id) }
        return outcome
    }
}
