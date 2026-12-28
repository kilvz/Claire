package com.wangzan101.mika.assist

import android.content.Intent
import android.speech.RecognitionService
import android.speech.SpeechRecognizer

/**
 *Placeholder recognition service: Android requires the default digital assistant to also register a recognition service before it can be listed as an optional assistant. Claire does not do recognition for other apps,
 * An error will be reported immediately when the request comes; Claire's own voice input does not use it (see `voice/SystemSpeech.kt`: Skip Claire's own when selecting the recognition service)。
 *The full name in the list cannot be changed。
 */
class MikaRecognitionService : RecognitionService() {
    override fun onStartListening(recognizerIntent: Intent?, listener: Callback) {
        runCatching { listener.error(SpeechRecognizer.ERROR_CLIENT) }
    }

    override fun onStopListening(listener: Callback) = Unit

    override fun onCancel(listener: Callback) = Unit
}
