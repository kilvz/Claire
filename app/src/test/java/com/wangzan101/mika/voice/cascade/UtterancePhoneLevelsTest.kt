package com.wangzan101.mika.voice.cascade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/**
 * Reproduces the downlink levels of a real measured phone call: noise floor about 3e-5, the other party first speaks loudly (about 0.018), pauses, then speaks softly (about 0.0015).
 * The old phone speech-onset threshold of 0.004 only cut out the first sentence; the soft second half was missed entirely.
 */
class UtterancePhoneLevelsTest {
    private val rate = 16_000

    private fun tone(ms: Int, rms: Float): List<ShortArray> {
        val amp = rms * 32768f * 1.4142f
        val n = rate * ms / 1000
        val s = ShortArray(n) { i -> (amp * sin(2 * PI * 220 * i / rate)).toInt().toShort() }
        return s.toList().chunked(320).map { it.toShortArray() }
    }

    private fun run(d: UtteranceDetector, frames: List<ShortArray>): List<Pair<Int, Int>> {
        val out = mutableListOf<Pair<Int, Int>>()
        var t = 0
        var start = -1
        for (f in frames) {
            when (d.push(f)) {
                UtteranceDetector.Signal.Start -> start = t
                UtteranceDetector.Signal.End -> { out += start to t; start = -1 }
                else -> Unit
            }
            t += 20
        }
        if (start >= 0) out += start to -1
        return out
    }

    private fun call(): List<ShortArray> =
        tone(3000, 0.00003f) + tone(600, 0.018f) + tone(900, 0.00003f) + tone(1100, 0.0015f) + tone(3000, 0.00003f)

    private fun phone(levels: UtteranceDetector.Levels = CascadeEngine.PHONE_LEVELS) =
        UtteranceDetector(CascadeEngine.PHONE_SILENCE_MS, rate, maxUtteranceMs = 10_000, minStart = levels.start,
            minKeep = levels.keep, relativeKeep = levels.relativeKeep, minFloor = levels.minFloor)

    @Test fun oldPhoneLevelsDropTheQuietHalf() {
        assertEquals(1, run(phone(UtteranceDetector.Levels(start = 0.004f, keep = 0.0028f)), call()).size)
    }

    @Test fun phoneLevelsHearBothHalves() {
        val cuts = run(phone(), call())
        assertEquals(2, cuts.size)
        // The second sentence is counted from its quiet onset and ends about 0.7 seconds after speech stops, rather than being dragged to the 10-second cap by the noise floor
        assertTrue(cuts[1].first in 4400..4700)
        assertTrue(cuts[1].second in 6100..6500)
    }

    @Test fun lineNoiseAloneOpensNothing() {
        val noise = tone(5000, 0.00003f) + tone(40, 0.0002f) + tone(5000, 0.00003f)
        assertEquals(0, run(phone(), noise).size)
    }
}
