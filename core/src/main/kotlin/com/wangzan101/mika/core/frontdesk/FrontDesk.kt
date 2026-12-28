package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.agent.RunProgress
import com.wangzan101.mika.core.agent.TaskState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The phase of a task as the front desk sees it. */
enum class DeskTaskPhase { Running, Queued, NeedsYou, Done, Failed, Cancelled }

/** One step a task has gone through. Actions actually performed carry their turn [actionStep]; on failure [text] holds the reason. */
data class DeskStep(val text: String, val atMs: Long, val failed: Boolean = false, val actionStep: Int? = null)

/**
 * What a task is waiting for the user to do right now: when [action] is null it is asking a question ([prompt], with [options] as the choices when non-empty);
 * otherwise the user must act (confirm, take over, satisfy a prerequisite), and [prompt] is the task's explanation (possibly absent). [prompt] is kept verbatim, not stripped or clipped.
 */
data class DeskNeed(val prompt: String?, val options: List<String>? = null, val action: ActionKind? = null)

/**
 * A task listed by the front desk: [line] is the current one-liner, [position] is its place in the queue (starting from 1).
 * [goal] is the original words given to the background; [startedAt] when it started (null while queued); [steps] every step so far
 * (no step is dropped, newest last); [need] is what waits for you when you need to act; [updatedAt] is the last time anything changed.
 */
data class DeskTaskView(
    val taskId: String,
    val title: String,
    val state: DeskTaskPhase,
    val line: String?,
    val position: Int?,
    val goal: String? = null,
    val startedAt: Long? = null,
    val steps: List<DeskStep> = emptyList(),
    val need: DeskNeed? = null,
    val updatedAt: Long = 0L,
    /** The conversation holding the phone while this task waits for a seat: tapping the row jumps there; null when not waiting for a seat. */
    val jumpTo: String? = null,
    /** The card lists only what was actually done; the task board's [steps] also include progress and questions the task reported itself. */
    val actions: List<DeskStep> = emptyList(),
)

/**
 * A front desk that lives with one conversation: subscribes to each task it dispatched and feeds changes worth saying (see [DeskEvents], [ReportPolicy])
 * into a queue in order of occurrence, delivering one at a time to the entry point currently attached ([DeskSurface]); when no entry point is online it goes to [DeskSink].
 * The front desk does not speak or hold a model itself: each entry point decides how to say it.
 *
 * Delivery rule: one at a time, the next only after the previous was delivered (the entry point finished speaking); if an entry point is interrupted mid-sentence, the report goes to the next entry point that attaches,
 * or to the sink when none does; each report is delivered exactly once.
 */
