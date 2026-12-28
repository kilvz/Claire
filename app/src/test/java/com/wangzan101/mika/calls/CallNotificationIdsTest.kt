package com.wangzan101.mika.calls

import org.junit.Assert.assertEquals
import org.junit.Test

class CallNotificationIdsTest {
    /** Notifications sharing an id: the later one replaces the earlier one; the several notifications present during a call each use their own id. */
    @Test fun standbyAndOwnerAskUseTheirOwnIds() {
        val ids = mapOf(
            "CallStandbyService" to CallStandbyService.NOTIFICATION_ID,
            "OwnerAskNotifier" to OwnerAskNotifier.NOTIFICATION_ID,
        )
        assertEquals(ids.toString(), ids.size, ids.values.toSet().size)
    }
}
