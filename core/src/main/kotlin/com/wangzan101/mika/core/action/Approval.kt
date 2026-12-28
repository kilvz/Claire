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
 * When [payment] is true this step really spends money (payment, ordering, or confirmation when the screen shows an amount due): ask the user first when asking.
 * When [ask] is non-null it is a step not on screen that the tool declared for these parameters as needing to ask (dialing, reset/clear): ask the user first when asking,
 *That’s it for users to see; agree to only release the verbatim step。
 */
data class Risk(val level: ActionRisk, val payment: Boolean = false, val ask: ConfirmationRequest? = null) {
    /**
     * Whether this kind of confirmation can be "allow all of the same kind within this task": steps the tool declared as needing to ask ([ask]) and steps that don't spend money can (e.g. dialing);
     * only money-spending ones still ask every time. Allowance is per same kind (action, app, target); a different target still asks.
     */
    val taskWide: Boolean get() = ask != null && !payment
}

/**
 * The user's choice on the confirmation card: allow this once, allow all of the same kind within this task ([Task], not offered for money-spending confirmations, see [Risk.taskWide];
 * same kind see [com.wangzan101.mika.core.safety.gate.ConfirmationGate.sameKind]), or deny.
 */
enum class ConfirmChoice { Once, Task, Deny;

    val approved: Boolean get() = this != Deny
}

/** Ask / autonomous: whether autonomous mode is on right now (when it is switched to autonomous mid-way, a running task follows it from the next step). Provided by settings; tests swap in a fixed value. */
fun interface ApprovalSettings {
    /** Autonomous mode: not even payments are asked about. */
    fun autonomous(): Boolean

    companion object {
        /** Ask (default): payments and the steps the tool declared as needing to ask (dialing, reset/clear, see [Risk.ask]) ask first. */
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
 * Approval decision: a pure function. Only three kinds need asking: spending money (only asked on the phone), steps the tool declared as needing to ask (dialing, reset/clear, see [Risk.ask]).
 * In the owner's own tasks ([RunProvenance.ownerTask]: on the phone, the owner's private channel, scheduled) irreversible steps (sending an SMS, deleting one item, hanging up) are carried out;
 * steps needing to ask are asked on the phone, in a channel they are asked in that private chat, scheduled tasks ask the owner's bound channel (if it can't be asked, don't do it).
 * Group chats, tasks handed over from the computer (MCP), and subtasks as before: money-spending, needing-to-ask, and irreversible ones are not done.
 */
object ApprovalPolicy {
    fun decide(risk: Risk, run: RunProvenance = RunProvenance()): Approval = when {
        // payments are only asked on the phone and when someone is present
        risk.payment -> if (run.origin == RunOrigin.Ui && run.attendance != Attendance.Unattended) Approval.Ask else Approval.Deny
        // group chat, computer, subtasks: needing-to-ask and irreversible are not done; read-only, UI changes, external but revocable are carried out
        !run.ownerTask -> if (risk.ask != null || risk.level == ActionRisk.Irreversible) Approval.Deny else Approval.Allow
        risk.ask == null -> Approval.Allow
        // nobody on the phone (unattended phone task) so it can't be asked; for scheduled tasks the asking side checks whether a channel is bound
        run.origin == RunOrigin.Ui && run.attendance == Attendance.Unattended -> Approval.Deny
        else -> Approval.Ask
    }
}
