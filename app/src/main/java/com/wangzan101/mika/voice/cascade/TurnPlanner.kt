package com.wangzan101.mika.voice.cascade

/**
 * In a standard call, after the other party finishes a sentence, first ask the planner whether to say something prepared in advance (sentence selection for outbound persona calls, see calls/persona/CallPlanner).
 * The planner only decides what to say; the voice comes from [CascadeVoiceSession]; prepared sentences are handed to the session via [bind] to synthesize first.
 */
interface TurnPlanner {
    /** Called once when the session connects: [prepare] synthesizes one sentence first; both already-prepared and later-prepared sentences are handed to it. */
    fun bind(prepare: (String) -> Unit)

    /** After the other party finishes a sentence, decide how to reply. Errors are treated by the session as [PlannedTurn.Live]. */
    suspend fun turn(heard: String): PlannedTurn

    /** A passage we spoke (opening line, a selected sentence, filler plus improvised reply), recorded in the planner's call log. */
    fun said(text: String)

    /** Called by whoever created it when the call ends; all later [turn] calls go to the model to improvise. */
    fun close()
}

sealed interface PlannedTurn {
    /** Stay silent: the other party only made an acknowledging sound, or what they said is unrelated to this call. */
    data object Quiet : PlannedTurn

    /** Say this prepared sentence directly. */
    data class Say(val text: String) : PlannedTurn

    /** Hand to the model to improvise; when [filler] is non-empty, say this filler first. */
    data class Live(val filler: String) : PlannedTurn
}
