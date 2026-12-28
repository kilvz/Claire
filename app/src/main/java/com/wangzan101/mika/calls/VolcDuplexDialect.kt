package com.wangzan101.mika.calls

import com.wangzan101.mika.calls.VolcRealtimeProtocol.string
import com.wangzan101.mika.core.model.withHeaders
import java.util.UUID
import kotlinx.serialization.json.JsonObject
import okhttp3.Request

/** Volcengine duplex realtime conversation: creating a session, configuring tools, muting and saying goodbye each have their own frame, and every frame carries the session's frame id. */
internal class VolcDuplexDialect(private val config: RealtimeSessionConfig) : RealtimeDialect {
    override val capabilities get() = Companion.capabilities
    override val maxFrameChars get() = VolcRealtimeProtocol.MAX_FRAME_CHARS
    override val maxAudioBytes get() = VolcRealtimeProtocol.MAX_OUTPUT_BYTES
    override val playbackBufferBytes get() = CallPlaybackQueue.MAX_PENDING_BYTES
    override val truncatesPlayback get() = false

    override fun hello(eventId: () -> String): String = VolcRealtimeProtocol.create(eventId(), config)

    override fun configure(eventId: () -> String): String? =
        if (config.enablePhoneDtmf || config.agentTools) VolcRealtimeProtocol.enableTools(eventId(), config) else null

    override fun resample(bytes: ByteArray, byteCount: Int): ByteArray? = null
    override fun audio(eventId: String, bytes: ByteArray, byteCount: Int) = VolcRealtimeProtocol.audio(eventId, bytes, byteCount)
    override fun speak(text: String, eventId: () -> String) = VolcRealtimeProtocol.greeting(eventId(), text)
    /** Reports use the same frame as the opening line (speech_text_buffer is read verbatim); the frame id is the report id, which the server returns on the reply events. */
    override fun notice(noticeId: String, text: String) = VolcRealtimeProtocol.greeting(noticeId, text)
    // The only text that can be given to the model is the verbatim speech_text_buffer; there is no text input that lets the model keep talking or that only serves as background.
    override fun cue(noticeId: String, text: String): List<String> = error("No cue input in this protocol")
    override fun context(text: String): String = error("No context input in this protocol")
    override fun mute(muted: Boolean, eventId: () -> String) = VolcRealtimeProtocol.mute(eventId(), muted)
    override val saysFarewell get() = true
    override fun farewell(eventId: String) = VolcRealtimeProtocol.close(eventId)
    override fun truncate(itemId: String, contentIndex: Int, playedMs: Int): String = error("No playback truncation in this protocol")
    override fun toolResults(results: List<Pair<String, JsonObject>>, continueReply: Boolean, eventId: () -> String) =
        listOf(VolcRealtimeProtocol.toolResults(eventId(), results))

    override fun eventType(wireType: String?) = wireType

    override fun error(frame: JsonObject): RealtimeException {
        val code = VolcRealtimeProtocol.errorCode(frame)
        val kind = when (code) {
            401L, 403L -> RealtimeException.Kind.AUTH
            429L -> RealtimeException.Kind.RATE_LIMITED
            else -> RealtimeException.Kind.PROVIDER
        }
        return RealtimeException(kind, code)
    }

    override fun decode(type: String?, frame: JsonObject, responseId: String?, session: RealtimeReplySignals) {
        // Every reply event carries the id of the frame that triggered it
        session.replyBound(frame.string("event_id"), responseId)
        if (type == VolcRealtimeProtocol.FUNCTION_CALL) session.functionCalls(frame, responseId)
    }

    override fun audioEvents(frame: JsonObject, pcm: ByteArray) = listOf(RealtimeEvent.Audio(pcm))

    override val namesTurnLate get() = false
    override val transcriptDeltasAreSnapshots get() = true
    override val announcesAudioStart get() = true
    override val audioDoneEndsReply get() = true

    companion object : RealtimeDialect.Family {
        override val capabilities = RealtimeCapabilities(verbatimSpeech = true)

        override fun dialect(config: RealtimeSessionConfig): RealtimeDialect = VolcDuplexDialect(config)

        override fun open(endpoint: String, credentials: RealtimeCredentials, config: RealtimeSessionConfig): RealtimeDialect.Opening {
            val request = Request.Builder().url(endpoint).apply { authorize(credentials, this) }.build()
                .withHeaders(credentials.headers, credentials.apiKey, authHeader = null)
            return RealtimeDialect.Opening(request, VolcDuplexDialect(config))
        }

        /** An API-key account only sends X-Api-Key; an app id + access token account must send the resource and app identifiers as well. */
        private fun authorize(credentials: RealtimeCredentials, builder: Request.Builder) {
            if (!credentials.valid) throw RealtimeException(RealtimeException.Kind.AUTH)
            if (credentials.usesApiKey) builder.header("X-Api-Key", credentials.apiKey)
            else builder.header("X-Api-App-Id", credentials.appId)
                .header("X-Api-Access-Key", credentials.accessKey)
                .header("X-Api-Resource-Id", VolcRealtimeProtocol.RESOURCE)
                .header("X-Api-App-Key", VolcRealtimeProtocol.LEGACY_APP_KEY)
                .header("X-Api-Request-Id", UUID.randomUUID().toString())
        }
    }
}
