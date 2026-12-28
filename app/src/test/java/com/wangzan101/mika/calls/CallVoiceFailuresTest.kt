package com.wangzan101.mika.calls

import com.wangzan101.mika.voice.model.VoiceErrorCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * Where the "model unavailable" class of failure (in-app calling shows "The selected voice model is unavailable, please choose another model") lands at the two read points of AI calling:
 * both the reason in the call log and the "Test connection" result on the call method page must point to the voice model, not fall into the generic "Check call configuration" / "Unable to connect" messages.
 */
class CallVoiceFailuresTest {
    @Test fun modelUnavailablePointsAtTheVoiceModel() {
        assertEquals(CallMsg.VOICE_CONFIG_UNAVAILABLE_MODEL(), voiceStopReason(RealtimeException.Kind.MODEL_UNAVAILABLE))
        assertEquals(CallMsg.VOICE_CONFIG_UNAVAILABLE_MODEL(), voiceStopReason(VoiceErrorCategory.UNSUPPORTED))
        assertEquals(CallMsg.VOICE_CONFIG_UNAVAILABLE_MODEL(), voiceTestFailure(RealtimeException.Kind.MODEL_UNAVAILABLE))
        assertEquals(CallMsg.VOICE_CONFIG_UNAVAILABLE_MODEL(), voiceTestFailure(VoiceErrorCategory.UNSUPPORTED))
    }

    @Test fun onlyModelUnavailablePointsAtTheVoiceModel() {
        (RealtimeException.Kind.entries - RealtimeException.Kind.MODEL_UNAVAILABLE).forEach {
            assertNotEquals(CallMsg.VOICE_CONFIG_UNAVAILABLE_MODEL(), voiceStopReason(it))
            assertNotEquals(CallMsg.VOICE_CONFIG_UNAVAILABLE_MODEL(), voiceTestFailure(it))
        }
        (VoiceErrorCategory.entries - VoiceErrorCategory.UNSUPPORTED).forEach {
            assertNotEquals(CallMsg.VOICE_CONFIG_UNAVAILABLE_MODEL(), voiceStopReason(it))
            assertNotEquals(CallMsg.VOICE_CONFIG_UNAVAILABLE_MODEL(), voiceTestFailure(it))
        }
    }

    @Test fun otherFailuresKeepTheirReasons() {
        assertEquals(CallMsg.VOICE_AUTH_REJECTED(), voiceStopReason(RealtimeException.Kind.AUTH))
        assertEquals(CallMsg.VOICE_QUOTA_REACHED(), voiceStopReason(RealtimeException.Kind.RATE_LIMITED))
        assertEquals(CallMsg.VOICE_CONNECTION_UNAVAILABLE(), voiceStopReason(RealtimeException.Kind.TIMEOUT))
        assertEquals(CallMsg.VOICE_BACKPRESSURE(), voiceStopReason(RealtimeException.Kind.BACKPRESSURE))
        assertEquals(CallMsg.VOICE_SERVICE_STOPPED(), voiceStopReason(RealtimeException.Kind.PROVIDER))
        assertEquals(CallMsg.VOICE_AUTH_REJECTED(), voiceStopReason(VoiceErrorCategory.AUTH_FAILED))
        assertEquals(CallMsg.VOICE_CONNECTION_UNAVAILABLE(), voiceStopReason(VoiceErrorCategory.NETWORK))
        assertEquals(CallMsg.VOICE_SERVICE_STOPPED(), voiceStopReason(VoiceErrorCategory.PROTOCOL_ERROR))

        assertEquals(CallMsg.VOICE_AUTH_INVALID(), voiceTestFailure(RealtimeException.Kind.AUTH))
        assertEquals(CallMsg.VOICE_RATE_LIMITED(), voiceTestFailure(VoiceErrorCategory.RATE_LIMITED))
        assertEquals(CallMsg.VOICE_TIMEOUT(), voiceTestFailure(RealtimeException.Kind.TIMEOUT))
        assertEquals(CallMsg.VOICE_CONNECT_FAILED(), voiceTestFailure(RealtimeException.Kind.PROVIDER))
        assertEquals(CallMsg.VOICE_CONNECT_FAILED(), voiceTestFailure(VoiceErrorCategory.NETWORK))
    }
}
