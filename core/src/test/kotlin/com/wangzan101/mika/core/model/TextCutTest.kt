package com.wangzan101.mika.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class TextCutTest {
    private val emoji = "🎉"
    private val loneHigh = 0xD83C.toChar().toString()

    @Test fun aCutInsideAnEmojiStepsBackOneUnit() {
        assertEquals("ab", "ab$emoji tail".takeWhole(3))
        assertEquals("ab$emoji ", "ab$emoji tail".takeWhole(5))
    }

    /** When backing off would yield an empty string (limit is 1 and the text starts with an emoji), don't back off: this spot is still half a character, but the caller never gets an empty string. */
    @Test fun aOneUnitCutIsLeftAlone() {
        assertEquals(loneHigh, emoji.takeWhole(1))
    }

    /** Take the first character: emoji and characters with combining marks are returned whole, never half. */
    @Test fun firstWholeKeepsTheFirstCharacterInOnePiece() {
        assertEquals(emoji, "$emoji tail".firstWhole())
        assertEquals("e\u0301", "e\u0301x".firstWhole())
        assertEquals("模", "模型".firstWhole())
        assertEquals("", "".firstWhole())
    }

    @Test fun everythingElseIsTake() {
        val s = "a$emoji b"
        for (max in 0..s.length + 3) {
            val expected = if (max == 2) "a" else s.take(max)
            assertEquals("max=$max", expected, s.takeWhole(max))
        }
        assertEquals("", "".takeWhole(5))
        // The cut point isn't followed by a low surrogate (already malformed text): leave as is, don't trim further
        assertEquals("a$loneHigh", "a$loneHigh".takeWhole(5))
        assertEquals("a$loneHigh", "a${loneHigh}b".takeWhole(2))
    }

    @Test fun wholeEndCountsFromTheGivenStart() {
        val s = "xx ab$emoji tail"
        assertEquals(5, s.wholeEnd(3, 3))
        assertEquals(s.length, s.wholeEnd(3, 100))
        assertEquals(s.length, s.wholeEnd(s.length, 1))
    }

    @Test fun takeLastWholeStepsForwardOutOfAnEmoji() {
        assertEquals(" tail", "ab$emoji tail".takeLastWhole(6))
        assertEquals("$emoji tail", "ab$emoji tail".takeLastWhole(7))
        assertEquals("", "ab".takeLastWhole(0))
        assertEquals("ab", "ab".takeLastWhole(5))
    }
}
