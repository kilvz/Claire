package com.wangzan101.mika.voice.model

import java.net.URI
import java.time.LocalDate

/**
 *The service provider has announced the offline voice models, two types:
 * - [table]:oldid → official replacement id on the same interface, separated by requested host and capability. When loading the voice directory, replace the old saved IDs at once.
 *([VoiceCatalogStore.retireModels]); Before sending a request, press this table to change it again (transcription, real-time call), and keep the old configuration that has not been entered into the catalog.。
 *- [shutdowns]: Models that are not replaced on the same interface and are completely shut down upon expiration. Use it as usual before expiration; after expiration, this ability will be removed from the directory.,
 *Select its return built-in (read aloud to return to the system reading aloud), and write down the name to prompt the voice model page once; defaults and chat account derivation are no longer provided.。
 *If any model goes offline in the future, add it to these two tables.。
 */
object RetiredVoiceModels {
    data class Retirement(val host: String, val capability: VoiceCapability, val from: String, val to: String)

    /**[ids] doing [capability] on [host] are deprecated as of [date], with no replacement for the same interface.*/
    data class Shutdown(val host: String, val capability: VoiceCapability, val ids: Set<String>, val date: LocalDate)

    const val OPENAI_HOST = "api.openai.com"

    /**Source:https://platform.openai.com/docs/deprecations*/
    val table: List<Retirement> = buildList {
        //Offline on 2027-02-26; gpt-live-transcribe is an independent real-time transcription session, and Mika’s entire paragraph is uploaded to gpt-transcribe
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
    }

    /**Source:https://platform.openai.com/docs/deprecations*/
    val shutdowns: List<Shutdown> = listOf(
        ///v1/audio/speech is completely offline; the official replacement is gpt-realtime-2.1-mini, which does not use this interface.
        Shutdown(OPENAI_HOST, VoiceCapability.TTS,
            setOf("gpt-4o-mini-tts", "gpt-4o-mini-tts-2025-03-20", "gpt-4o-mini-tts-2025-12-15", "tts-1", "tts-1-hd"),
            LocalDate.of(2027, 1, 6)),
    )

    /**[id] does [capability] on [host] to [today] if it is deactivated (no replacement).*/
    fun shutDown(host: String?, capability: VoiceCapability, id: String, today: LocalDate = LocalDate.now()): Boolean {
        if (host == null) return false
        return shutdowns.any {
            it.capability == capability && id in it.ids && it.host.equals(host, ignoreCase = true) && !today.isBefore(it.date)
        }
    }

    /**[ids] to [today] can also do [capability] ones on [host]; defaults and derivatives use this to skip disabled ones.*/
    fun available(host: String, capability: VoiceCapability, ids: List<String>, today: LocalDate = LocalDate.now()): List<String> =
        ids.filterNot { shutDown(host, capability, it, today) }

    /**[id] Alternative id when [capability] is offline on [host]; returns null if not in the table.*/
    fun replacement(host: String?, capability: VoiceCapability, id: String): String? {
        if (host == null) return null
        return table.firstOrNull { it.capability == capability && it.from == id && it.host.equals(host, ignoreCase = true) }?.to
    }

    /**Is there such an ID in the table (without looking at the host); used to save host queries for irrelevant models.*/
    fun listed(capability: VoiceCapability, id: String): Boolean =
        table.any { it.capability == capability && it.from == id } || shutdowns.any { it.capability == capability && id in it.ids }

    /**If it is offline, replace it with an alternative ID, otherwise it will remain the same.*/
    fun current(host: String?, capability: VoiceCapability, id: String): String = replacement(host, capability, id) ?: id

    /**The host of the interface address (either https / wss); if it cannot be resolved, null will be returned.*/
    fun hostOf(url: String): String? = runCatching { URI(url.trim()).host }.getOrNull()
}
