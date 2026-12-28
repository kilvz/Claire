package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.core.workspace.FileNames
import android.net.Uri
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.chat.AndroidBranchWorkspace
import com.wangzan101.mika.chat.BranchWorkspace
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.RetryAttachmentStatus
import com.wangzan101.mika.chat.WorkspaceResolver
import com.wangzan101.mika.chat.ui.ChatReduce
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.cap.sandbox.ShareRules
import com.wangzan101.mika.core.frontdesk.DeskEvent
import com.wangzan101.mika.core.frontdesk.DeskFeed
import com.wangzan101.mika.core.frontdesk.DeskReport
import com.wangzan101.mika.core.frontdesk.DeskSurface
import com.wangzan101.mika.core.frontdesk.DeskTaskView
import com.wangzan101.mika.core.frontdesk.DeskTranscript
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.remote.ClientHolds
import com.wangzan101.mika.core.remote.ExternalDesk
import com.wangzan101.mika.core.remote.RemoteUploads
import com.wangzan101.mika.core.remote.Upload
import com.wangzan101.mika.core.workspace.runSuspendCatching
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.tr
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest
import java.util.UUID

/**
 * The phone-side end of messages handed over by other AIs via MCP ([ExternalDesk]): the message goes to a front desk turn in the conversation ([DeskTurns], the same one and the same reply queue as the chat page),
 * what goes back to the other side is the text written by that conversation ([DeskTranscript]) and the cursor ([DeskFeed]).
 *
 * How the conversation is joined: if the other side brings a conversation id, join that one; if not, continue the one this AI last spoke in, no matter how long ago; only start a new one when the other side asks for it.
 * If the continued conversation was deleted on the phone, start a new one and say that the previous one has been deleted.
 *
 * Notifications: while the other side is following a conversation in [read], this catches the front desk's reports for it (written into the conversation, no notification sent, it will tell the user itself);
 * things that need the user to act on the phone still go to the fallback for notification. When it is not following, nothing is caught: reports are written into the conversation and notified as usual.
 */
