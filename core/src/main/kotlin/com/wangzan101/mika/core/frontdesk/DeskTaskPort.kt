package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.safety.gate.ConfirmationRequest
import com.wangzan101.mika.core.safety.gate.IrrevAction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow

/** What the front desk can do to background tasks; a task id is that task's child conversation id. */
interface DeskTaskPort {
    /**
     * Dispatch a new task: [words] is the user's own words, [note] is the note the front desk adds (the two are handed to the background separately), attached under [parentConversation].
     * [resultOf] is which task's result this continues: the files that task handed to the user are also put into the new task's workspace.
     */
    fun dispatch(words: String, note: String, parentConversation: String, resultOf: String? = null): DispatchOutcome

    /**
     * Dispatch a new task carrying files (a message the user sent with attachments from the input field): open the child conversation first (under [parentConversation]),
     * [prepare] puts the files into the child conversation's workspace and returns the words to give the background (the user's words followed by file lines); when it returns null (files not placed)
     * or fails, the child conversation is deleted and nothing is dispatched. No note: this message does not go through the front-desk model. Ports without file support return Failed.
     */
    suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome =
        DispatchOutcome.Failed("files_unsupported")

    /** Record the name given to this task when dispatched ([DeskTaskEntry.title]), used to reconnect when the conversation is reopened; ports that don't record names do nothing. */
    fun named(taskId: String, title: String) {}

    /** Files this task handed to the user: text documents carry the full text, others only the name. Empty when there are none or unsupported. Reads disk, don't call on the main thread. */
    fun documents(taskId: String): List<DeskDocument> = emptyList()

    /** This task's state; null when the id is unknown. */
    fun state(taskId: String): StateFlow<TaskState>?

    /** Follows the same run, emitting what has actually been done so far each time. Can be subscribed even right after dispatch, before it is registered. */
    fun actions(taskId: String): Flow<List<DeskStep>> = emptyFlow()

    /** What it is doing at this moment. The host can fill in the UI wording for the current action, connector and batch progress. */
    fun runningLine(state: TaskState.Running): String? =
        deskLine(state.narration) ?: deskLine(state.reason)

    /** What it is waiting for the user to approve. app is sometimes a capability id; only the host knows its display name. */
    fun confirmationPrompt(request: ConfirmationRequest): String = with(request) {
        listOfNotNull(action.name.takeUnless { action == IrrevAction.other }, target.takeUnless { it in content }, content, amount)
            .joinToString(" ")
    }

    /**
     * Whether run [runKey] belongs to the task this port is following; if so, return the task id. Later runs started in a task's child conversation
     * do not count; null when the port does not distinguish runs.
     */
    fun followedTaskOf(runKey: String): String? = null

    /** Position in the start queue while still queued (starting at 1); null once started or when unknown. */
    fun queuePosition(taskId: String): Int?

    /** Pass the user's message to a running task; false when it was not accepted. */
    fun steer(taskId: String, words: String): Boolean

    /** Answer the question a task is asking; false when the task is not waiting for an answer. */
    fun answer(taskId: String, words: String): Boolean

    /** Cancel the task; false when it already ended or is unknown. */
    fun cancel(taskId: String): Boolean

    /**
     * The note written into its own conversation after this task ends with [end]: for a stop, how far it got before stopping; for a failure, the progress confirmed done before failing.
     * The note is written only after the task ends; this waits until it is written (or cannot be) before returning; null when there is none. The front desk uses it to bring the note back to the owning chat; the child conversation itself is not shown to the user.
     */
    suspend fun closingNote(taskId: String, end: TaskState.Terminal): String? = null
}

/** A file a task handed to the user: [text] is the full text for text documents, null otherwise. */
data class DeskDocument(val name: String, val text: String?)

/** Dispatch result: started, queued behind others ([position] starting at 1), or not dispatched. */
sealed interface DispatchOutcome {
    data class Started(val taskId: String) : DispatchOutcome
    data class Queued(val taskId: String, val position: Int) : DispatchOutcome
    data class Failed(val reason: String) : DispatchOutcome
}
