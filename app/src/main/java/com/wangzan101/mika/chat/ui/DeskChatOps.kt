package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.R
import com.wangzan101.mika.chat.BranchWorkspace
import com.wangzan101.mika.chat.RetryAttachmentStatus
import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.DeskEvent
import com.wangzan101.mika.core.frontdesk.DeskPromise
import com.wangzan101.mika.core.frontdesk.DeskReport
import com.wangzan101.mika.core.frontdesk.DeskSurface
import com.wangzan101.mika.core.frontdesk.DeskToolExecutor
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.frontdesk.DeskWords
import com.wangzan101.mika.core.frontdesk.FrontDesk
import com.wangzan101.mika.frontdesk.DeskLine
import com.wangzan101.mika.frontdesk.DeskNotifier
import com.wangzan101.mika.frontdesk.DeskTurnSink
import com.wangzan101.mika.frontdesk.DeskTurns
import com.wangzan101.mika.frontdesk.TaskOutput
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.ModelChoice
import com.wangzan101.mika.settings.Problem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** The three things the chat page needs to attach to the front desk, wired up by the app and replaced with fakes in tests. */
class DeskChatDeps(
    /** This conversation's persistent front desk; the first request reads the conversation record, so call it on io. */
    val desk: (conversationId: String) -> FrontDesk,
    /** The front desk tool executor used by the chat page; [DeskWords] is supplied by the chat page (checks that the fragment really was typed by the user in this conversation and returns the whole message it came from). */
    val executor: (conversationId: String, words: DeskWords) -> DeskToolExecutor,
    /**
     * Build a fresh text front desk for this conversation from the current model in settings; null when no model is configured (the send is blocked and the user is led to model settings).
     * A new one is built for every turn (reply, report), so a model changed in settings takes effect on the next message.
     */
    val brain: (conversationId: String, mainOverride: ModelChoice?) -> DeskBrain?,
    /** Gives a conversation that has no title yet and has not stored a turn a title from its first sentence (see [com.wangzan101.mika.chat.ConversationTitler.ensure]). */
    val title: suspend (conversationId: String, first: String) -> Unit = { _, _ -> },
    /** 和外部入口共用的前台一轮(同一段对话一个回话队列);为 null 时聊天页按上面几样自己建一份(测试用)。 */
    val turns: DeskTurns? = null,
)

/**
 * The layer between the chat page and the front desk, following the conversation on screen: it receives this conversation's task board (the cards and the "In progress" row read it);
 * while the page is open it attaches this conversation's front desk and background reports are delivered here; when the page is not open it does not attach and reports go to the fallback (write back to the conversation, send a notification), with no extra throttling here.
 */
internal class ChatDesk(private val vm: ChatViewModel, private val session: ChatSession, private val deps: DeskChatDeps) {
    private val _ui = session._ui
    private val turns = deps.turns ?: DeskTurns(vm.store, deps.executor, deps.title, vm.scope, vm.io)
    private val lines = HashMap<String, DeskChatOps>()
    private val _pendingTitles = MutableStateFlow<Map<String, String>>(emptyMap())
    val pendingTitles = _pendingTitles.asStateFlow()
    private val shown = MutableStateFlow(false)
    private val children = ConcurrentHashMap<String, Boolean>()

    /** Whether the chat page is on screen (the UI reports it by lifecycle); defaults to false, so reports go to the fallback. */
    fun pageShown(value: Boolean) {
        shown.value = value
    }

    /** The page is open, and this is the conversation on screen. */
    fun showing(conversationId: String) = shown.value && _ui.value.conversationId == conversationId

    /**
     * This conversation is handled by the front desk. Child-task conversations dispatched by the front desk ([com.wangzan101.mika.chat.ConversationStore.deskParent]) do not get a front desk of their own:
     * words typed there still go directly to their task (interjected while running, answered while waiting, starting a new one when idle). A new conversation without an id is handled by the front desk.
     * Whether it is a child conversation is settled when it is dispatched, so this is computed once and remembered.
     */
    fun handles(conversationId: String?): Boolean =
        conversationId == null || !children.getOrPut(conversationId) { vm.store.deskParent(conversationId) != null }

    /** 同一代会话共用一个入口。删后复用编号时,即使删除通知还没到,也不接着用旧入口。 */
    fun line(conversationId: String): DeskChatOps {
        val epoch = vm.store.epoch(conversationId)
        return synchronized(lines) {
            lines[conversationId]?.takeIf { it.epoch == epoch }
                ?: DeskChatOps(conversationId, vm, session, deps, this, turns.line(conversationId)).also {
                    lines[conversationId] = it
                    _pendingTitles.update { titles -> titles - conversationId }
                }
        }
    }

