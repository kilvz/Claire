package com.wangzan101.mika.settings

import android.content.Context
import android.content.SharedPreferences
import com.wangzan101.mika.core.model.TtsCapabilities
import com.wangzan101.mika.voice.model.TtsProtocol
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Names used by the wire protocol when the old read-aloud choice was persisted. The old choice only ever had these two interfaces; the types have been merged into the catalog's [TtsProtocol], so here we only read/write by the old names, keeping the file format unchanged.
 */
private val LEGACY_TTS_WIRE = mapOf(
    /** OpenAI Speech:POST /audio/speech。 */
    TtsProtocol.OpenAiSpeech to "openai-speech",
    /** Gemini TTS:generateContent + responseModalities AUDIO。 */
    TtsProtocol.GeminiTts to "gemini-tts",
)

internal fun normalizeVoiceSpeed(value: Float): Float =
    if (value.isFinite()) value.coerceIn(0.25f, 4f) else 1f

/** The voice, model and protocol the user chose; the key is still stored per provider by [ProviderStore]. */
data class VoiceChoice(
    val providerId: String,
    val model: String,
    val protocol: TtsProtocol,
    val voice: String = "",
    val speed: Float = 1.0f,
)

/**
 * Voice settings. Reading aloud is allowed by default (synthesis only happens when the user taps a button), but there is no automatic reading and no speak tool:
 * [enabled] is the master switch; when [autoRead] is on, completed answers are read aloud automatically; when [speakTool] is on, the model can speak a line on its own.
 * Read-aloud has no length limit (it reads through sentence by sentence), and models that support streaming stream automatically; generated audio is saved when the user asks to save it, with no separate switch.
 */
data class VoiceSettingsState(
    val enabled: Boolean = true,
    val choice: VoiceChoice? = null,
    /** Voice/speed usage preferences after migration; model selection lives in the catalog, so only usage preferences remain here. */
    val voice: String = "",
    val speed: Float = 1.0f,
    val autoRead: Boolean = false,
    val speakTool: Boolean = false,
)

class VoiceSettings(private val prefs: SharedPreferences) {
    interface Owner {
        val voiceSettings: VoiceSettings
    }

    private val _state = MutableStateFlow(read())
    val state: StateFlow<VoiceSettingsState> = _state.asStateFlow()

    /** Usage preferences remain in this store; migration reads but never rewrites them. */
    internal fun legacySnapshot(): VoiceSettingsState = state.value

    /** The legacy version filled in the model directly on the voice page. On first upgrade this choice is kept along with its voice and protocol; the choice is migrated through the unified catalog, and it is no longer filtered by tag here. */
    internal fun reconcileTtsChoice(store: ProviderStore) {
        val choice = state.value.choice
        if (!prefs.getBoolean(KEY_TTS_ROLE_MIGRATED, false)) {
            if (choice != null && store.provider(choice.providerId) != null) {
                val model = choice.model.trim()
                if (model != choice.model) setChoice(choice.copy(model = model))
            }
            prefs.edit().putBoolean(KEY_TTS_ROLE_MIGRATED, true).apply()
        }
    }

    fun setEnabled(on: Boolean) = update { copy(enabled = on) }

    fun setChoice(choice: VoiceChoice?) = update {
        val normalized = choice?.copy(speed = normalizeVoiceSpeed(choice.speed))
        copy(
            choice = normalized,
            voice = normalized?.voice.orEmpty(),
            speed = normalized?.speed ?: 1f,
        )
    }

    fun setVoice(voice: String) = update { copy(voice = voice, choice = choice?.copy(voice = voice)) }

    fun setSpeed(speed: Float) = update {
        val normalized = normalizeVoiceSpeed(speed)
        copy(speed = normalized, choice = choice?.copy(speed = normalized))
    }

    fun setAutoRead(on: Boolean) = update { copy(autoRead = on) }

    fun setSpeakTool(on: Boolean) = update { copy(speakTool = on) }

    /** Capabilities for the current protocol. Voices are unrestricted (validated by the provider); OpenAI supports several containers, while Gemini is normalized back to WAV here. */
    fun capabilities(): TtsCapabilities? {
        val choice = _state.value.choice ?: return null
        return capabilities(choice.protocol)
    }

    /**
     * Capabilities are given according to the catalog model's protocol; the per-request character limit uses the default cap (read-aloud goes sentence by sentence, each within the cap).
     * OpenAI Speech supports multiple containers; other protocols (Gemini, system read-aloud, each provider's own interface) only output WAV/PCM.
     */
    fun capabilities(protocol: TtsProtocol): TtsCapabilities = TtsCapabilities(
        voices = null,
        formats = if (protocol == TtsProtocol.OpenAiSpeech) setOf("wav", "mp3", "opus", "aac", "flac", "pcm") else setOf("wav"),
    )

    private fun update(block: VoiceSettingsState.() -> VoiceSettingsState) {
        val next = _state.value.block()
        prefs.edit().putString(KEY, encode(next).toString()).apply()
        _state.value = next
    }

    private fun read(): VoiceSettingsState {
        val raw = prefs.getString(KEY, null) ?: return VoiceSettingsState()
        return runCatching { decode(Json.parseToJsonElement(raw).jsonObject) }.getOrNull() ?: VoiceSettingsState()
    }

    private fun encode(state: VoiceSettingsState): JsonObject = buildJsonObject {
        put("enabled", state.enabled)
        put("autoRead", state.autoRead)
        put("speakTool", state.speakTool)
        put("voice", state.voice)
        put("speed", state.speed)
        state.choice?.let { c ->
            put("providerId", c.providerId)
            put("model", c.model)
            LEGACY_TTS_WIRE[c.protocol]?.let { put("protocol", it) }
        }
    }

    private fun decode(obj: JsonObject): VoiceSettingsState {
        fun bool(key: String, fallback: Boolean) = (obj[key] as? JsonPrimitive)?.booleanOrNull ?: fallback
        val providerId = (obj["providerId"] as? JsonPrimitive)?.contentOrNull
        val model = (obj["model"] as? JsonPrimitive)?.contentOrNull
        val wire = (obj["protocol"] as? JsonPrimitive)?.contentOrNull
        val protocol = LEGACY_TTS_WIRE.entries.firstOrNull { it.value == wire }?.key
        val voice = (obj["voice"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val speed = normalizeVoiceSpeed((obj["speed"] as? JsonPrimitive)?.contentOrNull?.toFloatOrNull() ?: 1f)
        val choice = if (providerId.isNullOrBlank() || model.isNullOrBlank() || protocol == null) null
        else VoiceChoice(
            providerId = providerId,
            model = model,
            protocol = protocol,
            voice = voice,
            speed = speed,
        )
        return VoiceSettingsState(
            enabled = bool("enabled", true),
            choice = choice,
            voice = voice,
            speed = speed,
            autoRead = bool("autoRead", false),
            speakTool = bool("speakTool", false),
        )
    }

    companion object {
        private const val KEY = "voice_settings"
        private const val KEY_TTS_ROLE_MIGRATED = "voice_tts_role_migrated"

        fun get(context: Context): VoiceSettings =
            (context.applicationContext as? Owner)?.voiceSettings
                ?: error("the Application must implement VoiceSettings.Owner")
    }
}
