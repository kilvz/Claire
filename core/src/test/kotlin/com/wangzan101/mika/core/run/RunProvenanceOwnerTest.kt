package com.wangzan101.mika.core.run

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RunProvenanceOwnerTest {
    // A child task follows the parent task that dispatched it: dispatched by the owner's task counts as the owner's task; dispatched from group chat or the computer does not count
    @Test fun childFollowsItsParent() {
        assertTrue(RunProvenance(RunOrigin.Child, Attendance.Unattended, ownerParent = true).ownerTask)
        assertFalse(RunProvenance(RunOrigin.Child, Attendance.Unattended, ownerParent = false).ownerTask)
        assertFalse(RunProvenance(RunOrigin.Child, Attendance.Unattended, groupChat = true, ownerParent = true).ownerTask)
    }
}
