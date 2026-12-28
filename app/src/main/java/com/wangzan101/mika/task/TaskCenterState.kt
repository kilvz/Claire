package com.wangzan101.mika.task

import android.graphics.Bitmap
import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.core.remote.RemoteSteer
import com.wangzan101.mika.takeover.Takeover
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn

/**
 * Messages the user injects into the same conversation while a task is running: [Pending] just sent and not yet delivered to the task, [Received] the task's inbox has accepted it (it will be handled on the next step),
 * [Joined] handed to the current task's model, [Next] the task has finished and it becomes the next job, [Cancelled] a stop, or a remote steer that went unused when the current task finished, [Withdrawn] withdrawn by the user.
 */
enum class SteerState { Pending, Received, Joined, Next, Cancelled, Withdrawn }

/** A steer not yet handed to the model (it becomes the next job if the task finishes here, discarded on stop). */
val SteerState.unconsumed: Boolean get() = this == SteerState.Pending || this == SteerState.Received

/**
 * [interrupted] is the part of the reply that this steer cancelled which the user had already seen; [finished] is the reply that had already finished being shown before this steer was handed to the model.
 * Both are shown above the steer; null when there is none.
 */
data class SteerNote(
    val id: String, val text: String, val state: SteerState, val interrupted: String? = null, val finished: String? = null,
    val remote: Boolean = false,
)

/** The computer only sees where its own added messages went, never the steers from the phone or their text; remote steers can't be withdrawn (`RunInbox.withdrawSteer`), so [SteerState.Withdrawn] exists only for exhaustiveness and is reported as not applied. */
internal fun remoteSteers(notes: List<SteerNote>, finished: Boolean = false): List<RemoteSteer> = notes.filter { it.remote }.map {
    RemoteSteer(it.id, when (it.state) {
        SteerState.Pending, SteerState.Received -> if (finished) "not_applied" else "received"
        SteerState.Joined -> "joined"
        SteerState.Next, SteerState.Cancelled, SteerState.Withdrawn -> "not_applied"
    })
}

/**
 * Order in which the run events report steers being handed to the model: `reply_interrupted` ([interrupted]) or `reply_finished_before_steer` ([finished]) arrives first,
 * immediately followed by `steer_received` for each steer of the batch, and that text is attached only to the first of them ([joined]).
 */
class SteerJoin {
    @Volatile private var cut: String? = null
    @Volatile private var done: String? = null

    fun interrupted(text: String) { cut = text }

    fun finished(text: String) { done = text }

    /** The steer [id] has been handed to the model: mark it [SteerState.Joined] and attach the text just recorded, if any (cleared once used). */
    fun joined(notes: List<SteerNote>, id: String): List<SteerNote> {
        val c = cut.also { cut = null }
        val d = done.also { done = null }
        return notes.map {
            if (it.id == id) it.copy(state = SteerState.Joined, interrupted = c ?: it.interrupted, finished = d ?: it.finished) else it
        }
    }
}

/**The display status of TaskCenter in the process is held by the App container, and the Service only writes to its host. [lowRam] is a low-memory device, and the upper limit of the total number of tasks is determined by it.*/
class TaskCenterState(lowRam: Boolean) {
    val shownLock = Any()
    @Volatile var shownRun: TaskRun? = null

    val _runs = MutableStateFlow<List<TaskRun>>(emptyList())
    val runs: StateFlow<List<TaskRun>> = _runs.asStateFlow()
    val _activeConversations = MutableStateFlow<List<String>>(emptyList())
    val activeConversations: StateFlow<List<String>> = _activeConversations.asStateFlow()
    val _shownTask = MutableStateFlow<Pair<String, TaskState>?>(null)
    val shownTask: StateFlow<Pair<String, TaskState>?> = _shownTask.asStateFlow()
    fun run(conversationId: String): TaskRun? = _runs.value.firstOrNull { it.conversationId == conversationId }
    /**
     * Who receives replies coming back from the [threadId] conversation in the channel: first look for a task waiting for the owner's answer in this conversation (a scheduled task's question goes to the owner's private chat,
     * which is not the same as its own conversation); if none, look up by conversation.
     */
    fun asking(threadId: String): TaskRun? =
        _runs.value.firstOrNull { it.askThread == threadId && it.activeAsk != null } ?: run(threadId)
    fun show(conversationId: String) { run(conversationId)?.show() }

    /**
     *The upper limit of the total number of tasks (not the number of mobile phone seats): Once it is built, it is the upper limit of this device ([TaskCapacity]). The task service will still write it every time it decides to start or queue.;
     *Based on this, the front desk predicts whether the dispatched jobs will be queued at the beginning. This number is also used when the task service has not registered the task.。
     */
    val _parallelLimit = MutableStateFlow(ParallelLimit(TaskCapacity.max(lowRam), null))
    val parallelLimit: StateFlow<ParallelLimit> = _parallelLimit.asStateFlow()

