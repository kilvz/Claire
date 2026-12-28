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
     * false:这次不照学过的路线先做(回放),一开始就交给模型。路线只记手机上的做法,所以评测强制网页渠道时由评测跑器关掉;
     * 产品路径一律为 true。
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
     * 说话的人不是主人(群里别人 @Mika,主人没让别人用手机):这一轮只聊天。不装任何能力(手机、浏览器、沙箱、
     * 外部服务……),通用工具只留 [GUEST_VERBS] 里那几样;碰主人数据的(记忆、资料卡、技能、知识、之前的记录、
     * 通知、设置、定时)一样都不给。宿主同时不往提示词里放主人的记忆和资料,也不从这一轮学东西。
     */
    val guest: Boolean = false,
) {
    init {
        require(goal.isNotBlank() && threadId.isNotBlank())
    }
}

/** [RunSpec.guest] 那一轮还给的通用工具:等一等、没办成就结束、搜网页、读网页。都不碰主人的数据。 */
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
