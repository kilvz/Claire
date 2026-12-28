package com.wangzan101.mika.skydive

import com.wangzan101.mika.cap.phone.skydive.applySkydiveMicState
import com.wangzan101.mika.cap.phone.skydive.prepareSkydiveMicForOpen
import com.wangzan101.mika.skydive.SkydiveController.Phase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Skydive real-time control: microphone permission and underlying capture state switching:
 * Without permission, connecting must never start AudioRecord early; after connecting, granting mic permission starts capture and unmutes at the same time; with existing permission, listening begins on page entry as before; the task side stays off when there is no mic.
 */
class SkydiveMicPermissionTest {
    private class FakeAdm {
        val calls = mutableListOf<String>()
        var recordEnabled = false
        var muted = true

        fun setRecord(on: Boolean) {
            recordEnabled = on
            calls += "record=$on"
        }

        fun setMute(mute: Boolean) {
            muted = mute
            calls += "mute=$mute"
        }
    }

    @Test fun connectWithoutPermissionNeverEnablesAudioRecordUntilGranted() {
        val adm = FakeAdm()
        val connectMic = skydiveMicForConnect(recordAudioGranted = false)
        assertFalse(connectMic)

        // Stay muted and keep underlying capture off both before and after connecting
        prepareSkydiveMicForOpen(connectMic, adm::setRecord, adm::setMute)
        assertEquals(listOf("mute=true", "record=false"), adm.calls)
        assertFalse(adm.recordEnabled)
        assertTrue(adm.muted)

        adm.calls.clear()
        applySkydiveMicState(connectMic, adm::setRecord, adm::setMute)
        assertEquals(listOf("mute=true", "record=false"), adm.calls)

        // User grants permission and turns mic on in Live phase: start underlying AudioRecord first, then unmute
        adm.calls.clear()
        val afterGrant = skydiveMicAfterToggle(requested = true, phase = Phase.Live, recordAudioGranted = true)
        assertEquals(true, afterGrant)
        applySkydiveMicState(afterGrant!!, adm::setRecord, adm::setMute)
        assertEquals(listOf("record=true", "mute=false"), adm.calls)
        assertTrue(adm.recordEnabled)
        assertFalse(adm.muted)

        // Turn mic off: mute first, then stop underlying capture
        adm.calls.clear()
        val afterOff = skydiveMicAfterToggle(requested = false, phase = Phase.Live, recordAudioGranted = true)
        assertEquals(false, afterOff)
        applySkydiveMicState(afterOff!!, adm::setRecord, adm::setMute)
        assertEquals(listOf("mute=true", "record=false"), adm.calls)
        assertFalse(adm.recordEnabled)
        assertTrue(adm.muted)
    }

    @Test fun connectWithPermissionEnablesCaptureAtOpenAndUnmutesWhenLive() {
        val adm = FakeAdm()
        val connectMic = skydiveMicForConnect(recordAudioGranted = true)
        assertTrue(connectMic)

        // Keep muted while connecting so AudioRecord can be initialized
        prepareSkydiveMicForOpen(connectMic, adm::setRecord, adm::setMute)
        assertEquals(listOf("mute=true", "record=true"), adm.calls)
        assertTrue(adm.recordEnabled)
        assertTrue(adm.muted)

        // Unmute immediately after connecting to listen for speech
        adm.calls.clear()
        applySkydiveMicState(connectMic, adm::setRecord, adm::setMute)
        assertEquals(listOf("record=true", "mute=false"), adm.calls)
        assertTrue(adm.recordEnabled)
        assertFalse(adm.muted)
    }

    @Test fun toggleOnRequiresLivePhaseAndGrantedPermissionWhileOffAlwaysApplies() {
        assertNull(skydiveMicAfterToggle(requested = true, phase = Phase.Live, recordAudioGranted = false))
        for (phase in Phase.entries.filter { it != Phase.Live }) {
            assertNull("phase=$phase", skydiveMicAfterToggle(requested = true, phase = phase, recordAudioGranted = true))
            assertEquals("phase=$phase", false, skydiveMicAfterToggle(requested = false, phase = phase, recordAudioGranted = false))
        }
    }

    @Test fun taskModeOpenKeepsAudioRecordDisabledAndMuted() {
        val adm = FakeAdm()
        adm.recordEnabled = true
        adm.muted = false
        prepareSkydiveMicForOpen(recordEnabled = false, adm::setRecord, adm::setMute)
        assertEquals(listOf("mute=true", "record=false"), adm.calls)
        assertFalse(adm.recordEnabled)
        assertTrue(adm.muted)
    }
}
