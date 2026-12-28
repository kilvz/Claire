package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.agent.TaskState

/**
 * 哪些任务事件前台要主动说:开始、排队、要用户回答或动手、收尾一律说(派单当场就开始的不报开始,由 [FrontDesk] 滤掉);用户自己取消的只在有交代时说(把交代带回聊天);
 * progress is not said within [progressQuietMs] after the same task's last report, to avoid nagging; when the user asks about progress the front desk answers from the task board, not through this gate.
 * [shouldReport] returning true counts as reported and restarts the timer.
 */
class ReportPolicy(private val clock: () -> Long, private val progressQuietMs: Long = 90_000) {
    private val lastReportAt = HashMap<String, Long>()

    @Synchronized
    fun shouldReport(event: DeskEvent): Boolean {
        val report = when (event) {
            // 用户自己停下的:有交代(停下前做到了哪)才带回聊天,没有就不说
            is DeskEvent.Cancelled -> event.note != null
            is DeskEvent.Progress -> quietPassed(event.taskId)
            else -> true
        }
        when (event) {
            is DeskEvent.Succeeded, is DeskEvent.Failed, is DeskEvent.Cancelled -> forget(event.taskId)
            else -> if (report) lastReportAt[event.taskId] = clock()
        }
        return report
    }

    private fun quietPassed(taskId: String): Boolean {
        val last = lastReportAt[taskId] ?: return true
        return clock() - last >= progressQuietMs
    }

    /** Finished tasks never report progress again, so their record is cleared. */
    private fun forget(taskId: String) {
        lastReportAt -= taskId
    }

    companion object {
        /**
         * 没有入口接着(没人在看这条会话)、汇报只能走兜底时,这一条要不要发成通知:办好了、没办成、前置条件不满足的发,用户自己停下的不发;
         * start, queueing and progress are not, to avoid disturbing the user (the fallback decides which lines to write into the conversation). Needs-answer, confirm and takeover also only write back: the task itself posts the needs-you notification
         * with a reply box and confirm/takeover buttons, so a front-desk notification would duplicate it; a prerequisite task posts no reminder of its own, so the front desk sends it.
         */
        fun notifies(event: DeskEvent): Boolean = when (event) {
            is DeskEvent.Started, is DeskEvent.Queued, is DeskEvent.Progress -> false
            is DeskEvent.NeedsAnswer -> false
            is DeskEvent.NeedsAction -> event.kind == ActionKind.Prerequisite
            is DeskEvent.Succeeded, is DeskEvent.Failed -> true
            // 是用户自己停的:交代只写回会话,不另发通知
            is DeskEvent.Cancelled -> false
        }

        /** Whether the front desk will say this ending when a followed task ends with [end]: not for a user cancellation, yes otherwise (same as [shouldReport]). */
        fun saysEnding(end: TaskState.Terminal): Boolean = end != TaskState.Cancelled
    }
}
