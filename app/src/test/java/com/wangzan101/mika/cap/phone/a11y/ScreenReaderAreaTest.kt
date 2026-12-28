package com.wangzan101.mika.cap.phone.a11y

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Nodes whose area is 0 after clipping to the screen are not counted as content on the current screen ([ScreenReader.hasArea]):
 * their text does not go into texts and the node does not go into the window tree; nodes with area behave as before, and the element list additionally requires a minimum size.
 * Coordinates are pixel values after clip (clip turns a box entirely off screen into the empty box 0,0,0,0).
 */
class ScreenReaderAreaTest {
    @Test fun emptyRectAfterClipIsOffScreen() {
        assertFalse(ScreenReader.hasArea(0, 0, 0, 0))
    }

    @Test fun zeroWidthOrZeroHeightIsOffScreen() {
        // Clipped by the screen edge into a line: a row scrolled out of a list, a collapsed input field
        assertFalse(ScreenReader.hasArea(0, 2337, 1080, 2337))
        assertFalse(ScreenReader.hasArea(540, 100, 540, 400))
    }

    @Test fun invertedRectIsOffScreen() {
        assertFalse(ScreenReader.hasArea(100, 200, 90, 300))
        assertFalse(ScreenReader.hasArea(100, 200, 300, 150))
    }

    @Test fun anyPositiveAreaStaysOnScreen() {
        // Even 1 pixel wide/high counts as on screen (just too small to get an element id, which MIN_SIZE handles)
        assertTrue(ScreenReader.hasArea(0, 0, 1, 1))
        assertTrue(ScreenReader.hasArea(26, 703, 974, 774))
        assertTrue(ScreenReader.hasArea(0, 2300, 1080, 2340))
    }
}
