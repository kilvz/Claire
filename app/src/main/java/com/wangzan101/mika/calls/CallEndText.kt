package com.wangzan101.mika.calls

/**
 * Fixed wording for how a call ended: written into the call record's `result`, and the history
 * page swaps it for the UI language (see `localizedCallResult`).
 * Writers and readers share these constants, so a wording change cannot silently stop the history
 * page from recognizing a record; existing records store the same text, so do not change it lightly.
 */
internal object CallEndText {
    const val ENDED = "通话已结束"
    const val BUSY = "对方占线，通话已结束"
    const val FAILED = "Android 报告通话失败"
    const val MISSED = "来电未接"
    const val USER_HANGUP = "用户挂断"
    const val ANDROID_CONFIRMED = "Android 已确认通话结束"
    const val FAREWELL_ENDED = "通话已收尾，Android 已挂断"
    const val MAX_DURATION_ENDED = "达到时长上限，Android 已挂断"
    const val HANDED_OFF_TO_DIALER = "已停止 AI，通话交给系统拨号器"
    const val ANSWER_CANCELED = "已取消本次 AI 接听"
}