class FrontDesk(
    private val conversationId: String,
    private val scope: CoroutineScope,
    private val tasks: DeskTaskPort,
    private val ledger: DeskLedger,
    private val policy: ReportPolicy,
    private val sink: DeskSink,
    /** Clock used to time each step; tests swap in a fake. */
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val reports = Channel<DeskReport>(Channel.UNLIMITED)
    private val tracked = HashSet<String>()
    private val views = MutableStateFlow<List<DeskTaskView>>(emptyList())

    private val current = MutableStateFlow<DeskSurface?>(null)
    private val surface: DeskSurface? get() = current.value

    /** The entry point attached right now; null after it detaches. Other entry points can use this to attach when free instead of taking over one in use (such as a call). */
    val attached: StateFlow<DeskSurface?> = current.asStateFlow()

    /** Tasks the front desk dispatched in this conversation with their phases, in dispatch order; finished ones stay in the list marked with their final phase. */
    val active: StateFlow<List<DeskTaskView>> = views.asStateFlow()

    init {
        scope.launch { for (report in reports) deliver(report) }
    }

    /** Attach an entry point (replacing the current one); closing the returned handle detaches it and later reports go to the sink. */
    fun attach(surface: DeskSurface): AutoCloseable {
        current.value = surface
        return AutoCloseable { current.compareAndSet(surface, null) }
    }

    /** Start following a just-dispatched task (the dispatcher already recorded it in the ledger); each task is followed once and unknown ids are ignored. */
    fun track(taskId: String, title: String) {
        follow(taskId, title, report = true)
    }

    /** Whether this task is followed by this front desk (handed over at dispatch, or reconnected when the conversation reopened). */
    fun tracks(taskId: String): Boolean = synchronized(tracked) { taskId in tracked }

    /**
     * The user answers a task's question in the UI (taps an option on the question card); tasks not followed by this front desk are refused.
     * Returns whether the task accepted it.
     */
    fun answer(taskId: String, words: String): Boolean = tracks(taskId) && tasks.answer(taskId, words)

    /** The user tapped stop on this task in the UI; tasks not followed by this front desk are refused. Returns whether it stopped. */
    fun cancel(taskId: String): Boolean = tracks(taskId) && tasks.cancel(taskId)

    /**
     * Reconnect tasks dispatched earlier when the conversation reopens: restore the ledger, resubscribe to those still running and report only later changes;
     * finished ones are only marked with their final phase and not reported again.
     */
    fun restore(entries: List<DeskTaskEntry>) {
        for (entry in entries) {
            if (ledger.get(entry.taskId) == null) ledger.add(entry)
            follow(entry.taskId, entry.title, report = false)
        }
    }

    /** When [report] is false the current state only marks the phase and is not reported as a change (these were said before reconnecting). */
    private fun follow(taskId: String, title: String, report: Boolean) {
        val states = tasks.state(taskId) ?: return
        synchronized(tracked) { if (!tracked.add(taskId)) return }
        val current = states.value
        updateView(taskId, title, current)
        // Finished before reconnect: only mark the final phase; one that finished right after dispatch (failed fast) is still reported
        if (!report && current is TaskState.Terminal) return
        scope.launch {
            var previous: TaskState? = if (report) null else current
            // Only say "started" for tasks that were queued: one dispatched and already running was reported in the dispatch result, so saying it again repeats itself.
            var queued = phaseOf(taskId, current) == DeskTaskPhase.Queued
            // Keep collecting state while waiting for registration and before any action. Stop following both streams of this run once a terminal state arrives.
            val activity = tasks.actions(taskId).onStart { emit(emptyList()) }.distinctUntilChanged()
            val updates = states.combine(activity) { state, steps -> state to steps }
            updates.transformWhile { emit(it); it.first !is TaskState.Terminal }.collect { (next, actions) ->
                val classified = DeskEvents.classify(taskId, previous, next)
                updateView(taskId, title, next, previous, actions)
                previous = next
                // Stopped or failed: wait for the task to write its closing note and bring it back to this chat (the card already shows the terminal state)
                val event = when (classified) {
                    is DeskEvent.Cancelled -> classified.copy(note = tasks.closingNote(taskId, TaskState.Cancelled)?.trim()?.ifBlank { null })
                    is DeskEvent.Failed -> classified.copy(progress = (next as? TaskState.Terminal)?.let { tasks.closingNote(taskId, it) }?.trim()?.ifBlank { null })
                    else -> classified
                }
                val wasQueued = queued
                if (phaseOf(taskId, next) == DeskTaskPhase.Queued) queued = true
                // Even a "started" that is not said goes through the reporting rules, so the progress quiet period counts from the start and it does not report progress right away.
                val say = event != null && policy.shouldReport(event) && (event !is DeskEvent.Started || wasQueued)
                if (say) reports.trySend(DeskReport(event!!, title))
            }
        }
    }

    /** Just dispatched but not yet picked up by the task service (Idle): not in the start queue means it is starting, not queued (otherwise the card flashes "queued" and the front desk repeats it). */
    private fun phaseOf(taskId: String, state: TaskState): DeskTaskPhase =
        if (state == TaskState.Idle && tasks.queuePosition(taskId) == null) DeskTaskPhase.Running else deskPhaseOf(state)

    private fun updateView(
        taskId: String, title: String, state: TaskState, previous: TaskState? = null, actions: List<DeskStep> = emptyList(),
    ) {
        val now = clock()
        val current = lineOf(state)
        val need = needOf(state)
        views.update { list ->
            val phase = phaseOf(taskId, state)
            val old = list.firstOrNull { it.taskId == taskId }
            val moving = phase == DeskTaskPhase.Running || phase == DeskTaskPhase.NeedsYou
            // The two streams can arrive in either order: execution results are more specific than the same turn's tool names, but must not override what the next turn is doing.
            val added = actions.drop(old?.actions?.size ?: 0)
            val last = actions.lastOrNull()
            val line = when {
                state !is TaskState.Running -> current
                state.mcpConnector != null || state.progress is RunProgress.WaitingForApp -> current
                state.tool != null && last?.actionStep == state.step -> last.text
                current != null -> current
                added.isNotEmpty() -> added.last().text
                previous is TaskState.Running -> old?.line
                else -> null
            }
            val history = old?.steps.orEmpty()
            val report = history.lastOrNull()?.takeIf { it.actionStep == null }
            val recorded = when {
                added.isEmpty() -> history
                // The current progress already written stays last; late actions are inserted before it.
                report != null && report.text == line && line != last?.text -> history.dropLast(1) + added + report
                // An action just reported is recorded only once when it actually completes; several identical actions done in a row are still each kept.
                report?.text == added.first().text -> history.dropLast(1) + added
                else -> history + added
            }
            val steps = if (moving && line != null && recorded.lastOrNull()?.text != line) recorded + DeskStep(line, now) else recorded
            val startedAt = old?.startedAt ?: now.takeIf { phase != DeskTaskPhase.Queued }
            val changed = old == null || old.state != phase || old.line != line || old.need != need || added.isNotEmpty()
            val view = DeskTaskView(
                taskId, title, phase, line, null,
                goal = old?.goal ?: ledger.get(taskId)?.words?.ifBlank { null },
                startedAt = startedAt, steps = steps, need = need,
                updatedAt = if (changed) now else old!!.updatedAt,
                jumpTo = (state as? TaskState.Held)?.reason?.takeIf { it.waitingSeat }?.ref,
                actions = actions,
            )
            val replaced = if (old != null) list.map { if (it.taskId == taskId) view else it } else list + view
            // Starting a task moves the ones behind it up, so queue positions are all re-read every time
            replaced.map { it.copy(position = if (it.state == DeskTaskPhase.Queued) tasks.queuePosition(it.taskId) else null) }
        }
    }

    /** What it waits for while needing you; null otherwise. The explanation is verbatim (the question card shows it in full, keeping quoted options and names). */
    private fun needOf(state: TaskState): DeskNeed? = when (state) {
        is TaskState.WaitingInput -> DeskNeed(state.prompt.trim().ifBlank { null }, state.options?.takeIf { it.isNotEmpty() })
        is TaskState.WaitingConfirmation -> DeskNeed(deskLine(tasks.confirmationPrompt(state.request)), action = ActionKind.Confirm)
        is TaskState.WaitingTakeover -> DeskNeed(state.message.trim().ifBlank { null }, action = ActionKind.Takeover)
        is TaskState.Held -> if (state.reason.needsYou) DeskNeed(state.reason.why.trim().ifBlank { null }, action = ActionKind.Prerequisite) else null
        else -> null
    }

    private suspend fun deliver(report: DeskReport) {
        var interrupted: DeskSurface? = null
        while (true) {
            val target = surface?.takeIf { it !== interrupted }
            if (target == null) {
                record(report)
                return
            }
            try {
                if (!target.deliver(report)) record(report)
                return
            } catch (e: CancellationException) {
                // Exiting normally when the front desk itself is cancelled; otherwise the entry point was interrupted by the user, so deliver this one elsewhere
                currentCoroutineContext().ensureActive()
                interrupted = target
            } catch (e: Exception) {
                record(report)
                return
            }
        }
    }

    private suspend fun record(report: DeskReport) {
        try {
            sink.record(conversationId, report)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A failed fallback write loses only this one report; the delivery coroutine must not stop and lose the rest
        }
    }

    private fun lineOf(state: TaskState): String? = when (state) {
        is TaskState.Running -> deskLine(tasks.runningLine(state))
        is TaskState.Held -> if (state.reason.queued) null else deskLine(state.reason.why)
        is TaskState.WaitingInput -> deskLine(state.prompt)
        is TaskState.WaitingTakeover -> deskLine(state.message)
        is TaskState.Succeeded -> deskLine(state.answer)
        is TaskState.Failed -> deskLine(state.reason)
        else -> null
    }
}

/** Which kind a task is to the front desk right now (running, queued, needs-you, done, failed, cancelled); the task board and the phone front desk share this. */
fun deskPhaseOf(state: TaskState): DeskTaskPhase = when (state) {
    TaskState.Idle -> DeskTaskPhase.Queued
    is TaskState.Running -> DeskTaskPhase.Running
    is TaskState.Held -> when {
        state.reason.queued -> DeskTaskPhase.Queued
        state.reason.needsYou -> DeskTaskPhase.NeedsYou
        else -> DeskTaskPhase.Running
    }
    is TaskState.WaitingInput, is TaskState.WaitingConfirmation, is TaskState.WaitingTakeover -> DeskTaskPhase.NeedsYou
    is TaskState.Succeeded -> DeskTaskPhase.Done
    is TaskState.Failed -> DeskTaskPhase.Failed
    TaskState.Cancelled -> DeskTaskPhase.Cancelled
}
