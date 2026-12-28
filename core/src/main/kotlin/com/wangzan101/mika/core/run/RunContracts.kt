package com.wangzan101.mika.core.run

import com.wangzan101.mika.core.action.ConfirmChoice
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.tool.Verb

@JvmInline value class RunId(val value: String) {
    init { require(value.isNotBlank()) }
    override fun toString(): String = value
}

/** The immutable opening information of one run. Later steps add capabilities, resource budgets and approval snapshots. */
data class RunSpec(
    val id: RunId,
    val goal: String,
    val threadId: String,
    val priorTurns: List<Turn> = emptyList(),
    val provenance: RunProvenance = RunProvenance(),
    /** null means the default capabilities; a child Run may provide a strict subset. */
    val capabilities: Set<String>? = null,
    /** A condition-check Run may only read; web navigation is excepted as a preparatory action for obtaining the object to read. */
    val readOnly: Boolean = false,
    val parent: RunId? = null,
    val stepBudget: Int? = null,
    /**
     * false: don't follow the learned route first (replay) this time; hand it to the model from the start. Routes only record what was done on the phone, so the eval runner turns this off when the eval forces the web channel;
     * product paths are always true.
     */
    val replay: Boolean = true,
    /** A child task dispatched in parallel by the same batch; the host allocates stateful resources for it separately. */
    val parallelChild: Boolean = false,
    val preauthorizedCallNumber: String? = null,
    /**The data source Run only cares about this small application: the miniapp tool only recognizes this id and does not give miniapp_save; null is not limited.*/
    val miniappScope: String? = null,
    /**The data source Run is for which data source in [miniappScope] is run: the written row source is recorded as `feed:<id>` (Design Draft §6), which is the same as the notification data source written directly.*/
    val miniappFeed: String? = null,
    /**
     * The speaker is not the owner (someone else in a group @Claire, and the owner hasn't let others use the phone): this turn is chat only. No capabilities are installed (phone, browser, sandbox,
     * external services...), and only the general tools in [GUEST_VERBS] remain; anything touching the owner's data (memory, profile card, skills, knowledge, previous records,
     * notifications, settings, schedules) is not given at all. The host also doesn't put the owner's memory or profile into the prompt, and doesn't learn anything from this turn.
     */
    val guest: Boolean = false,
) {
    init {
        require(goal.isNotBlank() && threadId.isNotBlank())
    }
}

/** General tools still given in a [RunSpec.guest] turn: wait, end not done, web search, web fetch. None of them touch the owner's data. */
val GUEST_VERBS: Set<Verb> = setOf(
    Verb.Wait, Verb.EndNotDone,
    Verb.WebSearch, Verb.WebFetch,
)

/** Input sent to a run from this conversation. Cancellation goes through the control channel and never waits in the steer queue. */
sealed interface RunInput {
    /**
     * A steer is a supplement: the pending model request is cancelled and asked again after the existing history (everything already done is kept); a tool that is executing finishes as usual and its result is still recorded,
     * and waits that lose nothing when cancelled end early (see [waitOrSteer]).
     */
    data class Steer(val messageId: String, val text: String) : RunInput
    /** Takes the same path as [Steer] (the name of the old entry point). */
    data class Redirect(val messageId: String, val text: String) : RunInput
    data class Answer(val text: String, val askId: String? = null) : RunInput
    data class Confirm(val choice: ConfirmChoice, val askId: String? = null) : RunInput
    data class HandBack(val result: com.wangzan101.mika.core.tool.HandBack, val askId: String? = null) : RunInput
    data object Cancel : RunInput
}

enum class InputReceipt { Accepted, NoPendingInteraction, NextTask, Closed }

sealed interface RunPhase {
    data object Queued : RunPhase
    data object Preparing : RunPhase
    data object Running : RunPhase
    data class WaitingUser(val askId: String? = null) : RunPhase
    data class Parked(val askId: String) : RunPhase
    data class Paused(val reason: String) : RunPhase
    data object Finishing : RunPhase
    data object Aftercare : RunPhase
    data object Ended : RunPhase
    data object Interrupted : RunPhase
}
