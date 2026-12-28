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
     * 派一件新任务:[words] 是用户原话,[note] 是前台补的说明(两者分开交给后台),挂在 [parentConversation] 下。
     * [resultOf] 是接着哪件任务的结果:那件交给用户的文件一并放进新任务的工作区。
     */
    fun dispatch(words: String, note: String, parentConversation: String, resultOf: String? = null): DispatchOutcome

    /**
     * Dispatch a new task carrying files (a message the user sent with attachments from the input field): open the child conversation first (under [parentConversation]),
     * [prepare] puts the files into the child conversation's workspace and returns the words to give the background (the user's words followed by file lines); when it returns null (files not placed)
     * or fails, the child conversation is deleted and nothing is dispatched. No note: this message does not go through the front-desk model. Ports without file support return Failed.
     */
    suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome =
        DispatchOutcome.Failed("files_unsupported")

    /** 记下派单时给这件任务起的名字([DeskTaskEntry.title]),重开对话时按它接回;不记名字的端口什么也不做。 */
    fun named(taskId: String, title: String) {}

    /** 这件任务交给用户的文件:文字文档带全文,别的只有名字。没有、不支持时为空。要读盘,别在主线程调。 */
    fun documents(taskId: String): List<DeskDocument> = emptyList()

    /** This task's state; null when the id is unknown. */
    fun state(taskId: String): StateFlow<TaskState>?

    /** 跟着同一次运行,每次给出到目前为止实际做过的事。刚派出还没登记时也可以订阅。 */
    fun actions(taskId: String): Flow<List<DeskStep>> = emptyFlow()

    /** 这一刻在做什么。宿主可以补上当前动作、连接器和批量进度在界面上的说法。 */
    fun runningLine(state: TaskState.Running): String? =
        deskLine(state.narration) ?: deskLine(state.reason)

    /** 在等用户同意什么。app 有时是能力编号,只有宿主知道它的显示名。 */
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
     * 这件任务以 [end] 收尾后,在它自己的会话里补写的交代:停下的是停下前做到了哪一步,没办成的是失败前已确认做完的进度。
     * 交代是收尾之后才写的,这里等它写好(或写不成)再返回;没有为 null。前台靠它把交代带回所属的聊天,子会话本身不给用户看。
     */
    suspend fun closingNote(taskId: String, end: TaskState.Terminal): String? = null
}

/** 任务交给用户的一个文件:[text] 是文字文档的全文,不是文字的为 null。 */
data class DeskDocument(val name: String, val text: String?)

/** Dispatch result: started, queued behind others ([position] starting at 1), or not dispatched. */
sealed interface DispatchOutcome {
    data class Started(val taskId: String) : DispatchOutcome
    data class Queued(val taskId: String, val position: Int) : DispatchOutcome
    data class Failed(val reason: String) : DispatchOutcome
}
