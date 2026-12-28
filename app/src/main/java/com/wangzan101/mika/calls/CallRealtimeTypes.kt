package com.wangzan101.mika.calls

import com.wangzan101.mika.voice.model.RealtimeProtocol
import com.wangzan101.mika.core.frontdesk.DeskPersona
import java.io.IOException
import kotlinx.serialization.json.JsonObject

/** Audio format for both ends of a realtime call: 16 kHz up, 24 kHz down, mono s16le; each session uses this unless stated otherwise. */
object RealtimeAudioFormat {
    const val INPUT_SAMPLE_RATE = 16_000
    const val OUTPUT_SAMPLE_RATE = 24_000
    const val INPUT_CHUNK_BYTES = 640 // 20 ms of 16 kHz mono s16le.
}

/**
 * Credentials for connecting a realtime session. Holds values only, doesn't know how each vendor uses them: with only [apiKey] it's a single-key service,
 * otherwise it's an [appId] + [accessKey] pair; how to put them into the handshake request is up to each vendor's protocol implementation.
 */
class RealtimeCredentials(
    apiKey: String = "", appId: String = "", accessKey: String = "",
    internal val headers: Map<String, String> = emptyMap(),
) {
    internal val apiKey = apiKey.trim()
    internal val appId = appId.trim()
    internal val accessKey = accessKey.trim()
    internal val usesApiKey = this.apiKey.isNotEmpty()

    val valid: Boolean get() = if (usesApiKey) isHeaderValue(apiKey) else isHeaderValue(appId) && isHeaderValue(accessKey)

    private fun isHeaderValue(value: String): Boolean = value.isNotEmpty() && value.length <= 1024 &&
        value.all { it in '!'..'~' }

    override fun toString(): String = "RealtimeCredentials(redacted)"
}

/** The error text intentionally excludes credentials, response bodies, and transcripts. */
class RealtimeException internal constructor(val kind: Kind, val code: Long? = null) :
    IOException("Realtime voice: ${kind.name.lowercase()}${code?.let { " ($it)" }.orEmpty()}") {
    enum class Kind { AUTH, MODEL_UNAVAILABLE, RATE_LIMITED, TIMEOUT, NETWORK, PROTOCOL, PROVIDER, BACKPRESSURE }
}

sealed interface RealtimeEvent {
    /** PCM s16le, mono, 24 kHz. */
    data class Audio(val pcm: ByteArray, val itemId: String? = null, val contentIndex: Int = 0) : RealtimeEvent
    data object UserSpeaking : RealtimeEvent
    data class UserTranscript(
        val text: String,
        val isFinal: Boolean,
        /** Only a complete, non-blank provider final can authorize call control. */
        val isCompleteFinal: Boolean = isFinal,
        /** A late identified final is history, never control of the current speaking turn. */
        val isCurrentTurn: Boolean = true,
        /** Earlier captured instructions have not received a final or failure yet. */
        val hasUnresolvedPriorTurn: Boolean = false,
    ) : RealtimeEvent
    data object UserSpeechEnded : RealtimeEvent
    /** Provider observations only; these do not start, stop, or retry a turn. */
    data object InputAudioCommitted : RealtimeEvent
    data object UserTranscriptionEmpty : RealtimeEvent
    data object UserTranscriptionFailed : RealtimeEvent
    /** An earlier item failed after a new turn began; it does not end the current turn. */
    data object PriorUserTranscriptionFailed : RealtimeEvent
    data object AssistantAudioStarted : RealtimeEvent
    data object AssistantAudioEnded : RealtimeEvent
    data object AssistantInterrupted : RealtimeEvent
    data class AssistantTranscript(val delta: String) : RealtimeEvent
    data object AssistantTextEnded : RealtimeEvent
    /** Only an enabled, validated tool call can reach the phone bridge. */
    data class FunctionCall(val callId: String, val name: String, val arguments: JsonObject) : RealtimeEvent
    /** The provider cancelled these calls before their results were accepted. */
    data class ToolCallCancellation(val callIds: Set<String>) : RealtimeEvent
    data class Failed(val error: RealtimeException) : RealtimeEvent
    data object Closed : RealtimeEvent
}

/**
 * What a realtime session can do. Read from [CallRealtimeProvider.capabilities] before connecting (prompts are written against it), and the session carries it after connecting too;
 * callers read here instead of checking protocol or vendor names again. Anything not declared is treated as unsupported.
 */
data class RealtimeCapabilities(
    /** Can hand a cue to the model and let it continue in its own words ([CallRealtimeSession.sendCue]). */
    val cue: Boolean = false,
    /** Can add a background-only cue to the context without making the model speak for it ([CallRealtimeSession.sendContext]). */
    val context: Boolean = false,
    /** A code-built sentence can be spoken verbatim ([CallRealtimeSession.sendGreeting] reads it aloud, not the model replying after hearing it). */
    val verbatimSpeech: Boolean = false,
)

/** Config for a realtime conversation session (the event-protocol kind); defaults are the call's default service. */
data class RealtimeSessionConfig(
    val systemPrompt: String = "",
    val speaker: String = VolcRealtimeProtocol.DEFAULT_SPEAKER,
    val model: String = VolcRealtimeProtocol.MODEL,
    /** Tools are enabled only for an owned carrier call, never a briefing or connection test. */
    val enablePhoneDtmf: Boolean = false,
    /** In-app voice call: the model is the front desk, with the front desk's user tools (dispatch, supplement, answer, cancel); [systemPrompt] only opens the task board at the start. */
    val agentTools: Boolean = false,
    val protocol: RealtimeProtocol = RealtimeProtocol.VolcDuplex,
    /** Persona used for the front desk instructions when [agentTools] is on (form of address and persona layer), the same set as the chat front desk. */
    val deskPersona: DeskPersona = DeskPersona(),
    /** Language used for the phone tool instructions when [enablePhoneDtmf] is on, same as the call prompt; null means Chinese (see [CallPolicy.isChineseLanguage]). */
    val languageTag: String? = null,
) {
    init {
        require(systemPrompt.length <= MAX_PROMPT_CHARS) { "Realtime system prompt is too long" }
        require(speaker.isNotBlank() && speaker.length <= 128) { "Invalid realtime speaker" }
        require(model.isNotBlank() && model.length <= 128 && model.all { it.code in 33..126 }) { "Invalid realtime model" }
    }

    private companion object {
        const val MAX_PROMPT_CHARS = 16_384
    }
}
