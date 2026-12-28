package com.wangzan101.mika.capsule

import androidx.compose.ui.unit.IntRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.hypot

class ArcLayoutTest {
    // 1080×2400 screen, density 3, vertical placement range 120..2280, capsule center at x=1000 when docked on the right
    private val density = 3f
    private val top = 120
    private val bottom = 2280
    private val half = ArcLayout.BUTTON_DP * 3 / 2

    private fun right(n: Int, cy: Int = 1200) = ArcLayout.spots(n, DockSide.Right, 1000, cy, top, bottom, density)

    @Test fun fiveAndSixUseDifferentRadius() {
        assertEquals(124, ArcLayout.radiusDp(5))
        assertEquals(165, ArcLayout.radiusDp(6))
        assertEquals(150, ArcLayout.spanDeg(5))
        assertEquals(160, ArcLayout.spanDeg(6))
    }

    @Test fun rightSideFansLeftward() {
        val spots = right(5)
        assertEquals(5, spots.size)
        assertTrue(spots.all { it.x < 1000 })
        // the middle one (θ=0) is leftmost; the rest are ordered top to bottom
        assertEquals(spots[2], spots.minBy { it.x })
        assertEquals(spots.sortedBy { it.y }, spots)
        // Enough room: no shifting, no shrinking; the middle one sits right at the capsule center, and the outermost one is exactly one radius from the center
        assertEquals(1200, spots[2].y)
        assertEquals(1000 - 124 * 3, spots[2].x)
        val outer = hypot((spots[0].x - 1000).toDouble(), (spots[0].y - 1200).toDouble())
        assertEquals(124.0 * 3, outer, 1.0)
    }

    @Test fun leftSideMirrors() {
        for (n in listOf(5, 6)) {
            val l = ArcLayout.spots(n, DockSide.Left, 80, 1200, top, bottom, density)
            val r = right(n)
            assertEquals(r.size, l.size)
            l.zip(r).forEach { (a, b) ->
                assertEquals(-(b.x - 1000), a.x - 80)
                assertEquals(b.y, a.y)
            }
        }
    }

