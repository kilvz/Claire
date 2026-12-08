package com.wangzan101.mika.voice

/**
 *Speak without pressing your finger (click to start, such as "Speak" in the capsule sector, "Speak" in screen reading, or click the microphone on the assistant panel) to judge whether you have finished speaking by pressing the volume。
 *The mobile phone's built-in recognition will segment sentences by itself and give you the result after you finish speaking; the native voice package, the service provider's entire paragraph transcription, and the streaming recognition will not stop by themselves. Without this layer, the recording will continue until the limit.。
 *
 *Feed the volume of [SpeechEvent.Level] (0..1, the same scale as the waveform). After hearing speech (volume to [speechLevel]),
 *Even if [silenceMs] is lower than [quietLevel] continuously, even if you finish speaking; you have not heard the speech, and it will stop after [noSpeechMs] (the handover is empty, the interface says that you can't hear clearly)。
 *Only used in main thread。
 */
class SpeechEndDetector(
    private val speechLevel: Float = SPEECH_LEVEL,
    private val quietLevel: Float = QUIET_LEVEL,
    private val silenceMs: Long = SILENCE_MS,
    private val noSpeechMs: Long = NO_SPEECH_MS,
) {
    private var startedAt = -1L
    private var heard = false
    private var quietSince = -1L

    /**A volume is received; returning true indicates that the sentence is finished and it is time to wrap up.*/
    fun onLevel(level: Float, now: Long): Boolean {
        if (startedAt < 0) startedAt = now
        if (level >= speechLevel) {
            heard = true
            quietSince = -1L
            return false
        }
        if (!heard) return now - startedAt >= noSpeechMs
        if (level >= quietLevel) {
            quietSince = -1L
            return false
        }
        if (quietSince < 0) quietSince = now
        return now - quietSince >= silenceMs
    }

    companion object {
        const val SPEECH_LEVEL = 0.08f
        const val QUIET_LEVEL = 0.05f
        const val SILENCE_MS = 1_500L
        const val NO_SPEECH_MS = 8_000L
    }
}
