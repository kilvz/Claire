package com.wangzan101.mika.voice.model

import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.settings.ProviderConfig
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A voice model a connected chat account can provide but that is not in the voice catalog yet. */
data class ProviderVoiceOffer(val provider: Provider, val model: VoiceModel)

/**
 * Voice models a chat account provides by itself, so users never register the same account twice.
 * Only official hosts with a published audio API are matched; anything else goes through the custom form.
 */
object ProviderVoiceOffers {
    fun serviceId(providerId: String) = "provider:$providerId"

    fun offers(provider: Provider): List<VoiceModel> {
        val url = provider.baseUrl.toHttpUrlOrNull() ?: return emptyList()
        if (!url.isHttps) return emptyList()
        val service = serviceId(provider.id)
        return when {
            url.host == OPENAI_HOST && provider.kind in OPENAI_KINDS -> listOfNotNull(
                VoiceModel(service, VoiceVendors.OPENAI_STT, VoiceVendors.OPENAI_STT, stt = SttBinding(SttProtocol.AudioTranscriptions)),
                VoiceVendors.openAiTts().firstOrNull()?.let { VoiceModel(service, it, it, tts = TtsBinding(TtsProtocol.OpenAiSpeech)) },
                VoiceModel(service, VoiceVendors.OPENAI_REALTIME, VoiceVendors.OPENAI_REALTIME,
                    realtime = RealtimeBinding(RealtimeProtocol.OpenAiRealtime)),
            )
            url.host == GEMINI_HOST && provider.kind == ProviderConfig.Kind.Gemini -> listOf(
                VoiceModel(service, VoiceVendors.GEMINI_STT, VoiceVendors.GEMINI_STT, stt = SttBinding(SttProtocol.GeminiInline)),
                VoiceVendors.GEMINI_TTS.first().first.let { VoiceModel(service, it, it, tts = TtsBinding(TtsProtocol.GeminiTts)) },
            )
            url.host == MIMO_HOST && provider.kind == ProviderConfig.Kind.OpenAiCompat -> listOf(
                VoiceModel(service, VoiceVendors.MIMO_TTS, VoiceVendors.MIMO_TTS, tts = TtsBinding(TtsProtocol.ChatCompletionsAudio,
                    voice = VoiceVendors.MIMO_VOICES.first(), voices = VoiceVendors.MIMO_VOICES)),
            )
            else -> emptyList()
        }
    }

    /** Offers from [providers] whose capability is not already in the catalog for that model. */
    fun pending(providers: List<Provider>, snapshot: VoiceCatalogSnapshot): List<ProviderVoiceOffer> =
        providers.flatMap { provider ->
            offers(provider).filter { offer ->
                val existing = snapshot.models.firstOrNull { it.serviceId == offer.serviceId && it.id == offer.id }
                existing == null || !existing.capabilities.containsAll(offer.capabilities)
            }.map { ProviderVoiceOffer(provider, it) }
        }

    /**
     * Writes [offer] into the catalog under the account's provider service and returns the capability reference.
     * An existing service keeps its identity (so verifications survive); an existing model keeps its bindings.
     */
    fun adopt(catalog: VoiceCatalogStore, provider: Provider, offer: VoiceModel, capability: VoiceCapability): VoiceModelRef {
        require(capability in offer.capabilities) { "Offer does not provide $capability" }
        val service = serviceId(provider.id)
        val snapshot = catalog.state.value
        if (snapshot.services.none { it.id == service }) {
            catalog.upsertService(VoiceService(service, provider.name, VoiceAccount.ExistingProvider(provider.id)))
        }
        val existing = snapshot.models.firstOrNull { it.serviceId == service && it.id == offer.id }
        val merged = existing?.copy(
            stt = existing.stt ?: offer.stt,
            tts = existing.tts ?: offer.tts,
            realtime = existing.realtime ?: offer.realtime,
        ) ?: offer.copy(serviceId = service)
        if (merged != existing) catalog.upsertModel(merged)
        return VoiceModelRef(service, offer.id, capability)
    }

    private const val OPENAI_HOST = RetiredVoiceModels.OPENAI_HOST
    private const val GEMINI_HOST = "generativelanguage.googleapis.com"
    private const val MIMO_HOST = "api.xiaomimimo.com"
    private val OPENAI_KINDS = setOf(ProviderConfig.Kind.OpenAiCompat, ProviderConfig.Kind.OpenAiResponses)
}
