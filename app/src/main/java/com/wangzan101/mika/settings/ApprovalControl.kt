package com.wangzan101.mika.settings

import com.wangzan101.mika.core.action.ApprovalSettings
import com.wangzan101.mika.core.safety.gate.ConfirmationGate

/**
 * 一个任务自己的审批设置:自主与否是开工时取全局的,之后跟着手机操作里的「自主模式」变([set])。
 * 询问时付款、打电话、卸载或清空 App 先问;自主时这些也不问。
 */
class RunApproval(startAutonomous: Boolean) : ApprovalSettings {
    /** It was autonomous when it started: this task has no confirmation gate and is not offered request_confirmation; turning autonomy off midway is left to the next task. */
    val startedAutonomous: Boolean = startAutonomous
    @Volatile private var auto = startAutonomous

    override fun autonomous(): Boolean = auto

    fun set(autonomous: Boolean) {
        auto = autonomous
    }

    /** The payment confirmation gate used by this task (and its subtasks): it exists only if the task was in ask mode when it started, and each is a new instance. */
    fun gate(): ConfirmationGate? = if (startedAutonomous) null else ConfirmationGate()
}

/**
 * 询问 / 自主是一个全局开关,存在 [ApprovalStore.autonomous],默认自主。每个任务开工时拿一份自己的([start]);
 * flipping the switch ([setAutonomous]) stores it for later tasks, and running tasks switch with it (going from ask to autonomous, payments stop being asked about from the next step on).
 */
class ApprovalControl(private val store: ApprovalStore) {
    private val runs = mutableSetOf<RunApproval>()

    /**
     * [alwaysAsk] 为 true 的任务不管开关,一律按询问开工、也不跟着开关变(别人写的字不能让 Mika 不问就动手)。两种:
     * - Tasks submitted by a computer over MCP: the payment step is never performed in such tasks (the approval decision always rejects anything not initiated on the phone), and the remote side has no way to get it allowed.
     * - 对话里有通知提醒的任务(见 [com.wangzan101.mika.core.agent.NoticeTurn]):对话里带着别人写的字,付款、打电话这些照样先问用户。
     */
    @Synchronized fun start(alwaysAsk: Boolean = false): RunApproval =
        if (alwaysAsk) RunApproval(false) else RunApproval(store.autonomous.value).also { runs += it }

    @Synchronized fun end(run: RunApproval) {
        runs -= run
    }

    @Synchronized fun setAutonomous(on: Boolean) {
        store.setAutonomous(on)
        runs.forEach { it.set(on) }
    }
}
