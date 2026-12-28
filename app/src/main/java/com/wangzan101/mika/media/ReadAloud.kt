package com.wangzan101.mika.media

import android.content.Context
import com.wangzan101.mika.core.model.TtsModel
import com.wangzan101.mika.core.model.TtsRequest
import com.wangzan101.mika.settings.VoiceSettings
import com.wangzan101.mika.voice.splitForSpeech
import com.wangzan101.mika.voice.model.TtsSelectionController

/**
 * Read-aloud entry: the model is resolved from the catalog and created through the same controller/registry; voice and speed stay in [settings].
 * No length limit: the whole reply is split into sentences and read one segment at a time. When the model supports streaming and the speed is 1.0, it synthesizes while reading; otherwise the player falls back to synthesizing whole segments.
 * Silently skips when no model is selected, the master switch is off, or the text is empty; resolution failures are thrown to the caller for display.
 */
internal suspend fun readAloud(
    text: String,
    settings: VoiceSettings,
    context: Context,
    tts: TtsSelectionController,
    play: suspend (TtsModel, List<TtsRequest>, Boolean) -> Unit,
) {
    val state = settings.state.value
    if (!state.enabled) return
    val ref = tts.current() ?: return
    val protocol = tts.requireModel(ref).model.tts?.protocol ?: return
    val caps = settings.capabilities(protocol)
    if (text.isBlank()) return
    val model = tts.createSpeaker(context, ref, caps)
    play(model, speechRequests(text, state.voice, state.speed), streamable(state.speed))
}

/** Streaming is only used at normal speed (the synthesize-while-reading interface takes no speed); whether the model itself can stream is decided by the player. */
internal fun streamable(speed: Float): Boolean = speed == 1f

/**
 * Each segment stays within the provider's single-request length, so any reply length can be read to the end; the first segment is short, so speech starts quickly.
 * All models use segments: for models that cannot stream, the player synthesizes the next segment while playing the current one.
 */
internal fun speechRequests(text: String, voice: String, speed: Float): List<TtsRequest> =
    splitForSpeech(text).map { segment -> TtsRequest(segment, voice.ifBlank { null }, speed, "wav") }
