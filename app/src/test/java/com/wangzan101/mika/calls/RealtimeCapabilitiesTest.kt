package com.wangzan101.mika.calls

import com.wangzan101.mika.voice.model.RealtimeProtocol
import com.wangzan101.mika.voice.cascade.CascadeVoiceSession
import com.wangzan101.mika.voice.model.VoiceAdapterRegistry
import com.wangzan101.mika.voice.vendors.GeminiLiveRealtimeClient
import com.wangzan101.mika.voice.vendors.GeminiLiveSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a session can do is declared by the session itself; what the caller asks the connection implementation before connecting is the same set the session reports after connecting. */
class RealtimeCapabilitiesTest {
    private fun dialogue(protocol: RealtimeProtocol) =
        RealtimeDialogueSession(RealtimeSessionConfig(protocol = protocol), closeTimeoutMs = 100)

    @Test fun whatAProviderDeclaresBeforeConnectingIsWhatItsSessionDeclares() {
        for (protocol in listOf(RealtimeProtocol.VolcDuplex, RealtimeProtocol.OpenAiRealtime)) {
            assertEquals(ProfileRealtimeProvider().capabilities(CallVoiceProfile(protocol = protocol)), dialogue(protocol).capabilities)
        }
        val gemini = CallVoiceProfile(protocol = RealtimeProtocol.GeminiLive)
        assertEquals(GeminiLiveRealtimeClient().capabilities(gemini), GeminiLiveSession("model", "Kore", "", emptyList()).capabilities)
    }

    @Test fun eachKindOfSessionDeclaresOnlyTheInputsItReallyHas() {
        // Protocols that accept a system text item: both cue and context are accepted
        assertEquals(RealtimeCapabilities(cue = true, context = true, verbatimSpeech = true), dialogue(RealtimeProtocol.OpenAiRealtime).capabilities)
        // Only verbatim text input
        assertEquals(RealtimeCapabilities(verbatimSpeech = true), dialogue(RealtimeProtocol.VolcDuplex).capabilities)
        // Text can only be treated as user speech: the cue goes through it and the model replies in its own words; no verbatim or context input
        assertEquals(RealtimeCapabilities(cue = true), GeminiLiveSession("model", "Kore", "", emptyList()).capabilities)
        // Standard call: the cue is recorded in the thinking model's history, which replies with one turn
        assertTrue(CascadeVoiceSession.CAPABILITIES.cue)
        assertFalse(CascadeVoiceSession.CAPABILITIES.context)
    }

    @Test fun aSessionRefusesAnInputItDidNotDeclare() {
        // A session that never connected can send nothing; this only pins down that an undeclared input is not decided by protocol name: the default implementation rejects everything
        val bare = object : CallRealtimeSession {
            override val events = kotlinx.coroutines.flow.emptyFlow<RealtimeEvent>()
            override fun sendPcm16(bytes: ByteArray, byteCount: Int) = false
            override fun sendGreeting(text: String) = false
            override fun setMuted(muted: Boolean) = false
            override fun close() {}
        }
        assertEquals(RealtimeCapabilities(), bare.capabilities)
        assertFalse(bare.sendCue("x"))
        assertFalse(bare.sendContext("x"))
    }

    @Test fun theRegistryHandsOutAConnectionForEveryProtocol() {
        val registry = VoiceAdapterRegistry()
        assertTrue(registry.realtimeProvider(RealtimeProtocol.VolcDuplex) is ProfileRealtimeProvider)
        assertTrue(registry.realtimeProvider(RealtimeProtocol.OpenAiRealtime) is ProfileRealtimeProvider)
        assertTrue(registry.realtimeProvider(RealtimeProtocol.GeminiLive) is GeminiLiveRealtimeClient)
    }
}
