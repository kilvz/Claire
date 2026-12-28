package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.diag.MikaLog
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import com.wangzan101.mika.R
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.GeneratedAudio
import com.wangzan101.mika.core.agent.GeneratedPhoto
import com.wangzan101.mika.core.agent.GeneratedVideo
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.ActionKind
import com.wangzan101.mika.core.frontdesk.DeskEvent
import com.wangzan101.mika.core.frontdesk.DeskReport
import com.wangzan101.mika.core.frontdesk.DeskSink
import com.wangzan101.mika.core.frontdesk.ReportPolicy
import com.wangzan101.mika.core.miniapp.MiniAppMark
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.i18n.trPlural
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.ui.MarkdownModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.UUID

/** The line left to report in the latest round of the background task, see [DeskNotifier.taskOutput].*/
data class TaskOutput(
    val files: List<SharedFile> = emptyList(),
    val miniapps: List<MiniAppMark> = emptyList(),
    val photos: List<GeneratedPhoto> = emptyList(),
    val videos: List<GeneratedVideo> = emptyList(),
    val audios: List<GeneratedAudio> = emptyList(),
)

/** A front-end notification to be sent: Click to enter [conversationId]; when [needsYou] is true, go to the "Needs You to Handle" channel.*/
data class DeskNotice(val conversationId: String, val title: String, val text: String, val needsYou: Boolean)

/**
 * When there is no entrance online, the front desk's backend: the completed report is written back to the session as a line of front desk replies (`status = desk_report`); which further notification is sent by
 * [ReportPolicy.notifies] Defined (ending, the preconditions are not met; the start, queue, and progress are not posted; the task itself needs to answer, confirm, and take over
 * Notification reminder with button, will not be posted here anymore)。
 * Which lines to write: Only write the ending - if it is done, write the complete text of the result given by the backend, if it is not done, write "This: It was not done...". Start, queue, progress, if you want to handle it, don’t write it down
 * (The progress bar and question card on the chat page read the task's live state, not the rows in the conversation). The row written carries the files exported in the task's latest round, the mini apps saved and written to, and the generated images, audio and video ([taskOutput]),
 * When the conversation is opened, file cards, mini app cards, photos and audio/video appear below, the same as when written while the page is open. When the run the front desk is following wraps up, the task no longer posts "Task complete" itself
 *([DeskRegistry.reportsEnding]), so there is only this one after completing a task。
 * It will only come here if there is no entrance to this conversation (the user is not looking at it), so it will be posted regardless of whether Claire is in the foreground or not.
 */
