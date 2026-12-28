package com.wangzan101.mika.calls

import com.wangzan101.mika.calls.VolcRealtimeProtocol.string
import com.wangzan101.mika.core.assembly.DeskToolIndex
import com.wangzan101.mika.core.frontdesk.DeskPrompt
import com.wangzan101.mika.core.frontdesk.DeskToolSet
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.voice.model.RetiredVoiceModels
import com.wangzan101.mika.voice.model.VoiceCapability
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** OpenAI GA Realtime WebSocket messages. The phone audio bridge supplies 16 kHz PCM. */
internal object OpenAiCallProtocol {
    const val ENDPOINT = "wss://api.openai.com/v1/realtime"
    const val MODEL = "gpt-realtime-2.1"
    /** A model used to convert what the other party said into text (input transliteration during conversation).*/
    const val TRANSCRIBE_MODEL = "gpt-transcribe"
    const val VOICE = "marin"

    // Self-hosted OpenAI-compatible servers (LocalAI) send a whole reply in one delta and repeat it in response.done.
    const val MAX_FRAME_CHARS = 16 * 1024 * 1024
    const val MAX_OUTPUT_BYTES = 24_000 * 2 * 300
    // OpenAI-protocol servers generate audio faster than real time (LocalAI: whole reply at once), so a reply piles up ahead of playback.
    const val MAX_PENDING_BYTES = MAX_OUTPUT_BYTES

    /**
     * Model for read-aloud (text in, voice out). OpenAI's `/v1/audio/speech` models (gpt-4o-mini-tts, the tts-1 family) are retired on 2027-01-06,
     * the official replacement gpt-realtime-2.1-mini only goes through Realtime: https://developers.openai.com/api/docs/guides/text-to-speech
     */
    const val SPEECH_MODEL = "gpt-realtime-2.1-mini"
    const val SPEECH_RATE = 24000

    /** Built-in Realtime voices; fable, nova and onyx, which only `/audio/speech` has, are not among them. */
    val SPEECH_VOICES = listOf("marin", "cedar", "alloy", "ash", "ballad", "coral", "echo", "sage", "shimmer", "verse")

    /** Voices that only `/audio/speech` has and Realtime lacks are replaced with the default voice; others (custom voices, a compatible service's own) are left as is. */
    fun speechVoice(voice: String): String = voice.trim().let { if (it.isEmpty() || it in SPEECH_ONLY_VOICES) VOICE else it }

    private val SPEECH_ONLY_VOICES = setOf("fable", "nova", "onyx")

    private const val READ_ALOUD = "You are a text-to-speech voice. Read the given text aloud exactly as written, word for word, " +
        "in the language it is written in. Do not answer it, comment on it, translate it or add anything."

    /** Read-aloud session: voice only, 24 kHz PCM; speed can only be set on the session (0.25–1.5). */
    fun speechSession(voice: String, speed: Float) = buildJsonObject {
        put("type", "session.update")
        putJsonObject("session") {
            put("type", "realtime")
            put("instructions", READ_ALOUD)
            put("output_modalities", JsonArray(listOf(JsonPrimitive("audio"))))
            putJsonObject("audio") {
                putJsonObject("output") {
                    putJsonObject("format") { put("type", "audio/pcm"); put("rate", SPEECH_RATE) }
                    put("voice", voice)
                    put("speed", speed.coerceIn(0.25f, 1.5f))
                }
            }
        }
    }.toString()

    /** One response that reads [text] aloud; it does not enter the conversation (`conversation: none`), so reading the next passage in the same session is unaffected by the previous one. */
    fun readAloud(text: String) = buildJsonObject {
        put("type", "response.create")
        putJsonObject("response") {
            put("conversation", "none")
            put("input", JsonArray(emptyList()))
            put("output_modalities", JsonArray(listOf(JsonPrimitive("audio"))))
            put("instructions", "$READ_ALOUD\n\nSay exactly the following text:\n\n$text")
        }
    }.toString()

    /** Compatible servers (e.g. LocalAI) would try to load OpenAI's STT name; let them keep their own. */
    fun transcriptionModel(url: okhttp3.HttpUrl): String? = TRANSCRIBE_MODEL.takeIf { url.host == "api.openai.com" }

