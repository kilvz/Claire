package com.wangzan101.mika.calls

import com.wangzan101.mika.R
import com.wangzan101.mika.core.device.DeviceProfile
import com.wangzan101.mika.core.device.VendorFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CallAudioConflictsTest {
    private fun record(report: CallAudioReport? = null, failed: Boolean = false) = CallRecord(
        "id", "10086", CallDirection.OUTGOING, 0L, 1L, "通话已结束", emptyList(), audioReport = report, audioFailed = failed,
    )
    private fun report(speech: Long = 0L, received: Long = 0L, pipe: Long = 0L, device: Long? = null) =
        CallAudioReport(speech, 0L, CallAudioReport.Turn.NONE, received, pipe, device)

    @Test
    fun vendorHintFollowsTheDeviceProfileFamily() {
        val xiaomi = R.string.calls_audio_conflict_hint_xiaomi
        assertEquals(xiaomi, CallAudioConflicts.vendorHint(DeviceProfile.family("Xiaomi", "Redmi")))
        assertEquals(xiaomi, CallAudioConflicts.vendorHint(DeviceProfile.family("unknown", "POCO")))
        assertEquals(null, CallAudioConflicts.vendorHint(DeviceProfile.family("HONOR", "HONOR")))
        assertEquals(null, CallAudioConflicts.vendorHint(DeviceProfile.family(null, null)))
        // The official emulator is treated as Google by profile, so it isn't mistaken for Xiaomi by the brand field
        assertEquals(null, CallAudioConflicts.vendorHint(DeviceProfile.family("Xiaomi", "Xiaomi", "sdk_gphone64_arm64")))
        // Families without a specific message only get the generic hint
        VendorFamily.entries.filter { it != VendorFamily.Xiaomi }.forEach { assertEquals(null, CallAudioConflicts.vendorHint(it)) }
    }

    @Test
    fun oneWayCallsAreFlaggedWhicheverDirectionIsMissing() {
        // The audio bridge dropped mid-call
        assertTrue(CallAudioConflicts.oneWay(record(failed = true)))
        // Claire spoke, but never heard the other side once
        assertTrue(CallAudioConflicts.oneWay(record(report(speech = 0L, received = 4_000L, pipe = 4_000L, device = 4_000L))))
        // Claire's audio was written out, but the call received not a single byte
        assertTrue(CallAudioConflicts.oneWay(record(report(speech = 2L, received = 4_000L, pipe = 4_000L, device = 0L))))
    }

    @Test
    fun twoWayCallsAndCallsWithoutAudioAreNotFlagged() {
        assertFalse(CallAudioConflicts.oneWay(record(report(speech = 3L, received = 4_000L, pipe = 4_000L, device = 4_000L))))
        assertFalse(CallAudioConflicts.oneWay(record()))
        assertFalse(CallAudioConflicts.oneWay(record(report(speech = 1L, device = null))))
    }
}