class DeskNotifier(
    private val conversations: ConversationStore,
    private val notify: (DeskNotice) -> Unit,
) : DeskSink {
    override suspend fun record(conversationId: String, report: DeskReport) {
        val event = report.event
        if (event is DeskEvent.Queued) return
        val line = line(event)
        val outcome = rowText(report)
        if (outcome != null) withContext(Dispatchers.IO) {
            val output = taskOutput(conversations, event.taskId)
            conversations.append(conversationId, Turn(userText = "", outcome = outcome, status = STATUS,
                runId = DeskTurn.RUN_PREFIX + UUID.randomUUID(), deskTasks = listOf(event.taskId), miniapps = output.miniapps,
                photos = output.photos, videos = output.videos, audios = output.audios), output.files)
        }
        // Which ones notify is decided by ReportPolicy
        if (!ReportPolicy.notifies(event)) return
        val needsYou = event is DeskEvent.NeedsAnswer || event is DeskEvent.NeedsAction
        // Notifications do not render Markdown: strip the markers from the body; the line written back to the conversation keeps the original text, and the chat page renders it as usual
        val text = MarkdownModel.toPlainText(line).ifBlank { line }
        notify(DeskNotice(conversationId, report.title, text, needsYou))
    }

    companion object {
        /** Status of the line the front desk fallback writes back to the conversation. */
        const val STATUS = DeskTurn.REPORT_STATUS
        private const val TAG = "MikaDesk"

        /**
         * The row the ending report writes back into the conversation: if done, the full original result text (falls back to "This: done" when the result is empty); if stopped, the original text of the added note; if not done, the "This: …" sentence followed by the progress already done;
         * start, queue, progress and needs-your-attention write no row, returning null.
         */
        fun rowText(report: DeskReport): String? = when (val event = report.event) {
            is DeskEvent.Succeeded -> event.answer.trim().ifBlank { tr(R.string.desk_report_line, report.title, line(event)) }
            // Stopped: if there is a note, write the note's original text (how far it got before stopping)
            is DeskEvent.Cancelled -> event.note ?: tr(R.string.desk_report_line, report.title, line(event))
            // Not done: append the progress confirmed complete before the failure after that sentence
            is DeskEvent.Failed -> listOfNotNull(tr(R.string.desk_report_line, report.title, line(event)), event.progress).joinToString("\n")
            else -> null
        }

        /**
         * Background task [taskId] (its child session) left behind in the latest round, what is drawn following the report line: the exported file (file card),
         * the saved mini apps and the batches written into mini apps (mini app card, the "Recorded into…" row), the generated images, audio and video (photo grid, audio/video cards).
         * Recorded into the report's round at report time, so continuing the task later won't turn it into a new round's stuff. Empty when there is none or it can't be read. Reads disk, don't call on the main thread.
         */
        fun taskOutput(conversations: ConversationStore, taskId: String): TaskOutput =
            runCatching { conversations.records(taskId).lastOrNull() }.getOrNull()
                ?.let { (turn, files) -> TaskOutput(files, turn.miniapps, turn.photos, turn.videos, turn.audios) } ?: TaskOutput()

        /** A sentence that changes a task this time (without the task name), according to the interface language.*/
        fun line(event: DeskEvent): String = when (event) {
            is DeskEvent.Started -> tr(R.string.desk_report_started)
            is DeskEvent.Queued -> trPlural(R.plurals.queue_ahead, event.position)
            is DeskEvent.Progress -> event.line
            is DeskEvent.NeedsAnswer -> tr(R.string.desk_report_needs_answer, event.prompt)
            is DeskEvent.NeedsAction -> tr(when (event.kind) {
                ActionKind.Confirm -> R.string.desk_report_needs_confirm
                ActionKind.Takeover -> R.string.desk_report_needs_takeover
                ActionKind.Prerequisite -> R.string.desk_report_needs_prerequisite
            })
            is DeskEvent.Succeeded -> tr(R.string.desk_report_succeeded, event.answer)
            is DeskEvent.Failed -> tr(R.string.desk_report_failed, event.reason)
            is DeskEvent.Cancelled -> tr(R.string.desk_report_cancelled)
        }

        /** Send on the task notification channel: needs-your-attention goes to "needs your attention", the rest to the result channel; tapping opens that conversation. */
        fun post(context: Context, notice: DeskNotice) {
            try {
                TaskService.ensureChannels(context)
                val channel = if (notice.needsYou) TaskService.CHANNEL_ATTENTION else TaskService.CHANNEL_RESULT
                context.getSystemService(NotificationManager::class.java).notify(TaskService.nextResultId(),
                    Notification.Builder(context, channel)
                        .setSmallIcon(R.drawable.ic_notification)
                        .setContentTitle(notice.title)
                        .setContentText(notice.text)
                        .setStyle(Notification.BigTextStyle().bigText(notice.text))
                        .setContentIntent(TaskService.openApp(context, notice.conversationId))
                        .setAutoCancel(true)
                        .build())
            } catch (e: Exception) {
                // If the notification cannot be posted (no notification permission, etc.), the report has already been written back to the conversation, so it is still visible when opened.
                MikaLog.w(TAG, "could not post desk notice", e)
            }
        }
    }
}
