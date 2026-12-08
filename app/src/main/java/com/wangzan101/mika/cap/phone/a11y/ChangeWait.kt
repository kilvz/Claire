package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.cap.phone.display.FrameMath

/**
 * Waits for the UI to settle after an action, then decides whether anything changed. Event quiet alone is not
 * enough: a slow page may be quiet before it has started drawing, gets misjudged as unchanged, and the model
 * taps again.
 *
 * - The control tree has changed, the picture is different from before the action, and the two frames before and after the action have stopped: if the event is quiet [SETTLED_QUIET_MS], it is judged as changed (the transition is finished, there is no need to wait for the full [QUIET_MS])。
 * - Accessibility events are quiet [QUIET_MS] and the control tree has changed: it is immediately judged as changed and does not wait for the screen to stop (video and live broadcast screens are always moving)。
 *- Only the picture has changed (self-drawn interface): the two frames before and after are similar before it is judged to have changed, so as not to regard the transition in the middle of the painting as the end.。
 * - To judge "no change", the event must be quiet and the picture stable. Wait until [CAP_MS]。
 *- When [CAP_MS] is reached, regardless of whether the event is still coming or the screen is still moving, it will end in the current state.:
 *If the control tree or screen is different from before the action, it has changed. Pages with non-stop events (progress bar, timer) will not cause the action to get stuck for more than the upper limit.。
 * - When the backup action [fallback] is given: If there is still no tree or screen change until [PROBE_MS], and the event is quiet and the screen is stable (the first channel does not cause a reaction),
 * Just execute [fallback] once; if it is successfully issued, press [CAP_MS] again from this moment on and other changes, otherwise continue to wait for the original window to finish.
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
            // The tree and the picture have changed, and the picture has stopped: the transition has been completed, a short silence is enough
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
            // Still not quiet: press the nearest threshold to sleep (when the picture has changed or the tree has changed, look at the short threshold first)
            val target = if (treeDiff && frameChanged && quietFor < SETTLED_QUIET_MS) SETTLED_QUIET_MS else QUIET_MS
            wait = if (quiet) POLL_MS else minOf(POLL_MS, target - quietFor).coerceAtLeast(MIN_SLEEP_MS)
            prev = cur
        }
    }
}
