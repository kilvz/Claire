package com.wangzan101.mika.task

import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.core.agent.GateReason
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.run.Attendance
import com.wangzan101.mika.core.safety.gate.TargetAppRestoreFailed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 *AgentLoop calls [pass] before every tool that changes the screen. Check in order:
 *1. The mobile operation assistant is unavailable → pause, wait for it to resume and the user clicks "Continue";
 *2. The task is moved to the home screen (the user opened the App on the home screen) → paused, and the user clicks "Continue" before moving it back to the virtual screen;
 *Claire does not judge whether the user has finished using it, so as to avoid removing the app in front of the user's eyes. No one is waiting for "continue" when running unattended tasks such as scheduled tasks.:
 * The maximum waiting time is [resumeTimeoutMs] (see [resumeTimeoutFor]), which ends with [UnattendedPauseException];
 *3. The screen turns off or locks → Scheduled tasks and separately authorized WeChat tasks try to wake up/unlock, and other tasks are waiting to be unlocked; the screen will automatically continue after turning on and unlocking.。
 *These three items are only checked when a mobile phone is used in this step (phone is true): steps on the web page and sandbox do not require an assistant and will not be moved to the home screen.,
 *Do not touch the home screen (the web page is on the App’s own private virtual screen). Start and continue as usual when the screen is turned off or locked.。
 *In addition, the user touches the page lent to the task on the browser page ([onUserOnPage]) → No matter which screen is used, it stops first, and the user clicks "Continue" to continue.。
 *The steps that do not touch the interface (model reasoning, screen reading) do not pass through here and proceed as usual.。
 */