class ExternalDeskEntry(
    private val app: MikaApp,
    /** Files handed over by the computer are uploaded here first (the same chunked upload as the task API); null when the phone does not accept files. */
    override val uploads: RemoteUploads?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : ExternalDesk {
    private val conversations: ConversationStore get() = app.conversations
    private val latest = LatestConversations(File(app.filesDir, "external-desk/latest.json"))
    private val pending = PendingDeskReplies(conversations)

    /** How long one call from each AI is held: learned from how long it actually takes before giving up, stored in a file. */
    private val holds = ClientHolds(File(app.filesDir, "external-desk/holds.json"))
    private val writes = DeskWriteFailures()

    private fun saveFailed(): Nothing = throw ExternalDesk.Refused(tr(R.string.external_save_failed))

    private fun checkWrite(caller: ExternalDesk.Caller, id: String, run: String? = null) {
        if (writes.take(caller.key, id, run)) saveFailed()
    }

    override fun holdMs(caller: ExternalDesk.Caller): Long = holds.holdMs(caller.key)

    override fun gaveUp(caller: ExternalDesk.Caller, afterMs: Long) {
        holds.gaveUp(caller.key, afterMs)
    }

    override suspend fun send(
        caller: ExternalDesk.Caller, text: String, conversation: String?, new: Boolean, attachments: List<String>, waitMs: Long,
    ): ExternalDesk.Reply {
        if (text.isBlank() && attachments.isEmpty()) throw ExternalDesk.Refused(tr(R.string.external_nothing_to_send))
        val target = withContext(Dispatchers.IO) { target(caller, conversation, new) }
        val line = target.line
        val id = line.conversationId
        // An old turn whose write failed after the wait timed out has not been reported yet: claim and reject it before starting a new turn, so the old failure does not surface later in read.
        checkWrite(caller, id)
        val note = target.note
        val before = target.before
        val brain = if (attachments.isEmpty()) {
            textDeskBrain(app, id, conversations.runMainChoice(id), via = caller.label)
                ?: throw ExternalDesk.Refused(tr(R.string.external_no_model))
        } else null
        latest.remember(caller.key, id)
        line.remember(text)
        line.name(text.ifBlank { attachments.joinToString() })
        val runId = DeskTurn.RUN_PREFIX + UUID.randomUUID()
        val startedAt = System.currentTimeMillis()
        val write = if (brain != null) {
            writes.launch(scope, caller.key, id, runId) {
                line.queue.withLock { line.reply(brain, text, runId, startedAt, object : DeskTurnSink {}, via = caller.label) }
            }
        } else {
            // A message with attachments, as in Claire, skips the front desk model and is dispatched directly as a new task; the files go into this conversation first, then are copied into that task
            val files = withContext(Dispatchers.IO) { importUploads(id, attachments) }
            val goal = ChatReduce.withAttachments(text, files)
            writes.launch(scope, caller.key, id, runId) {
                val (tasks, failure) = line.dispatchFiles(line.remember(text), text.ifBlank { files.first().first.substringAfterLast('/') }) { child ->
                    copyInto(id, child, files)?.let { ChatReduce.withAttachments(text, it) }
                }
                line.queue.withLock {
                    line.persist(Turn(goal, "", DeskTurn.STATUS, note = failure, runId = runId, atMs = startedAt, deskTasks = tasks, via = caller.label))
                }
            }
        }
        pending.track(id, line.epoch, write.job)
        val done = withTimeoutOrNull(waitMs) { write.job.join() } != null
        if (done) {
            if (write.failed) {
                writes.take(caller.key, id, runId)
                saveFailed()
            }
            checkWrite(caller, id, runId)
        }
        val after = withContext(Dispatchers.IO) { snapshot(id) }
        val delta = DeskFeed.since(after.rows, after.views, before.cursor)
        return ExternalDesk.Reply(id, delta.text, delta.cursor.encode(), replying = !done, note = note)
    }

    override suspend fun read(caller: ExternalDesk.Caller, conversation: String, cursor: String?, waitMs: Long): ExternalDesk.Reply {
        if (!withContext(Dispatchers.IO) { pending.available(conversation) }) {
            // If the first turn's write failed there is no conversation file either; report the real failure reason first.
            checkWrite(caller, conversation)
            throw ExternalDesk.Refused(tr(R.string.external_conversation_gone))
        }
        val since = DeskFeed.Cursor.decode(cursor)
        val deadline = System.currentTimeMillis() + waitMs
        // While following, catch reports for the other side: write them into the conversation, no notification; do not grab them when another entry (chat page, call) is following
        val surface = Follower(conversation)
        var handle: AutoCloseable? = null
        var desk: com.wangzan101.mika.core.frontdesk.FrontDesk? = null
        try {
            while (true) {
                // Do not create a front desk for it while the first reply is not yet on disk and no front desk exists: if writes keep failing it would leave a resident front desk with nowhere to go.
                if (desk == null) {
                    desk = withContext(Dispatchers.IO) {
                        app.desks.existing(conversation)
                            ?: if (conversations.exists(conversation)) app.desks.desk(conversation) else null
                    }
                }
                val currentDesk = desk
                if (handle == null && currentDesk != null && currentDesk.attached.value == null) handle = currentDesk.attach(surface)
                val now = withContext(Dispatchers.IO) { snapshot(conversation) }
                checkWrite(caller, conversation)
                val delta = DeskFeed.since(now.rows, now.views, since)
                val left = deadline - System.currentTimeMillis()
                if (delta.urgent || left <= 0) {
                    return ExternalDesk.Reply(conversation, delta.text, delta.cursor.encode(), replying = pending.replying(conversation))
                }
                // Wait for a new turn to be saved into the conversation, or for the work in progress to change; ordinary progress is accumulated and delivered together at the deadline or when something urgent comes
                val changes = conversations.changes.filter { it == conversation }.map { }
                val failureChanges = writes.changes(caller.key, conversation)
                if (currentDesk != null) {
                    withTimeoutOrNull(left) {
                        merge(changes, currentDesk.active.filter { it != now.views }.map { }, failureChanges).first()
                    }
                } else {
                    withTimeoutOrNull(minOf(left, DESK_RECHECK_MS)) { merge(changes, failureChanges).first() }
                }
            }
        } finally {
            handle?.close()
        }
    }

    override fun list(caller: ExternalDesk.Caller): List<ExternalDesk.Line> =
        conversations.listPage(0, LIST_SIZE).map { s ->
            val turns = runCatching { conversations.turns(s.id) }.getOrDefault(emptyList())
            ExternalDesk.Line(
                s.id, s.title, turns.firstOrNull()?.via, s.updatedAt,
                app.desks.existing(s.id)?.active?.value?.let(DeskTranscript::active),
            )
        }

    override fun file(conversation: String, id: String, offset: Long): ExternalDesk.FileChunk {
        val item = Located.items(conversation, records(conversation)).firstOrNull { it.item.id == id }
            ?: throw ExternalDesk.Refused(tr(R.string.external_file_gone))
        return item.read(app, offset)
    }

    /** The conversation to take over, a line to relay to the user verbatim (the earlier one was deleted), and the starting snapshot; all three belong to the same conversation generation. */
    private class Target(val line: DeskLine, val note: String?, val before: Snapshot)

    /** Pick the conversation to take over and capture the starting snapshot; if the conversation was deleted during the check, switch to a new one and say so. Called on IO. */
    private fun target(caller: ExternalDesk.Caller, asked: String?, new: Boolean): Target {
        val existing = when {
            asked != null -> asked.takeIf { conversations.deskParent(it) == null }
            new -> null
            else -> latest.of(caller.key)
        }
        if (existing != null) {
            existingLine(existing)?.let { line ->
                snapshotIfCurrent(line)?.let { return Target(line, null, it) }
            }
            return freshTarget(caller, tr(R.string.external_conversation_replaced))
        }
        return freshTarget(caller, if (asked != null) tr(R.string.external_conversation_replaced) else null)
    }

    /** [DeskLine] of the same generation: record the epoch first, then check existence, verify once more after creating the entry, and give up if it was deleted in between. */
    private fun existingLine(id: String): DeskLine? {
        val epoch = conversations.epoch(id)
        if (!pending.available(id)) return null
        val line = app.deskTurns.line(id)
        return line.takeIf { it.epoch == epoch && conversations.epoch(id) == epoch }
    }

    private fun snapshotIfCurrent(line: DeskLine): Snapshot? {
        val id = line.conversationId
        if (conversations.epoch(id) != line.epoch) return null
        val snap = snapshot(id)
        return snap.takeIf { conversations.epoch(id) == line.epoch }
    }

    private fun freshTarget(caller: ExternalDesk.Caller, note: String?): Target {
        val line = app.deskTurns.line(fresh(caller))
        return Target(line, note, snapshot(line.conversationId))
    }

    private fun fresh(caller: ExternalDesk.Caller): String = conversations.newConversation().also { latest.remember(caller.key, it) }

    private class Snapshot(val rows: List<DeskTranscript.Row>, val views: List<DeskTaskView>) {
        val cursor get() = DeskFeed.cursor(rows, views)
    }

    private fun snapshot(conversation: String): Snapshot {
        val records = records(conversation)
        val rows = Located.items(conversation, records).groupBy { it.turn }.let { byTurn ->
            records.mapIndexed { i, (turn, _) -> DeskTranscript.Row(turn, byTurn[i].orEmpty().map { it.item }) }
        }
        val views = app.desks.existing(conversation)?.active?.value.orEmpty()
        return Snapshot(rows, views)
    }

    private fun records(conversation: String): List<Pair<Turn, List<SharedFile>>> =
        runCatching { conversations.records(conversation) }.getOrDefault(emptyList())

    /** An item in the conversation and how to read it: files handed to the user are read by URI, generated images and audio/video by workspace path (of this conversation or of tasks it spawned). */
    internal class Located(
        val turn: Int, val item: DeskTranscript.Item, val uri: String? = null, val path: String? = null, val workspaces: List<String> = emptyList(),
    ) {
        companion object {
            /** Files, images, videos and audio carried by each turn in the conversation; the id is determined by where it lives and its name (the same item gets the same id every time). */
            fun items(conversation: String, records: List<Pair<Turn, List<SharedFile>>>): List<Located> = records.flatMapIndexed { i, (turn, files) ->
                val workspaces = listOf(conversation) + turn.deskTasks
                // Images, videos and audio on a report line come from subtasks; the main conversation may have older files with the same name.
                val reportWorkspaces = if (turn.status == DeskTurn.REPORT_STATUS && turn.deskTasks.isNotEmpty()) turn.deskTasks else workspaces
                files.map { f -> Located(i, DeskTranscript.Item(idOf("f", f.uri), f.name, f.size, kindOf(f.name)), uri = f.uri) } +
                    turn.photos.map { located(i, "image", it.path, reportWorkspaces) } +
                    turn.videos.map { located(i, "video", it.path, reportWorkspaces) } +
                    turn.audios.map { located(i, "audio", it.path, reportWorkspaces) }
            }

            private fun located(turn: Int, kind: String, path: String, workspaces: List<String>) =
                Located(turn, DeskTranscript.Item(idOf(kind.takeWhole(1), path + workspaces.joinToString()), path.substringAfterLast('/'), null, kind), path = path, workspaces = workspaces)
        }

        fun read(app: MikaApp, offset: Long): ExternalDesk.FileChunk {
            val mime = mimeOf(item.name)
            val whole = mime.startsWith("image/")
            uri?.let { u ->
                val size = item.size ?: 0
                // Files handed to the user are read by URI: after the file is moved/cleared externally, or app data is wiped and reinstalled, the system may no longer grant this
                // MediaStore URI (it is not a SAF grant and cannot be re-requested). Degrade these cases as "the file is gone"; do not let
                // SecurityException/FileNotFoundException bubble up to the caller (#1382).
                val bytes = runCatching {
                    app.contentResolver.openInputStream(Uri.parse(u))?.use { input ->
                        if (whole) input.readBytes() else chunk(input, offset)
                    }
                }.getOrNull() ?: throw ExternalDesk.Refused(tr(R.string.external_file_gone))
                val from = if (whole) 0 else offset
                val next = (from + bytes.size).takeIf { !whole && it < size }
                return ExternalDesk.FileChunk(item.name, mime, size, null, from, bytes, next)
            }
            val dirs = SandboxDirs(app)
            val rel = path!!.removePrefix("/workspace/")
            workspaces.forEach { ws ->
                val read = runCatching {
                    dirs.gate.openRead(dirs.workspace(WorkspaceResolver.resolveFor(app, ws)), rel).use { f ->
                        val from = if (whole) 0 else offset
                        val len = if (whole) f.size else minOf(CHUNK.toLong(), (f.size - from).coerceAtLeast(0))
                        val bytes = f.read(from, len.toInt())
                        ExternalDesk.FileChunk(item.name, mime, f.size, null, from, bytes, (from + bytes.size).takeIf { !whole && it < f.size })
                    }
                }.getOrNull()
                if (read != null) return read
            }
            throw ExternalDesk.Refused(tr(R.string.external_file_gone))
        }
    }

    /** Put uploaded files into this conversation's /workspace/inbox/, returning (sandbox path, byte count). */
    private fun importUploads(conversation: String, ids: List<String>): List<Pair<String, Long>> {
        val dirs = SandboxDirs(app)
        val root = dirs.workspace(WorkspaceResolver.resolveFor(app, conversation))
        return uploadsOrRefuse().consume(ids) { list: List<Upload> ->
            kotlinx.coroutines.runBlocking {
                dirs.tree.shared {
                    list.map { u ->
                        val (name, out) = dirs.gate.createNumbered(root, INBOX, FileNames.fit(u.name.takeIf(ShareRules::plainName) ?: "file"))
                        out.use { g -> u.path.inputStream().use { "/workspace/$INBOX/$name" to it.copyTo(g.output()) } }
                    }
                }
            }
        }
    }

    private fun uploadsOrRefuse(): RemoteUploads = uploads ?: throw ExternalDesk.Refused(tr(R.string.external_no_files))

    /** Same as the chat page: copy these files from this conversation's inbox into the new task [child]; if any fails to copy, dispatch nothing (null). */
    private suspend fun copyInto(parent: String, child: String, files: List<Pair<String, Long>>): List<Pair<String, Long>>? {
        val maxBytes = maxOf(BranchWorkspace.DEFAULT_MAX_BYTES, files.sumOf { it.second })
        val copied = AndroidBranchWorkspace(app).copyInboxForRetry(parent, child, files.map { it.first }, maxBytes)
        if (copied.size != files.size || copied.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) return null
        return copied.map { it.path to it.sizeBytes!! }
    }

    /**
     * Entry point for attaching to the front desk when the other party is following along in [read]: the closing report is written into the conversation the way the fallback does (no notification sent; the other party will tell the user);
     * anything that needs the user to act on the phone is handed back to the fallback and notified as usual; start, queue, progress and questions are not written separately — the other party can see them from the tasks in progress.
     */
    private inner class Follower(private val conversation: String) : DeskSurface {
        private val rows = DeskNotifier(conversations) { }

        override suspend fun deliver(report: DeskReport): Boolean {
            if (report.event is DeskEvent.NeedsAction) return false
            runSuspendCatching { rows.record(conversation, report) }.onFailure { MikaLog.w(TAG, "could not write a report row", it) }
            return true
        }
    }

    private companion object {
        const val TAG = "MikaExternalDesk"
        const val INBOX = "inbox"
        const val CHUNK = 128 * 1024
        const val LIST_SIZE = 20

        /** How often to check for a newly created front desk while the first reply has not yet been persisted. */
        const val DESK_RECHECK_MS = 100L

        /** Read a chunk starting at [offset] (at most [CHUNK] bytes). */
        fun chunk(input: java.io.InputStream, offset: Long): ByteArray {
            var skip = offset
            while (skip > 0) {
                val n = input.skip(skip)
                if (n <= 0) { if (input.read() < 0) return ByteArray(0); skip-- } else skip -= n
            }
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (out.size() < CHUNK) {
                val n = input.read(buf, 0, minOf(buf.size, CHUNK - out.size()))
                if (n < 0) break
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        }

        fun idOf(prefix: String, key: String): String =
            prefix + MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).take(6).joinToString("") { "%02x".format(it) }

        fun kindOf(name: String): String = when {
            mimeOf(name).startsWith("image/") -> "image"
            mimeOf(name).startsWith("video/") -> "video"
            mimeOf(name).startsWith("audio/") -> "audio"
            else -> "file"
        }

        fun mimeOf(name: String): String =
            com.wangzan101.mika.media.Mimes.ofName(name) ?: "application/octet-stream"
    }
}

/** The conversation each AI most recently spoke in (keyed by [ExternalDesk.Caller.key]), stored in a small file so it continues after a restart. */
private class LatestConversations(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private var map: MutableMap<String, String>? = null

    @Synchronized fun of(key: String): String? = load()[key]

    @Synchronized fun remember(key: String, conversation: String) {
        val m = load()
        if (m[key] == conversation) return
        m[key] = conversation
        try {
            file.parentFile?.mkdirs()
            com.wangzan101.mika.core.workspace.AtomicFiles.write(file, json.encodeToString(MapSerializer(String.serializer(), String.serializer()), m), durable = false)
        } catch (_: java.io.IOException) {
            // If it can't be saved, this conversation still continues; only after a restart we won't know which one to resume
        }
    }

    private fun load(): MutableMap<String, String> = map ?: runCatching {
        json.decodeFromString<Map<String, String>>(file.readText()).toMutableMap()
    }.getOrDefault(mutableMapOf()).also { map = it }
}
