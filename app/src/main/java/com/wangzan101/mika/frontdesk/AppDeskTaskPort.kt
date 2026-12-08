package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.AttachmentLines
import com.wangzan101.mika.core.agent.FailKind
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.DeskTaskPort
import com.wangzan101.mika.core.frontdesk.DispatchOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Maximum number of characters in the note the front desk hands to the backend; longer notes are truncated (the note is supplementary and should not be far longer than the user's own words). */
const val DESK_NOTE_MAX_CHARS = 1_000

/** 带进子会话的前台附件,在说明里列在这一行下面。 */
internal const val CARRIED_FILES = "用户之前在对话里发过的文件,已放进工作区:"

/** 派出去的任务这么久还没在任务服务里登记(服务没起来、被挡下),当成没开始。 */
const val DESK_START_TIMEOUT_MS = 60_000L

/** Take the first [max] chars without splitting a character in half (emoji and similar take two chars). */
internal fun String.takeWhole(max: Int): String {
    if (length <= max) return this
    val end = if (max > 0 && this[max - 1].isHighSurrogate() && this[max].isLowSurrogate()) max - 1 else max
    return substring(0, end)
}

/** A running or queued backend task as seen by the port; in production it wraps [com.wangzan101.mika.task.TaskRun]. */
interface DeskRun {
    val conversationId: String
    /** This run's id in the task service; successive runs opened in the same child conversation each have a different one. */
    val key: String
    val state: StateFlow<TaskState>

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
    /** 把前台会话工作区里用户发过的文件复制进子会话,返回放好的 (沙箱路径, 字节数)。 */
    private val carryFiles: (parent: String, child: String) -> List<Pair<String, Long>> = { _, _ -> emptyList() },
    /** 前台会话所属的项目(已绑定或草稿里选定的);子会话跟着它进同一个项目、用同一个共享工作区。 */
    private val projectOf: (conversation: String) -> String? = conversations::projectId,
) : DeskTaskPort {
    /** [adopted]: not dispatched here but reattached when a conversation was reopened; whether it is in the service is judged only by the service's copy, and it is not treated as a fresh dispatch placeholder. */
    private class Followed(val state: MutableStateFlow<TaskState>, val queuedAt: Int?, val adopted: Boolean = false) {
        /** Already seen in the task service. */
        @Volatile var seen = false
        /** Which run is being followed (available only after registration in the task service); later runs opened in the child conversation are not it. */
        @Volatile var runKey: String? = null
    }

    private val followed = HashMap<String, Followed>()

    /** 前台会话里用户早先发过的文件一并放进子会话,在说明后面列出来,后台任务能直接打开。 */
    override fun dispatch(words: String, note: String, parentConversation: String): DispatchOutcome {
        val child = openChild(parentConversation)
        val files = runCatching { carryFiles(parentConversation, child) }.getOrDefault(emptyList())
        return startIn(child, words, note, files)
    }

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
     * 开一个新的子会话,挂在前台会话 [parentConversation] 下。前台会话在项目里时子会话也绑进这个项目(和分支一样),
     * 任务就在项目的共享工作区里跑,改的文件父会话直接看得到;这时复制附件的两条路源和目标是同一个工作区,只核对不复制。
     */
    private fun openChild(parentConversation: String): String =
        conversations.newConversation().also { child ->
            conversations.setDeskParent(child, parentConversation)
            runCatching { projectOf(parentConversation) }.getOrNull()?.let { conversations.setProject(child, it) }
        }

    /** Start (or queue) this job in the child conversation [child]; delete the child conversation if it was not handed to the task service. */
    @Synchronized
    private fun startIn(child: String, words: String, note: String, files: List<Pair<String, Long>> = emptyList()): DispatchOutcome {
        val outcome = predict(child)
        val entry = Followed(MutableStateFlow(TaskState.Idle), (outcome as? DispatchOutcome.Queued)?.position)
        followed[child] = entry
        try {
            val carried = if (files.isEmpty()) "" else AttachmentLines.composeBytes(CARRIED_FILES, files)
            start(words, child, listOf(note.trim().takeWhole(DESK_NOTE_MAX_CHARS), carried).filter { it.isNotBlank() }.joinToString("\n\n").ifBlank { null })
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
            run.state.transformWhile { emit(it); it !is TaskState.Terminal }.collect { entry.state.value = it }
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
