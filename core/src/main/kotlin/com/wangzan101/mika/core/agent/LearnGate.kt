package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.screen.user.UserScreenMessage

/**
 * Whether a run can count as "accomplished" for learning: drafting personal skills and App knowledge, recording
 * experience routes and their success counts, and promoting trial skills and App knowledge to permanent all ask this
 * one place.
 *
 * Looks at the outcome judged after the answer is handed over ([OutcomeJudge]): the answer was handed over ([TaskState.Succeeded]) and the outcome is [RunOutcome.Done].
 * Answers that older versions checked but could not confirm ([TaskState.Succeeded.unconfirmed], [TaskState.Succeeded.doubtful]) are still blocked; the current loop no longer checks, so handed-over answers carry neither.
 */
object LearnGate {
    fun done(end: TaskState, outcome: RunOutcome): Boolean =
        end is TaskState.Succeeded && outcome == RunOutcome.Done && end.unconfirmed.isEmpty() && !end.doubtful

    /**
     * Whether this run is recorded as an experience route: it succeeded ([done]) and has a run id (the route is taken from the persisted events).
     * Goals carrying the user's screen are not recorded: the meaning is on the screen, and a route recorded by text won't match next time.
     */
    fun shouldSaveRoute(end: TaskState, outcome: RunOutcome, runId: String?, goal: String): Boolean =
        done(end, outcome) && runId != null && !UserScreenMessage.has(goal)
}