    /** 侧栏用第一条待回复的原话认出还没落盘的聊天。旧代次的收尾不能改它。 */
    fun pendingTitleChanged(conversationId: String, line: DeskChatOps, title: String?) = synchronized(lines) {
        if (lines[conversationId] === line) {
            _pendingTitles.update { if (title == null) it - conversationId else it + (conversationId to title) }
        }
    }

    /** 确认删除时就丢掉等回复的文字，批量删除也不等轮到它清理文件。 */
    fun discardTextReplies(conversationId: String) {
        val line = synchronized(lines) { lines[conversationId] }
        line?.discardTextReplies()
    }

    /** 接上还没写进历史的文字回复（含排队消息）；[tracked] 是屏上其余尚未匹配到历史的行。 */
    fun withPendingReplies(conversationId: String, saved: List<Exchange>, tracked: List<Exchange> = emptyList()): List<Exchange> {
        val line = synchronized(lines) { lines[conversationId] } ?: return saved + tracked
        val pending = line.pendingReplies()
        if (pending.isEmpty() || line.epoch != vm.store.epoch(conversationId)) return saved + tracked
        // 写完后回话协程才退出，重读历史时可能同时拿到两份。
        val savedIds = saved.mapTo(HashSet()) { it.runId }
        val pendingIds = pending.mapTo(HashSet()) { it.runId }
        val merged = saved.toMutableList()
        for (reply in pending) {
            if (reply.runId in savedIds) continue
            // 和落盘一样按发言时刻插回去，同一时刻保留已在列表里的顺序。
            val after = merged.indexOfLast { (it.timeMs ?: Long.MIN_VALUE) <= reply.startedAt }
            merged.add(after + 1, reply)
        }
        return merged + tracked.filterNot { it.runId in pendingIds }
    }

    /** An option was tapped on a question card: the words go straight back to task [taskId] dispatched by the conversation on screen, bypassing the front desk model. */
    fun answer(taskId: String, words: String) {
        val id = _ui.value.conversationId ?: return
        vm.scope.launch(vm.io) { deps.desk(id).answer(taskId, words) }
    }

    /** Stop was tapped on the progress row or a question card: stop task [taskId] dispatched by the conversation on screen. */
    fun cancel(taskId: String) {
        val id = _ui.value.conversationId ?: return
        vm.scope.launch(vm.io) { deps.desk(id).cancel(taskId) }
    }

    /** The composer's stop button: stop the front desk's unfinished replies in the conversation on screen and every piece of work it dispatched that is still running. */
    fun stopAll() {
        val id = _ui.value.conversationId ?: return
        line(id).stopReplies()
        _ui.value.deskTasks.forEach { cancel(it.taskId) }
    }

    fun start() {
        vm.scope.launch {
            combine(_ui.map { it.conversationId }.distinctUntilChanged(), shown) { id, s -> id to s }
                .distinctUntilChanged()
                .collectLatest { (id, s) -> if (id != null) follow(id, s) }
        }
        // 只丢掉旧入口,别把复用编号的新回话和它的停止键断开。后台任务不碰。
        vm.scope.launch(vm.io) {
            vm.store.deletions.collect { id ->
                children.remove(id)
                val line = synchronized(lines) { lines[id] }
                if (line != null && line.epoch != vm.store.epoch(id)) {
                    synchronized(lines) {
                        if (lines[id] === line) {
                            lines.remove(id)
                            _pendingTitles.update { it - id }
                        }
                    }
                    line.discardTextReplies()
                }
            }
        }
    }

    private suspend fun follow(id: String, attach: Boolean) = coroutineScope {
        // Child-task conversations get no front desk and are not attached
        if (!withContext(vm.io) { handles(id) }) return@coroutineScope
        val desk = withContext(vm.io) { deps.desk(id) }
        val surface = line(id)
        var handle: AutoCloseable? = null
        try {
            // Attach the front desk only while the page is open; do not steal it while another entry point (such as a call) has it attached, and attach again once it disconnects and frees up
            if (attach) launch { desk.attached.collect { if (it == null) handle = desk.attach(surface) } }
            // Combine with the UI state: when the page is rebuilt after switching conversations the task board is cleared, so refill it even if the id has not changed
            combine(desk.active, _ui) { views, _ -> views }.collect { views ->
                _ui.update { if (it.conversationId == id && it.deskTasks != views) it.copy(deskTasks = views) else it }
            }
        } finally {
            handle?.close()
        }
    }
}

