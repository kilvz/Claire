package com.wangzan101.mika.task

import com.wangzan101.mika.R
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.i18n.tr

/** Line shown while waiting for a phone seat: names the conversation using the phone; without a title it says "another task". */
internal fun seatWaitCopy(title: String?): String =
    if (title.isNullOrBlank()) tr(R.string.task_waiting_seat_other) else tr(R.string.task_waiting_seat, title)

/** Which conversation to open when tapping this task's notification: the one using the phone while waiting for a phone seat, otherwise its own conversation [own]. */
internal fun TaskState.jumpTarget(own: String): String = (this as? TaskState.Held)?.reason?.ref ?: own
