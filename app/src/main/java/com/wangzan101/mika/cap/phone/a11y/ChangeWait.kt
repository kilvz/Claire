package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.cap.phone.display.FrameMath

/**
 * Waits for the UI to settle after an action, then decides whether anything changed. Event quiet alone is not
 * enough: a slow page may be quiet before it has started drawing, gets misjudged as unchanged, and the model
 * taps again.
 *
 * - 控件树变了、画面也和动作前不同且前后两帧已经停稳:事件安静 [SETTLED_QUIET_MS] 就判为变了(过渡画完了,不必再等满 [QUIET_MS])。
 * - 无障碍事件安静 [QUIET_MS] 且控件树变了:立即判为变了,不等画面停(视频、直播的画面永远在动)。
 * - 只有画面变了(自绘界面):还要前后两帧相近,才判为变了,免得把画到一半的过渡当结果。
 * - 判「没变」要事件安静且画面稳定,在此之前一直等到 [CAP_MS]。
 * - 到 [CAP_MS] 时不管事件是否还在来、画面是否还在动,都按当时的状态下结论:
 *   控件树或画面与动作前不同就是变了。事件一直不停的页面(进度条、计时器)也不会让动作卡住超过上限。
 * - 给了备用动作 [fallback] 时:若到 [PROBE_MS] 仍无树或画面变化、且事件安静画面稳定(第一条通道没引起反应),
 *   就执行一次 [fallback];若它成功发出则从此刻起重新按 [CAP_MS] 等变化,否则继续等完原来的窗口。
 *
 * When only event quiet is missing it sleeps for the remaining quiet time; an ordinary page returns about
 * [QUIET_MS] after the last event. Clock, sleeping and frame capture are all injected by the caller so this can be
 * tested on the JVM.
 */
internal object ChangeWait {
    const val POLL_MS = 150L
    const val QUIET_MS = 400L
    const val SETTLED_QUIET_MS = 200L
    const val PROBE_MS = 550L
    const val CAP_MS = 2_500L
    private const val MIN_SLEEP_MS = 10L

    /**
     * @param frame brightness grid of the current preview frame, null when there is no picture (then only the view tree and event quiet are used)
     * @param quietForMs how long has passed since the last UI event
     * @param treeChanged whether the view tree fingerprint differs from before the action
     * @param beforeFrame the brightness grid before the action
     * @param fallback the fallback channel tried once when the first channel is still quiet and unchanged after
     * [PROBE_MS]; returning true means the fallback action was sent
     */
    suspend fun awaitStableChange(
        now: () -> Long,
        sleep: suspend (Long) -> Unit,
        frame: () -> IntArray?,
        quietForMs: () -> Long,
        treeChanged: () -> Boolean,
        beforeFrame: IntArray?,
        fallback: (suspend () -> Boolean)? = null,
    ): Boolean {
        val start = now()
        var deadline = start + CAP_MS
        val probeDeadline = start + PROBE_MS
        var probePending = fallback != null
        var prev = frame()
        var wait = POLL_MS
        while (true) {
            val wake = if (probePending) minOf(deadline, probeDeadline) else deadline
            sleep(minOf(wait, (wake - now()).coerceAtLeast(0)))
            val cur = frame()
            val quietFor = quietForMs()
            val quiet = quietFor >= QUIET_MS
            val treeDiff = treeChanged()
            if (quiet && treeDiff) return true
            val stable = if (prev == null || cur == null) prev == null && cur == null else !FrameMath.differs(prev, cur)
            val frameChanged = FrameMath.differs(beforeFrame, cur)
            // 树和画面都变了、画面也停稳了:过渡已经画完,短一点的安静就够
            if (treeDiff && frameChanged && stable && cur != null && quietFor >= SETTLED_QUIET_MS) return true
            if (quiet && stable && frameChanged) return true
            if (treeDiff || frameChanged) probePending = false
            if (probePending && now() >= probeDeadline) {
                probePending = false
                if (quiet && stable && fallback != null && fallback()) {
                    deadline = now() + CAP_MS
                    prev = frame()
                    wait = POLL_MS
                    continue
                }
            }
            if (now() >= deadline) return frameChanged || treeDiff
            // 还差安静:按最近的那道门槛睡(画面已变、树已变时先看短门槛)
            val target = if (treeDiff && frameChanged && quietFor < SETTLED_QUIET_MS) SETTLED_QUIET_MS else QUIET_MS
            wait = if (quiet) POLL_MS else minOf(POLL_MS, target - quietFor).coerceAtLeast(MIN_SLEEP_MS)
            prev = cur
        }
    }
}
