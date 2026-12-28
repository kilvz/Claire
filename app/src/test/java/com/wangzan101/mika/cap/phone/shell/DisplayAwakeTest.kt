package com.wangzan101.mika.cap.phone.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A virtual display in its own group never sleeps: while the display exists, report user activity for it on schedule, and stop once it is released; if reporting fails, stop trying altogether;
 * only the per-display reporting API is accepted, not the old one that reports to the default group (the user's main display).
 */
class DisplayAwakeTest {
    private val ownGroup = 1 shl 11

    /** Records the registered periodic tasks so the test can fire them manually. */
    private class Timer {
        val tasks = mutableListOf<Runnable>()
        val cancelled = mutableSetOf<Runnable>()
        fun repeat(r: Runnable): () -> Unit { tasks += r; return { cancelled += r } }
        fun tick() = tasks.toList().forEach { if (it !in cancelled) it.run() }
        val live get() = tasks.count { it !in cancelled }
    }

    @Test fun pokesEachDisplayUntilItIsReleased() {
        val timer = Timer()
        val poked = mutableListOf<Int>()
        val awake = DisplayAwake({ poked += it; true }, timer::repeat)
        awake.start(5)
        awake.start(7)
        timer.tick()
        timer.tick()
        assertEquals(listOf(5, 7, 5, 7), poked)
        awake.stop(5)
        poked.clear()
        timer.tick()
        assertEquals(listOf(7), poked)
        awake.stopAll()
        assertEquals(0, timer.live)
    }

    @Test fun startingTheSameDisplayAgainKeepsOnlyOneTimer() {
        val timer = Timer()
        val awake = DisplayAwake({ true }, timer::repeat)
        awake.start(5)
        awake.start(5)
        assertEquals(1, timer.live)
        awake.stop(5)
        assertEquals(0, timer.live)
    }

    @Test fun givesUpEverywhereOnceThePowerCallIsUnavailable() {
        val timer = Timer()
        var calls = 0
        val awake = DisplayAwake({ calls++; false }, timer::repeat)
        awake.start(5)
        awake.start(7)
        timer.tick()
        assertEquals(0, timer.live)
        // Displays created afterwards are no longer registered
        awake.start(9)
        assertEquals(0, timer.live)
        assertEquals(1, calls)
    }

    /** When the main screen is off (locked), Claire's own group is put to sleep together: wake only that group by display id, leaving the main screen and other screens untouched. */
    private class Wakes(var mainOn: Boolean = false, val available: Boolean = true) {
        var clock = 1_000L
        val woke = mutableListOf<Int>()
        val paused = mutableListOf<Long>()
        fun awake(timer: Timer) = DisplayAwake({ true }, timer::repeat,
            wake = { if (available) { woke += it; true } else false },
            mainOn = { mainOn }, now = { clock }, pause = { paused += it; clock += it })
    }

    @Test fun beforeUseWakesOnlyOurVirtualDisplayWhileMainScreenIsOff() {
        val timer = Timer()
        val w = Wakes(mainOn = false)
        val awake = w.awake(timer)
        awake.start(5)
        timer.tick() // keep-alive round: main screen is off, wake this group
        assertEquals(listOf(5), w.woke)
        w.woke.clear()
        awake.beforeUse(0) // main screen
        awake.beforeUse(9) // a screen not kept alive here
        assertEquals(emptyList<Int>(), w.woke)
        awake.beforeUse(5)
        assertEquals(emptyList<Int>(), w.woke) // keep-alive round just woke it, so don't repeat
    }

    @Test fun firstUseAfterMainScreenGoesOffWakesAndWaitsOnce() {
        val timer = Timer()
        val w = Wakes(mainOn = true)
        val awake = w.awake(timer)
        awake.start(5)
        awake.beforeUse(5)
        assertEquals(emptyList<Int>(), w.woke) // main screen is on: do nothing
        w.mainOn = false
        awake.beforeUse(5)
        assertEquals(listOf(5), w.woke)
        assertEquals(listOf(DisplayAwake.SETTLE_MS), w.paused)
        awake.beforeUse(5)
        assertEquals(listOf(5), w.woke)
        assertEquals(1, w.paused.size)
        // main screen was on and then off: first time again
        w.mainOn = true
        awake.beforeUse(5)
        w.mainOn = false
        awake.beforeUse(5)
        assertEquals(listOf(5, 5), w.woke)
    }

    @Test fun keepAliveTickWakesTheGroupWhileMainScreenIsOff() {
        val timer = Timer()
        val w = Wakes(mainOn = true)
        val awake = w.awake(timer)
        awake.start(5)
        assertEquals(emptyList<Int>(), w.woke)
        w.mainOn = false
        timer.tick()
        assertEquals(listOf(5), w.woke)
        // Used just 100 ms after wake: only wait out the remainder
        w.clock += 100
        awake.beforeUse(5)
        assertEquals(listOf(DisplayAwake.SETTLE_MS - 100), w.paused)
    }

    @Test fun withoutPerDisplayWakeNothingElseHappens() {
        val timer = Timer()
        val w = Wakes(mainOn = false, available = false)
        val awake = w.awake(timer)
        awake.start(5)
        timer.tick()
        awake.beforeUse(5)
        assertEquals(emptyList<Long>(), w.paused)
        assertEquals(1, timer.live) // keep-alive works as usual
    }

    @Test fun onlyDisplaysInTheirOwnGroupAreKeptAwake() {
        assertTrue(DisplayAwake.needed(ownGroup or 1, ownGroup, groupId = 3))
        // Cannot read which group it is in: go by the flag from creation time
        assertTrue(DisplayAwake.needed(ownGroup, ownGroup, groupId = null))
        // No group of its own (fell back to an untrusted display) or actually landed in the default group: reporting would keep the user's main display awake
        assertFalse(DisplayAwake.needed(1, ownGroup, groupId = null))
        assertFalse(DisplayAwake.needed(ownGroup, ownGroup, groupId = 0))
    }

    @Suppress("unused", "UNUSED_PARAMETER")
    private class OldPower { fun userActivity(time: Long, event: Int, flags: Int) {} }

    @Suppress("unused", "UNUSED_PARAMETER")
    private class NewPower {
        fun userActivity(time: Long, event: Int, flags: Int) {}
        fun userActivity(displayId: Int, time: Long, event: Int, flags: Int) {}
    }

    @Test fun picksOnlyThePerDisplayUserActivity() {
        assertNull(DisplayAwake.userActivityMethod(OldPower::class.java))
        val m = DisplayAwake.userActivityMethod(NewPower::class.java)
        assertNotNull(m)
        m!!
        assertEquals(4, m.parameterCount)
        assertEquals(Int::class.javaPrimitiveType, m.parameterTypes[0])
    }
}
