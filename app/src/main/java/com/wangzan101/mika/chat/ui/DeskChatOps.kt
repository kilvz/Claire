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
    /** One front-desk turn shared with external entry points (one reply queue per conversation); when null the chat page builds its own from the above (for tests). */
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

    /** One entry per conversation generation. When an id is reused after deletion, the old entry is not reused even if the deletion notice has not arrived yet. */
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

    /** The sidebar uses the first pending reply's raw text to recognise a chat not yet persisted. A stale generation's cleanup must not change it. */
    fun pendingTitleChanged(conversationId: String, line: DeskChatOps, title: String?) = synchronized(lines) {
        if (lines[conversationId] === line) {
            _pendingTitles.update { if (title == null) it - conversationId else it + (conversationId to title) }
        }
    }

    /** Drop text awaiting a reply as soon as deletion is confirmed; batch deletion does not wait for its turn to clean up files. */
    fun discardTextReplies(conversationId: String) {
        val line = synchronized(lines) { lines[conversationId] }
        line?.discardTextReplies()
    }

    /** Attach text replies not yet written to history (including queued messages); [tracked] are the other on-screen rows not yet matched to history. */
    fun withPendingReplies(conversationId: String, saved: List<Exchange>, tracked: List<Exchange> = emptyList()): List<Exchange> {
        val line = synchronized(lines) { lines[conversationId] } ?: return saved + tracked
        val pending = line.pendingReplies()
        if (pending.isEmpty() || line.epoch != vm.store.epoch(conversationId)) return saved + tracked
        // The reply coroutine exits only after writing, so re-reading history may pick up both copies.
        val savedIds = saved.mapTo(HashSet()) { it.runId }
        val pendingIds = pending.mapTo(HashSet()) { it.runId }
        val merged = saved.toMutableList()
        for (reply in pending) {
            if (reply.runId in savedIds) continue
            // Insert back by speech time as on disk; for equal times keep the order already in the list.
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
        // Drop only the old entry; do not disconnect a new reply reusing the id from its stop button. Background tasks are untouched.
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
 * The front desk of one conversation on the chat page: what the user types goes to this conversation's front desk turn ([DeskLine], shared with external entry points), and its replies stream piece by piece into that question-and-answer
 * ([Exchange.deskReply]); dispatched tasks hang as cards under the same turn ([Exchange.deskTasks]).
 * When the backend has something worth saying and the page is showing this conversation, the front desk says it and it is stored as a `desk_report` row; when the page is not open this returns false and the fallback takes over.
 *
 * Replies and reports come one at a time (the next only after the previous one finishes, see [DeskLine.queue]): the input field can still send while the front desk is replying, what is sent queues behind, and dispatch is not lost to interruption.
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

    /** Conversation epoch of the front desk turn used by this entry; when an id is reused after deletion a new entry is used ([ChatDesk.line]). */
    val epoch: Long get() = line.epoch

    /** Replies not yet finished (including reports and queued replies) and attachment dispatch; the input field's stop key stops them all. */
    private val replies = java.util.concurrent.ConcurrentHashMap.newKeySet<Job>()
    private val textReplies = ConcurrentHashMap.newKeySet<Job>()

    /** Text sends stay in this conversation epoch's entry in send order; when switching away it keeps receiving reply fragments and is released after the reply coroutine finishes. */
    private val pendingText = linkedMapOf<String, Exchange>()

    fun pendingReplies(): List<Exchange> = synchronized(pendingText) { pendingText.values.toList() }

    private class Stopped : CancellationException("Chat stopped")

    /** Stops this conversation's desk work, without cancelling the resident desk report-delivery loop. */
    fun stopReplies() { replies.toList().forEach { it.cancel(Stopped()) } }

    /** First invalidate queued turns, then cancel the model; tasks already dispatched are still handled by the original deletion flow. */
    fun discardTextReplies() {
        synchronized(pendingText) {
            pendingText.clear()
            page.pendingTitleChanged(conversationId, this, null)
        }
        // Replies may finish at the same time; toList takes the first item directly after reading size 1.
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
     * When done, write the backend's full result verbatim as a one-line report; when stopped, write the task's supplementary note verbatim as one line; neither is retold by the front desk model; on failure the front desk says it (reason, how far it got, next step), written as a one-line report.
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
            // Stopped: the task's supplementary note is written verbatim as one line, not retold by the front desk model, same as when done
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

    /** On failure the front desk says a sentence; on stop, if part was spoken, write it down and call [kept]. */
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
            // File cards, mini app cards, photos and audio/video are filled in afterwards: reading the sub-conversation needs IO, must not block the verbatim result, and is not dropped on stop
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

    /** How far the front desk got this turn and what it dispatched, drawn into the [runId] question-answer pair. */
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
        // Failure: hand the progress confirmed done before the failure to the front desk too, so it can say how far it got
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
