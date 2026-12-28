package com.wangzan101.mika.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechEndDetectorTest {
    /** One volume value every 50ms, same as the recorder's chunks; returns the millisecond timestamp when "speech ended" is first detected, or null if it never is. */
    private fun SpeechEndDetector.feed(vararg spans: Pair<Float, Long>, from: Long = 0L): Long? {
        var t = from
        for ((level, ms) in spans) {
            val end = t + ms
            while (t < end) {
                if (onLevel(level, t)) return t
                t += 50
            }
        }
        return null
    }

    @Test fun endsAfterAPauseFollowingSpeech() {
        val at = SpeechEndDetector().feed(0.01f to 500L, 0.3f to 2_000L, 0.02f to 3_000L)
        // Silence starts at 2.5s, ends 1.5s later
        assertTrue(at != null && at in 3_950L..4_100L)
    }

    @Test fun shortPausesBetweenWordsDoNotEndIt() {
        val d = SpeechEndDetector()
        assertTrue(d.feed(0.3f to 1_000L, 0.02f to 1_000L, 0.3f to 1_000L, 0.02f to 1_000L, 0.3f to 1_000L) == null)
    }

    @Test fun backgroundHumBetweenQuietAndSpeechKeepsListening() {
        // After speech, volume staying between the two thresholds (e.g. still speaking quietly): not counted as silence
        assertTrue(SpeechEndDetector().feed(0.3f to 500L, 0.06f to 5_000L) == null)
    }

    @Test fun nothingSaidStopsAfterTheNoSpeechLimit() {
        val d = SpeechEndDetector()
        assertTrue(d.feed(0.02f to 7_900L) == null)
        assertTrue(d.onLevel(0.02f, 8_000L))
    }

    @Test fun speechResetsTheSilenceClock() {
        val d = SpeechEndDetector()
        d.feed(0.3f to 500L, 0.02f to 1_400L)
        assertFalse(d.onLevel(0.3f, 1_900L))
        assertFalse(d.onLevel(0.02f, 3_000L))
        assertTrue(d.onLevel(0.02f, 4_500L))
    }
}
