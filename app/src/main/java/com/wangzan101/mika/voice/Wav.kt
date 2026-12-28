package com.wangzan101.mika.voice

import com.wangzan101.mika.core.model.Pcm16

/** Converts between 16-bit mono PCM and standard WAV (44-byte header + little-endian data): for uploading to a vendor transcription API, or reading back a local recording. */
object Wav {
    const val RATE = 16_000

    fun encode(pcm16: ShortArray, rate: Int = RATE): ByteArray = Pcm16.wav(Pcm16.toBytes(pcm16), rate)

    /**
     * Extracts the PCM samples from a 16-bit mono WAV (little-endian). It scans chunks for `data`, so other chunks before it (LIST and the like) still read;
     * When no `data` chunk is found, treat the data after the standard 44-byte header as the samples. No resampling, no mixing; the format must match [encode]. See [Pcm16.rawSamples].
     */
    fun decode(wav: ByteArray): ShortArray = Pcm16.rawSamples(wav)

    /** An all-zero silent WAV, used to probe whether a model can transcribe (no real recording needed). */
    fun silence(ms: Int, rate: Int = RATE): ByteArray = encode(ShortArray(rate * ms / 1000), rate)
}
