package com.wangzan101.mika.cap.phone.display

import kotlin.math.abs

/**
 * Coarse frame judgement that only needs a pixel-reader function and no Android classes (so it is testable on the JVM).
 * [pixel] returns the ARGB color at (x, y).
 */
object FrameMath {
    const val GRID_W = 12
    const val GRID_H = 24
    private const val CELL_SAMPLES = 4
    private const val CELL_DELTA = 16
    private const val MIN_CELLS = 3
    private const val PAGE_SHARE = 0.25
    private const val BLACK_SAMPLES = 24
    private const val BLACK_LEVEL = 8

    /** Take 5×5 points from the small area where you clicked. At least 2 points will be considered changed if they have obviously changed.*/
    const val SPOT_SAMPLES = 5
    const val SPOT_MIN_POINTS = 2

    /** Cut the picture into [GRID_W]×[GRID_H] grids, and take the average brightness of 4×4 points in each grid.*/
    fun lumaGrid(width: Int, height: Int, pixel: (Int, Int) -> Int): IntArray {
        val out = IntArray(GRID_W * GRID_H)
        val cw = width / GRID_W
        val ch = height / GRID_H
        if (cw == 0 || ch == 0) return out
        for (gy in 0 until GRID_H) for (gx in 0 until GRID_W) {
            var sum = 0L
            for (sy in 0 until CELL_SAMPLES) for (sx in 0 until CELL_SAMPLES) {
                sum += luma(pixel(gx * cw + sx * cw / CELL_SAMPLES, gy * ch + sy * ch / CELL_SAMPLES))
            }
            out[gy * GRID_W + gx] = (sum / (CELL_SAMPLES * CELL_SAMPLES)).toInt()
        }
        return out
    }

    /** The frame counts as changed only when enough cells get clearly brighter or darker; small changes such as a blinking cursor do not count. */
    fun differs(a: IntArray?, b: IntArray?): Boolean {
        if (a == null || b == null || a.size != b.size) return false
        return a.indices.count { abs(a[it] - b[it]) > CELL_DELTA } >= MIN_CELLS
    }

    /** At least [PAGE_SHARE] of the cells changed: a whole page turned (or the entire screen is moving), not a local change such as an avatar animation, cursor or progress spinner. */
    fun pageChanged(a: IntArray?, b: IntArray?): Boolean {
        if (a == null || b == null || a.size != b.size) return false
        return a.indices.count { abs(a[it] - b[it]) > CELL_DELTA } >= a.size * PAGE_SHARE
    }

    /** The frame counts as fully black only when at least 99.5% of the evenly sampled points have every channel ≤ [BLACK_LEVEL]. */
    fun isBlack(width: Int, height: Int, pixel: (Int, Int) -> Int): Boolean {
        if (width <= 1 || height <= 1) return false
        var dark = 0
        val total = BLACK_SAMPLES * BLACK_SAMPLES
        for (gy in 0 until BLACK_SAMPLES) for (gx in 0 until BLACK_SAMPLES) {
            val p = pixel(gx * (width - 1) / (BLACK_SAMPLES - 1), gy * (height - 1) / (BLACK_SAMPLES - 1))
            if ((p shr 16 and 0xff) <= BLACK_LEVEL && (p shr 8 and 0xff) <= BLACK_LEVEL && (p and 0xff) <= BLACK_LEVEL) dark++
        }
        return dark * 1000 >= total * 995
    }

    /** Take the brightness of 5×5 points in a small area with (x, y) as the center and a side length of 1/20 of the short side of the picture.*/
    fun spot(width: Int, height: Int, pixel: (Int, Int) -> Int, x: Int, y: Int): IntArray {
        val half = maxOf(2, minOf(width, height) / 20 / 2)
        val out = IntArray(SPOT_SAMPLES * SPOT_SAMPLES)
        for (sy in 0 until SPOT_SAMPLES) for (sx in 0 until SPOT_SAMPLES) {
            val px = (x - half + sx * half * 2 / (SPOT_SAMPLES - 1)).coerceIn(0, width - 1)
            val py = (y - half + sy * half * 2 / (SPOT_SAMPLES - 1)).coerceIn(0, height - 1)
            out[sy * SPOT_SAMPLES + sx] = luma(pixel(px, py))
        }
        return out
    }

    /** The brightness of at least [SPOT_MIN_POINTS] points in this small area has changed significantly.*/
    fun spotDiffers(a: IntArray?, b: IntArray?): Boolean {
        if (a == null || b == null || a.size != b.size) return false
        return a.indices.count { abs(a[it] - b[it]) > CELL_DELTA } >= SPOT_MIN_POINTS
    }

    /** The two samples taken after the action are different from those before the action, but they are the same between the two times: the change is retained, but the cursor is not flashing.*/
    fun spotSettled(before: IntArray?, first: IntArray?, second: IntArray?): Boolean =
        spotDiffers(before, first) && spotDiffers(before, second) && !spotDiffers(first, second)

    private fun luma(p: Int) = ((p shr 16 and 0xff) * 3 + (p shr 8 and 0xff) * 6 + (p and 0xff)) / 10
}
