package com.wangzan101.mika.voice.model

import com.wangzan101.mika.calls.CallRealtimeProvider
import com.wangzan101.mika.voice.model.adapters.AndroidSystemSttAdapter
import com.wangzan101.mika.voice.model.adapters.AndroidSystemTtsAdapter
import com.wangzan101.mika.voice.model.adapters.BailianSttAdapter
import com.wangzan101.mika.voice.model.adapters.DoubaoSttAdapter
import com.wangzan101.mika.voice.model.adapters.FunAsrSttAdapter
import com.wangzan101.mika.voice.model.adapters.GeminiTtsAdapter
import com.wangzan101.mika.voice.model.adapters.OpenAiRealtimeAdapter
import com.wangzan101.mika.voice.model.adapters.OpenAiRealtimeSpeechTtsAdapter
import com.wangzan101.mika.voice.model.adapters.OpenAiSpeechTtsAdapter
import com.wangzan101.mika.voice.model.adapters.ProviderSttAdapter
import com.wangzan101.mika.voice.model.adapters.RealtimeAdapter
import com.wangzan101.mika.voice.model.adapters.SttAdapter
import com.wangzan101.mika.voice.model.adapters.TtsAdapter
import com.wangzan101.mika.voice.model.adapters.VendorSttAdapter
import com.wangzan101.mika.voice.model.adapters.VendorTtsAdapter
import com.wangzan101.mika.voice.model.adapters.VolcDuplexRealtimeAdapter
import com.wangzan101.mika.voice.vendors.GeminiLiveRealtimeAdapter

class VoiceAdapterRegistry(
    sttAdapters: List<SttAdapter> = defaultSttAdapters(),
    ttsAdapters: List<TtsAdapter> = listOf(
        OpenAiSpeechTtsAdapter(),
        OpenAiRealtimeSpeechTtsAdapter(),
        GeminiTtsAdapter(),
        AndroidSystemTtsAdapter(),
    ) + VendorTtsAdapter.PROTOCOLS.map(::VendorTtsAdapter),
    realtimeAdapters: List<RealtimeAdapter> = listOf(
        VolcDuplexRealtimeAdapter(),
        OpenAiRealtimeAdapter(),
        GeminiLiveRealtimeAdapter(),
    ),
) {
    private val stt = sttAdapters.associateBy { it.protocol }
    private val tts = ttsAdapters.associateBy { it.protocol }
    private val realtime = realtimeAdapters.associateBy { it.protocol }

    fun stt(model: ResolvedVoiceModel): SttAdapter {
        val binding = model.model.stt ?: throw VoiceModelError.Unsupported(VoiceCapability.STT)
        return stt[binding.protocol] ?: throw VoiceModelError.Unsupported(VoiceCapability.STT, binding.protocol.name)
    }

    fun tts(model: ResolvedVoiceModel): TtsAdapter {
        val binding = model.model.tts ?: throw VoiceModelError.Unsupported(VoiceCapability.TTS)
        return tts[binding.protocol] ?: throw VoiceModelError.Unsupported(VoiceCapability.TTS, binding.protocol.name)
    }

    companion object {
        /**
         * Recognition protocols that do not depend on the device. On-device packs ([com.wangzan101.mika.voice.model.adapters.OnDeviceSttAdapter])
         * need the app's files directory and the shared model, which [VoiceModelEnvironment.get] adds separately.
         */
        fun defaultSttAdapters(): List<SttAdapter> = listOf(
            AndroidSystemSttAdapter(),
            ProviderSttAdapter(SttProtocol.AudioTranscriptions),
            ProviderSttAdapter(SttProtocol.ChatInputAudio),
            ProviderSttAdapter(SttProtocol.GeminiInline),
            DoubaoSttAdapter(),
            FunAsrSttAdapter(),
            BailianSttAdapter(),
        ) + VendorSttAdapter.PROTOCOLS.map(::VendorSttAdapter)
    }

    /**
     * Connection implementation for one realtime protocol, bypassing the models in the catalog: the legacy archive path, and callers that handle raw connection errors themselves
     * (in-app voice calls, voice task dispatch) take it from here by the protocol on the archive, instead of picking a provider's client themselves.
     */
    fun realtimeProvider(protocol: RealtimeProtocol): CallRealtimeProvider =
        realtime[protocol]?.provider
            ?: throw VoiceModelError.Unsupported(VoiceCapability.REALTIME, protocol.name)

    fun realtime(model: ResolvedVoiceModel): RealtimeAdapter {
        val binding = model.model.realtime ?: throw VoiceModelError.Unsupported(VoiceCapability.REALTIME)
        return realtime[binding.protocol]
            ?: throw VoiceModelError.Unsupported(VoiceCapability.REALTIME, binding.protocol.name)
    }
}
