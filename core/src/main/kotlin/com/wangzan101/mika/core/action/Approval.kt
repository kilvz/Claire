package com.wangzan101.mika.core.action

import com.wangzan101.mika.core.safety.gate.ConfirmationRequest
import com.wangzan101.mika.core.run.Attendance
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.core.run.RunProvenance

/**
 * The risk level of an action (recorded in the approval record so the review can tell the task did something outward). [Read] only looks or moves between UI screens; [Change] changes things in the UI (tap, type);
 * [External] hands something to someone else (send, submit); [Irreversible] cannot be undone (pay, order, delete); [Unknown] what was tapped cannot be determined.
 */
enum class ActionRisk { Read, Change, External, Irreversible, Unknown;

    /** Affects the world beyond the screen (or it is unclear whether it does). */
    val outward: Boolean get() = this == External || this == Irreversible || this == Unknown
}

/**
 * [payment] 为 true 时这一步真要花钱(付款、下单,或屏上有应付金额时的确认):询问时先问用户。
 * [ask] 不为空时是不在屏上、工具按这次的参数声明要问的一步(拨号、重置清空),询问时也先问用户,
 *That’s it for users to see; agree to only release the verbatim step。
 */
data class Risk(val level: ActionRisk, val payment: Boolean = false, val ask: ConfirmationRequest? = null) {
    /**
     * 这类确认能不能「这次任务内同类都允许」:工具声明要问的([ask])、不花钱的一步都能(如拨号);
     * 只有花钱的照旧每次都问。放行按同类(动作、App、对象)分,换对象照旧问。
     */
    val taskWide: Boolean get() = ask != null && !payment
}

/**
 * 用户在确认卡片上的选择:同意这一次,这次任务内同类都同意([Task],花钱的确认不给,见 [Risk.taskWide];
 * 同类见 [com.wangzan101.mika.core.safety.gate.ConfirmationGate.sameKind]),或不同意。
 */
enum class ConfirmChoice { Once, Task, Deny;

    val approved: Boolean get() = this != Deny
}

/** Ask / autonomous: whether autonomous mode is on right now (when it is switched to autonomous mid-way, a running task follows it from the next step). Provided by settings; tests swap in a fixed value. */
fun interface ApprovalSettings {
    /** Autonomous mode: not even payments are asked about. */
    fun autonomous(): Boolean

    companion object {
        /** 询问(默认):付款和工具声明要问的那几步(拨号、重置清空,见 [Risk.ask])先问。 */
        val ASK = ApprovalSettings { false }
    }
}

sealed interface Approval {
    /** No need to ask. */
    data object Allow : Approval
    /** Needs the user's approval for this one time (an existing single-use approval is checked and used up). */
    data object Ask : Approval
    /** This run cannot ask the user for approval, so the action must stop. */
    data object Deny : Approval
}

/**
 * 审批判定:纯函数。要问的只有三类:花钱(只在手机上问)、工具声明要问的(拨号、重置清空,见 [Risk.ask])。
 * 机主自己的任务([RunProvenance.ownerTask]:手机上、机主私聊渠道、定时)里不可逆的一步(发短信、删一条、挂电话)照做;
 * 要问的在手机上问,渠道里在那段私聊里问,定时任务问机主绑定的渠道(问不到就不做)。
 * 群聊、电脑交来的(MCP)、子任务照旧:花钱、要问的、不可逆的都不做。
 */
object ApprovalPolicy {
    fun decide(risk: Risk, run: RunProvenance = RunProvenance()): Approval = when {
        // 付款只在手机上、有人在时问
        risk.payment -> if (run.origin == RunOrigin.Ui && run.attendance != Attendance.Unattended) Approval.Ask else Approval.Deny
        // 群聊、电脑、子任务:要问的、不可逆的都不做;只读、界面改动、对外但可撤销的照做
        !run.ownerTask -> if (risk.ask != null || risk.level == ActionRisk.Irreversible) Approval.Deny else Approval.Allow
        risk.ask == null -> Approval.Allow
        // 手机上没人(无人值守的手机任务)问不到;定时任务问不问得到由问的那一侧看有没有绑定的渠道
        run.origin == RunOrigin.Ui && run.attendance == Attendance.Unattended -> Approval.Deny
        else -> Approval.Ask
    }
}
