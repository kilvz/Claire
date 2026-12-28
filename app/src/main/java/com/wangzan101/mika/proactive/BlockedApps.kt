package com.wangzan101.mika.proactive

import com.wangzan101.mika.core.device.access.AppAccessState
import com.wangzan101.mika.core.proactive.NoticeDecision
import com.wangzan101.mika.core.proactive.NoticeFilter
import com.wangzan101.mika.core.proactive.NoticeInbox
import com.wangzan101.mika.core.proactive.NoticeRecord

/**
 * 「应用访问」那份设置此刻的样子:[blocked] 是禁用了的包名。
 * 「应用访问」读不出来时名单按空的算、照常放行(与任务一致)。
 */
data class AppGate(val blocked: Set<String>) {
    companion object {
        /** 从「应用访问」存着的那份来。 */
        fun of(state: AppAccessState) = AppGate(state.blocked)
    }
}

/** How apps disabled in "App access" appear to proactive capabilities: not summarized; after being disabled, already-received ones are removed too. All of these are called on the single serial coroutine in ProactiveRuntime. */
internal object BlockedApps {
    /** 这个 App 的通知现在能不能读(包名这一关,在读内容之前)。 */
    fun readable(pkg: String, allowed: Set<String>, gate: AppGate): Boolean =
        NoticeFilter.decidePackage(pkg, allowed, gate.blocked) == NoticeDecision.Keep

    /** 这条通知现在收不收(清洗、拆好之后再过一遍)。 */
    fun admits(r: NoticeRecord, allowed: Set<String>, gate: AppGate): Boolean =
        NoticeFilter.decide(r, allowed, gate.blocked) == NoticeDecision.Keep

    /** 这个 App 现在能不能归纳:勾选了、没在「应用访问」里禁用、不是 Mika 自己。 */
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

    /** 「应用访问」变了([gate] 是现在的):按禁用的那份清一遍([purge]),再让判定重新看一遍——先清后看,禁用的不会又发出去。 */
    fun accessChanged(gate: AppGate, inbox: NoticeInbox, triage: TriageRunner, learn: LearnRunner) {
        purge(gate.blocked, inbox, triage, learn)
        triage.poke()
    }
}
