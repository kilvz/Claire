package com.wangzan101.mika.miniapp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Recorded natively that "the user just tapped the page": valid for about 2 seconds; a single tap allows only one dispatch. */
class PageTouchTest {
    private var now = 10_000L
    private val touch = PageTouch { now }

    @Test fun neverTouchedIsNoTouch() {
        assertFalse(touch.takeTouch())
    }

    @Test fun freshTouchCountsOnce() {
        touch.touched()
        now += 1_500
        assertTrue(touch.takeTouch())
        // The same tap must not dispatch a second time (the page script may fire repeatedly in the meantime)
        assertFalse(touch.takeTouch())
    }

    @Test fun staleTouchDoesNotCount() {
        touch.touched()
        now += PageTouch.WINDOW_MS + 1
        assertFalse(touch.takeTouch())
        // The expired one is consumed as well; only a fresh tap counts
        touch.touched()
        assertTrue(touch.takeTouch())
    }

    @Test fun latestTouchWins() {
        touch.touched()
        now += 5_000
        touch.touched()
        now += 100
        assertTrue(touch.takeTouch())
    }
}
