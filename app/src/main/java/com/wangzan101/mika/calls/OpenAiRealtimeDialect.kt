package com.wangzan101.mika.calls

import com.wangzan101.mika.calls.VolcRealtimeProtocol.string
import com.wangzan101.mika.core.model.Pcm16
import com.wangzan101.mika.core.model.withHeaders
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Request

/**
 * OpenAI Realtime (and services compatible with it): a conversation exists as soon as you connect, configured only once; no mute frame or farewell frame;
 * Reply start, end and tool calls all come in response.created / response.done; audio is sent at 24 kHz, generated faster than playback.
 */
internal class OpenAiRealtimeDialect(
    private val config: RealtimeSessionConfig,
    private val transcriptionModel: String? = OpenAiCallProtocol.TRANSCRIBE_MODEL,
) : RealtimeDialect {
    private val resampler = Pcm16.Upsampler16To24()

    override val capabilities get() = Companion.capabilities
    override val maxFrameChars get() = OpenAiCallProtocol.MAX_FRAME_CHARS
    override val maxAudioBytes get() = OpenAiCallProtocol.MAX_OUTPUT_BYTES
    override val playbackBufferBytes get() = OpenAiCallProtocol.MAX_PENDING_BYTES
    override val truncatesPlayback get() = true

    override fun hello(eventId: () -> String): String? = null
    override fun configure(eventId: () -> String): String = OpenAiCallProtocol.configure(config, transcriptionModel)
    override fun resample(bytes: ByteArray, byteCount: Int): ByteArray = resampler.convert(bytes, byteCount)
    override fun audio(eventId: String, bytes: ByteArray, byteCount: Int) = OpenAiCallProtocol.audio(eventId, bytes, byteCount)
    override fun speak(text: String, eventId: () -> String) = OpenAiCallProtocol.greeting(text)
    override fun notice(noticeId: String, text: String) = OpenAiCallProtocol.greeting(text, noticeId)
    /** Add a system text item, then ask the model to reply based on the existing context. */
    override fun cue(noticeId: String, text: String) = listOf(OpenAiCallProtocol.systemNote(text), OpenAiCallProtocol.respond(noticeId))
    override fun context(text: String) = OpenAiCallProtocol.systemNote(text)
    override fun mute(muted: Boolean, eventId: () -> String): String? = null
    override val saysFarewell get() = false
    override fun farewell(eventId: String): String = error("No farewell frame in this protocol")
    override fun truncate(itemId: String, contentIndex: Int, playedMs: Int) = OpenAiCallProtocol.truncate(itemId, contentIndex, playedMs)

    /** One item per result, then ask the model to keep talking. */
    override fun toolResults(results: List<Pair<String, JsonObject>>, continueReply: Boolean, eventId: () -> String): List<String> =
        results.map { (id, result) -> OpenAiCallProtocol.toolResult(id, result) } +
            if (continueReply) listOf("""{"type":"response.create"}""") else emptyList()

    override fun eventType(wireType: String?): String? = when (wireType) {
        "input_audio_buffer.speech_started" -> VolcRealtimeProtocol.USER_STARTED
        "response.output_audio_transcript.delta" -> VolcRealtimeProtocol.TEXT_DELTA
        "response.output_audio_transcript.done" -> VolcRealtimeProtocol.TEXT_DONE
        else -> wireType
    }

    override fun error(frame: JsonObject): RealtimeException? {
        val error = frame["error"] as? JsonObject
        // A truncate racing a cancelled reply names an item the server already dropped; harmless.
        if (error?.string("code") == "invalid_item_id") return null
        return RealtimeException(OpenAiCallProtocol.errorKind(error), VolcRealtimeProtocol.errorCode(frame))
    }

    override fun decode(type: String?, frame: JsonObject, responseId: String?, session: RealtimeReplySignals) {
        when (type) {
            "response.created" -> {
                val response = frame["response"] as? JsonObject
                session.replyBound((response?.get("metadata") as? JsonObject)?.string("mika_notice_id"), response?.string("id"))
                session.replyStarted(response?.string("id"))
            }
            "response.done" -> replyDone(frame, session)
        }
    }

    private fun replyDone(frame: JsonObject, session: RealtimeReplySignals) {
        val response = frame["response"] as? JsonObject ?: return
        val id = response.string("id")
        when (response.string("status")) {
            "completed" -> session.replyEnded(id, completed = true)
            "cancelled", "failed", "incomplete" -> session.replyEnded(id, completed = false)
        }
        when (response.string("status")) {
            "completed" -> {
                val calls = (response["output"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                    .filter { it.string("type") == "function_call" }
                if (calls.isNotEmpty()) session.functionCalls(buildJsonObject { put("items", JsonArray(calls)) }, id)
            }
            "cancelled" -> session.replyCancelled(id)
            "failed", "incomplete" -> {
                val details = response["status_details"] as? JsonObject
                session.failed(RealtimeException(OpenAiCallProtocol.errorKind(details?.get("error") as? JsonObject)))
            }
        }
    }

    /** Audio hangs off the conversation item (needed for truncation); compatible services put a whole reply in one frame, so split it into chunks the player can take. */
    override fun audioEvents(frame: JsonObject, pcm: ByteArray): List<RealtimeEvent.Audio>? {
        val itemId = frame.string("item_id")
        val index = (frame["content_index"] as? JsonPrimitive)?.intOrNull
        if (itemId.isNullOrBlank() || index == null || index < 0) return null
        return (pcm.indices step VolcRealtimeProtocol.MAX_OUTPUT_BYTES).map { i ->
            RealtimeEvent.Audio(pcm.copyOfRange(i, minOf(pcm.size, i + VolcRealtimeProtocol.MAX_OUTPUT_BYTES)), itemId, index)
        }
    }

    override val namesTurnLate get() = true
    override val transcriptDeltasAreSnapshots get() = false
    override val announcesAudioStart get() = false
    override val audioDoneEndsReply get() = false

    companion object : RealtimeDialect.Family {
        override val capabilities = RealtimeCapabilities(cue = true, context = true, verbatimSpeech = true)

        override fun dialect(config: RealtimeSessionConfig): RealtimeDialect = OpenAiRealtimeDialect(config)

        override fun open(endpoint: String, credentials: RealtimeCredentials, config: RealtimeSessionConfig): RealtimeDialect.Opening {
            require(credentials.valid && credentials.apiKey.isNotBlank())
            val url = OpenAiCallProtocol.url(endpoint, config.model)
            val request = Request.Builder().url(url).build().withHeaders(credentials.headers, credentials.apiKey)
            val transcription = OpenAiCallProtocol.transcriptionModel(url)
            // Self-hosted servers (LocalAI) load their models before session.created.
            return RealtimeDialect.Opening(request, OpenAiRealtimeDialect(config, transcription),
                minConnectTimeoutMs = if (transcription == null) 60_000 else 0)
        }
    }
}
