package com.wangzan101.mika.device

import org.junit.Assert.assertEquals
import org.junit.Test

class HomeAppsTest {
    /** The packages handling HOME aren't queried once and reused for the life of the process: once the interval has passed, they're queried again on next use, so a launcher installed in the meantime is recognized. */
    @Test fun handlersAreReloadedAfterTheInterval() {
        var now = 1_000L
        var installed = setOf("launcher.a")
        var loads = 0
        val cache = Refreshing<Set<String>>(ttlMs = 60_000L) { now }
        val read = { cache.get { loads++; installed } }

        assertEquals(setOf("launcher.a"), read())
        installed = setOf("launcher.a", "launcher.b")
        now += 59_999
        assertEquals(setOf("launcher.a"), read())
        assertEquals(1, loads)
        now += 1
        assertEquals(setOf("launcher.a", "launcher.b"), read())
        assertEquals(2, loads)
    }
}
