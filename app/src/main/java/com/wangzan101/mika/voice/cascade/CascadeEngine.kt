package com.wangzan101.mika.voice.cascade

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.DeskBackground
import com.wangzan101.mika.core.frontdesk.LlmBrain
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.StreamingTtsModel
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.model.TtsAudioPart
import com.wangzan101.mika.core.model.TtsCapabilities
import com.wangzan101.mika.core.model.TtsRequest
import com.wangzan101.mika.core.model.usage.ConversationMeter
import com.wangzan101.mika.frontdesk.deskModel
import com.wangzan101.mika.frontdesk.phoneEffortCap
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.VoiceSettings
import com.wangzan101.mika.settings.modelFor
import com.wangzan101.mika.core.model.Pcm16
import com.wangzan101.mika.voice.model.CallEngine
import com.wangzan101.mika.voice.model.SttSelection
import com.wangzan101.mika.voice.model.SttSelectionController
import com.wangzan101.mika.voice.model.VoiceErrorCategory
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import com.wangzan101.mika.voice.model.VoiceModelError
import com.wangzan101.mika.voice.model.VoiceModelRef
import com.wangzan101.mika.voice.model.VoiceSelections
import com.wangzan101.mika.voice.model.adapters.SttHooks
import com.wangzan101.mika.voice.ondevice.OnDeviceCatalog
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/** Which call is asking: the in-app voice call or an AI phone call (which may have its own models). */
enum class CallUse { InApp, Phone }

/** Why a standard call cannot start; each one has a settings page that fixes it. */
enum class StandardBlocker { NoListenModel, ListenNotConfigured, NoSpeakModel, SpeakNotConfigured, NoThinkModel }

/**
 * Builds standard (listen → think → speak) calls from the voice selections. Device speech recognition cannot hear
 * a call's audio, so listening always uses a service model.
 */
class CascadeEngine(private val context: Context, private val environment: VoiceModelEnvironment = VoiceModelEnvironment.get(context)) {
    private val selections: VoiceSelections get() = environment.catalog.state.value.selections

    fun engine(use: CallUse): CallEngine = when (use) {
        CallUse.InApp -> selections.resolvedEngine
        CallUse.Phone -> selections.resolvedCallEngine
    }

    /**
     * Which model is used for call dictation. The phone's built-in recognition cannot hear call audio; on-device voice packs only work if they emit a whole sentence at once ([OnDeviceCatalog.callCapable]),
     * token-by-token generators like Whisper are too slow (about 4 seconds for 5 seconds of speech); when only those exist you get [StandardBlocker.NoListenModel].
     */
    fun listenRef(use: CallUse): VoiceModelRef? {
        val shared = (selections.stt as? SttSelection.Model)?.ref
            ?.takeIf { it != SttSelectionController.SYSTEM_STT_REF && listenableInCall(it) }
        return when (use) {
            CallUse.InApp -> shared
            CallUse.Phone -> when (val own = selections.callStt) {
                null -> shared
                // The AI call picked a voice pack that cannot be used in calls: report that none is available, don't silently switch to the voice input one
                else -> own.takeIf(::listenableInCall)
            }
        }
    }

    private fun listenableInCall(ref: VoiceModelRef) = !OnDeviceCatalog.isOnDevice(ref) || OnDeviceCatalog.callCapable(ref)

    /**
     * Fallback chain for call dictation: same as the voice input chain, but voice packs unusable in calls are left out. When the head is an on-device pack, the cloud model chosen for voice input follows it,
     * so if on-device loading fails, a sentence times out (see [SttSelectionController.CALL_ON_DEVICE_BUDGET_MS]) or the pack is deleted, that sentence goes to the cloud and the call continues.
     */
    private fun listenBackups(listen: VoiceModelRef): List<VoiceModelRef> {
        val chain = environment.stt.backupsFor(listen).filter(::listenableInCall)
        if (!OnDeviceCatalog.isOnDevice(listen)) return chain
        val cloud = (selections.stt as? SttSelection.Model)?.ref
            ?.takeIf { it != listen && it != SttSelectionController.SYSTEM_STT_REF && !OnDeviceCatalog.isOnDevice(it) && configured(it) }
        return (chain + listOfNotNull(cloud)).distinct()
    }

    fun speakRef(use: CallUse): VoiceModelRef? = when (use) {
        CallUse.InApp -> selections.tts
        CallUse.Phone -> selections.callTts ?: selections.tts
    }

    /** The phone's own voice when calls have their own speak model, else the voice chosen for reading aloud. */
    private fun voice(use: CallUse): String? =
        selections.callTtsVoice.takeIf { use == CallUse.Phone && selections.callTts != null && it.isNotBlank() }
            ?: VoiceSettings.get(context).state.value.voice.takeIf { it.isNotBlank() && !(use == CallUse.Phone && selections.callTts != null) }

    /** Uses the same thinking model as the front desk (see [deskModel]). */
    private fun thinkModel(): ChatModel? = deskModel(context)

