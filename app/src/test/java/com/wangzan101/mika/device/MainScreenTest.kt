package com.wangzan101.mika.device

import android.view.Display
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whether the main screen is on is determined by the main screen's own state; only fall back to "any display group awake" when that state can't be read. */
class MainScreenTest {
    @Test fun mainDisplayOffWinsOverAnotherAwakeGroup() {
        // The virtual/secondary display group is awake: isInteractive is true, while the main screen is actually off (including always-on display)
        for (state in listOf(Display.STATE_OFF, Display.STATE_DOZE, Display.STATE_DOZE_SUSPEND)) {
            assertFalse("state $state", MainScreen.isOn(state) { true })
        }
    }

    @Test fun mainDisplayOnStatesCountAsOn() {
        for (state in listOf(Display.STATE_ON, Display.STATE_VR, Display.STATE_ON_SUSPEND)) {
            assertTrue("state $state", MainScreen.isOn(state) { false })
        }
    }

    @Test fun unreadableStateFallsBackToInteractive() {
        for (state in listOf(null, Display.STATE_UNKNOWN)) {
            assertTrue(MainScreen.isOn(state) { true })
            assertFalse(MainScreen.isOn(state) { false })
        }
    }

    @Test fun interactiveIsOnlyReadWhenNeeded() {
        var reads = 0
        MainScreen.isOn(Display.STATE_ON) { reads++; false }
        MainScreen.isOn(Display.STATE_OFF) { reads++; true }
        assertEquals(0, reads)
    }
}