    val _state = MutableStateFlow<TaskState>(TaskState.Idle)
    val state: StateFlow<TaskState> = _state.asStateFlow()
    val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()
    val _takeoverStage = MutableStateFlow(Takeover.Stage.None)
    val takeoverStage: StateFlow<Takeover.Stage> = _takeoverStage.asStateFlow()
    val _conversationId = MutableStateFlow<String?>(null)
    val conversationId: StateFlow<String?> = _conversationId.asStateFlow()
    val _runId = MutableStateFlow<String?>(null)
    val _sharedFiles = MutableStateFlow<List<SharedFile>>(emptyList())
    val sharedFiles: StateFlow<List<SharedFile>> = _sharedFiles.asStateFlow()
    /** Audio the displayed task has generated so far; stored with the turn when it ends. */
    val _audios = MutableStateFlow<List<com.wangzan101.mika.core.agent.GeneratedAudio>>(emptyList())
    val audios: StateFlow<List<com.wangzan101.mika.core.agent.GeneratedAudio>> = _audios.asStateFlow()
    /** Images the displayed task has generated so far; stored with the turn when it ends. */
    val _photos = MutableStateFlow<List<com.wangzan101.mika.core.agent.GeneratedPhoto>>(emptyList())
    val photos: StateFlow<List<com.wangzan101.mika.core.agent.GeneratedPhoto>> = _photos.asStateFlow()
    /** Video the displayed task has generated so far; stored with the turn when it ends. */
    val _videos = MutableStateFlow<List<com.wangzan101.mika.core.agent.GeneratedVideo>>(emptyList())
    val videos: StateFlow<List<com.wangzan101.mika.core.agent.GeneratedVideo>> = _videos.asStateFlow()
    val _miniapps = MutableStateFlow<List<com.wangzan101.mika.core.miniapp.MiniAppMark>>(emptyList())
    val miniapps: StateFlow<List<com.wangzan101.mika.core.miniapp.MiniAppMark>> = _miniapps.asStateFlow()
    val _endedRunId = MutableStateFlow<String?>(null)
    val endedRunId: StateFlow<String?> = _endedRunId.asStateFlow()
    val _endedRunIds = MutableStateFlow<Map<String, String?>>(emptyMap())
    val endedRunIds: StateFlow<Map<String, String?>> = _endedRunIds.asStateFlow()
    /** Activity of the displayed task so far (what was actually done, taken from the run events). */
    val _activities = MutableStateFlow<List<RunEvent.Activity>>(emptyList())
    val activities: StateFlow<List<RunEvent.Activity>> = _activities.asStateFlow()
    /** Steers received by the displayed task and where they went. */
    val _steers = MutableStateFlow<List<SteerNote>>(emptyList())
    val steers: StateFlow<List<SteerNote>> = _steers.asStateFlow()
    /** Runs (run IDs) whose summary is being written after a stop; removed once it is written into the conversation or fails to be written. */
    val _summarizing = MutableStateFlow<Set<String>>(emptySet())
    val summarizing: StateFlow<Set<String>> = _summarizing.asStateFlow()
    /**
     * Conversations still writing their closing note (note for stopping, progress before failing) after wrap-up. Registered before wrap-up, removed once written or failed,
     * the front desk uses this to wait for the note to be written before bringing it back to the owning chat ([com.wangzan101.mika.frontdesk.AppDeskTaskPort.closingNote]).
     */
    val _closing = MutableStateFlow<Set<String>>(emptySet())
    val closing: StateFlow<Set<String>> = _closing.asStateFlow()
    val _frames = MutableStateFlow<Bitmap?>(null)
    val frames: StateFlow<Bitmap?> = _frames.asStateFlow()
    /** Picture-in-picture input port for the displayed task: only present when the virtual display exists and the "direct control" switch is on; back to null once the display is released. */
    val _pipInput = MutableStateFlow<com.wangzan101.mika.cap.phone.display.PipInput?>(null)
    val pipInput: StateFlow<com.wangzan101.mika.cap.phone.display.PipInput?> = _pipInput.asStateFlow()
    /** Whether the user has restored the sound of the displayed task's picture-in-picture target: the button shows "Restore sound" or "Mute" based on this. */
    val _pipSoundOn = MutableStateFlow(false)
    val pipSoundOn: StateFlow<Boolean> = _pipSoundOn.asStateFlow()
}

/** The conversations whose task currently has a virtual screen (or an open web page); not followed when nobody is watching. The call page's task cards use it to show "View screen". */
@OptIn(ExperimentalCoroutinesApi::class)
fun TaskCenterState.screenConversations(scope: CoroutineScope): StateFlow<Set<String>> =
    runs.flatMapLatest { list ->
        if (list.isEmpty()) flowOf(emptySet())
        else combine(list.map { run ->
            combine(run.displayId, run.webOpen) { display, web -> run.conversationId.takeIf { display >= 0 || web } }
        }) { ids -> ids.filterNotNull().toSet() }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptySet())
