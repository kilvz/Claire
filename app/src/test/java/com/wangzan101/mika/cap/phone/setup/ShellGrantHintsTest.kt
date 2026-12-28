package com.wangzan101.mika.cap.phone.setup

import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.DeviceProfile
import org.junit.Assert.assertEquals
import org.junit.Test

class ShellGrantHintsTest {
    /** Picks the named toggle hint by manufacturer or brand (case-insensitive); unrecognized or unreadable ones fall back to the generic hint. */
    @Test
    fun picksTheVendorHintByManufacturerOrBrandAndFallsBackToGeneric() {
        assertEquals(R.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("OnePlus", "OnePlus")))
        assertEquals(R.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("OPPO", "OPPO")))
        assertEquals(R.string.rec_hint_oplus, ShellGrantHints.hintFor(DeviceProfile.family("realme", "realme")))
        assertEquals(R.string.rec_hint_xiaomi, ShellGrantHints.hintFor(DeviceProfile.family("Xiaomi", "Redmi")))
        assertEquals(R.string.rec_hint_xiaomi, ShellGrantHints.hintFor(DeviceProfile.family("unknown", "POCO")))
        assertEquals(R.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family("Google", "google")))
        assertEquals(R.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family(null, null)))
        // Official emulators count as Google by profile
        assertEquals(R.string.rec_hint_generic, ShellGrantHints.hintFor(DeviceProfile.family("Xiaomi", "Xiaomi", "sdk_gphone64_arm64")))
    }
}