    /**
     * Lightweight model for the "said yes but never started" check (see [LlmBrain]), same as the chat page's front desk: a one-off call with its own fallback chain and retries for this purpose
     * (see [modelFor]). Null when no lightweight model is configured; [standardBrain] then uses the thinking model itself.
     */
    private fun judgeModel(): ChatModel? = ProviderStore.get(context).modelFor(ModelRole.Light)

    /**
     * Front desk for standard calls. [judge] checks whether the thinking model only agreed to start but never dispatched a task; when null, the thinking model itself is used (no lightweight model configured).
     * Tool sets that cannot dispatch work (AI calls) skip this check; [LlmBrain] decides based on the tools.
     */
    internal fun standardBrain(
        think: ChatModel,
        system: String,
        tools: List<ToolSpec>,
        background: DeskBackground?,
        judge: ChatModel?,
        recordRequest: Boolean,
    ): LlmBrain = LlmBrain(think, system, tools, background = background, log = { MikaLog.w(TAG, it) }, recordRequest = recordRequest,
        judge = judge ?: think)

    /** The first thing missing, or null when a standard call can start. Reads no secrets. */
    fun blocker(use: CallUse): StandardBlocker? {
        val listen = listenRef(use) ?: return StandardBlocker.NoListenModel
        if (!configured(listen)) return StandardBlocker.ListenNotConfigured
        val speak = speakRef(use) ?: return StandardBlocker.NoSpeakModel
        if (!configured(speak)) return StandardBlocker.SpeakNotConfigured
        if (thinkModel() == null) return StandardBlocker.NoThinkModel
        return null
    }

    private fun configured(ref: VoiceModelRef): Boolean = runCatching {
        val snapshot = environment.catalog.state.value
        val service = snapshot.services.firstOrNull { it.id == ref.serviceId } ?: return false
        snapshot.models.any { it.serviceId == ref.serviceId && it.id == ref.modelId } &&
            environment.accountResolver.credentialsConfigured(service)
    }.getOrDefault(false)

    /**
     * Opens a standard call. [instructions] are the call's own rules (phone policy, or the in-app voice rules);
     * [tools] are offered to the thinking model and surface as function calls. Throws [VoiceModelError] when
     * something is missing. [prior] seeds the thinking model's history with the conversation so far (only when the
     * brain has none yet); [background] is fetched before every model call (the front desk's task board and memory).
     */
    fun open(
        use: CallUse,
        instructions: String,
        tools: List<ToolSpec>,
        language: String?,
        prior: List<Turn> = emptyList(),
        background: DeskBackground? = null,
        meter: ConversationMeter? = null,
        /** Sentence selection for outbound persona calls (see [TurnPlanner]); closed by the caller. */
        planner: TurnPlanner? = null,
        /** When the model reply starts with one of these marks, the whole sentence is not spoken (persona focus rule). */
        ignoreMarks: List<String> = emptyList(),
    ): CascadeVoiceSession {
        blocker(use)?.let { throw VoiceModelError.IncompleteConfig("Standard call is not ready: $it") }
        val listen = listenRef(use)!!
        val speakRef = speakRef(use)!!
        // The other party is waiting on the line in an AI call: cap the thinking effort at low (reusing the model chosen in "Call method › Think", see phoneEffortCap)
        val think = (if (use == CallUse.Phone) deskModel(context, effortCap = phoneEffortCap) else thinkModel())
            ?: throw VoiceModelError.IncompleteConfig("No chat model")
        // When the selected model is the one used for read-aloud/voice input, carry its fallback chain (see backupsFor); a model chosen separately for AI calls carries none
        val tts = environment.tts.createSpeaker(context, speakRef, TtsCapabilities())
        val listenBackups = listenBackups(listen)
        // Start loading the on-device voice pack in the background now (about 2 seconds), so it doesn't weigh on the other party's first sentence
        environment.stt.prewarm(listen)
        val voice = voice(use)
        val speed = VoiceSettings.get(context).state.value.speed.takeIf { it > 0f && it != 1f }
        // The spoken-style note is only added once: the front desk's spoken-style prompt already carries it.
        val system = if (instructions.startsWith(LlmBrain.SPOKEN_STYLE)) instructions else LlmBrain.SPOKEN_STYLE + "\n\n" + instructions
        val brain = standardBrain(think, system, tools, background, judgeModel(), recordRequest = use == CallUse.InApp)
        brain.seed(prior)
        val s = selections
        return CascadeVoiceSession(
            brain = brain,
            listen = { feed -> environment.stt.start(context, listen, language, SttHooks(recorder = feed), listenBackups) },
            speak = { text ->
                val response = tts.synthesize(TtsRequest(text, voice = voice, speed = speed, format = "wav"))
                val wav = Pcm16.parseWav(response.bytes)
                    ?: throw VoiceModelError.Protocol(VoiceErrorCategory.UNSUPPORTED, "Speech is not WAV audio")
                CascadeVoiceSession.PcmAudioOut(Pcm16.toBytes(wav.samples), wav.sampleRate)
            },
            // In calls, synthesize and play at the same time (when the TTS service supports streaming PCM and speed is default); start speaking as soon as the first chunk arrives
            speakStream = if (use == CallUse.Phone) streamSpeaker(speakRef, voice, speed) else null,
            // The silence duration in settings is for in-app voice calls; on a phone call, 0.7 seconds after the other party stops counts as a sentence, but a shorter user setting wins
            silenceMs = (if (use == CallUse.Phone) minOf(s.silenceMs, PHONE_SILENCE_MS) else s.silenceMs)
                .coerceIn(VoiceSelections.MIN_SILENCE_MS, VoiceSelections.MAX_SILENCE_MS),
            bargeIn = s.bargeIn,
            // Carrier calls return Claire's own voice a bit late: audio within this window after playback truly finishes (progress reported by the player) is still treated as Claire speaking,
            // after that, for [PHONE_STRICT_TAIL_MS] only louder, longer sounds count (with the lower start threshold, late echo is more easily taken as the other side speaking)
            echoTailMs = if (use == CallUse.Phone) PHONE_ECHO_TAIL_MS else 0L,
            strictTailMs = if (use == CallUse.Phone) PHONE_STRICT_TAIL_MS else 0L,
            listenLevels = if (use == CallUse.Phone) PHONE_LEVELS else null,
            meter = meter,
            planner = planner,
            ignoreMarks = ignoreMarks,
        )
    }

