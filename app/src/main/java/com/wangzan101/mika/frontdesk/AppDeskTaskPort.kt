package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.ui.deskActionSteps
import com.wangzan101.mika.core.agent.AttachmentLines
import com.wangzan101.mika.core.agent.Conversation
import com.wangzan101.mika.core.agent.FailKind
import com.wangzan101.mika.core.agent.RunProgress
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.DeskStep
import com.wangzan101.mika.core.frontdesk.DeskTaskPort
import com.wangzan101.mika.core.frontdesk.DispatchOutcome
import com.wangzan101.mika.core.frontdesk.deskLine
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.safety.gate.ConfirmationRequest
import com.wangzan101.mika.settings.ui.StatusCopy
import com.wangzan101.mika.task.ConfirmationCopy
import com.wangzan101.mika.ui.ToolLabels
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Foreground attachments brought into the subsession are listed below this line in the description.*/
internal const val CARRIED_FILES = "The files previously sent by the user in the conversation have been placed in the workspace:"

/** 接着上一件的结果派单时,上一件交给用户的文件(文档等)放进新任务工作区的那一行。 */
internal const val CARRIED_RESULT_FILES = "上一件任务交给用户的文件,已放进工作区:"

/** The task sent out has not been registered in the task service for so long (the service has not been started or has been blocked), so it is regarded as not starting.*/
const val DESK_START_TIMEOUT_MS = 60_000L

/** 收尾后等交代写好最多这么久(写交代要调一次模型);过了就不等,当作没有。 */
const val DESK_CLOSING_TIMEOUT_MS = 120_000L

/** A running or queued backend task as seen by the port; in production it wraps [com.wangzan101.mika.task.TaskRun]. */
interface DeskRun {
    val conversationId: String
    /** This run's id in the task service; successive runs opened in the same child conversation each have a different one. */
    val key: String
    val state: StateFlow<TaskState>
    val activities: Flow<List<RunEvent.Activity>> get() = emptyFlow()
    /** 这次运行记进会话那一轮的编号([Turn.runId]);还没有时为 null。 */
    val runId: String? get() = null

    /** Add a line from the user; returns true when the task accepted it. */
    fun steer(words: String): Boolean
    fun answer(words: String)
    fun cancel()
}

/**
 * The front desk's task port: each job opens a new child conversation (hanging under the front desk conversation) and
 * hands the user's own words and the front desk note separately to the task service; the task id is the child
 * conversation id. A new child conversation never has a task, so the service starts or queues it as a new task and the
 * note is not dropped as a steer.
 *
 * The task service registers tasks asynchronously, so this port keeps its own copy of each job's state: first Idle, then
 * it follows the task once registered and stops at the end; if nothing is registered within [startTimeoutMs] it counts
 * as not started. Child conversations reattached when a conversation is reopened follow their task if it still exists; if
 * the task is gone, the outcome recorded in the child's last turn supplies the terminal state, and when even that is
 * missing (the process died midway) it is recorded as interrupted ([interrupted]) without waiting for registration or
 * taking a parallel slot.
 *
 * [runs]/[current] are the tasks currently running and queued in the task service (queued in order), [start] hands a task
 * to the service, and [parallelLimit] is how many can run at once right now (a total task limit, not the phone seat count).
 */
