package com.wangzan101.mika.calls

/**
 * Fixed wording for how a call ended: written into the call record's `result`, and the history
 * page swaps it for the UI language (see `localizedCallResult`).
 * Writers and readers share these constants, so a wording change cannot silently stop the history
 * page from recognizing a record; existing records store the same text, so do not change it lightly.
 */
internal object CallEndText {
    const val ENDED = "The call ended"
    const val BUSY = "The other party is busy; the call ended"
    const val FAILED = "Android reported that the call failed"
    const val MISSED = "The incoming call was missed"
    const val USER_HANGUP = "Hang-up by the user"
    const val ANDROID_CONFIRMED = "Android confirmed the call ended"
    const val FAREWELL_ENDED = "The call was wrapped up; Android hung up"
    const val MAX_DURATION_ENDED = "The time limit was reached; Android hung up"
    const val HANDED_OFF_TO_DIALER = "AI stopped; the call was handed to the system dialer"
    const val ANSWER_CANCELED = "This AI answer was cancelled"

    /**
     * Records written by older builds may store localized text. Map those to the current English
     * constants so they still render in the UI language instead of showing the raw stored value.
     */
    private val legacy = mapOf(
        "通话已结束" to ENDED,
        "对方占线，通话已结束" to BUSY,
        "Android 报告通话失败" to FAILED,
        "来电未接" to MISSED,
        "用户挂断" to USER_HANGUP,
        "Android 已确认通话结束" to ANDROID_CONFIRMED,
        "通话已收尾，Android 已挂断" to FAREWELL_ENDED,
        "达到时长上限，Android 已挂断" to MAX_DURATION_ENDED,
        "已停止 AI，通话交给系统拨号器" to HANDED_OFF_TO_DIALER,
        "已取消本次 AI 接听" to ANSWER_CANCELED,
    )

    /** Canonical English constant for [result], or the value itself when it is not a known wording. */
    fun canonical(result: String): String = legacy[result] ?: result
}