/**
 * 聊天页里一条会话的前台:用户打的字交给这条会话的前台一轮([DeskLine],和外部入口共用),它的回话一段一段流进那一问一答
 * ([Exchange.deskReply]),派出的任务挂成同一轮下面的卡片([Exchange.deskTasks])。
 * When the backend has something worth saying and the page is showing this conversation, the front desk says it and it is stored as a `desk_report` row; when the page is not open this returns false and the fallback takes over.
 *
 * 回话和汇报一条一条来(前一句回完才回下一句,见 [DeskLine.queue]):前台还在回的时候输入框照样能发,发出去的排在后面,派单不会因为抢话丢掉。
 * A message with attachments bypasses the front desk model and is dispatched directly as a new task ([sendFiles]).
 */
internal class DeskChatOps(
    private val conversationId: String,
    private val vm: ChatViewModel,
    session: ChatSession,
    private val deps: DeskChatDeps,
    private val page: ChatDesk,
    private val line: DeskLine,
) : DeskSurface {
    private val _ui = session._ui

    /** 这条入口所用前台一轮的对话代次;删后复用编号时换新入口([ChatDesk.line])。 */
    val epoch: Long get() = line.epoch

    /** Replies not yet finished (including reports and queued replies) and attachment dispatch; the input field's stop key stops them all. */
    private val replies = java.util.concurrent.ConcurrentHashMap.newKeySet<Job>()
    private val textReplies = ConcurrentHashMap.newKeySet<Job>()

    /** 文字发送按发送顺序留在这一代对话的入口，切走时继续收回复片段，等回话协程收尾后释放。 */
    private val pendingText = linkedMapOf<String, Exchange>()

    fun pendingReplies(): List<Exchange> = synchronized(pendingText) { pendingText.values.toList() }

    private class Stopped : CancellationException("Chat stopped")

    /** Stops this conversation's desk work, without cancelling the resident desk report-delivery loop. */
    fun stopReplies() { replies.toList().forEach { it.cancel(Stopped()) } }

    /** 先让排队轮次失效，再取消模型；已经派出的任务仍由原来的删除流程处理。 */
    fun discardTextReplies() {
        synchronized(pendingText) {
            pendingText.clear()
            page.pendingTitleChanged(conversationId, this, null)
        }
        // 回复可能同时收尾；toList 会在读到大小为 1 后直接取首项。
        textReplies.toTypedArray().forEach { it.cancel() }
    }

    private fun acceptsReply(runId: String): Boolean =
        synchronized(pendingText) { runId in pendingText } && epoch == vm.store.epoch(conversationId)

    private fun <T : Job> tracked(job: T): T = job.also {
        replies += job
        job.invokeOnCompletion { replies -= job }
    }

    /** Attachments still importing into the current conversation, not yet dispatched to a subtask, also belong to this send. */
    fun trackAttachmentImport(job: Job) { tracked(job) }

    /**
     * Hand [text](with quote) to the front desk: immediately add a line of user bubbles and "thinking", and the replies will flow in in the background.
   * If there is no model configured, it will not be sent. It will be blocked on the interface and guided to the model settings, and return false.e。
   * Edit resend [beforeSend] to be executed after finding the model used this time, and will not truncate the old round if it fails.。
     */
    fun send(
        text: String,
        editHistory: List<String> = emptyList(),
        beforeSend: (() -> Boolean)? = null,
    ): Boolean {
        val brain = deps.brain(conversationId, vm.effectiveMainModelChoice(conversationId))
        if (brain == null) {
            _ui.update { it.copy(blocked = listOf(Problem.NoModel)) }
            return false
        }
        if (beforeSend?.invoke() == false) return false
        line.remember(text)
        vm.flushPendingMainModel(conversationId)
        line.name(text)
        val runId = newRunId()
        val startedAt = vm.clock()
        val row = Exchange(
            text,
            emptyList(),
            ExchangeStatus.Working,
            live = true,
            runId = runId,
            startedAt = startedAt,
            deskReply = "",
            editHistory = editHistory,
        )
        synchronized(pendingText) {
            pendingText[runId] = row
            if (pendingText.size == 1) page.pendingTitleChanged(conversationId, this, text)
        }
        _ui.update {
            if (it.conversationId != null && it.conversationId != conversationId) it
            else it.copy(conversationId = conversationId, exchanges = it.exchanges + row, blocked = null)
        }
        val job = vm.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val replyContext = currentCoroutineContext()
            // Queue in send order first; stop only cancels the reply, not the slot waiting to be persisted.
            withContext(NonCancellable) {
                line.queue.withLock {
                    var answering = false
                    try {
                        // The model still runs in the original cancellable context.
                        withContext(replyContext) {
                            if (acceptsReply(runId)) {
                                answering = true
                                answer(brain, text, runId, startedAt)
                            }
                        }
                    } catch (e: CancellationException) {
                        if (!answering && acceptsReply(runId)) {
                            line.persist(Turn(text, "", DeskTurn.STATUS, runId = runId, atMs = startedAt))
                        }
                        throw e
                    }
                }
            }
        }
        replies += job
        textReplies += job
        job.invokeOnCompletion { cause ->
            replies -= job
            textReplies -= job
            // A queued reply that has not started: close out this round too instead of spinning forever
            if (cause != null) update(runId) { if (it.status == ExchangeStatus.Working) it.copy(status = ExchangeStatus.Done(it.deskReply.orEmpty(), null)) else it }
            synchronized(pendingText) {
                pendingText.remove(runId)
                page.pendingTitleChanged(conversationId, this, pendingText.values.firstOrNull()?.goal)
            }
        }
        return true
    }

    /**
     * A message sent with attachments: [goal] is [text] plus the file lines, and the files are already in this conversation's workspace (the bubble and "ask again" read from here).
     * It bypasses the front desk model (the front desk's tools do not take files) and is dispatched directly as a new background task: the files are copied into its child conversation and the card hangs under this turn.
     * Whether or not a task is running it works the same, and the input bar does not become busy because of it. [title] is the title on the card.
     */
    fun sendFiles(text: String, goal: String, files: List<Pair<String, Long>>, title: String, editHistory: List<String> = emptyList()) {
        val typed = line.remember(text)
        vm.flushPendingMainModel(conversationId)
        line.name(text)
        val runId = newRunId()
        val startedAt = vm.clock()
        val row = Exchange(goal, emptyList(), ExchangeStatus.Working, live = true, runId = runId, startedAt = startedAt, deskReply = "",
            editHistory = editHistory)
        _ui.update {
            if (it.conversationId != null && it.conversationId != conversationId) it
            else it.copy(conversationId = conversationId, exchanges = it.exchanges + row, blocked = null)
        }
        // Enters the finally protection before send returns, so tapping stop right after still saves this user message.
        tracked(vm.scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var tasks = emptyList<String>()
            var failure: String? = null
            try {
                currentCoroutineContext().ensureActive()
                val (dispatched, reason) = line.dispatchFiles(typed, title) { child -> copyFiles(child, files)?.let { ChatReduce.withAttachments(text, it) } }
                failure = reason
                tasks = dispatched
            } finally {
                withContext(NonCancellable) {
                    update(runId) { it.copy(deskTasks = tasks, status = failure?.let(ExchangeStatus::Failed) ?: ExchangeStatus.Done("", null)) }
                    // Stopping attachment preparation must also finish up; a dispatched task id must not be lost while waiting for the reply lock.
                    line.queue.withLock { line.persist(Turn(goal, "", DeskTurn.STATUS, note = failure, runId = runId, atMs = startedAt, deskTasks = tasks)) }
                }
            }
        })
    }

    /**
     * Copies files from this conversation's workspace into the child conversation [child]'s workspace; if any copy fails the whole dispatch is skipped (returns null).
     * These files were accepted under the per-file limit when imported, so give them at least their combined imported size; when that is below the default total, the remaining budget still copies the other historical attachments.
     */
    private suspend fun copyFiles(child: String, files: List<Pair<String, Long>>): List<Pair<String, Long>>? {
        val workspace = vm.branchWorkspace ?: return null
        val maxBytes = maxOf(BranchWorkspace.DEFAULT_MAX_BYTES, files.sumOf { it.second })
        val copied = workspace.copyInboxForRetry(conversationId, child, files.map { it.first }, maxBytes)
        if (copied.size != files.size || copied.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) return null
        return copied.map { it.path to it.sizeBytes!! }
    }

    /**
     * Says one report while the page is showing this conversation. Started, queued and progress are visible live in the progress bar, and needs-your-attention appears as a question card in the conversation, so no extra sentence for those;
     * 办好了把后台的完整结果原文写成一行汇报,停下的把任务补写的交代原文写成一行,都不经前台模型转述;没办成由前台说(原因、已做到哪、下一步),写成一行汇报。
     * Returns false when the page is not open, no model is configured, or the desk said nothing (hand over to the fallback); when the desk says failure, drop this line, throw, and also hand over to the fallback.
     * The stop key only stops the sentence the desk says: a partly spoken one is written down, one with nothing said goes to the fallback; a successful result is verbatim and does not go through the model, so it is not cancelled by stop.
     */
    override suspend fun deliver(report: DeskReport): Boolean {
        if (!page.showing(conversationId)) return false
        when (val event = report.event) {
            is DeskEvent.Started, is DeskEvent.Queued, is DeskEvent.Progress,
            is DeskEvent.NeedsAnswer, is DeskEvent.NeedsAction -> return true
            // Being stopped while waiting for the reply lock would leave the result neither in the conversation nor in the fallback, so it does not go into [replies]
            is DeskEvent.Succeeded -> return line.queue.withLock { result(event.taskId, DeskNotifier.rowText(report).orEmpty()) }
            // 停下的:任务补写的交代原文写成一行,和办好了一样不经前台模型转述
            is DeskEvent.Cancelled -> return event.note?.let { note -> line.queue.withLock { result(event.taskId, note) } } ?: true
            else -> Unit
        }
        return supervisorScope {
            var kept = false
            // A single report is cancelled independently and must not stop FrontDesk's resident delivery coroutine.
            val reply = tracked(async(start = CoroutineStart.LAZY) { notice(report) { kept = true } })
            try {
                reply.await()
            } catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (e is Stopped) kept else throw e
            }
        }
    }

    /** 没办成由前台说一句;停止时说出一部分就写下并调 [kept]。 */
    private suspend fun notice(report: DeskReport, kept: () -> Unit): Boolean {
        val brain = deps.brain(conversationId, vm.effectiveMainModelChoice(conversationId)) ?: return false
        return line.queue.withLock {
            if (!page.showing(conversationId)) return@withLock false
            val taskId = report.event.taskId
            val runId = newRunId()
            val startedAt = vm.clock()
            _ui.update {
                if (it.conversationId != conversationId) it
                else it.copy(exchanges = it.exchanges + Exchange("", emptyList(), ExchangeStatus.Working, live = true, runId = runId,
                    startedAt = startedAt, deskReply = "", deskTasks = listOf(taskId)))
            }
            val reply = StringBuilder()
            val tasks = mutableListOf(taskId)
            suspend fun finishNotice(text: String, stopped: Boolean) = withContext(NonCancellable) {
                val output = line.taskOutput(taskId)
                update(runId) { it.copy(deskReply = text, status = ExchangeStatus.Done(text, null), files = output.files, miniapps = output.miniapps,
                    photos = output.photos, videos = output.videos, audios = output.audios) }
                if (!stopped) autoRead(runId)
                line.persist(Turn("", text, DeskTurn.REPORT_STATUS, runId = runId, atMs = startedAt, deskTasks = tasks, miniapps = output.miniapps,
                    photos = output.photos, videos = output.videos, audios = output.audios), output.files)
            }
            try {
                line.notice(brain, noticeText(report), taskId, reply, tasks, sink(runId))
            } catch (e: CancellationException) {
                val text = reply.toString()
                if (e is Stopped && text.isNotBlank()) {
                    finishNotice(text, stopped = true)
                    kept()
                } else remove(runId)
                throw e
            } catch (e: Throwable) {
                remove(runId)
                throw e
            }
            val text = reply.toString()
            if (text.isBlank() && tasks.size == 1) {
                remove(runId)
                return@withLock false
            }
            kept()
            finishNotice(text, stopped = false)
            true
        }
    }

    /** Write the verbatim result text of a success as a report line (skipped if the page has switched away, returning false to the fallback). */
    private suspend fun result(taskId: String, text: String): Boolean {
        if (!page.showing(conversationId) || text.isBlank()) return false
        val runId = newRunId()
        val at = vm.clock()
        _ui.update {
            if (it.conversationId != conversationId) it
            else it.copy(exchanges = it.exchanges + Exchange("", emptyList(), ExchangeStatus.Done(text, null), live = true, runId = runId,
                startedAt = at, deskReply = text, deskTasks = listOf(taskId)))
        }
        autoRead(runId)
        withContext(NonCancellable) {
            // 文件卡片、小应用卡片、照片和音视频后补:读子会话要走 IO,不能挡在结果原文前面,也不随停止丢掉
            val output = line.taskOutput(taskId)
            if (output != TaskOutput()) update(runId) {
                it.copy(files = output.files, miniapps = output.miniapps, photos = output.photos, videos = output.videos, audios = output.audios)
            }
            line.persist(Turn("", text, DeskTurn.REPORT_STATUS, runId = runId, atMs = at, deskTasks = listOf(taskId), miniapps = output.miniapps,
                photos = output.photos, videos = output.videos, audios = output.audios), output.files)
        }
        return true
    }

    private suspend fun answer(brain: DeskBrain, text: String, runId: String, startedAt: Long) {
        line.reply(brain, text, runId, startedAt, sink(runId))
    }

    /** 前台这一轮说到哪、派了什么,画进 [runId] 那一问一答。 */
    private fun sink(runId: String) = object : DeskTurnSink {
        override suspend fun said(now: String) {
            update(runId) { it.copy(deskReply = now) }
        }

        override fun dispatched(taskId: String) {
            update(runId) { it.copy(deskTasks = it.deskTasks + taskId) }
        }

        override fun handled(tool: String, taskId: String?) {
            toolLabel(tool, taskId)?.let { label -> update(runId) { it.copy(deskTool = label) } }
        }

        override fun finished(spoken: String, failure: String?, stopped: Boolean) {
            update(runId) { it.copy(deskReply = spoken, status = failure?.let(ExchangeStatus::Failed) ?: ExchangeStatus.Done(spoken, null)) }
            if (!stopped) autoRead(runId)
        }
    }

    /** A report to the front desk: it carries the task id (for continuing the conversation or adding notes) followed by what changed for this task. */
    private fun noticeText(report: DeskReport): String {
        val head = "task_id ${report.event.taskId} · " + tr(R.string.desk_report_line, report.title, DeskNotifier.line(report.event))
        // 没办成:失败前已确认做完的进度一起交给前台,它才说得出做到了哪一步
        val progress = (report.event as? DeskEvent.Failed)?.progress ?: return head
        return head + "\n" + progress
    }

    /** The small tag on that row after the front desk adds a note to, replies to, or cancels an existing task. */
    private fun toolLabel(name: String, taskId: String?): String? {
        val title = _ui.value.deskTasks.firstOrNull { it.taskId == taskId }?.title.orEmpty()
        return when (name) {
            DeskTools.ADD -> tr(R.string.desk_tool_added, title)
            DeskTools.ANSWER -> tr(R.string.desk_tool_answered, title)
            DeskTools.CANCEL -> tr(R.string.desk_tool_cancelled, title)
            else -> null
        }
    }

    private fun update(runId: String, change: (Exchange) -> Exchange) {
        synchronized(pendingText) { pendingText[runId]?.let { pendingText[runId] = change(it) } }
        _ui.update { ui ->
            if (ui.conversationId != conversationId) ui
            else ui.copy(exchanges = ui.exchanges.map { if (it.runId == runId) change(it) else it })
        }
    }

    /**
   * Press the setting to automatically read the round after normal speaking; the stopped round will not be read (the round stopped in the task path is Canceled, and it will not be read either)。
   * Around that only assigns tasks and does not speak will not be read: the migrated reading entrance will also parse the reading model first for empty text, and a report will be reported if the parsing fails. False。
   * The report ends on the background thread; the deduplication key and the task path are read and written in [ChatViewModel.scope], so switch back there. do。
     */
    private fun autoRead(runId: String) {
        vm.scope.launch {
            val ui = _ui.value
            if (ui.conversationId != conversationId) return@launch
            ui.exchanges.firstOrNull { it.runId == runId && !it.deskReply.isNullOrBlank() }?.let(vm.live::maybeAutoRead)
        }
    }

    private fun remove(runId: String) = _ui.update { ui ->
        if (ui.conversationId != conversationId) ui else ui.copy(exchanges = ui.exchanges.filterNot { it.runId == runId })
    }

    private fun newRunId() = DeskTurn.RUN_PREFIX + UUID.randomUUID()

    companion object {
        /** The run id prefix for a front desk turn (see [DeskTurn.RUN_PREFIX]): used only to identify this turn; there is no run record to view. */
        const val RUN_PREFIX = DeskTurn.RUN_PREFIX

        /** Result statuses that mean a tool call actually changed something; anything else leaves the promise unfulfilled. */
        private val TAKEN = setOf("started", "queued", "already_dispatched", "ok")
    }
}
