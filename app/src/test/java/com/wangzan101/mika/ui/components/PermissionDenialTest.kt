package com.wangzan101.mika.ui.components

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionDenialTest {
    private val single = PermissionDenial("p", "k", "android.permission.CAMERA")
    private val pair = PermissionDenial("p", "k", "a", "b")

    /** Never denied (first time, or the last result wasn't recorded as a denial): even when rationale is false, still show the system dialog as usual and don't go to the settings page. */
    @Test fun neverDeniedIsNotBlockedEvenWithoutRationale() {
        assertFalse(single.isBlocked(denied = false) { false })
    }

    /** Denied and the system no longer requires an explanation: the system won't show the dialog again, so the only option is the app info page. */
    @Test fun deniedWithoutRationaleIsBlocked() {
        assertTrue(single.isBlocked(denied = true) { false })
    }

    /** Denied, but the system still requires an explanation (denied once): it can still be asked again, so it doesn't count as blocked. */
    @Test fun deniedWithRationaleCanStillAsk() {
        assertFalse(single.isBlocked(denied = true) { true })
    }

    /** As long as one permission in the group can still be asked, the system dialog is still shown. */
    @Test fun anyPermissionThatCanStillBeAskedUnblocks() {
        assertFalse(pair.isBlocked(denied = true) { it == "b" })
        assertTrue(pair.isBlocked(denied = true) { false })
    }
}
