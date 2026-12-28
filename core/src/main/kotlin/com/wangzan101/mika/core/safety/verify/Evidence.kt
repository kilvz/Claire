package com.wangzan101.mika.core.safety.verify

import com.wangzan101.mika.core.screen.observation.ObsKind
import com.wangzan101.mika.core.screen.observation.Observation

/**
 * Evidence for this task at this moment. [fresh] is a fresh look from the most recently used capability ([com.wangzan101.mika.core.capability.Capability.freshLook]:
 * UI state, the start of the web page body...), [freshImage] is the screen at the same moment (only when an image is attached);
 * [ledger] is all observations read in this task (the evidence ledger, see [EvidenceLedger]; answer sources are found from it, see [AnswerSources]),
 * [actions] is the condensed action list ("step 3 tap(Search) took effect").
 * [protected] means the current page is protected from screenshots. [appOpened] being false means this task never successfully opened the app.
 */
class Evidence(
    val fresh: List<Observation>,
    val freshImage: ByteArray?,
    val ledger: EvidenceLedger,
    val actions: List<String>,
    val protected: Boolean,
    val appOpened: Boolean = true,
    /** The outcome of each takeover, not rolled out with the action list (skipped or timed out means the user did not handle it). */
    val takeovers: List<String> = emptyList(),
    /** Facts given by the user: memory retrieval results, answers to questions in this task. */
    val userFacts: List<String> = emptyList(),
) {
    /** Text read by the fresh look, one observation per paragraph. */
    val freshText: String get() = fresh.joinToString("\n") { it.text }

    /** Raw text of certain observation kinds in the ledger, in the order read (for seeing what the ledger recorded). */
    fun read(vararg kinds: ObsKind): List<String> = ledger.all.filter { it.kind in kinds }.map { it.text }

    /** All text available to answer from, one place per read: the fresh look, the entries [chosen] picked from the ledger (full text), each fact given by the user. */
    fun sources(chosen: List<Observation>): List<String> =
        (listOf(freshText) + chosen.map { it.text } + userFacts).filter { it.isNotBlank() }
}
