package com.wangzan101.mika.proactive

import com.wangzan101.mika.core.device.access.AppAccessState
import com.wangzan101.mika.core.proactive.NoticeDecision
import com.wangzan101.mika.core.proactive.NoticeFilter
import com.wangzan101.mika.core.proactive.NoticeInbox
import com.wangzan101.mika.core.proactive.NoticeRecord

/**
 * What the "App access" setting looks like right now: [blocked] is the set of disabled package names.
 * When "App access" cannot be read, treat the list as empty and allow as usual (consistent with tasks).
 */
data class AppGate(val blocked: Set<String>) {
    companion object {
        /** Built from what "App access" has stored. */
        fun of(state: AppAccessState) = AppGate(state.blocked)
    }
}

/** How apps disabled in "App access" appear to proactive capabilities: not summarized; after being disabled, already-received ones are removed too. All of these are called on the single serial coroutine in ProactiveRuntime. */
internal object BlockedApps {
    /** Whether this app's notifications can be read right now (the package-name gate, before reading content). */
    fun readable(pkg: String, allowed: Set<String>, gate: AppGate): Boolean =
        NoticeFilter.decidePackage(pkg, allowed, gate.blocked) == NoticeDecision.Keep

    /** Whether to accept this notification right now (checked again after cleaning and splitting). */
    fun admits(r: NoticeRecord, allowed: Set<String>, gate: AppGate): Boolean =
        NoticeFilter.decide(r, allowed, gate.blocked) == NoticeDecision.Keep

    /** Whether this app can be summarized right now: checked, not disabled in "App access", and not Claire itself. */
    fun learnEligible(pkg: String, allowed: Set<String>, blocked: Set<String>): Boolean =
        pkg in allowed && pkg !in blocked && !NoticeFilter.isSelf(pkg)

    /**
     * The set of disabled apps changed ([blocked] is the whole current set): their records are removed from the inbox
     * (decision results and reminders follow the inbox),
     * in-flight decision requests for them are cancelled, events awaiting summarization are removed and in-flight
     * summarization requests are cancelled (the learning side relies on [learnEligible]),
     * and their stored notification bodies and summarized sentences are removed as well.
     */
    fun purge(blocked: Set<String>, inbox: NoticeInbox, triage: TriageRunner, learn: LearnRunner) {
        inbox.removePackages { it !in blocked }
        triage.dropApps { it !in blocked }
        learn.forgetApps(blocked)
    }

    /** "App access" changed ([gate] is the current one): purge by the disabled set ([purge]), then let triage look again — purge first, look after, so disabled ones won't be sent out again. */
    fun accessChanged(gate: AppGate, inbox: NoticeInbox, triage: TriageRunner, learn: LearnRunner) {
        purge(gate.blocked, inbox, triage, learn)
        triage.poke()
    }
}
