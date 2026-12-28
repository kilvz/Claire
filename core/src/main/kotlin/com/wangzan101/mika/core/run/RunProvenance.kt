package com.wangzan101.mika.core.run

/** Who started this run; completely separate from the initiator of an individual action [com.wangzan101.mika.core.action.Origin]. */
enum class RunOrigin { Ui, Channel, Trigger, Mcp, Child }

/** Whether the user can handle questions or confirmations promptly during this run. */
enum class Attendance { Present, Reachable, Unattended }

data class RunProvenance(
    val origin: RunOrigin = RunOrigin.Ui,
    val attendance: Attendance = Attendance.Present,
    /** Tasks started in group chat (or scheduled plans created in group chat firing on time): others in the group are present too, so capabilities stay restricted as usual. False for private chat and on the phone. */
    val groupChat: Boolean = false,
    /** Subtask: the main task that dispatched it is the owner's own task. Subtasks follow the identity of the main task. */
    val ownerParent: Boolean = false,
) {
    /**
     * Owner's own task: on the phone, in the owner's private chat channel, or started by a scheduled plan (except those in group chat). These tasks have the same capabilities as on the phone,
     * irreversible steps are done as usual, and anything that needs asking (dialing, reset/wipe) asks the owner. Subtasks dispatched by an owner task also count; those handed over from the computer (MCP) do not.
     */
    val ownerTask: Boolean get() = !groupChat && (origin in OWNER_ORIGINS || origin == RunOrigin.Child && ownerParent)

    private companion object {
        val OWNER_ORIGINS = setOf(RunOrigin.Ui, RunOrigin.Channel, RunOrigin.Trigger)
    }
}