class TaskGate(
    private val locked: StateFlow<Boolean>,
    private val shellAvailable: StateFlow<Boolean>,
    /** Re-read the system lock state synchronously before write operations, so nothing is let through while the screen-off broadcast is still unprocessed. */
    private val refreshLocked: (() -> Unit)? = null,
    /** Called when an unattended task hits the lock screen; returns the unlock status, and [locked] must be refreshed from the system state before returning. */
    private val unattendedUnlock: (suspend () -> String)? = null,
    /** One sentence shown to the user when unlock fails; the parameter is the unlock flow's status code (no credentials). */
    private val unlockFailureMessage: (String) -> String = { tr(R.string.device_local_unlock_failed) },
    /** For tasks on a local authorization (an unlock authorization stored on this device): after an unlock failure they may switch to waiting for the user to unlock manually instead of ending in failure. */
    private val recoverUnlockFailure: () -> Boolean = { false },
    /** A line to report when switching to waiting for a manual unlock (with a credential-free status code), so a reminder can be sent. */
    private val onRecoveryFailure: (String) -> Unit = {},
    /**How long to wait for "continue" at most (see [resumeTimeoutFor]); null No limit.*/
    private val resumeTimeoutMs: Long? = null,
    /**
     * When this step uses the phone but only reads/writes Claire's hidden virtual screen and never touches the main screen, allow it to proceed as usual while the phone is locked (no wake, no physical unlock).
     * Only allowed when the 「handle on virtual screen while locked」 switch is on (all sources); default false (still waits for unlock when locked).
     */
    private val allowVirtualDisplayWhileLocked: () -> Boolean = { false },
    private val moveBack: suspend () -> Boolean,
) {
    private val movedAway = MutableStateFlow(false)
    private val userOnPage = MutableStateFlow(false)
    private val resumes = MutableStateFlow(0)
    /** Whether the task has already done at least one step (the gate has let it through once): the initial unlock doesn't count as a "lock during the run". */
    private var hasPassed = false
    /** Resume-tap count at the moment the move-away was noticed: "Continue" taps after that all count, even if the Agent hasn't reached the gate yet. */
    @Volatile private var resumesAtMove = 0

    fun onTaskMovedAway() {
        if (!movedAway.value) resumesAtMove = resumes.value
        movedAway.value = true
    }

    /** The move-away has been noticed but the move back hasn't happened yet: the task service uses this to show the pause immediately instead of waiting for the next screen-changing tool. */
    val movedAwayPending: Boolean get() = movedAway.value

    /**
     * The user personally touched the page lent to the task on the browser page (they are operating, so Claire must not act at the same time):
     * stop before the next screen-changing tool and wait for the user to tap "Continue"; the task service uses this to show the pause immediately.
     */
    fun onUserOnPage() { userOnPage.value = true }

    /** The user is operating on the lent-out page and hasn't tapped "Continue" yet. */
    val userOnPagePending: Boolean get() = userOnPage.value

    /** The user tapped "Continue". It only applies to pauses that start after the tap or are already in progress; a pause caused by the user operating on the page is lifted on the spot. */
    fun resume() {
        resumes.update { it + 1 }
        userOnPage.value = false
    }

    /**
     * Returning true means a lock cycle happened during this wait (after the task had started): the caller uses this to discard actions prepared against the old
     * screen and re-read the current screen first. The initial unlock at the start doesn't count.
     */
    suspend fun pass(phone: () -> Boolean = { true }, setWaiting: (TaskState?) -> Unit): Boolean {
        var recoveredMidRun = false
        while (true) {
            refreshLocked?.invoke()
            val onPhone = phone()
            when {
                userOnPage.value -> {
                    setWaiting(TaskState.Held(paused(USER_ON_PAGE)))
                    userOnPage.first { !it }
                }
                onPhone && !shellAvailable.value -> {
                    pauseUntilResume(SHELL_DOWN, setWaiting)
                }
                onPhone && movedAway.value -> {
                    if (!pauseUntilResume(MOVED_AWAY, setWaiting, seen = resumesAtMove)) throw UnattendedPauseException(gaveUp())
                    try {
                        while (shellAvailable.value && !moveBack()) {
                            if (!pauseUntilResume(MOVE_BACK_FAILED, setWaiting)) throw UnattendedPauseException(gaveUp())
                        }
                    } catch (e: TargetAppRestoreFailed) {
                        movedAway.value = false
                        setWaiting(null)
                        throw e
                    }
                    if (shellAvailable.value) movedAway.value = false
                }
                onPhone && locked.value && !allowVirtualDisplayWhileLocked() -> {
                    recoveredMidRun = recoveredMidRun || hasPassed
                    setWaiting(TaskState.Held(LOCKED))
                    if (unattendedUnlock == null) {
                        locked.first { !it }
                    } else {
                        val status = try { unattendedUnlock.invoke() }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { refreshLocked?.invoke(); "internal_error" }
                        // Unattended runs can't wait indefinitely for the user to unlock; trust only the refreshed system state, not the flow claiming success.
                        if (locked.value) {
                            // A local-authorization task that has already started is neither killed nor injected with credentials again: instead it waits for the user to unlock manually
                            if (!hasPassed || !recoverUnlockFailure()) throw UnattendedLockException(unlockFailureMessage(status), status)
                            onRecoveryFailure(status)
                            locked.first { !it }
                        }
                    }
                }
                else -> {
                    hasPassed = true
                    setWaiting(null)
                    return recoveredMidRun
                }
            }
        }
    }

    /** Require the user to handle one step by hand on the phone, then tap "Continue" (counts as "needs you" in the UI). */
    suspend fun pauseForUser(why: String, setWaiting: (TaskState?) -> Unit) {
        val seen = resumes.value
        setWaiting(TaskState.Held(GateReason("paused", why, resumable = true, needsYou = true)))
        resumes.first { it != seen }
    }

    /**
     *[seen]: The "continue" after this click count is counted; the default value is the current value (write it down first and then display the pause, and click immediately after the display is also counted)。
     *Returning false means that no one clicks "Continue" until the upper limit is reached (this will only happen if the upper limit is set, see [resumeTimeoutFor])。
     */
    private suspend fun pauseUntilResume(why: String, setWaiting: (TaskState?) -> Unit, seen: Int = resumes.value): Boolean {
        setWaiting(TaskState.Held(paused(why)))
        suspend fun continued() = resumes.first { it != seen }
        val limit = resumeTimeoutMs ?: run { continued(); return true }
        return withTimeoutOrNull(limit) { continued() } != null
    }

    /**The reason for waiting for the upper limit is that the number of minutes is calculated according to the upper limit (less than one minute is counted as one minute).*/
    private fun gaveUp() = tr(R.string.gate_moved_away_gave_up, ((resumeTimeoutMs ?: 0L) + 59_999) / 60_000)

    companion object {
        /** Locked or screen off: continue automatically after unlocking (recorded as waiting_unlock in the run record). */
        val LOCKED = GateReason("waiting_unlock")

        /** Pause; continue only after the user taps "Continue" (recorded as paused, with the reason, in the run record). */
        fun paused(why: String) = GateReason("paused", why, resumable = true)

        /** Wait for the user to do something by hand on the phone (e.g. pick one in a system chooser), then continue automatically (recorded as waiting_user in the run record). */
        fun userStep(why: String) = GateReason("waiting_user", why, needsYou = true)

        /** The line asking the user to choose when the system asks which app to open [app] with on the user's screen; the name is omitted when it can't be read. */
        fun pickCopy(app: String?) = app?.let { tr(R.string.gate_pick_app, it) } ?: tr(R.string.gate_pick_system)

        /** The line used when the chosen [app] requires the user to handle it by hand. */
        fun finishCopy(app: String?) = app?.let { tr(R.string.gate_finish_app, it) } ?: tr(R.string.gate_finish_unknown)

        val MOVED_AWAY: String get() = tr(R.string.gate_moved_away)
        val MOVE_BACK_FAILED: String get() = tr(R.string.gate_move_back_failed)
        val SHELL_DOWN: String get() = tr(R.string.gate_shell_down)
        /** The reason for pausing when the user personally operates the page lent to the task on the browser page (the UI recognizes this pause by it). */
        val USER_ON_PAGE: String get() = tr(R.string.gate_user_on_page)

        /**The maximum time it can take for an unattended run to wait for the user to click "Continue" is this long.*/
        const val UNATTENDED_RESUME_TIMEOUT_MS = 10 * 60_000L

        /**There is an upper limit for "continuation" only when no one is present (scheduled tasks, subtasks), etc.; there is no limit for users who are present and can only be contacted.*/
        fun resumeTimeoutFor(attendance: Attendance): Long? =
            if (attendance == Attendance.Unattended) UNATTENDED_RESUME_TIMEOUT_MS else null
    }
}

/**When no one is present, the operation stops and waits for the user, and no one comes when the upper limit is reached; the task service is transformed into a failed final state with results.*/
internal class UnattendedPauseException(message: String) : Exception(message)

/**Unattended tasks cannot pass the system lock screen; the status code without credentials is retained, and the task service converts it to a failed final state with result notification.*/
internal class UnattendedLockException(message: String, val status: String) : Exception("$message [$status]")
