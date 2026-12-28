package com.wangzan101.mika.diag

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StartupTimerTest {
    /** Manually advanced clock: each step's duration and the total duration are exact values; the slowest steps are ranked by duration, and the step that failed is recorded too. */
    @Test fun recordsEachStepAndPicksTheSlowest() {
        var nanos = 0L
        fun pass(ms: Long) { nanos += ms * 1_000_000 }
        val t = StartupTimer { nanos }
        t.step("a") { pass(10) }
        assertEquals(7, t.step("b") { pass(120); 7 })
        runCatching { t.step("c") { pass(40); error("boom") } }
        pass(5)
        val r = t.finish(sinceProcessStartMs = 400)
        assertEquals(175L, r.onCreateMs)
        assertEquals(listOf("a" to 10L, "b" to 120L, "c" to 40L), r.steps.map { it.name to it.ms })
        assertEquals(listOf("b", "c"), r.slowest(2).map { it.name })
        assertTrue(r.summary(), r.summary().contains("onCreate 175 ms") && r.summary().contains("b 120 ms"))
    }
}
