package com.wangzan101.mika.calls

import com.wangzan101.mika.settings.FeatureFlagsCapsuleTest.MemoryPrefs
import org.junit.Assert.assertEquals
import org.junit.Test

/** The AI max call duration is fixed by Claire and not exposed: whatever was stored before, reading it always returns the default 600 seconds. */
class CallSettingsDurationTest {
    @Test fun durationIsAlwaysTheDefault() {
        for (stored in listOf(0, 5, 120, 9_999)) {
            val prefs = MemoryPrefs()
            prefs.edit().putInt("max_seconds", stored).commit()
            assertEquals(CallPolicy.DEFAULT_SECONDS, CallSettings(prefs).state.value.maxCallSeconds)
        }
    }

    /** An audio check reporting a problem is recorded and cleared when the connection method changes; it reads back the same after reloading. */
    @Test fun audioCheckFailureSurvivesReloadUntilCleared() {
        val prefs = MemoryPrefs()
        val settings = CallSettings(prefs)
        settings.save(settings.state.value.copy(audioCheckFailed = true))
        assertEquals(true, CallSettings(prefs).state.value.audioCheckFailed)
        settings.save(settings.state.value.copy(audioMode = CallAudioMode.REDIRECT, audioCheckFailed = false))
        assertEquals(false, CallSettings(prefs).state.value.audioCheckFailed)
    }
}