    /**
   * Connection address: Use the wss address filled in the configuration (services compatible with the OpenAI Realtime event protocol can also be connected, such as Alibaba Cloud Bailian),
   * When the `model` parameter is not included in the address, the configured model is added; the model that has been offline by the service provider is replaced (see [RetiredVoiceModels])。
     */
    fun url(endpoint: String, model: String): okhttp3.HttpUrl {
        val base = endpoint.trim().ifEmpty { ENDPOINT }
        requireCall(base.startsWith("wss://")) { CallMsg.ENDPOINT_INVALID() }
        val parsed = (("https://" + base.removePrefix("wss://")).toHttpUrlOrNull() ?: throw CallInvalid(CallMsg.ENDPOINT_INVALID()))
        return if (parsed.queryParameter("model") != null) parsed
        else parsed.newBuilder()
            .addQueryParameter("model", RetiredVoiceModels.current(parsed.host, VoiceCapability.REALTIME, model)).build()
    }

    fun configure(config: RealtimeSessionConfig, transcriptionModel: String? = TRANSCRIBE_MODEL) = buildJsonObject {
        put("type", "session.update")
        putJsonObject("session") {
            put("type", "realtime")
            put("instructions", instructions(config))
            val format = buildJsonObject { put("type", "audio/pcm"); put("rate", 24000) }
            putJsonObject("audio") {
                putJsonObject("input") {
                    put("format", format)
                    putJsonObject("transcription") { transcriptionModel?.let { put("model", it) } }
                    putJsonObject("turn_detection") { put("type", "server_vad") }
                }
                putJsonObject("output") { put("format", format); put("voice", config.speaker) }
            }
            val tools = buildList<JsonElement> {
                if (config.enablePhoneDtmf) addAll(VolcRealtimeProtocol.phoneCallTools(config.languageTag))
                if (config.agentTools) addAll(DeskTools.specs(DeskToolSet.User))
            }
            if (tools.isNotEmpty()) put("tools", JsonArray(tools))
        }
    }.toString()

    /** In-app call makes the model the front desk, so the spoken desk prompt leads the instructions. */
    private fun instructions(config: RealtimeSessionConfig): String = if (config.agentTools) {
        listOf(DeskPrompt.user(spoken = true, persona = config.deskPersona, toolIndex = DeskToolIndex.text), config.systemPrompt)
            .filter { it.isNotBlank() }.joinToString("\n\n")
    } else config.systemPrompt

    fun errorKind(error: JsonObject?): RealtimeException.Kind = when (error?.string("code")) {
        "invalid_api_key", "insufficient_permissions" -> RealtimeException.Kind.AUTH
        "rate_limit_exceeded", "insufficient_quota" -> RealtimeException.Kind.RATE_LIMITED
        else -> RealtimeException.Kind.PROVIDER
    }

    /** A small chunk of audio (base64 PCM) sent up, carrying the session's event id. */
    fun audio(eventId: String, bytes: ByteArray, count: Int) = buildJsonObject {
        put("type", "input_audio_buffer.append")
        put("event_id", eventId)
        put("audio", java.util.Base64.getEncoder().encodeToString(if (bytes.size == count) bytes else bytes.copyOf(count)))
    }.toString()

    fun truncate(itemId: String, index: Int, playedMs: Int) = buildJsonObject {
        put("type", "conversation.item.truncate")
        put("item_id", itemId)
        put("content_index", index)
        put("audio_end_ms", playedMs)
    }.toString()

    fun greeting(text: String, noticeId: String? = null) = buildJsonObject {
        put("type", "response.create")
        putJsonObject("response") {
            put("instructions", "Speak this greeting verbatim: " + text)
            put("tool_choice", "none")
            noticeId?.let { putJsonObject("metadata") { put("mika_notice_id", it) } }
        }
    }.toString()

    /** A note to the model: enters the conversation as a system text item (not something the other party said); send [respond] to have the model continue speaking. */
    fun systemNote(text: String) = buildJsonObject {
        put("type", "conversation.item.create")
        putJsonObject("item") {
            put("type", "message")
            put("role", "system")
            put("content", JsonArray(listOf(buildJsonObject {
                put("type", "input_text")
                put("text", text)
            })))
        }
    }.toString()

    /** Ask the model to reply using the existing context (without instructions, not reading a script aloud). */
    fun respond(noticeId: String? = null) = buildJsonObject {
        put("type", "response.create")
        noticeId?.let { id -> putJsonObject("response") { putJsonObject("metadata") { put("mika_notice_id", id) } } }
    }.toString()

    fun toolResult(id: String, result: JsonObject) = buildJsonObject {
        put("type", "conversation.item.create")
        putJsonObject("item") {
            put("type", "function_call_output")
            put("call_id", id)
            put("output", result.toString())
        }
    }.toString()
}
