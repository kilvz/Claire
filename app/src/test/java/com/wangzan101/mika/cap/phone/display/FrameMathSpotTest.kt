package com.wangzan101.mika.cap.phone.display

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameMathSpotTest {
    private val w = 320
    private val h = 360

    /** White background; when [filled], there is an 8×8 dark green square in the center (a checked checkbox after indenting the preview frame). */
    private fun frame(filled: Boolean): (Int, Int) -> Int {
        val px = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        if (filled) for (y in 176 until 184) for (x in 156 until 164) px[y * w + x] = 0xFF107C10.toInt()
        return { x, y -> px[y.coerceIn(0, h - 1) * w + x.coerceIn(0, w - 1)] }
    }

    @Test fun spotIsCentredOnThePoint() {
        val s = FrameMath.spot(w, h, frame(filled = true), 160, 180)
        assertEquals(FrameMath.SPOT_SAMPLES * FrameMath.SPOT_SAMPLES, s.size)
        // The spot spans from inside the square to outside: dark at the center, white at the corners
        assertTrue("${s[12]}", s[12] < 100)
        assertTrue("${s[0]}", s[0] > 200)
        assertTrue("${s[24]}", s[24] > 200)
    }

    // The coarse full-screen grid only counts when all 3 cells change: a single checkbox changes only 1 cell, so the coarse grid can't detect it; the small spot can
    @Test fun aSmallSolidChangeIsSeenByTheSpotButNotByTheGrid() {
        val before = frame(filled = false)
        val after = frame(filled = true)
        assertFalse(FrameMath.differs(FrameMath.lumaGrid(w, h, before), FrameMath.lumaGrid(w, h, after)))
        assertTrue(FrameMath.spotDiffers(FrameMath.spot(w, h, before, 160, 180), FrameMath.spot(w, h, after, 160, 180)))
    }

    @Test fun anUntouchedSpotDoesNotDiffer() {
        assertFalse(FrameMath.spotDiffers(FrameMath.spot(w, h, frame(false), 40, 40), FrameMath.spot(w, h, frame(true), 40, 40)))
        assertFalse(FrameMath.spotDiffers(null, FrameMath.spot(w, h, frame(true), 160, 180)))
    }

    // Both samples must differ from before the action and match each other: things that stay after being checked count, a blinking cursor does not
    @Test fun settledNeedsBothSamplesChangedAndAlike() {
        val before = FrameMath.spot(w, h, frame(filled = false), 160, 180)
        val on = FrameMath.spot(w, h, frame(filled = true), 160, 180)
        val off = FrameMath.spot(w, h, frame(filled = false), 160, 180)
        assertTrue(FrameMath.spotSettled(before, on, on))
        assertFalse(FrameMath.spotSettled(before, on, off))
        assertFalse(FrameMath.spotSettled(before, off, on))
        assertFalse(FrameMath.spotSettled(before, off, off))
        assertFalse(FrameMath.spotSettled(null, on, on))
    }
}
