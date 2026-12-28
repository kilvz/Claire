package com.wangzan101.mika.cap.phone.shell

import android.view.Display
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** If there is a wake call with a display id, only wake the group that display belongs to; if the method is missing or the call fails, return false, and never fall back to the global wake without a display id. */
class DisplayWakeTest {
    /** IPowerManager on Android 16+: wake with a display id. */
    class Power16 {
        val calls = mutableListOf<List<Any?>>()
        val globalCalls = mutableListOf<Long>()
        fun wakeUp(time: Long, reason: Int, details: String?, opPackageName: String?) { globalCalls += time }
        fun wakeUpWithDisplayId(time: Long, reason: Int, details: String?, opPackageName: String?, displayId: Int) {
            calls += listOf(time, reason, details, opPackageName, displayId)
        }
    }

    /** Android 13–15: only wake without a display id (lights up the main display only). */
    class Power15 {
        val globalCalls = mutableListOf<Long>()
        fun wakeUp(time: Long, reason: Int, details: String?, opPackageName: String?) { globalCalls += time }
    }

    /** Vendor changed the signature (display id first): not recognized. */
    class PowerVendor {
        fun wakeUpWithDisplayId(displayId: Int, time: Long, reason: Int, details: String?, opPackageName: String?) {}
    }

    class Broken {
        fun wakeUpWithDisplayId(time: Long, reason: Int, details: String?, opPackageName: String?, displayId: Int) {
            throw SecurityException("no DEVICE_POWER")
        }
    }

    @Test fun wakesOnlyTheGivenDisplay() {
        val power = Power16()
        val method = DisplayWake.method(Power16::class.java)
        assertNotNull(method)
        assertTrue(DisplayWake.wake(power, method, "com.android.shell", 42L, 7))
        assertTrue(DisplayWake.wake(power, method, "com.android.shell", 43L, Display.DEFAULT_DISPLAY))
        assertEquals(listOf(
            listOf<Any?>(42L, DisplayWake.WAKE_REASON_APPLICATION, "mika:wake", "com.android.shell", 7),
            listOf<Any?>(43L, DisplayWake.WAKE_REASON_APPLICATION, "mika:wake", "com.android.shell", Display.DEFAULT_DISPLAY),
        ), power.calls)
        assertTrue(power.globalCalls.isEmpty())
    }

    @Test fun missingOrChangedMethodNeverFallsBackToGlobalWake() {
        assertNull(DisplayWake.method(Power15::class.java))
        assertNull(DisplayWake.method(PowerVendor::class.java))
        val old = Power15()
        assertFalse(DisplayWake.wake(old, DisplayWake.method(Power15::class.java), "com.android.shell", 1L, 7))
        assertTrue(old.globalCalls.isEmpty())
        assertFalse(DisplayWake.wake(null, DisplayWake.method(Power16::class.java), "com.android.shell", 1L, 7))
    }

    @Test fun failedCallReturnsFalse() {
        assertFalse(DisplayWake.wake(Broken(), DisplayWake.method(Broken::class.java), "com.android.shell", 1L, 7))
    }

    // A wake with a display ID that reports no error but leaves the main screen off (the vendor path isn't wired up): fall back to the legacy global wake, so the screen can't stay black and block unlocking
    @Test fun perDisplayWakeThatLeavesTheMainScreenOffFallsBackToLegacy() {
        var legacy = 0
        var slept = 0L
        assertTrue(DisplayWake.wakeMain({ true }, { false }, { legacy++; true }, { slept += it }, settleMs = 100, pollMs = 50))
        assertEquals(1, legacy)
        assertEquals(100L, slept)
    }

    @Test fun perDisplayWakeThatLitTheMainScreenSkipsLegacy() {
        var legacy = 0
        var checks = 0
        assertTrue(DisplayWake.wakeMain({ true }, { ++checks >= 2 }, { legacy++; true }, {}, settleMs = 100, pollMs = 50))
        assertEquals(0, legacy)
    }

    @Test fun missingPerDisplayWakeGoesStraightToLegacy() {
        var legacy = 0
        var slept = 0L
        assertFalse(DisplayWake.wakeMain({ false }, { false }, { legacy++; false }, { slept += it }))
        assertEquals(1, legacy)
        assertEquals(0L, slept)
    }
}