    @Test fun adjacentButtonsDoNotOverlap() {
        for (n in listOf(5, 6)) {
            right(n).zipWithNext().forEach { (a, b) ->
                assertTrue("n=$n $a $b", hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()) >= ArcLayout.BUTTON_DP * 3)
            }
        }
    }

    @Test fun buttonsStayInsideNearTopAndBottom() {
        for (n in listOf(5, 6)) for (cy in listOf(130, 2270)) {
            right(n, cy).forEach {
                assertTrue("n=$n cy=$cy $it", it.y - half >= top)
                assertTrue("n=$n cy=$cy $it", it.y + half <= bottom)
            }
        }
    }

    @Test fun sixButtonsShrinkToFitLandscape() {
        // Landscape 2400×1080: the placeable range is 72..1032 vertically, only 960px tall, so 6 buttons at the original radius would go off-screen
        val lTop = 72
        val lBottom = 1032
        val size = ArcLayout.BUTTON_DP * density
        for ((side, cx) in listOf(DockSide.Right to 2200, DockSide.Left to 200)) for (cy in listOf(100, 552, 1000)) {
            val spots = ArcLayout.spots(6, side, cx, cy, lTop, lBottom, density)
            assertEquals(6, spots.size)
            spots.forEach {
                assertTrue("$side cy=$cy $it", it.y - size / 2 >= lTop)
                assertTrue("$side cy=$cy $it", it.y + size / 2 <= lBottom)
            }
            spots.zipWithNext().forEach { (a, b) ->
                assertTrue("$side cy=$cy $a $b", hypot((a.x - b.x).toDouble(), (a.y - b.y).toDouble()) >= size)
            }
        }
    }

    /** The area taken up by the big window when the capsule center is at ([cx], [cy]) (56dp square). */
    private fun ballAt(cx: Int, cy: Int) = IntRect(cx - ball, cy - ball, cx + ball, cy + ball)
    private val ball = CapsuleController.BALL_DP * 3 / 2

    @Test fun frameMeasuresFromTheOuterEdge() {
        // The outer edge of the fan window sits one shadow margin beyond the outermost button (or the capsule, whichever is further out); when docked right it is placed from the screen's right edge, and labels extend at most to [inner]
        val pad = 24
        val spots = right(5)
        val f = ArcFrame.of(spots, DockSide.Right, 1000, 1200, screenWidth = 1080, inner = 36, half = half, pad = pad, keep = ballAt(1000, 1200))!!
        val outer = maxOf(spots.maxOf { it.x } + half, 1000 + ball) + pad
        val top = spots.minOf { it.y } - half - pad
        assertEquals(android.view.Gravity.TOP or android.view.Gravity.RIGHT, f.placement.gravity)
        assertEquals(1080 - outer, f.placement.x)
        assertEquals(top, f.placement.y)
        assertEquals(spots.map { ArcSpot(outer - it.x, it.y - top) }, f.spots)
        assertEquals(ArcSpot(outer - 1000, 1200 - top), f.from)
        assertEquals(outer - 36, f.reach)
        // Docked left is the mirror: placed from the left edge
        val left = ArcLayout.spots(5, DockSide.Left, 80, 1200, this.top, bottom, density)
        val g = ArcFrame.of(left, DockSide.Left, 80, 1200, screenWidth = 1080, inner = 1044, half = half, pad = pad, keep = ballAt(80, 1200))!!
        assertEquals(f.spots, g.spots)
        assertEquals(minOf(left.minOf { it.x } - half, 80 - ball) - pad, g.placement.x)
    }

    @Test fun frameCoversTheCapsule() {
        // Once the capsule is out of the way, its area must be inside the fan window: tapping the capsule spot again is caught by the fan to collapse, not leaked to the app underneath.
        // With 5 or 6 buttons the outermost one is further in than the capsule, so counting only buttons leaves the outer half of the capsule outside the window
        for (n in listOf(5, 6)) for (cy in listOf(130, 1200, 2270)) {
            val cx = 1000
            val keep = ballAt(cx, cy)
            val f = ArcFrame.of(right(n, cy), DockSide.Right, cx, cy, 1080, inner = 36, half = half, pad = 24, keep = keep)!!
            val windowRight = 1080 - f.placement.x
            val windowLeft = windowRight - f.cover.x
            val windowTop = f.placement.y
            assertTrue("n=$n cy=$cy", windowRight >= keep.right && windowLeft <= keep.left)
            assertTrue("n=$n cy=$cy", windowTop <= keep.top && windowTop + f.cover.y >= keep.bottom)
            // The capsule center (the start of the expand animation) is inside the window, at least one [ball] away from all four edges
            assertTrue("n=$n cy=$cy", f.from.x >= ball && f.from.y >= ball && f.cover.x - f.from.x >= ball && f.cover.y - f.from.y >= ball)
            // Docking on the left mirrors this
            val lx = 80
            val lk = ballAt(lx, cy)
            val g = ArcFrame.of(ArcLayout.spots(n, DockSide.Left, lx, cy, top, bottom, density), DockSide.Left, lx, cy, 1080, inner = 1044, half = half, pad = 24, keep = lk)!!
            assertTrue("left n=$n cy=$cy", g.placement.x <= lk.left && g.placement.x + g.cover.x >= lk.right)
            assertTrue("left n=$n cy=$cy", g.placement.y <= lk.top && g.placement.y + g.cover.y >= lk.bottom)
        }
        // When expanded into a pill (wider than a single ball), the entire strip is covered
        val pill = IntRect(1084 - 600, 1200 - 84, 1084, 1200 + 84)
        val p = ArcFrame.of(right(5), DockSide.Right, 1000, 1200, 1080, inner = 36, half = half, pad = 24, keep = pill)!!
        assertTrue(1080 - p.placement.x - p.cover.x <= pill.left)
    }
}
