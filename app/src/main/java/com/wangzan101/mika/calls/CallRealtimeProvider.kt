package com.wangzan101.mika.calls

import com.wangzan101.mika.core.frontdesk.DeskPersona
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonObject

interface CallRealtimeSession : AutoCloseable {
    val events: Flow<RealtimeEvent>
    /** What this session can do; callers read it instead of checking the protocol name again. */
    val capabilities: RealtimeCapabilities get() = RealtimeCapabilities()
    val playbackTruncation: CallPlaybackTruncation? get() = null
    val inputSampleRate: Int get() = RealtimeAudioFormat.INPUT_SAMPLE_RATE
    val outputSampleRate: Int get() = RealtimeAudioFormat.OUTPUT_SAMPLE_RATE
    /** Pending playback audio limit; 20 seconds is enough for protocols that generate in real time, loosen it for those generating faster than real time. */
    val playbackBufferBytes: Int get() = CallPlaybackQueue.MAX_PENDING_BYTES
    val inputChunkBytes: Int get() = RealtimeAudioFormat.INPUT_CHUNK_BYTES
    fun sendPcm16(bytes: ByteArray, byteCount: Int = bytes.size): Boolean
    fun sendGreeting(text: String): Boolean
    fun setMuted(muted: Boolean): Boolean
    fun sendToolResult(callId: String, result: JsonObject): Boolean = false
    /** True when the provider has explicitly cancelled this call and a result must be dropped. */
    fun isToolCallCancelled(callId: String): Boolean = false
    /**
     * A message arrived from a backend task: speak it after the current sentence finishes and when the user is not
     * speaking, without interrupting; returns false when it cannot be spoken now (the caller takes another route).
     * An accepted message is always [ended] exactly once at the end: true when fully spoken; false when interrupted or
     * the call ended before it got a turn.
     */
    fun sendNotice(text: String, ended: (spoken: Boolean) -> Unit = {}): Boolean = false
    /**
     * A cue handed to the model (not what the other party said, and not read out verbatim): the model reads it and continues in its own words. Queueing and [ended] conventions are the same as [sendNotice].
     * Returns false when the protocol has no text input that lets the model continue speaking ([RealtimeCapabilities.cue] is false); callers take another route.
     */
    fun sendCue(text: String, ended: (spoken: Boolean) -> Unit = {}): Boolean = false

    /** A hint given to the model as background only: added to the context without making it speak; returns false when the protocol has no such input ([RealtimeCapabilities.context] is false). */
    fun sendContext(text: String): Boolean = false

    /** Whether the session wants the player to report real playback progress ([playbackPending]); protocols that generate in real time and don't estimate playback progress don't need it. */
    val tracksPlayback: Boolean get() = false

    /** Player report: audio sent since the last clear still has [ms] milliseconds not actually played out (queued in the bridge queue, pipe or playback track). */
    fun playbackPending(ms: Long) {}

    /** The next sentence to be spoken can be prepared in advance (synthesized ahead so there's no wait when speaking); does nothing for protocols that generate audio themselves. */
    fun prepareSpeech(text: String) {}

    /** Text the user typed, treated as one utterance and answered; returns false when unsupported. */
    fun sendUserText(text: String): Boolean = false
    override fun close()

    /** After [close], waits until the connection has really finished closing (confirmed by the peer, or cut off when it doesn't come); sessions without a closing process return immediately. */
    suspend fun awaitClosed() {}
}

interface CallRealtimeProvider {
    /** What a session connected with [profile] can do; read here what must be known before connecting (the prompt is written from it), consistent with what the session declares after connecting. */
    fun capabilities(profile: CallVoiceProfile): RealtimeCapabilities = RealtimeCapabilities()

    /** Local validation only: invalid config must fail before an outgoing carrier call is placed. */
    fun validate(profile: CallVoiceProfile, systemPrompt: String, enablePhoneDtmf: Boolean = false) {}

    suspend fun connect(
        profile: CallVoiceProfile,
        credentials: RealtimeCredentials,
        systemPrompt: String,
        enablePhoneDtmf: Boolean = false,
        /** Language used for the phone tool description, the same as [systemPrompt]; null means Chinese. */
        languageTag: String? = null,
        /**
         * In-app voice call: the model acts as the front desk, with the front desk's user tools, and the front desk instructions use this persona; in this case [systemPrompt] only carries the opening task board.
         * null means other uses (carrier calls, assigning tasks, connection tests).
         */
        desk: DeskPersona? = null,
    ): CallRealtimeSession
}

/** Connection implementation for realtime conversation event protocols (Volcano duplex, OpenAI Realtime and compatible services): picks the dialect from the protocol in the profile. */
class ProfileRealtimeProvider : CallRealtimeProvider {
    private fun config(profile: CallVoiceProfile, systemPrompt: String, enablePhoneDtmf: Boolean, languageTag: String? = null,
                       desk: DeskPersona? = null): RealtimeSessionConfig {
        return RealtimeSessionConfig(systemPrompt = systemPrompt, speaker = profile.speaker, model = profile.model, enablePhoneDtmf = enablePhoneDtmf,
            agentTools = desk != null, protocol = profile.protocol, deskPersona = desk ?: DeskPersona(), languageTag = languageTag)
    }

    override fun capabilities(profile: CallVoiceProfile): RealtimeCapabilities = RealtimeDialect.family(profile.protocol).capabilities

    override fun validate(profile: CallVoiceProfile, systemPrompt: String, enablePhoneDtmf: Boolean) {
        config(profile, systemPrompt, enablePhoneDtmf)
    }

    override suspend fun connect(
        profile: CallVoiceProfile,
        credentials: RealtimeCredentials,
        systemPrompt: String,
        enablePhoneDtmf: Boolean,
        languageTag: String?,
        desk: DeskPersona?,
    ): CallRealtimeSession {
        return RealtimeDialogueClient(endpoint = profile.endpoint).connect(credentials, config(profile, systemPrompt, enablePhoneDtmf, languageTag, desk))
    }
}
