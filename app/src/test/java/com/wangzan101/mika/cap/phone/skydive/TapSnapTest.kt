package com.wangzan101.mika.cap.phone.skydive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TapSnapTest {
    private val a = TapSnap.Box(100, 100, 200, 200)
    private val b = TapSnap.Box(300, 100, 400, 200)

    /** A tap inside a control stays as-is; a tap in empty space snaps to the center of the nearest control within the radius; if none is nearby, it stays put. */
    @Test fun snapsOnlyFromEmptySpaceToTheNearestTargetWithinRadius() {
        assertNull(TapSnap.snap(150, 150, listOf(a, b), 72))
        assertEquals(150 to 150, TapSnap.snap(220, 150, listOf(a, b), 72))
        assertEquals(350 to 150, TapSnap.snap(280, 150, listOf(a, b), 72))
        assertNull(TapSnap.snap(250, 400, listOf(a, b), 72))
        assertNull(TapSnap.snap(10, 10, emptyList(), 72))
    }
}