class AppDeskTaskPort(
    private val conversations: ConversationStore,
    private val runs: Flow<List<DeskRun>>,
    private val current: () -> List<DeskRun>,
    private val start: (words: String, conversationId: String, brief: String?) -> Unit,
    private val parallelLimit: () -> Int,
    private val scope: CoroutineScope,
    private val notStarted: () -> String,
    private val interrupted: () -> String,
    private val startTimeoutMs: Long = DESK_START_TIMEOUT_MS,
    /** Copy the files sent by the user in the front-end session workspace into the sub-session and return the placed (sandbox path, number of bytes).*/
    private val carryFiles: (parent: String, child: String) -> List<Pair<String, Long>> = { _, _ -> emptyList() },
    /** 把任务 resultOf 交给用户的文件复制进子会话,返回放好的 (沙箱路径, 字节数)。 */
    private val carryResult: (resultOf: String, child: String) -> List<Pair<String, Long>> = { _, _ -> emptyList() },
    /** 任务交给用户的文件(文字文档带全文)。 */
    private val documentsOf: (taskId: String) -> List<com.wangzan101.mika.core.frontdesk.DeskDocument> = { emptyList() },
    /** The project to which the foreground session belongs (bound or selected in the draft); child sessions follow it into the same project and use the same shared workspace.*/
    private val projectOf: (conversation: String) -> String? = conversations::projectId,
    /** 收尾后还在补写交代的会话(见 [com.wangzan101.mika.task.TaskCenterState.closing])。 */
    private val closing: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    private val closingTimeoutMs: Long = DESK_CLOSING_TIMEOUT_MS,
    private val appLabel: (String) -> String = { it },
) : DeskTaskPort {
    /** [adopted]: not dispatched here but reattached when a conversation was reopened; whether it is in the service is judged only by the service's copy, and it is not treated as a fresh dispatch placeholder. */
    private class Followed(val state: MutableStateFlow<TaskState>, val queuedAt: Int?, val adopted: Boolean = false) {
        /** Already seen in the task service. */
        @Volatile var seen = false
        /** Which run is being followed (available only after registration in the task service); later runs opened in the child conversation are not it. */
        @Volatile var runKey: String? = null
        /** 那次运行记进子会话那一轮的编号,收尾时记下;交代就补在这一轮上。 */
        @Volatile var runId: String? = null
    }

    private val followed = HashMap<String, Followed>()
    private val labels = ToolLabels()

    /** 派单时的名字记成子会话的标题(模型标记,用户改名照样优先);重开对话时 [DeskRegistry] 按它接回。 */
    override fun named(taskId: String, title: String) {
        conversations.setTitle(taskId, title)
    }

    /** Files previously sent by the user in the foreground session are put into the sub-session and listed after the description, and the background task can be opened directly.*/
    override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome {
        val child = openChild(parentConversation)
        val files = runCatching { carryFiles(parentConversation, child) }.getOrDefault(emptyList())
        val results = resultOf?.let { runCatching { carryResult(it, child) }.getOrDefault(emptyList()) }.orEmpty()
        return startIn(child, words, note, files, results)
    }

    override fun documents(taskId: String) = runCatching { documentsOf(taskId) }.getOrDefault(emptyList())

    /** While files are being placed into the child conversation's workspace this lock is not held (copying may take a while); only once they are in place does it start or queue based on the parallelism at that moment. */
    override suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome {
        val child = openChild(parentConversation)
        val words = try {
            prepare(child)
        } catch (e: CancellationException) {
            runCatching { conversations.delete(child) }
            throw e
        } catch (e: Exception) {
            runCatching { conversations.delete(child) }
            return DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "prepare_failed")
        }
        if (words.isNullOrBlank()) {
            runCatching { conversations.delete(child) }
            return DispatchOutcome.Failed("files_not_ready")
        }
        return startIn(child, words, "")
    }

    /**
   * Open a new child session and hang it under the foreground session [parentConversation]. When the front-end session is in the project, the sub-session is also bound to the project (same as the branch),
   * The task is run in the shared workspace of the project, and the parent session of the modified file can be directly seen; at this time, the source and target of the two paths for copying attachments are in the same workspace, and only verification will not be done.。
     */
    private fun openChild(parentConversation: String): String =
        conversations.newConversation().also { child ->
            conversations.setDeskParent(child, parentConversation)
            runCatching { projectOf(parentConversation) }.getOrNull()?.let { conversations.setProject(child, it) }
        }

    /** Start (or queue) this job in the child conversation [child]; delete the child conversation if it was not handed to the task service. */
    @Synchronized
    private fun startIn(
        child: String, words: String, note: String,
        files: List<Pair<String, Long>> = emptyList(), results: List<Pair<String, Long>> = emptyList(),
    ): DispatchOutcome {
        val outcome = predict(child)
        val entry = Followed(MutableStateFlow(TaskState.Idle), (outcome as? DispatchOutcome.Queued)?.position)
        followed[child] = entry
        try {
            val carried = if (files.isEmpty()) "" else AttachmentLines.composeBytes(CARRIED_FILES, files)
            val fromResult = if (results.isEmpty()) "" else AttachmentLines.composeBytes(CARRIED_RESULT_FILES, results)
            start(words, child, listOf(note.trim(), carried, fromResult).filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { null })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            followed.remove(child)
            runCatching { conversations.delete(child) }
            return DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "start_failed")
        }
        mirror(child, entry)
        return outcome
    }

    /** Predict by the task service's rules: start if the running count (including jobs just dispatched here but not yet registered) is below the limit, otherwise queue behind what is already queued. */
    private fun predict(child: String): DispatchOutcome {
        val live = current()
        val unseen = followed.values.filter { !it.adopted && !it.seen && it.state.value !is TaskState.Terminal }
        val running = live.count { !it.queued() && it.state.value !is TaskState.Terminal } + unseen.count { it.queuedAt == null }
        val queued = live.count { it.queued() } + unseen.count { it.queuedAt != null }
        return if (running < parallelLimit().coerceAtLeast(1)) DispatchOutcome.Started(child)
        else DispatchOutcome.Queued(child, queued + 1)
    }

    @Synchronized
    override fun state(taskId: String): StateFlow<TaskState>? {
        followed[taskId]?.let { return it.state.asStateFlow() }
        // Not dispatched here: only accept child conversations hanging under some front desk conversation (reattached when a conversation is reopened).
        if (conversations.deskParent(taskId) == null) return null
        val live = current().firstOrNull { it.conversationId == taskId }
        val initial = live?.state?.value ?: ended(taskId) ?: TaskState.Failed(interrupted(), FailKind.Interrupted)
        val entry = Followed(MutableStateFlow(initial), null, adopted = true)
        entry.runKey = live?.key
        followed[taskId] = entry
        if (initial !is TaskState.Terminal) mirror(taskId, entry, live)
        return entry.state.asStateFlow()
    }

    @Synchronized
    override fun followedTaskOf(runKey: String): String? = followed.entries.firstOrNull { it.value.runKey == runKey }?.key

    override fun actions(taskId: String): Flow<List<DeskStep>> = flow {
        // 派单时卡片就出现了。等 mirror 认准这次运行,再订阅它到目前为止的全部动作。
        state(taskId)?.first { it != TaskState.Idle }
        val run = live(taskId) ?: return@flow
        val apps = mutableMapOf<String, String>()
        run.activities.collect { activities ->
            emit(deskActionSteps(activities, labels::label) { pkg -> apps.getOrPut(pkg) { appLabel(pkg) } })
        }
    }

    override fun runningLine(state: TaskState.Running): String? {
        deskLine(state.mcpConnector)?.let { return StatusCopy.callingMcp(it) }
        val progress = state.progress
        if (progress != null && progress !is RunProgress.Task) return StatusCopy.progress(progress)
        return super.runningLine(state)
            ?: state.tool?.let { tool -> labels.label(tool).takeUnless { it == tool } }
    }

    override fun confirmationPrompt(request: ConfirmationRequest) = ConfirmationCopy.deskPrompt(request, appLabel)

    override fun queuePosition(taskId: String): Int? {
        val live = current()
        val run = live.firstOrNull { it.conversationId == taskId }
        if (run != null) {
            if (!run.queued()) return null
            return live.filter { it.queued() }.indexOfFirst { it.conversationId == taskId } + 1
        }
        val entry = synchronized(this) { followed[taskId] } ?: return null
        return entry.queuedAt?.takeIf { !entry.seen && entry.state.value !is TaskState.Terminal }
    }

    override fun steer(taskId: String, words: String): Boolean {
        val run = live(taskId) ?: return false
        if (run.state.value !is TaskState.Running) return false
        return run.steer(words)
    }

    override fun answer(taskId: String, words: String): Boolean {
        val run = live(taskId) ?: return false
        if (run.state.value !is TaskState.WaitingInput) return false
        run.answer(words)
        return true
    }

    override fun cancel(taskId: String): Boolean {
        val run = live(taskId) ?: return false
        if (run.state.value is TaskState.Terminal) return false
        run.cancel()
        return true
    }

    @Synchronized
    private fun live(taskId: String): DeskRun? {
        val entry = followed[taskId] ?: return null
        if (entry.state.value is TaskState.Terminal) return null
        val runKey = entry.runKey ?: return null
        return current().firstOrNull { it.conversationId == taskId && it.key == runKey }
    }

    /** Wait for the task to register with the service, then follow its state and stop when it finishes; if it never registers, use the outcome recorded by the child conversation, or record it as not started. */
    private fun mirror(child: String, entry: Followed, adoptedRun: DeskRun? = null) {
        scope.launch {
            val run = adoptedRun ?: withTimeoutOrNull(startTimeoutMs) {
                runs.mapNotNull { list -> list.firstOrNull { it.conversationId == child } }.first()
            }
            if (run == null) {
                entry.state.value = ended(child) ?: TaskState.Failed(notStarted(), FailKind.Environment)
                return@launch
            }
            entry.runKey = run.key
            entry.seen = true
            run.state.transformWhile { emit(it); it !is TaskState.Terminal }.collect {
                // 先记下这一轮的编号再发终态:前台收到终态就来要交代
                if (it is TaskState.Terminal) entry.runId = run.runId
                entry.state.value = it
            }
        }
    }

    /**
     * 跟着的那次运行收尾后补写的交代:等它写好(最多 [closingTimeoutMs]),再从子会话里那一轮读出来。
     * 停下的取补上的交代,没办成的取失败原因后面补的进度;这一轮没有交代、或根本没登记要写的,为 null。
     */
    override suspend fun closingNote(taskId: String, end: TaskState.Terminal): String? {
        if (end !is TaskState.Cancelled && end !is TaskState.Failed) return null
        val runId = synchronized(this) { followed[taskId]?.runId } ?: return null
        withTimeoutOrNull(closingTimeoutMs) { closing.first { taskId !in it } }
        val turn = withContext(Dispatchers.IO) { conversations.turns(taskId).lastOrNull { it.runId == runId } } ?: return null
        return when (end) {
            TaskState.Cancelled -> Conversation.stopSummary(turn)
            is TaskState.Failed -> turn.outcome.trim().removePrefix(end.reason.trim()).trim().takeIf { it.isNotEmpty() && it != turn.outcome.trim() }
            else -> null
        }
    }

    /** The outcome recorded in the child's last turn; null when no turn has been recorded yet. Turns do not store the failure source, so failures are always recorded as environment failures. */
    private fun ended(child: String): TaskState.Terminal? {
        val last: Turn = conversations.turns(child).lastOrNull { it.userText.isNotBlank() } ?: return null
        return when (last.status) {
            "succeeded" -> TaskState.Succeeded(last.outcome)
            "unverified" -> TaskState.Succeeded(last.outcome, verified = false, note = last.note)
            "cancelled" -> TaskState.Cancelled
            else -> TaskState.Failed(last.outcome, FailKind.Environment)
        }
    }

    private fun DeskRun.queued(): Boolean = (state.value as? TaskState.Held)?.reason?.queued == true
}