    /**
     * Speech that plays while synthesizing (the service returns PCM chunks, see [StreamingTtsModel]); null when streaming is unsupported or speed is not the default, falling back to whole-sentence synthesis.
     * When a streaming request is rejected, [StreamingTtsModel.streamAudio] falls back to whole-sentence synthesis itself and delivers one complete audio.
     */
    private fun streamSpeaker(ref: VoiceModelRef, voice: String?, speed: Float?): ((String) -> Flow<CascadeVoiceSession.PcmAudioOut>)? {
        if (speed != null) return null
        val tts = runCatching { environment.tts.createSpeaker(context, ref, TtsCapabilities(formats = setOf("wav", "mp3", "pcm"))) }
            .getOrNull() as? StreamingTtsModel ?: return null
        return { text ->
            flow {
                tts.streamAudio(TtsRequest(text, voice = voice, format = "wav")).collect { part ->
                    when (part) {
                        is TtsAudioPart.Pcm -> emit(CascadeVoiceSession.PcmAudioOut(Pcm16.toBytes(Pcm16.downmix(Pcm16.toSamples(part.bytes), part.channels)), part.sampleRate))
                        is TtsAudioPart.Complete -> {
                            val wav = Pcm16.parseWav(part.response.bytes)
                                ?: throw VoiceModelError.Protocol(VoiceErrorCategory.UNSUPPORTED, "Speech is not WAV audio")
                            emit(CascadeVoiceSession.PcmAudioOut(Pcm16.toBytes(wav.samples), wav.sampleRate))
                        }
                    }
                }
            }
        }
    }

    internal companion object {
        const val TAG = "MikaCascade"
        /**
         * How late line echo arrives. Playback progress reflects the local playback track; the sound still has to go through baseband encoding and the network to the other side (reflected at their phone or a 2/4-wire conversion in the network) and back:
         * Mobile mouth-to-ear one-way delay is often 150–250ms (ITU-T G.114 recommends one-way under 150ms), round trip 300–500ms,
         * plus downlink recording buffering and the progress report interval (about 100ms), so 600ms is used. The other side speaking 600ms after Claire finishes is unaffected.
         */
        const val PHONE_ECHO_TAIL_MS = 600L
        /**
         * Phone downlink recording (VOICE_DOWNLINK / redirect) is much quieter than the phone microphone; measured speech from the other side is often 0.004–0.02, so the default 0.012 misses quiet speakers.
         * The downlink is a digital signal on the line with no room ambient noise; when line noise is high, the adaptive floor (floor × factor) still raises the threshold. Start threshold / keep ratio stay the same as the default.
         */
        /**
         * Phone downlink recording (VOICE_DOWNLINK / redirect) is much quieter than the phone microphone: line noise is about 3e-5, and quiet speech from the other side is only around 0.0015,
         * a 0.004 start threshold would miss the whole second half of quiet speech. Start 0.0008 (still over 25× the noise floor), keep 0.00056;
         * TV and street noise on their end is blocked by the relative threshold: during speech, anything below 5% of this utterance's own level counts as silence, so one sentence is not dragged on.
         * The noise floor minimum is lowered to 2e-5 so the adaptive floor can track the line's real noise. Unit test UtterancePhoneLevelsTest verifies against measured levels.
         */
        val PHONE_LEVELS = UtteranceDetector.Levels(start = 0.0008f, keep = 0.00056f, relativeKeep = 0.05f, minFloor = 0.00002f)
        /** Phone utterance break: this much silence after the other side stops counts as one sentence. */
        const val PHONE_SILENCE_MS = 700
        /** For this long after the echo tail, only louder, longer sounds count (UtteranceDetector's strict threshold). */
        const val PHONE_STRICT_TAIL_MS = 1_500L
    }
}
