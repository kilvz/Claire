package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.ui.components.FocusTargetHost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Allocation, deduplicated consumption, and reset of the in-page focus request state machine. */
class SettingsFocusTest {
    @Test
    fun requestAssignsIncreasingNoncesEvenForSameId() {
        val host = FocusTargetHost()
        assertNull(host.current)
        host.request("step_limit")
        val first = host.current!!
        assertEquals("step_limit", first.id)

        host.request("step_limit")
        val second = host.current!!
        assertEquals("step_limit", second.id)
        assertNotEquals(first.nonce, second.nonce)
    }

    @Test
    fun consumeClearsOnlyMatchingTargetAndClearResetsCurrent() {
        val host = FocusTargetHost()
        host.request("step_limit")
        val stale = host.current!!
        host.request("token_budget")
        val latest = host.current!!

        host.consume(stale)
        assertEquals(latest, host.current)

        host.consume(latest)
        assertNull(host.current)

        host.request("proxy")
        host.clear()
        assertNull(host.current)
    }
}
