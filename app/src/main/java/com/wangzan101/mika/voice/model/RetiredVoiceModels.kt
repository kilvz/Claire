package com.wangzan101.mika.voice.model

import java.net.URI
import java.time.LocalDate

/**
 *The service provider has announced the offline voice models, two types:
 * - [table]: old id → official replacement id, split by request host and capability. When the voice catalog loads, stored old ids are swapped out in one pass
 *([VoiceCatalogStore.retireModels]); Before sending a request, press this table to change it again (transcription, real-time call), and keep the old configuration that has not been entered into the catalog.。
 *   If the replacement uses a different read-aloud interface, write the new interface in [Retirement.ttsProtocol]; the read-aloud config is migrated along with it.
 *- [shutdowns]: Models that are not replaced on the same interface and are completely shut down upon expiration. Use it as usual before expiration; after expiration, this ability will be removed from the directory.,
 *Select its return built-in (read aloud to return to the system reading aloud), and write down the name to prompt the voice model page once; defaults and chat account derivation are no longer provided.。
 *If any model goes offline in the future, add it to these two tables.。
 */
object RetiredVoiceModels {
    data class Retirement(
        val host: String, val capability: VoiceCapability, val from: String, val to: String,
        /** Read-aloud interface of the replacement model; null means the same interface as the old model, only the id changes. */
        val ttsProtocol: TtsProtocol? = null,
    )

    /**[ids] doing [capability] on [host] are deprecated as of [date], with no replacement for the same interface.*/
    data class Shutdown(val host: String, val capability: VoiceCapability, val ids: Set<String>, val date: LocalDate)

    const val OPENAI_HOST = "api.openai.com"

    /** Source: https://developers.openai.com/api/docs/deprecations */
    val table: List<Retirement> = buildList {
        //Offline on 2027-02-26; gpt-live-transcribe is an independent real-time transcription session, and Claire’s entire paragraph is uploaded to gpt-transcribe
        listOf("gpt-4o-transcribe", "gpt-4o-mini-transcribe", "gpt-4o-mini-transcribe-2025-12-15", "whisper-1").forEach {
            add(Retirement(OPENAI_HOST, VoiceCapability.STT, it, "gpt-transcribe"))
        }
        //2027-01-20 Offline
        listOf("gpt-realtime", "gpt-realtime-2025-08-28").forEach {
            add(Retirement(OPENAI_HOST, VoiceCapability.REALTIME, it, "gpt-realtime-2.1"))
        }
        listOf("gpt-realtime-mini", "gpt-realtime-mini-2025-12-15", "gpt-realtime-mini-2025-10-06").forEach {
            add(Retirement(OPENAI_HOST, VoiceCapability.REALTIME, it, "gpt-realtime-2.1-mini"))
        }
        // Retired on 2027-01-06; the official replacement gpt-realtime-2.1-mini does not support /v1/audio/speech, so read-aloud goes through Realtime
        listOf("gpt-4o-mini-tts", "gpt-4o-mini-tts-2025-03-20", "gpt-4o-mini-tts-2025-12-15", "tts-1", "tts-1-hd").forEach {
            add(Retirement(OPENAI_HOST, VoiceCapability.TTS, it, "gpt-realtime-2.1-mini", TtsProtocol.OpenAiRealtimeSpeech))
        }
    }

    /**
     * ElevenLabs preset voices hard-coded by versions up to 0.1.74: some were retired, some expire on 2026-12-31, and none has a replacement available to every account
     * (https://github.com/wangzan101/Mika/issues/1657). Catalog entries still holding this list as-is are cleared ([withoutPresetVoices]);
     * if the user separately chose one of them, synthesis checks whether the account still has it (VendorTts.elevenLabs).
     */
    val ELEVENLABS_PRESET_VOICES = listOf("21m00Tcm4TlvDq8ikWAM", "EXAVITQu4vr4xnSDxMaL", "pNInz6obpgDQGcFmaJgB", "ErXwobaYiN019PkySvjV")

    /** Remove voices from models still using the old preset list; models whose list came from the account keep it unchanged. */
    fun withoutPresetVoices(model: VoiceModel): VoiceModel {
        val tts = model.tts ?: return model
        if (tts.protocol != TtsProtocol.ElevenLabsSpeech || tts.voices != ELEVENLABS_PRESET_VOICES) return model
        return model.copy(tts = tts.copy(voice = tts.voice.takeUnless { it in ELEVENLABS_PRESET_VOICES }.orEmpty(), voices = emptyList()))
    }

    /** Models currently shut down on expiry with no replacement; add them here when they appear. */
    val shutdowns: List<Shutdown> = emptyList()

    /**[id] does [capability] on [host] to [today] if it is deactivated (no replacement).*/
    fun shutDown(
        host: String?, capability: VoiceCapability, id: String, today: LocalDate = LocalDate.now(), list: List<Shutdown> = shutdowns,
    ): Boolean {
        if (host == null) return false
        return list.any {
            it.capability == capability && id in it.ids && it.host.equals(host, ignoreCase = true) && !today.isBefore(it.date)
        }
    }

    /** The replacement entry for [id] doing [capability] on [host] once retired; returns null if not in the table. */
    fun retirement(host: String?, capability: VoiceCapability, id: String): Retirement? {
        if (host == null) return null
        return table.firstOrNull { it.capability == capability && it.from == id && it.host.equals(host, ignoreCase = true) }
    }

    /** The replacement id for [id] doing [capability] on [host] once retired; returns null if not in the table. */
    fun replacement(host: String?, capability: VoiceCapability, id: String): String? = retirement(host, capability, id)?.to

    /**Is there such an ID in the table (without looking at the host); used to save host queries for irrelevant models.*/
    fun listed(capability: VoiceCapability, id: String, list: List<Shutdown> = shutdowns): Boolean =
        table.any { it.capability == capability && it.from == id } || list.any { it.capability == capability && id in it.ids }

    /**If it is offline, replace it with an alternative ID, otherwise it will remain the same.*/
    fun current(host: String?, capability: VoiceCapability, id: String): String = replacement(host, capability, id) ?: id

    /**The host of the interface address (either https / wss); if it cannot be resolved, null will be returned.*/
    fun hostOf(url: String): String? = runCatching { URI(url.trim()).host }.getOrNull()
}
