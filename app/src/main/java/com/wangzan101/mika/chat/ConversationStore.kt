package com.wangzan101.mika.chat

import android.content.Context
import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.core.agent.NoticeTurn
import com.wangzan101.mika.core.run.record.RunMetricsStore
import com.wangzan101.mika.core.model.usage.ConversationMeter
import com.wangzan101.mika.core.model.usage.ConversationUsage
import com.wangzan101.mika.core.remote.RemoteTaskService
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.core.workspace.runCatchingLogged
import com.wangzan101.mika.settings.ModelChoice
import com.wangzan101.mika.settings.PersonaStore
import com.wangzan101.mika.core.agent.GeneratedAudio
import com.wangzan101.mika.core.agent.GeneratedPhoto
import com.wangzan101.mika.core.learn.memory.MemoryNote
import com.wangzan101.mika.core.learn.memory.NoteKind
import com.wangzan101.mika.core.learn.skills.SkillNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.onStart
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.util.UUID

/** One small JSON file per conversation, kept in the App's private directory; it survives restarts. */
class ConversationStore private constructor(
    private val dir: File,
    private val clock: () -> Long,
    private val readConversation: (File) -> String,
    private val keptFiles: KeptFiles.History?,
) {
    constructor(dir: File, clock: () -> Long = System::currentTimeMillis, readConversation: (File) -> String = { it.readText() }) :
        this(dir, clock, readConversation, null)

    internal constructor(dir: File, keptFiles: KeptFiles.History) : this(dir, System::currentTimeMillis, { it.readText() }, keptFiles)

    constructor(context: Context) : this(File(context.filesDir, "conversations"), KeptFiles.history(context))

    fun newConversation(): String = UUID.randomUUID().toString()

    // Separate invalidation: model requests must not reload the transcript, reorder chats or reset auto-archive.
    private val usageRevision = MutableStateFlow(0L)
    private val metrics = RunMetricsStore(File(dir.parentFile, RunMetricsStore.FILE_NAME))
    private val usageJson = Json { ignoreUnknownKeys = true }

    fun observeUsage(id: String): Flow<ConversationUsage> =
        usageRevision.map { usageSnapshot(id) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    fun meter(id: String) = ConversationMeter { change -> updateUsage(id, change) }

    private fun usageFile(id: String) = sidecar(ConversationSidecar.USAGE, id)

    @Synchronized
    internal fun usageSnapshot(id: String): ConversationUsage {
        val saved = usageFile(id)
        if (saved.isFile) return usageJson.decodeFromString(ConversationUsage.serializer(), saved.readText())
        val branch = branchOrigin(id)
        val inherited = branch?.let { it.parentTurn + if (it.afterTurn) 1 else 0 } ?: 0
        val history = turns(id).drop(inherited).filterNot(NoticeTurn::isNotice)
        if (history.isEmpty()) return ConversationUsage()
        val summaries = metrics.byIds(history.mapNotNull { it.runId }.toSet()).values
        // Historical summaries lack cache-report coverage and may omit calls made after a task ended.
        return ConversationUsage(input = summaries.sumOf { it.allInputTokens ?: it.inputTokens },
            output = summaries.sumOf { it.allOutputTokens ?: it.outputTokens }, partial = true)
    }

    @Synchronized
    private fun updateUsage(id: String, change: (ConversationUsage) -> ConversationUsage) {
        var changed = applyUsageUpdate(id, change)
        // Subtasks launched from the foreground run in a hidden child conversation, so usage and the latest main-model request are mirrored back to the owning foreground conversation.
        availableDeskParent(id)?.takeIf { it != safe(id) }?.let { parent ->
            if (applyUsageUpdate(parent, change)) changed = true
        }
        if (changed) usageRevision.value++
    }

    private fun applyUsageUpdate(id: String, change: (ConversationUsage) -> ConversationUsage): Boolean {
        if (safe(id) in deleted) return false
        val old = usageSnapshot(id)
        val next = change(old)
        if (old == next) return false
        dir.mkdirs()
        writeSidecar(ConversationSidecar.USAGE, id, usageJson.encodeToString(ConversationUsage.serializer(), next))
        return true
    }

    private val _changes = MutableSharedFlow<String>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /**
     * Ids of written conversations: emitted once for each stored turn, changed turn, and removed memory note, whoever wrote it (conversation page, floating capsule, scheduled task).
     * The conversation page and sidebar re-read based on this, so what is on screen is what was stored.
     */
    val changes: SharedFlow<String> = _changes.asSharedFlow()

    private val _deletions = MutableSharedFlow<String>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Ids of deleted conversations: emitted once on [delete] ([changes] is emitted as well). The floating capsule uses it to drop this conversation's task that just ended, and the card no longer continues from it. */
    val deletions: SharedFlow<String> = _deletions.asSharedFlow()

    /**
     * Which conversation the user is in right now, see [CurrentChat]. Stored in the `current` file in the conversation directory (not `.json`, so not in [list]);
     * it reads back after a process restart, so the capsule does not have to wait for the conversation file to be written to know which one was newly opened.
     */
    private val _current = MutableStateFlow(readCurrent())

    val current: StateFlow<CurrentChat?> = _current.asStateFlow()

    fun currentChat(): CurrentChat? = _current.value

    /** Records which conversation the user is in right now; a deleted conversation is not recorded. When written, [current] is emitted once. */
    @Synchronized
    fun setCurrent(chat: CurrentChat?) {
        val target = when (chat) {
            is CurrentChat.Open -> if (safe(chat.id) in deleted) null else CurrentChat.Open(shownConversation(chat.id))
            else -> chat
        }
        if (target == _current.value) return
        dir.mkdirs()
        runCatchingLogged("current conversation write") {
            when (target) {
                null -> currentFile().delete()
                CurrentChat.Fresh -> currentFile().writeText(CURRENT_FRESH)
                is CurrentChat.Open -> currentFile().writeText(safe(target.id))
            }
        }
        _current.value = target
    }

    private fun readCurrent(): CurrentChat? {
        val f = currentFile().takeIf { it.isFile } ?: return null
        val text = runCatching { f.readText().trim() }.getOrNull().orEmpty()
        return when {
            text.isEmpty() -> null
            text == CURRENT_FRESH -> CurrentChat.Fresh
            // 以前可能把子对话记成了当前对话:启动时换回它所属的那条聊天
            // (这时其余字段还没初始化,只看前台对话的文件还在不在)
            else -> safe(text).takeIf(String::isNotEmpty)?.let { id ->
                CurrentChat.Open(deskParent(id)?.takeIf { file(it).isFile } ?: id)
            }
        }
    }

    /**
     * The conversation list, most recently changed first; [ConversationSummary.title] is the title (user-set or generated), falling back to the first message;
     * [ConversationSummary.pinnedAt] is when it was pinned; [ConversationSummary.page] is the page it started from;
     * [ConversationSummary.branchOf] is which conversation and turn it branched from; [ConversationSummary.archivedAt] is when it was archived;
     * [ConversationSummary.restoredAt] is the last manual unarchive time (auto-archive gives a grace period based on it).
     * Conversations with no content are not listed; archived conversations are not listed by default, see [includeArchived].
     */
    fun list(includeArchived: Boolean = false): List<ConversationSummary> =
        listPage(0, Int.MAX_VALUE, includeArchived = includeArchived)

    /**
     * The body index used by sidebar search: titles are passed in by the caller along with the [ConversationSummary], and bodies are cached by the conversation file's modification time.
     * Reading files does not take this class's lock, so a task winding down and appending is not blocked.
     */
    val search: ConversationSearch = ConversationSearch(::file) { read(it)?.map { record -> record.first } }

    /** Active conversations whose first turn is not saved yet come first and share one pagination with the conversations on disk. Archived conversations are not listed by default. */
    fun listPage(
        offset: Int,
        limit: Int,
        pending: List<ConversationSummary> = emptyList(),
        includeArchived: Boolean = false,
    ): List<ConversationSummary> {
        ensureIndex()
        synchronized(this) {
            val idx = metas!!
            val unsaved = pending.asSequence()
                .filter { p -> idx[safe(p.id)]?.let { withBody(safe(p.id), it) }?.first == null }
                .filter { includeArchived || idx[safe(it.id)]?.archivedAt == null }
                .filterNot { hiddenIn(idx, it.id) }
            val saved = idx.entries.filter { it.value.saved }.map { it.key to it.value }
                .sortedWith(compareByDescending<Pair<String, Meta>> { it.second.updatedAt }.thenBy { "${it.first}.json" })
                .asSequence().mapNotNull { (id, stat) ->
                    // 正文摘要(首句)只在走到这一项时才读,读过记在表里;冷启动翻第一页只读这一页
                    val m = withBody(id, stat)
                    if (m.first == null) return@mapNotNull null
                    // 前台派活开的子对话在前台对话里看,前台对话没了就单独列。
                    if (hiddenIn(idx, id)) return@mapNotNull null
                    if (!includeArchived && m.archivedAt != null) return@mapNotNull null
                    ConversationSummary(id, m.title ?: m.first!!, m.updatedAt, m.pinnedAt, m.page, m.branch, m.archivedAt, m.restoredAt, m.projectId,
                        via = m.firstVia)
                }
            return (unsaved + saved).drop(offset).take(limit).toList()
        }
    }

    /** For the read-only console: the most recent conversations (excluding archived ones), returned together with their turn counts. */
    fun listForConsole(limit: Int): List<ConversationSummary> {
        val page = listPage(0, limit)
        return synchronized(this) { page.map { s -> s.copy(turnCount = metas?.get(s.id)?.let { withBody(s.id, it) }?.turnCount ?: 0) } }
    }

    /**
     * 一个对话在列表、项目、子对话、模型引用、记忆清理里要用到的一切(进程内摘要表的一项)。
     * 首次用到时全量扫一遍目录([ensureIndex]),之后每次写入就地更新([touch]),列表只读这张表,不再每次列目录、读旁挂文件。
     */
    private data class Meta(
        val saved: Boolean = false,
        /** 下面三项(首句、轮数、引用的记忆)读过正文才有;表加载时只看文件时间,不读正文。 */
        val bodyKnown: Boolean = false,
        val first: String? = null,
        val turnCount: Int = 0,
        val updatedAt: Long = 0L,
        val memoryIds: Set<String> = emptySet(),
        val title: String? = null,
        val pinnedAt: Long? = null,
        val page: PageOrigin? = null,
        val branch: BranchOrigin? = null,
        val archivedAt: Long? = null,
        val restoredAt: Long? = null,
        val projectId: String? = null,
        val deskParent: String? = null,
        val mainConfigId: String? = null,
        /** 第一句是经哪个 AI 说的([Turn.via]);读过正文才有。 */
        val firstVia: String? = null,
        /** 第一句说的时刻([Turn.atMs]);读过正文才有。 */
        val firstAtMs: Long? = null,
    )

    /** 摘要表;null 表示还没加载。只在本类的锁内读写。 */
    private var metas: MutableMap<String, Meta>? = null
    /** 摘要表加载期间(锁外扫描)写过的对话;扫完在锁内重读这几个,扫描期间的写入不丢。 */
    private var touchedWhileLoading: MutableSet<String>? = null

    private fun Meta.withRecords(records: List<Pair<Turn, List<SharedFile>>>?, modified: Long) = copy(
        saved = true, bodyKnown = true, first = records?.firstOrNull()?.first?.userText, firstVia = records?.firstOrNull()?.first?.via,
        firstAtMs = records?.firstOrNull()?.first?.atMs, turnCount = records?.size ?: 0, updatedAt = modified,
        memoryIds = records.orEmpty().flatMapTo(mutableSetOf()) { (t, _) -> t.memoryNotes.map { it.memoryId } + t.usedMemory },
    )

    private fun mainConfigId(id: String) = (settings(id).main as? ModelChoice.Model)?.configId

    /**
     * 补上正文摘要(须在锁内调用):没读过就读一次记进表,顺带记下最后消息时间,自动归档不必再读一遍。
     * 读文件出错照原样抛出、不记进表,下次再读。
     */
    private fun withBody(id: String, m: Meta): Meta {
        if (m.bodyKnown || !m.saved) return m
        val f = file(id)
        val modified = f.lastModified()
        val size = f.length()
        val records = read(f)
        records?.takeIf { it.isNotEmpty() }?.maxOf { it.first.atMs ?: modified }?.let { time ->
            messageTimes[f.name] = MessageTime(modified, size, time)
        }
        return m.withRecords(records, modified).also { next -> metas?.let { if (it.containsKey(id)) it[id] = next } }
    }

    /**
     * 从盘上读一个对话的旁挂文件和文件时间;不读正文(见 [withBody])。
     * [present] 是已经列出来的目录文件名:给了就只读名字在里面的那几种,不逐个去探不存在的文件。
     */
    private fun readMeta(id: String, present: Set<String>? = null): Meta {
        fun <T> at(kind: ConversationSidecar, read: (String) -> T?): T? =
            if (present == null || kind.name(id) in present) read(id) else null
        val f = file(id)
        val base = if ((present == null || f.name in present) && f.isFile) Meta(saved = true, updatedAt = f.lastModified()) else Meta()
        return base.copy(
            title = at(ConversationSidecar.TITLE) { title(it) }, pinnedAt = at(ConversationSidecar.PIN) { pinnedAt(it) },
            page = at(ConversationSidecar.PAGE) { pageOrigin(it) }, branch = at(ConversationSidecar.BRANCH) { branchOrigin(it) },
            archivedAt = at(ConversationSidecar.ARCHIVE) { archivedAt(it) }, restoredAt = at(ConversationSidecar.RESTORED) { restoredAt(it) },
            projectId = at(ConversationSidecar.PROJECT) { projectId(it) }, deskParent = at(ConversationSidecar.DESK_PARENT) { deskParent(it) },
            mainConfigId = at(ConversationSidecar.SETTINGS) { mainConfigId(it) },
        )
    }

    /** 首次用到时在锁外全量扫一遍目录;不能在持锁时调用(否则扫描挡住写入)。 */
    private fun ensureIndex() {
        synchronized(this) {
            if (metas != null) return
            if (touchedWhileLoading == null) touchedWhileLoading = mutableSetOf()
        }
        val names = dir.list().orEmpty().toHashSet()
        val ids = names.mapNotNullTo(sortedSetOf()) { n -> n.substringBefore('.', "").takeIf(String::isNotEmpty) }
        val built = mutableMapOf<String, Meta>()
        ids.forEach { id -> readMeta(id, names).takeIf { it != Meta() }?.let { built[id] = it } }
        synchronized(this) {
            if (metas != null) return
            touchedWhileLoading.orEmpty().forEach { id ->
                val m = if (id in deleted) Meta() else readMeta(id)
                if (m == Meta()) built.remove(id) else built[id] = m
            }
            touchedWhileLoading = null
            metas = built
        }
    }

    /** 写入后就地更新摘要表里这一项(须在锁内调用);表还没加载就记下,加载完再重读。 */
    private fun touch(id: String, change: (Meta) -> Meta) {
        val key = safe(id)
        touchedWhileLoading?.add(key)
        val map = metas ?: return
        val next = change(map[key] ?: Meta())
        if (next == Meta()) map.remove(key) else map[key] = next
    }

    /** [availableDeskParent] 的摘要表版本,列表用。 */
    private fun hiddenIn(idx: Map<String, Meta>, id: String): Boolean {
        val parent = idx[safe(id)]?.deskParent ?: return false
        return isDeskParentAvailable(parent) { idx[parent]?.saved == true }
    }

    /** The generated title of the conversation (see [ConversationTitler]); null when absent or unreadable. The title lives in a `.title` file next to the conversation file, leaving the conversation file's format untouched. */
    @Synchronized
    fun title(conversationId: String): String? =
        runCatching { titleFile(conversationId).takeIf { it.isFile }?.readText()?.trim() }.getOrNull()?.takeIf(String::isNotEmpty)

    /**
   * Deleted dialogue. The "rewrite" that arrived after deletion (the title created in the background, the ending and explanation after the completion of the task) will no longer be written back.;
   * Add another round ([append]) to start using this number again and remove it from here. Only recorded in the process;
   * The writeback of task running with generations must pass the runEpoch level of [append], and the expired ones will not be counted as restarted.。
     */
    private val deleted = mutableSetOf<String>()
    // Used only in this process and under this lock, so a conversation written after filtering is not archived from a stale snapshot.
    private val archiveVersions = mutableMapOf<String, Long>()
    private data class MessageTime(val modified: Long, val size: Long, val time: Long?)
    private val messageTimes = mutableMapOf<String, MessageTime>()
    private fun bumpArchiveVersion(id: String) {
        val key = safe(id)
        archiveVersions[key] = (archiveVersions[key] ?: 0L) + 1L
    }

    /**
   * The persistent generation of this conversation: increments by one every time it is deleted. It can still be read after the process is restarted. to。
   * When the task is created/joined, the current generation is recorded and saved with the running ledger. It is brought with it when finishing and restoring the write-back (see runEpoch in [append]);
   * What's wrong is that the dialogue was deleted after that, and this time it was written back as invalid. Never deleted (no generation files) as0。
     */
    @Synchronized
    fun epoch(conversationId: String): Long = readEpoch(conversationId)

    private fun epochFile(id: String) = sidecar(ConversationSidecar.EPOCH, id)

    private fun readEpoch(conversationId: String): Long =
        runCatching { epochFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull() ?: 0L

    /** Place the generation on the disk (place it before changing the name, and half of it will not be left even if the power is off); if it cannot be placed, it returns false, and the caller cannot continue to delete the history.*/
    private fun writeEpoch(conversationId: String, value: Long): Boolean {
        dir.mkdirs()
        return runCatchingLogged("conversation epoch write") { writeSidecar(ConversationSidecar.EPOCH, conversationId, value.toString()) }.getOrDefault(false)
    }

    /**
   * Delete everything saved in a conversation: conversation files, titles, pins, page sources, branch sources, as well as half-written temporary files and damaged files moved aside。
   * Permanently increase the generation by one before deleting (same lock as writing): the old task will then end or resume the round of rewriting, which will be discarded due to expiration of the generation, and the conversation will not be written back。
   * If the generation cannot be written in, it will not be deleted. There will be no "History was deleted, but the generation is still old"; the generation file itself is not in the deletion range and will still remain after deletion.。
     * 删完后清理已没有历史引用的私有文件，并发出 [changes] 和 [deletions]。
   * The conversation workspace, scheduled tasks, and running tasks are not managed here. See [ConversationDeleter]。
     */
    @Synchronized
    fun delete(conversationId: String) {
        // Advance the generation first and then delete the file (in the same lock): when the file is deleted halfway and fails, the main file is still there (it was deleted last);
        // In the reverse order, the history may be gone, the generation is still the same, and the dialogue can be written back by rewriting the old tasks.
        if (!writeEpoch(conversationId, readEpoch(conversationId) + 1)) {
            throw IOException("Cannot persist conversation epoch")
        }
        bumpArchiveVersion(conversationId)
        val removedFiles = if (keptFiles == null) emptyList() else {
            runCatching { records(conversationId).flatMap { it.second } }.getOrDefault(emptyList())
        }
        val main = file(conversationId).name
        val removed = ConversationSidecar.removedWith(safe(conversationId))
        val files = dir.listFiles { f -> removed(f.name) }
            ?: if (Files.notExists(dir.toPath())) emptyArray() else throw IOException("Cannot list conversation files")
        // Leave the history in place if any of its companion files cannot be removed.
        files.sortedBy { it.name == main }.forEach { file ->
            val path = file.toPath()
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) throw IOException("Unexpected conversation directory: ${file.name}")
            Files.deleteIfExists(path)
        }
        cleanKeptFiles(conversationId, removedFiles, deleting = true)
        usageRevision.value++
        deleted += safe(conversationId)
        liveDeskParents.remove(safe(conversationId))
        pendingSettings.remove(safe(conversationId))
        messageTimes.remove(main)
        cache.drop(main)
        touchedWhileLoading?.add(safe(conversationId))
        metas?.remove(safe(conversationId))
        // The one deleted is the one the user is in right now: stop pointing at it and let the capsule fall back to the most recent one
        if (_current.value == CurrentChat.Open(safe(conversationId))) setCurrent(null)
        _changes.tryEmit(conversationId)
        _deletions.tryEmit(conversationId)
    }

    /** 先写历史，再在同一把锁内检查剩下的引用；有对话读不到时保留候选文件。 */
    private fun cleanKeptFiles(conversationId: String, removed: List<SharedFile>, deleting: Boolean = false) {
        val kept = keptFiles ?: return
        runCatching {
            val candidates = removed.mapNotNullTo(mutableSetOf()) {
                kept.file(it.uri)?.takeIf { file -> deleting || !kept.isOwnedBy(file, conversationId) }
            }
            if (deleting) candidates += kept.owned(conversationId)
            // 远程回执在原对话删除时才清除；编辑重发截掉的轮次不影响电脑下载。
            candidates.removeAll { candidate ->
                val owner = kept.ownerId(candidate)
                RemoteTaskService.isConversation(owner) && !Files.notExists(file(owner).toPath(), LinkOption.NOFOLLOW_LINKS)
            }
            if (candidates.isEmpty()) return
            val remaining = allRecords()
            if (remaining.hasReadFailures) return
            for ((_, records) in remaining.conversations) {
                for ((_, files) in records) {
                    files.forEach { kept.file(it.uri)?.let(candidates::remove) }
                }
                if (candidates.isEmpty()) return
            }
            candidates.forEach { kept.delete(it) }
        }
    }

    /**
     * 给对话记下起好的标题(模型起的、派单时给的名字);已经有标题(起好的或用户改的)就不动(标题只起一次)。写进去了返回 true。
     * 所以后台起标题晚到时,用户先改的名字不会被盖掉。旁边记一个 `.title_auto` 标记,和用户改的名字分开([titleByModel])。
     */
    @Synchronized
    fun setTitle(conversationId: String, title: String): Boolean {
        if (title(conversationId) != null) return false
        val ok = writeTitle(conversationId, title)
        if (ok) runCatchingLogged("conversation title auto write") { writeSidecar(ConversationSidecar.TITLE_AUTO, conversationId, "") }
        return ok
    }

    /** 用户给对话改名:不管有没有标题都换成 [title];空的不改。写进去了返回 true。改过就不再算模型起的。 */
    @Synchronized
    fun rename(conversationId: String, title: String): Boolean {
        val ok = writeTitle(conversationId, title)
        if (ok) autoTitleFile(conversationId).delete()
        return ok
    }

    /** 这个标题是模型起的(或派单时给的),不是用户改的。分开记之前存下的旧标题两样都不是。 */
    @Synchronized
    fun titleByModel(conversationId: String): Boolean = autoTitleFile(conversationId).isFile

    private fun writeTitle(conversationId: String, title: String): Boolean {
        val t = title.trim()
        if (t.isEmpty() || safe(conversationId) in deleted) return false
        dir.mkdirs()
        val ok = runCatchingLogged("conversation title write") { writeSidecar(ConversationSidecar.TITLE, conversationId, t) }.isSuccess
        touch(conversationId) { it.copy(title = title(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** When the conversation was pinned; null when not pinned or unreadable. Kept in a `.pin` file next to the conversation file. */
    @Synchronized
    fun pinnedAt(conversationId: String): Long? =
        runCatching { pinFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    /** Pins ([pinned] true, recording time [at]) or unpins. Deleted conversations are left alone. Returns true when changed. */
    @Synchronized
    fun setPinned(conversationId: String, pinned: Boolean, at: Long = System.currentTimeMillis()): Boolean {
        if (safe(conversationId) in deleted) return false
        bumpArchiveVersion(conversationId)
        val f = pinFile(conversationId)
        val ok = if (pinned) {
            dir.mkdirs()
            runCatchingLogged("conversation pin write") { writeSidecar(ConversationSidecar.PIN, conversationId, at.toString()) }.isSuccess
        } else !f.exists() || f.delete()
        touch(conversationId) { it.copy(pinnedAt = pinnedAt(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** When the conversation was archived; null when not archived or unreadable. Kept in an `.archive` file next to the conversation file. */
    @Synchronized
    fun archivedAt(conversationId: String): Long? =
        runCatching { archiveFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    /**
     * The last manual unarchive time; null when never unarchived or unreadable. Kept in a `.restored` file.
     * Auto-archive gives a manually restored conversation a grace period based on it, so it is not taken away again right after being restored.
     */
    @Synchronized
    fun restoredAt(conversationId: String): Long? =
        runCatching { restoreFile(conversationId).takeIf { it.isFile }?.readText()?.trim()?.toLongOrNull() }.getOrNull()

    /** Archives ([archived] true, recording time [at]) or unarchives. Unarchiving also records the restore time, see [restoredAt]. Deleted conversations are left alone. Returns true when changed. */
    @Synchronized
    fun setArchived(conversationId: String, archived: Boolean, at: Long = System.currentTimeMillis()): Boolean {
        if (safe(conversationId) in deleted) return false
        bumpArchiveVersion(conversationId)
        val f = archiveFile(conversationId)
        val ok = if (archived) {
            dir.mkdirs()
            runCatchingLogged("conversation archive write") { writeSidecar(ConversationSidecar.ARCHIVE, conversationId, at.toString()) }.isSuccess
        } else {
            val removed = !f.exists() || f.delete()
            // 手动恢复的时间单独记着
            if (removed && dir.isDirectory) runCatchingLogged("conversation restored write") { writeSidecar(ConversationSidecar.RESTORED, conversationId, at.toString()) }
            removed
        }
        touch(conversationId) { it.copy(archivedAt = archivedAt(conversationId), restoredAt = restoredAt(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /**
     * The page the conversation started from (the user asked Claire about a page on the browser page); null when not applicable or unreadable.
     * Kept in a `.page` file next to the conversation file (JSON: url, host, title), leaving the conversation file's format untouched; older conversations have no such file.
     */
    @Synchronized
    fun pageOrigin(conversationId: String): PageOrigin? = runCatching {
        val f = pageFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        PageOrigin(str(o, "url") ?: return@runCatching null, str(o, "host") ?: return@runCatching null, str(o, "title").orEmpty())
    }.getOrNull()

    /** Records the page the conversation started from (later questions on the same page replace it with the latest page). Deleted conversations are left alone. Returns true when written. */
    @Synchronized
    fun setPageOrigin(conversationId: String, origin: PageOrigin): Boolean {
        if (safe(conversationId) in deleted) return false
        dir.mkdirs()
        val json = buildJsonObject { put("url", origin.url); put("host", origin.host); put("title", origin.title) }
        val ok = runCatchingLogged("conversation page write") { writeSidecar(ConversationSidecar.PAGE, conversationId, json.toString()) }.isSuccess
        touch(conversationId) { it.copy(page = pageOrigin(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /**
     * The persona used by this conversation; null when absent, unreadable, or the id is invalid. Kept in `<id>.persona` (JSON: version, current, history).
     * After a persona is deleted its sidecar file remains: the caller looks [PersonaBinding.personaId] up in PersonaStore, fails to find it, and treats it as missing.
     */
    @Synchronized
    fun persona(conversationId: String): PersonaBinding? = runCatching {
        val f = personaFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        val current = str(o, "current")?.takeIf(PersonaStore::isValidId) ?: return@runCatching null
        val history = objects(o, "history").mapNotNull { h ->
            val to = str(h, "to")?.takeIf(PersonaStore::isValidId) ?: return@mapNotNull null
            val at = (h["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return@mapNotNull null
            PersonaSwitch(at, str(h, "from")?.takeIf(PersonaStore::isValidId), to)
        }
        PersonaBinding(current, history.takeLast(MAX_PERSONA_HISTORY))
    }.getOrNull()

    /**
     * Replaces the persona used by this conversation; null means back to the default (the sidecar file is deleted). Returns true when written.
     * A switch appends a history entry (at most [MAX_PERSONA_HISTORY]), and writing the same persona again appends nothing; the temporary file is written first, then renamed.
     */
    @Synchronized
    fun setPersona(conversationId: String, personaId: String?, at: Long = System.currentTimeMillis()): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = personaFile(conversationId)
        if (personaId == null) {
            val ok = !f.exists() || f.delete()
            if (ok) _changes.tryEmit(conversationId)
            return ok
        }
        if (!PersonaStore.isValidId(personaId)) return false
        val previous = persona(conversationId)
        val history = buildList {
            addAll(previous?.history.orEmpty())
            previous?.personaId?.takeIf { it != personaId }?.let { add(PersonaSwitch(at, it, personaId)) }
        }.takeLast(MAX_PERSONA_HISTORY)
        val json = buildJsonObject {
            put("version", 1)
            put("current", personaId)
            put("history", buildJsonArray {
                history.forEach { h ->
                    add(buildJsonObject {
                        put("at", h.at)
                        h.from?.let { put("from", it) }
                        put("to", h.to)
                    })
                }
            })
        }
        dir.mkdirs()
        val ok = runCatchingLogged("conversation persona write") { writeSidecar(ConversationSidecar.PERSONA, conversationId, json.toString()) }.isSuccess
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /** Which front desk conversation the child conversation [id] dispatched by the front desk belongs to; null when it is not a child conversation or cannot be read. Stored in `<id>.desk_parent`. */
    @Synchronized
    fun deskParent(id: String): String? =
        runCatching { deskParentFile(id).takeIf { it.isFile }?.readText()?.trim() }.getOrNull()?.let(::safe)?.takeIf(String::isNotEmpty)

    /**
     * 前台对话 [parent] 派活开的子对话(存下来了、没删掉的)。删前台对话不连带删它们,它们回到对话列表里;
   * When confirming deletion, please state the number of pages that will be left.。
     */
    fun deskChildren(parent: String): List<String> {
        val p = safe(parent).ifEmpty { return emptyList() }
        ensureIndex()
        return synchronized(this) {
            metas!!.filter { (id, m) -> m.deskParent == p && m.saved && id !in deleted }.keys.sorted()
        }
    }

    /** A live foreground dialogue is dispatched in this process: its first round may not have been saved, and the sub-dialogue is still hidden under it.*/
    private val liveDeskParents = mutableSetOf<String>()

    /** Record that child conversation [child] was dispatched by front desk conversation [parent]; afterwards [child] stays out of the conversation list while the front desk conversation still exists. Deleted conversations are left alone. */
    @Synchronized
    fun setDeskParent(child: String, parent: String) {
        if (safe(child) in deleted || safe(parent).isEmpty()) return
        dir.mkdirs()
        liveDeskParents += safe(parent)
        val ok = runCatchingLogged("conversation desk parent write") { writeSidecar(ConversationSidecar.DESK_PARENT, child, safe(parent)) }.isSuccess
        touch(child) { it.copy(deskParent = deskParent(child)) }
        if (ok) _changes.tryEmit(child)
    }

    /**
     * 给用户看的是哪条对话:前台派活开的子对话(前台对话还在时)换成它所属的那条聊天,其余原样。
     * 打开、切换、记住当前对话、侧栏「进行中」都只认这个,子对话不直接出现在界面上。
     */
    fun shownConversation(id: String): String = availableDeskParent(id) ?: id

    /**
     * 已保存或本进程已派活的前台对话。父对话删掉了,或重启后找不到它的记录,
     * 聊天、通话与用量都直接落在子对话本身。
     */
    @Synchronized
    internal fun availableDeskParent(id: String): String? =
        deskParent(id)?.takeIf { parent -> isDeskParentAvailable(parent) { exists(parent) } }

    private inline fun isDeskParentAvailable(parent: String, saved: () -> Boolean): Boolean =
        parent !in deleted && (parent in liveDeskParents || saved())

    /**
     * The project this conversation belongs to; null when absent, unreadable, or the id is invalid. Kept in `<id>.project`.
     * If the sidecar file unexpectedly remains after the project was deleted, the caller verifies it through [WorkspaceResolver] before use.
     */
    @Synchronized
    fun projectId(conversationId: String): String? =
        runCatching { projectFile(conversationId).takeIf { it.isFile }?.readText()?.trim() }
            .getOrNull()?.takeIf(ProjectStore::isValidId)

    /** 按项目旁文件找成员，包括已保存的隐藏子对话、归档对话，以及已派发但首轮还没落盘的对话。 */
    internal fun projectConversationIds(projectId: String, active: List<String>): List<String> {
        ensureIndex()
        return synchronized(this) {
            val saved = metas!!.filter { (id, meta) -> meta.saved && meta.projectId == projectId && id !in deleted }.keys
            (saved + active.filter { projectId(it) == projectId }).toList()
        }
    }

    /** Binds the project the conversation belongs to; null unbinds it (the sidecar file is deleted). Deleted conversations and invalid project ids are left alone. Returns true when written. */
    @Synchronized
    fun setProject(conversationId: String, projectId: String?): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = projectFile(conversationId)
        if (projectId == null) {
            val existed = f.exists()
            val ok = !existed || f.delete()
            touch(conversationId) { it.copy(projectId = projectId(conversationId)) }
            if (existed && ok) _changes.tryEmit(conversationId)
            return ok
        }
        if (!ProjectStore.isValidId(projectId)) return false
        dir.mkdirs()
        val ok = runCatchingLogged("conversation project write") { writeSidecar(ConversationSidecar.PROJECT, conversationId, projectId) }.isSuccess
        touch(conversationId) { it.copy(projectId = projectId(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /**
     * Main-model choice of a conversation not yet materialised; kept in-process, a null key means a new conversation without an id yet.
     * Part of the same process-level storage as the sidecar files; UI recreation does not lose it, and it does not drag the ViewModel lifecycle into model settings.
     */
    private val pendingSettings = mutableMapOf<String?, ConversationSettings>()

    @Synchronized internal fun hasPendingMainChoice(id: String?): Boolean = pendingSettings.containsKey(id)

    @Synchronized internal fun pendingMainChoice(id: String?): ModelChoice? = pendingSettings[id]?.main

    /** 未物化对话暂存的整份设置；没有为 null。 */
    @Synchronized internal fun pendingSettings(id: String?): ConversationSettings? = pendingSettings[id]

    @Synchronized internal fun setPendingSettings(id: String?, settings: ConversationSettings) {
        pendingSettings[id] = settings
    }

    @Synchronized internal fun clearPendingMainChoice(id: String?) {
        pendingSettings.remove(id)
    }

    @Synchronized internal fun movePendingMainChoice(from: String?, to: String?) {
        val settings = pendingSettings.remove(from) ?: return
        pendingSettings[to] = settings
    }

    /** When the global role, fallback or group members change, model configs referenced directly by a conversation still count as valid ownership. */
    internal fun referencedModelConfigIds(): Set<String> {
        ensureIndex()
        return synchronized(this) {
            val saved = metas!!.values.mapNotNull { it.mainConfigId }
            val pending = pendingSettings.values.mapNotNull { (it.main as? ModelChoice.Model)?.configId }
            (saved + pending).toSet()
        }
    }

    /**
     * The main model this conversation uses when its next task starts. Use its own choice when set; a child conversation launched from the foreground follows its owning foreground conversation when it has none,
     * and the side file is consulted while the choice has not been written yet (same as resolving a model in the foreground). Null when neither exists, following the global setting.
     * No side file is written for child conversations: a child is hidden under its foreground conversation, and writing one would keep these configs counted as in use by [referencedModelConfigIds] forever.
     */
    fun runMainChoice(conversationId: String): ModelChoice? {
        settings(conversationId).main?.let { return it }
        val parent = deskParent(conversationId)?.takeIf { it != safe(conversationId) } ?: return null
        return if (hasPendingMainChoice(parent)) pendingMainChoice(parent) else settings(parent).main
    }

    /** The thinking gear of the main model of the next task in this dialogue has the same rules as [runMainChoice]; choices that have not been written into the side file are also counted. null follows the global.*/
    fun runReasoningEffort(conversationId: String): String? {
        (pendingSettings(conversationId) ?: settings(conversationId)).effort?.let { return it }
        val parent = deskParent(conversationId)?.takeIf { it != safe(conversationId) } ?: return null
        return (pendingSettings(parent) ?: settings(parent)).effort
    }

    /** This dialog's own running settings; if there are no side files or cannot be read, all will be followed.*/
    @Synchronized
    fun settings(conversationId: String): ConversationSettings = runCatching {
        val f = settingsFile(conversationId).takeIf { it.isFile } ?: return@runCatching ConversationSettings()
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching ConversationSettings()
        val main = (o["main"] as? JsonObject)?.let { choice ->
            val id = str(choice, "id")?.takeIf(String::isNotEmpty) ?: return@let null
            when (str(choice, "kind")) {
                "model" -> ModelChoice.Model(id)
                "group" -> ModelChoice.Group(id)
                else -> null
            }
        }
        ConversationSettings(
            main, str(o, "effort")?.takeIf(String::isNotEmpty),
            autoRead = str(o, "autoRead")?.toBooleanStrictOrNull(),
        )
    }.getOrDefault(ConversationSettings())

    /**
     * Changes this conversation's run settings for the next task; default settings delete the sidecar file, leaving no empty file.
     * Non-default settings write a temp file first and then replace it atomically; on failure the previous complete choice is kept.
     */
    @Synchronized
    fun setSettings(conversationId: String, settings: ConversationSettings): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = settingsFile(conversationId)
        val ok = runCatchingLogged("conversation settings write") {
            if (settings == ConversationSettings()) {
                !f.exists() || Files.deleteIfExists(f.toPath()).let { true }
            } else {
                dir.mkdirs()
                val json = buildJsonObject {
                    settings.main?.let { choice ->
                        put("main", buildJsonObject {
                            put("kind", if (choice is ModelChoice.Model) "model" else "group")
                            put("id", when (choice) {
                                is ModelChoice.Model -> choice.configId
                                is ModelChoice.Group -> choice.groupId
                            })
                        })
                    }
                    settings.effort?.let { put("effort", it) }
                    settings.autoRead?.let { put("autoRead", it) }
                }
                writeSidecar(ConversationSidecar.SETTINGS, conversationId, json.toString())
                true
            }
        }.getOrDefault(false)
        touch(conversationId) { it.copy(mainConfigId = mainConfigId(conversationId)) }
        if (ok) _changes.tryEmit(conversationId)
        return ok
    }

    /**
     * Copies the turns of [sourceId] into a new conversation [targetId], up to and including [throughTurn] (0-based).
     * 源不存在、源文件损坏、[throughTurn] 越界、目标已存在或历史写入失败时返回 false。
     * 已经丢失的私有文件不带进新对话，文件名经 [onMissingFiles] 返回。
     * When [title] is non-blank it becomes the new conversation title; when [origin] is non-empty it writes `<targetId>.branch`.
     * Title, web origin and branch origin are all sidecar files; failing to write them does not affect the conversation itself having been copied.
     */
    @Synchronized
    fun branch(
        sourceId: String,
        targetId: String,
        throughTurn: Int,
        title: String? = null,
        origin: BranchOrigin? = null,
        checkActive: () -> Unit = {},
        onMissingFiles: (List<String>) -> Unit = {},
    ): Boolean = copyBranch(sourceId, targetId, throughTurn, includeTurn = true, title, origin, checkActive, onMissingFiles)

    /**
     * Copies [sourceId]'s turns before [beforeTurn] (excluding that turn) into a new conversation [targetId], used for "ask again from the user message".
     * When [beforeTurn] is 0 the new conversation has no turns yet (like a freshly opened conversation, it is not in the sidebar list), and only once the first message is stored does it count as this conversation's first turn.
     * Other conditions are the same as [branch].
     */
    @Synchronized
    fun branchBefore(
        sourceId: String,
        targetId: String,
        beforeTurn: Int,
        title: String? = null,
        origin: BranchOrigin? = null,
        checkActive: () -> Unit = {},
        onMissingFiles: (List<String>) -> Unit = {},
    ): Boolean = copyBranch(sourceId, targetId, beforeTurn, includeTurn = false, title, origin, checkActive, onMissingFiles)

    /** Shared by [branch] and [branchBefore]: copies [sourceId]'s first [turn] turns (including that turn when [includeTurn]), then writes the title, page origin, and branch origin. */
    private fun copyBranch(
        sourceId: String, targetId: String, turn: Int, includeTurn: Boolean, title: String?, origin: BranchOrigin?,
        checkActive: () -> Unit, onMissingFiles: (List<String>) -> Unit,
    ): Boolean {
        val source = file(sourceId)
        if (!source.isFile || file(targetId).exists()) return false
        val records = try { read(source) } catch (_: IOException) { null } ?: return false
        if (turn !in records.indices) return false
        val missing = mutableSetOf<String>()
        val present = mutableMapOf<String, Boolean>()
        val history = records.take(if (includeTurn) turn + 1 else turn).map { (savedTurn, files) ->
            checkActive()
            savedTurn to files.filter { shared ->
                val exists = present.getOrPut(shared.uri) {
                    // 权限或其他 I/O 问题不能证明文件丢失；只有确认不存在才跳过。
                    runCatching {
                        val kept = keptFiles?.file(shared.uri)
                        kept == null || !Files.notExists(kept.toPath(), LinkOption.NOFOLLOW_LINKS)
                    }.getOrDefault(true)
                }
                if (!exists) missing += shared.name
                exists
            }
        }
        checkActive()
        try { write(targetId, history, atomic = true) } catch (_: IOException) { return false }
        deleted -= safe(targetId)
        title?.let { writeTitle(targetId, it) }
        pageOrigin(sourceId)?.let { setPageOrigin(targetId, it) }
        // The persona and project membership follow the conversation; the switch history is not copied and the new conversation starts from the current one
        persona(sourceId)?.let { setPersona(targetId, it.personaId) }
        projectId(sourceId)?.let { setProject(targetId, it) }
        settings(sourceId).takeIf { it != ConversationSettings() }?.let { setSettings(targetId, it) }
        origin?.let { writeBranchOrigin(targetId, it) }
        onMissingFiles(missing.toList())
        return true
    }

    /** Branch origin: which conversation and turn it branched from; null when absent or unreadable. Kept in `<id>.branch`. */
    @Synchronized
    fun branchOrigin(conversationId: String): BranchOrigin? = runCatching {
        val f = branchFile(conversationId).takeIf { it.isFile } ?: return@runCatching null
        val o = Json.parseToJsonElement(f.readText()) as? JsonObject ?: return@runCatching null
        val parentId = str(o, "parent")?.takeIf(String::isNotEmpty) ?: return@runCatching null
        val parentTurn = (o["turn"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.takeIf { it >= 0 } ?: return@runCatching null
        val afterTurn = (o["after"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: return@runCatching null
        val at = (o["at"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() ?: return@runCatching null
        BranchOrigin(parentId, parentTurn, afterTurn, at)
    }.getOrNull()

    /** Writes the branch origin; the temporary file is written first and then renamed, so being killed halfway leaves no half file. */
    private fun writeBranchOrigin(conversationId: String, origin: BranchOrigin) {
        dir.mkdirs()
        val json = buildJsonObject {
            put("parent", origin.parentId); put("turn", origin.parentTurn); put("after", origin.afterTurn); put("at", origin.at)
        }
        runCatchingLogged("conversation branch write") { writeSidecar(ConversationSidecar.BRANCH, conversationId, json.toString()) }
        touch(conversationId) { it.copy(branch = branchOrigin(conversationId)) }
    }

    /** Treats a corrupted file as an empty conversation so it does not block new tasks. */
    @Synchronized
    fun turns(conversationId: String): List<Turn> = records(conversationId).map { it.first }

    private fun callsFile(id: String) = sidecar(ConversationSidecar.CALLS, id)
    private val callsJson = Json { ignoreUnknownKeys = true }

    /** The voice calls in this conversation ([ConversationCall]), in connect order; empty if none were made or they cannot be parsed. */
    fun calls(conversationId: String): List<ConversationCall> = runCatching {
        val f = callsFile(conversationId).takeIf { it.isFile } ?: return@runCatching emptyList()
        callsJson.decodeFromString(ListSerializer(ConversationCall.serializer()), f.readText())
    }.getOrDefault(emptyList())

    /** Record (or update the one with the same id) a call; deleted together with the conversation file. Emits [changes] once written. */
    @Synchronized
    fun recordCall(conversationId: String, call: ConversationCall) {
        if (safe(conversationId) in deleted) return
        val next = calls(conversationId).upsert(call)
        dir.mkdirs()
        val ok = runCatchingLogged("conversation calls write") {
            writeSidecar(ConversationSidecar.CALLS, conversationId, callsJson.encodeToString(ListSerializer(ConversationCall.serializer()), next))
        }.isSuccess
        if (ok) _changes.tryEmit(conversationId)
    }

    /** The call records of this conversation, re-read whenever one is written. */
    fun observeCalls(conversationId: String): Flow<List<ConversationCall>> =
        changes.filter { it == conversationId }.map { calls(conversationId) }
            .onStart { emit(calls(conversationId)) }.distinctUntilChanged().flowOn(Dispatchers.IO)

    /** Whether this conversation has stored content (a conversation file exists); false for an empty id or when unreadable. */
    @Synchronized
    fun exists(conversationId: String): Boolean = file(conversationId).isFile

    /** Each turn together with the files it exported (file cards). */
    @Synchronized
    fun records(conversationId: String): List<Pair<Turn, List<SharedFile>>> {
        val f = file(conversationId)
        if (!f.isFile) return emptyList()
        return read(f).orEmpty()
    }

    /** 这个对话里有没有运行编号为 [runId] 的那一轮;只想知道在不在的调用方用它,不必把整份轮次取走。 */
    @Synchronized
    fun hasRun(conversationId: String, runId: String): Boolean = records(conversationId).any { it.first.runId == runId }

    /** 这个对话存下了几轮(走摘要表:读过一次正文之后不再读文件);没存过、文件损坏为 0。 */
    fun turnCount(conversationId: String): Int = summary(conversationId)?.turnCount ?: 0

    /** 这个对话的第一句话和说的时刻(走摘要表);没有轮次为 null。 */
    fun firstWords(conversationId: String): FirstWords? = summary(conversationId)?.let { m -> m.first?.let { FirstWords(it, m.firstAtMs) } }

    /** 摘要表里这个对话带正文摘要的一项;不能在持锁时调用(见 [ensureIndex])。 */
    private fun summary(conversationId: String): Meta? {
        ensureIndex()
        val id = safe(conversationId)
        return synchronized(this) { metas!![id]?.let { withBody(id, it) } }
    }

    internal data class RecordsSnapshot(
        val conversations: List<Pair<String, List<Pair<Turn, List<SharedFile>>>>>,
        val hasReadFailures: Boolean,
    )

    /** Reads all saved conversations; when a single file cannot be read the rest are kept and a failure is flagged. */
    @Synchronized
    internal fun allRecords(): RecordsSnapshot {
        val exists = runCatching { dir.exists() }.getOrElse { return RecordsSnapshot(emptyList(), true) }
        if (!exists) return RecordsSnapshot(emptyList(), false)
        val files = runCatching { dir.listFiles { f -> f.isFile && ConversationSidecar.isMain(f.name) } }.getOrNull()
            ?: return RecordsSnapshot(emptyList(), true)
        var failed = false
        val conversations = files.sortedBy { it.name }.mapNotNull { f ->
            val records = runCatching { read(f) }.getOrNull()
            if (records == null) {
                failed = true
                null
            } else f.nameWithoutExtension to records
        }
        return RecordsSnapshot(conversations, failed)
    }

    /**
     * 解码好的对话记录,按「文件名 + 修改时间 + 大小」认:文件被谁换过(本类写入、备份恢复直接换文件)对不上就重读。
     * 本类自己写完、删完另外主动清掉([RecordCache.drop]),不靠时间戳的精度。记录是不可变的值,调用方拿去改不了缓存里这份。
     */
    private val cache = RecordCache(CACHE_BYTES)

    /** 读不懂(不是 JSON 数组)时返回 null。读得出来的记进 [cache],文件没变就不再读盘、解析。 */
    private fun read(f: File): List<Pair<Turn, List<SharedFile>>>? {
        val generation = cache.generation()
        val modified = f.lastModified()
        val size = f.length()
        cache.get(f.name, modified, size)?.let { return it }
        val records = try {
            ConversationCodec.decode(readConversation(f))
        } catch (e: SerializationException) {
            null
        }
        if (records != null) cache.put(f.name, modified, size, records, generation)
        return records
    }

    /** 从别处搬来的一整段对话一次写进来([turns] 按时间排好);这条对话已经有了就不动,返回 false。 */
    @Synchronized
    fun import(conversationId: String, turns: List<Turn>): Boolean {
        if (file(conversationId).isFile || turns.isEmpty()) return false
        deleted -= safe(conversationId)
        write(conversationId, turns.map { it to emptyList() })
        return true
    }

    /**
     * 往对话里存进一轮。有新的一轮就是又有动静了,归档的对话自动取消归档(和主流聊天软件一致);
     * 只改已有那一轮的 [updateTurn] 不算。
     *
     * 前台回话和任务运行带着发送或入队时记下的对话代次 [runEpoch],在这里(同一把锁内)和当前代次核对。
     * 对不上说明对话在运行中途被删过,静默丢弃这一轮,不解除墓碑,也不把对话文件重新写出来,返回 false。
     * 删掉之后新触发的计划取到的是新代次,照旧写入;提醒等没传 [runEpoch] 的写入不受影响。
     *
     * 返回是否真的把这一轮写进去了;调用方需要知道是否被代次检查丢掉时看返回值。
     */
    @Synchronized
    fun append(conversationId: String, turn: Turn, files: List<SharedFile> = emptyList(), runEpoch: Long? = null): Boolean {
        if (runEpoch != null && runEpoch != readEpoch(conversationId)) return false
        bumpArchiveVersion(conversationId)
        deleted -= safe(conversationId)
        // Unarchive before writing: the changes emitted by write then read the unarchived state
        archiveFile(conversationId).delete()
        touch(conversationId) { it.copy(archivedAt = null) }
        val f = file(conversationId)
        val prior = if (f.isFile) read(f) else emptyList()
        if (prior == null) {
            // Move a corrupted file aside and keep it; never overwrite it with new content
            AtomicFiles.quarantine(f, AtomicFiles.Quarantine.RenameCorrupt, dedupe = false)
        }
        // The new round records the time it was saved; the timestamps that come with them are kept as they are.
        val pendingEdit = pendingEditMetadata.remove(conversationId)
        val withEdit = if (pendingEdit != null && pendingEdit.first == turn.userText && pendingEdit.second.isNotEmpty()) {
            turn.copy(editHistory = pendingEdit.second.takeLast(MAX_EDIT_HISTORY))
        } else turn
        val stored = if (withEdit.atMs == null) withEdit.copy(atMs = clock()) else withEdit
        write(conversationId, insertByTime(prior.orEmpty(), stored to files))
        return true
    }

    private val pendingEditMetadata = java.util.concurrent.ConcurrentHashMap<String, Pair<String, List<String>>>()

    /**
   * Resend after editing: The next round of saving this conversation (in the case of users, it is [expectedUserText]) will bring the previous version [history]]。
   * After reposting, it is no longer "edited but not reposted", so only the history is left without marking [Turn.edited]]。
     */
    fun carryEditHistory(conversationId: String, expectedUserText: String, history: List<String>) {
        if (history.isEmpty()) pendingEditMetadata.remove(conversationId)
        else pendingEditMetadata[conversationId] = expectedUserText to history.takeLast(MAX_EDIT_HISTORY)
    }

    /**
     * Inserts into the conversation by the time it was spoken: after the last turn no later than it, with same-time turns ordered by when they were stored.
     * An ordinary turn (timestamped now) still appends at the end; a late turn (a call turn written when the call hangs up, a chat reply written when it finishes)
     * goes back to where it was spoken instead of landing after task reports written in the meantime. Old records without a timestamp do not block a position.
     */
    private fun insertByTime(records: List<Pair<Turn, List<SharedFile>>>, record: Pair<Turn, List<SharedFile>>): List<Pair<Turn, List<SharedFile>>> {
        val at = record.first.atMs ?: return records + record
        val after = records.indexOfLast { (it.first.atMs ?: Long.MIN_VALUE) <= at }
        if (after == records.lastIndex) return records + record
        return records.take(after + 1) + record + records.drop(after + 1)
    }

    /** Changes the turn whose run id is [runId] (adding the decided outcome and the memory and skill notes after the task ends); does nothing when not found. */
    @Synchronized
    fun updateTurn(conversationId: String, runId: String, transform: (Turn) -> Turn) {
        val f = file(conversationId)
        if (!f.isFile) return
        val records = read(f) ?: return
        if (records.none { it.first.runId == runId }) return
        write(conversationId, records.map { (t, fs) -> (if (t.runId == runId) transform(t) else t) to fs })
    }

    /** In-place edit of a sent user message at [turnIndex]; keeps reply and later turns intact. */
    @Synchronized
    fun editTurnUserText(conversationId: String, turnIndex: Int, newUserText: String): Boolean {
        if (safe(conversationId) in deleted) return false
        if (newUserText.isBlank()) return false
        val f = file(conversationId)
        if (!f.isFile) return false
        val records = read(f) ?: return false
        if (turnIndex !in records.indices) return false
        if (records[turnIndex].first.userText == newUserText) return true
        val updated = records.toMutableList()
        updated[turnIndex] = updated[turnIndex].let { (t, fs) ->
            val history = (t.editHistory + t.userText).takeLast(MAX_EDIT_HISTORY)
            t.copy(userText = newUserText, edited = true, editHistory = history) to fs
        }
        write(conversationId, updated)
        return true
    }

    /** Truncate [conversationId] starting at [fromTurn] (inclusive), dropping that turn and all later turns. */
    @Synchronized
    fun truncateFrom(conversationId: String, fromTurn: Int): Boolean {
        if (safe(conversationId) in deleted) return false
        val f = file(conversationId)
        if (!f.isFile) return false
        val records = read(f) ?: return false
        if (fromTurn !in records.indices) return false
        write(conversationId, records.take(fromTurn))
        cleanKeptFiles(conversationId, records.drop(fromTurn).flatMap { it.second })
        return true
    }

    /** When the memory is deleted or cleared entirely: Remove hints and "used" records pointing to these entries; remove all when [ids] is null.*/
    fun stripMemory(ids: Set<String>?) {
        ensureIndex()
        synchronized(this) {
            // 摘要表记着每个对话指向哪些记忆:只读写真正引用了它们的对话(没读过正文的先读一次)
            val targets = metas!!.entries.map { it.key to it.value }.filter { (id, stat) ->
                val m = runCatching { withBody(id, stat) }.getOrDefault(stat)
                m.saved && (!m.bodyKnown || m.memoryIds.isNotEmpty()) && (ids == null || !m.bodyKnown || m.memoryIds.any { it in ids })
            }.map { it.first }
            targets.forEach { id ->
                val records = read(file(id)) ?: return@forEach
                fun keep(m: String) = ids != null && m !in ids
                val stripped = records.map { (t, fs) -> t.copy(memoryNotes = t.memoryNotes.filter { keep(it.memoryId) }, usedMemory = t.usedMemory.filter(::keep)) to fs }
                if (stripped != records) write(id, stripped)
            }
        }
    }

    private fun write(conversationId: String, all: List<Pair<Turn, List<SharedFile>>>, atomic: Boolean = false) {
        bumpArchiveVersion(conversationId)
        messageTimes.remove(file(conversationId).name)
        dir.mkdirs()
        // 先写临时文件再改名,写到一半被杀不会留下半个文件
        val target = file(conversationId)
        // 写之前、写之后各清一次:写到一半出错时盘上可能已经变了
        cache.drop(target.name)
        val text = ConversationCodec.encode(all)
        if (atomic) {
            // 分支失败时不留下半份历史。
            val temp = AtomicFiles.tempFor(target)
            try {
                AtomicFiles.write(target, text, durable = false)
            } finally {
                temp.delete()
            }
        } else {
            AtomicFiles.write(target, text, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.WriteDirect)
        }
        cache.drop(target.name)
        touch(conversationId) { it.withRecords(all, file(conversationId).lastModified()) }
        _changes.tryEmit(conversationId)
    }

    private fun objects(o: JsonObject, k: String) = (o[k] as? JsonArray)?.mapNotNull { it as? JsonObject } ?: emptyList()
    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.contentOrNull

    companion object {
        /** The maximum number of previous versions of each message left.*/
        const val MAX_EDIT_HISTORY = 10
        /** The share shared by the App process (reading and writing are serialized in its lock).*/
        fun shared(context: Context): ConversationStore = (context.applicationContext as com.wangzan101.mika.MikaApp).conversations

        /** The value in the `current` file meaning "a newly opened conversation nothing has been said in yet" (conversation ids contain only letters, digits, `-` and `_`, so it cannot collide). */
        private const val CURRENT_FRESH = "fresh"

        /** How many persona switch records are kept at most. */
        private const val MAX_PERSONA_HISTORY = 50
        /** [cache] 最多留这么多字节(按对话文件大小算)的解码结果。 */
        private const val CACHE_BYTES = 8L * 1024 * 1024
    }

    // The id comes from newConversation or externally, so only safe characters are kept, avoiding paths that escape the directory
    private fun file(id: String) = File(dir, ConversationSidecar.mainName(safe(id)))
    /** 旁挂文件的名字、写法都在 [ConversationSidecar] 那张表里。 */
    private fun sidecar(kind: ConversationSidecar, id: String) = kind.file(dir, safe(id))
    private fun writeSidecar(kind: ConversationSidecar, id: String, text: String) = kind.write(dir, safe(id), text)
    private fun titleFile(id: String) = sidecar(ConversationSidecar.TITLE, id)
    private fun autoTitleFile(id: String) = sidecar(ConversationSidecar.TITLE_AUTO, id)
    private fun pinFile(id: String) = sidecar(ConversationSidecar.PIN, id)
    private fun pageFile(id: String) = sidecar(ConversationSidecar.PAGE, id)
    private fun branchFile(id: String) = sidecar(ConversationSidecar.BRANCH, id)
    private fun archiveFile(id: String) = sidecar(ConversationSidecar.ARCHIVE, id)
    private fun restoreFile(id: String) = sidecar(ConversationSidecar.RESTORED, id)
    private fun personaFile(id: String) = sidecar(ConversationSidecar.PERSONA, id)
    private fun projectFile(id: String) = sidecar(ConversationSidecar.PROJECT, id)
    private fun deskParentFile(id: String) = sidecar(ConversationSidecar.DESK_PARENT, id)
    private fun settingsFile(id: String) = sidecar(ConversationSidecar.SETTINGS, id)

    /** Which conversation the user is in right now, see [CurrentChat]; not `.json`, so not in [list]. */
    private fun currentFile() = File(dir, "current")
    private fun safe(id: String) = id.filter { it.isLetterOrDigit() || it == '-' || it == '_' }
}

/** 一个对话的第一句话和说的时刻(老记录没有时刻)。 */
data class FirstWords(val text: String, val atMs: Long?)

/**
 * 解码好的对话记录的小缓存:按文件名存,连同读它时文件的修改时间和大小,对不上就当没有;最近用过的留着,
 * 总量(按文件字节数)超过 [budget] 时丢最久没用的。自带一把锁,不占对话存储的锁(侧栏搜索在那把锁外读)。
 */
private class RecordCache(private val budget: Long) {
    private class Entry(val modified: Long, val size: Long, val records: List<Pair<Turn, List<SharedFile>>>)

    private val entries = LinkedHashMap<String, Entry>(16, 0.75f, true)
    private var bytes = 0L
    private var generation = 0L

    /** 读盘之前取一次,[put] 时带回来:期间有过 [drop](有人写过)就不记,免得把写之前读到的旧内容记成新的。 */
    @Synchronized fun generation(): Long = generation

    @Synchronized fun get(name: String, modified: Long, size: Long): List<Pair<Turn, List<SharedFile>>>? =
        entries[name]?.takeIf { it.modified == modified && it.size == size }?.records

    @Synchronized fun put(name: String, modified: Long, size: Long, records: List<Pair<Turn, List<SharedFile>>>, readAt: Long) {
        if (readAt != generation || size > budget) return
        entries.put(name, Entry(modified, size, records))?.let { bytes -= it.size }
        bytes += size
        val eldest = entries.entries.iterator()
        while (bytes > budget && eldest.hasNext()) {
            bytes -= eldest.next().value.size
            eldest.remove()
        }
    }

    /** 这个文件被写过或删了。 */
    @Synchronized fun drop(name: String) {
        generation++
        entries.remove(name)?.let { bytes -= it.size }
    }
}

data class ConversationSummary(
    val id: String,
    val title: String,
    val updatedAt: Long,
    val pinnedAt: Long? = null,
    val page: PageOrigin? = null,
    val branchOf: BranchOrigin? = null,
    val archivedAt: Long? = null,
    /** The last manual unarchive time; auto-archive gives a grace period based on it. */
    val restoredAt: Long? = null,
    /** The id of the project it belongs to; null for a standalone conversation. */
    val projectId: String? = null,
    /** The number of turns this conversation has; filled in for read-only console queries, 0 in ordinary lists. */
    val turnCount: Int = 0,
    /** 第一句是经哪个 AI 说的(别的 AI 开的对话);在 Mika 里开的为 null。 */
    val via: String? = null,
) {
    /** 侧栏副标题、「别的 AI 的对话」里写的来源:别的 AI 开的写「经 …」,CLI 开的(`mcp-` 对话)写「电脑交来」;都不是为 null。 */
    val origin: Origin? get() = via?.takeIf { it.isNotBlank() }?.let { Origin.Via(it) }
        ?: Origin.Computer.takeIf { com.wangzan101.mika.core.remote.RemoteTaskService.isConversation(id) }

    sealed interface Origin {
        data class Via(val name: String) : Origin
        data object Computer : Origin
    }
}

/** The persona used by the conversation and its switch records; the persona itself lives in PersonaStore, only the id is stored here. */
data class PersonaBinding(val personaId: String, val history: List<PersonaSwitch> = emptyList())

/** One persona switch: [from] null means it was switched from the default. */
data class PersonaSwitch(val at: Long, val from: String?, val to: String)

/** Branch origin: branched from turn [parentTurn] (0-based) of [parentId]; when [afterTurn] is false it copied up to before that turn (phase 2, asking again from the user message). */
data class BranchOrigin(val parentId: String, val parentTurn: Int, val afterTurn: Boolean, val at: Long)

/**
 * Which conversation the user is in at the moment: The one that is newly opened in the App and has not spoken yet is [Fresh], the one that is being read (or just started or continued in the floating capsule) is [Open]; there is no record (never entered Mika, old version) is null。
 *The suspension capsule will pick up the one it should pick up based on this, instead of guessing based on "which conversation file was last written" - the newly opened conversation does not have a file yet, and the guessed one will be the previous one.。
 */
sealed interface CurrentChat {
    data object Fresh : CurrentChat

    data class Open(val id: String) : CurrentChat
}

/** The page the conversation started from: URL, host, page title (empty string when absent). */
data class PageOrigin(val url: String, val host: String, val title: String = "")
