package com.wangzan101.mika.settings

import com.wangzan101.mika.core.agent.SpeedFlags
import org.junit.Assert.assertEquals
import org.junit.Test

class FeatureFlagsSpeedTest {
    @Test fun freshInstallHasExperimentsOff() {
        assertEquals(SpeedFlags.OFF, FeatureFlags(FeatureFlagsCapsuleTest.MemoryPrefs()).speedFlags())
    }

    /** Promoted switches stored by old installs are skipped on read; the still-experimental one reads back as before and stays editable. */
    @Test fun storedPromotedSwitchesAreSkippedAndDeepLinksStayAsTheyWere() {
        val prefs = FeatureFlagsCapsuleTest.MemoryPrefs()
        prefs.edit().putString("speed_flags", "deepLinks,inlineScreen,replay=off").commit()
        val flags = FeatureFlags(prefs)
        assertEquals(SpeedFlags(deepLinks = true), flags.speedFlags())
        flags.setSpeed(SpeedFlags.OFF)
        assertEquals(SpeedFlags.OFF, FeatureFlags(prefs).speedFlags())
    }
}
