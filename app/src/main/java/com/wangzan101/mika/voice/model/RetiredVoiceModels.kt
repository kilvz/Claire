package com.wangzan101.mika.voice.model

import java.net.URI
import java.time.LocalDate

/**
 *The service provider has announced the offline voice models, two types:
 * - [table]:旧 id → 官方替代 id,按请求的主机和能力分开。语音目录加载时把存着的旧 id 一次换掉
 *([VoiceCatalogStore.retireModels]); Before sending a request, press this table to change it again (transcription, real-time call), and keep the old configuration that has not been entered into the catalog.。
 *   替代走另一个朗读接口的,[Retirement.ttsProtocol] 写新接口,迁移时朗读配置一起换过去。
 *- [shutdowns]: Models that are not replaced on the same interface and are completely shut down upon expiration. Use it as usual before expiration; after expiration, this ability will be removed from the directory.,
 *Select its return built-in (read aloud to return to the system reading aloud), and write down the name to prompt the voice model page once; defaults and chat account derivation are no longer provided.。
 *If any model goes offline in the future, add it to these two tables.。
 */
object RetiredVoiceModels {
    data class Retirement(
        val host: String, val capability: VoiceCapability, val from: String, val to: String,
        /** 替代模型的朗读接口;null 表示和旧模型同一接口,只换 id。 */
        val ttsProtocol: TtsProtocol? = null,
    )

    /**[ids] doing [capability] on [host] are deprecated as of [date], with no replacement for the same interface.*/
    data class Shutdown(val host: String, val capability: VoiceCapability, val ids: Set<String>, val date: LocalDate)

    const val OPENAI_HOST = "api.openai.com"

    /** 来源:https://developers.openai.com/api/docs/deprecations */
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
        // 2027-01-06 下线;官方替代 gpt-realtime-2.1-mini 不支持 /v1/audio/speech,朗读改走 Realtime
        listOf("gpt-4o-mini-tts", "gpt-4o-mini-tts-2025-03-20", "gpt-4o-mini-tts-2025-12-15", "tts-1", "tts-1-hd").forEach {
            add(Retirement(OPENAI_HOST, VoiceCapability.TTS, it, "gpt-realtime-2.1-mini", TtsProtocol.OpenAiRealtimeSpeech))
        }
    }

    /** 现在没有到期停用、又没有替代的模型;以后有了往这里加。 */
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

    /** [id] 在 [host] 上做 [capability] 已下线时的那条替代;不在表里返回 null。 */
    fun retirement(host: String?, capability: VoiceCapability, id: String): Retirement? {
        if (host == null) return null
        return table.firstOrNull { it.capability == capability && it.from == id && it.host.equals(host, ignoreCase = true) }
    }

    /** [id] 在 [host] 上做 [capability] 已下线时的替代 id;不在表里返回 null。 */
    fun replacement(host: String?, capability: VoiceCapability, id: String): String? = retirement(host, capability, id)?.to

    /**Is there such an ID in the table (without looking at the host); used to save host queries for irrelevant models.*/
    fun listed(capability: VoiceCapability, id: String, list: List<Shutdown> = shutdowns): Boolean =
        table.any { it.capability == capability && it.from == id } || list.any { it.capability == capability && id in it.ids }

    /**If it is offline, replace it with an alternative ID, otherwise it will remain the same.*/
    fun current(host: String?, capability: VoiceCapability, id: String): String = replacement(host, capability, id) ?: id

    /**The host of the interface address (either https / wss); if it cannot be resolved, null will be returned.*/
    fun hostOf(url: String): String? = runCatching { URI(url.trim()).host }.getOrNull()
}
