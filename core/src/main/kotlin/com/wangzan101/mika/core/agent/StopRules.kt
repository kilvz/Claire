package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.safety.guard.GuardVerdict
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.tool.Outcome
import kotlinx.serialization.json.JsonPrimitive

/**
 * Stop rules: when and with what outcome a task ends (giving up, a guard stopping it, a model error, no answer
 * produced, steps used up). Accomplishing the task is not handled here: a reply without tool calls is the answer, and
 * the loop checks it and delivers it. Pure functions; the explanations shown to the user in the outcome are not sent
 * to the model.
 */
internal object StopRules {
    /** After an action executes: if it gave up, end by that; otherwise stop if a guard ([stop], a screen guard, or a guard of a tool that does not touch the screen) called it. When neither applies, null, and work continues. */
    fun afterAction(outcome: Outcome?, stop: GuardVerdict?): TaskState? = when (outcome) {
        is Outcome.Failure -> TaskState.Failed(outcome.message, FailKind.GaveUp)
        else -> stop?.let(::guard)
    }

    /** The final turn after the step limit called a tool (only end_not_done was given): giving up ends by that, otherwise it counts as steps used up. */
    fun afterFinalTurn(outcome: Outcome?, maxSteps: Int): TaskState = when (outcome) {
        is Outcome.Failure -> TaskState.Failed(outcome.message, FailKind.GaveUp)
        else -> stepLimit(maxSteps)
    }

    fun stepLimit(maxSteps: Int) = FailureTexts.failed(FailureCode.StepLimit(maxSteps), FailKind.StepLimit)

    /** When the closeout request itself fails or still produces no result, choose the outcome matching why the closeout was triggered; do not falsely report that steps ran out. */
    fun closeoutFailed(reason: Closeout, maxSteps: Int): TaskState.Failed = when (reason) {
        Closeout.StepLimit -> stepLimit(maxSteps)
        Closeout.Completed -> FailureTexts.failed(FailureCode.CloseoutNoResult, FailKind.Model)
        Closeout.NoNewData -> FailureTexts.failed(FailureCode.NoNewData(NewDataTracker.LIMIT), FailKind.Guard)
    }

    /**After being reminded once, the model still responded with empty words (or was truncated by the output upper limit).*/
    fun noAnswer() = FailureTexts.failed(FailureCode.NoAnswer, FailKind.Model)

    /**After being returned once, the model's tool call comes back in text form (see [LeakedToolCall]): the original markup is not handed over as an answer.*/
    fun toolCallAsText() = FailureTexts.failed(FailureCode.ToolCallAsText, FailKind.Model)

    /** A model call failed (still failing after retries, or retrying is useless). */
    fun modelFailed(e: Throwable): TaskState.Failed = when (e) {
        is ModelError.TaskBudgetExceeded, is ModelError.DailyBudgetExceeded, is ModelError.ProactiveBudgetExceeded ->
            FailureTexts.failed(FailureCode.of(e), FailKind.TokenLimit)
        is ModelError -> FailureTexts.failed(FailureCode.of(e), FailKind.Model)
        else -> FailureTexts.failed(FailureCode.ModelException(e.message ?: e::class.simpleName.orEmpty()), FailKind.Model)
    }

    fun guard(v: GuardVerdict): TaskState.Failed {
        val treeBlind = v.evidence["treeBlind"] == JsonPrimitive(true)
        val why = when (v.code) {
            "repeating_action" -> GuardWhy.RepeatingAction
            "no_progress" -> if (treeBlind) GuardWhy.NoProgressUnresponsive else GuardWhy.NoProgress
            "read_loop" -> GuardWhy.ReadLoop
            "too_many_failures" -> GuardWhy.TooManyFailures
            "sandbox_loop" -> GuardWhy.SandboxLoop
            else -> GuardWhy.Other
        }
        return FailureTexts.failed(FailureCode.GuardStop(v.code, why), FailKind.Guard)
    }
}

/**Description of model errors for users (by interface language, see [FailureTexts]).*/
internal fun userReason(e: ModelError): String = FailureTexts.text(FailureCode.of(e))
