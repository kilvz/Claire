package com.wangzan101.mika.capsule

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** The center of a button in the sector (pixels, screen coordinates).*/
data class ArcSpot(val x: Int, val y: Int)

/**
 *Where is the sector button placed after clicking on the capsule (pure function): Taking the center of the capsule as the center of the circle, expand a circle toward the screen along the edge where the capsule stops. arc,
 *Row from top to bottom; parking on the left and parking on the right are mirrors of each other like。
 */
object ArcLayout {
    /** Button diameter (dp).*/
    const val BUTTON_DP = 46

    /** Arc radius (dp): When there are 6 buttons, it will be enlarged, and two adjacent ones will not be squeezed.*/
    fun radiusDp(n: Int): Int = if (n >= 6) 165 else 124

    /** The angle (degrees) spanned by the arc.*/
    fun spanDeg(n: Int): Int = if (n >= 6) 160 else 150

    /**
     * The centers of [n] buttons, from top to bottom. The capsule center is at ([cx], [cy]) and stops at [side]; the i-th button angle
   * θ = -span/2 + i·span/(n-1), center x = cx ∓ cos θ·R (stop on the right to subtract, stop on the left to add), y = cy + sin θ·R。
   * R is usually [radiusDp]; when the entire arc (from the upper edge of the top button to the lower edge of the bottom button) is higher than [bottom] - [top] (horizontal screen, input method pop-up),
   * Keep the span unchanged, shrink R until it just fits down, but not so much that two adjacent buttons are stacked together; shrink it until it can't be placed until it is released.。
   * Then move the whole thing up and down: the lower edge of the bottom button should not exceed [bottom], and the upper edge of the top button should not be less than [top] (if it still cannot fit, [top] will prevail.)。
   * [top]/[bottom] is [DockArea] to get rid of the top and bottom of the system bar。
     */
    fun spots(n: Int, side: DockSide, cx: Int, cy: Int, top: Int, bottom: Int, density: Float): List<ArcSpot> {
        if (n <= 0) return emptyList()
        val span = spanDeg(n).toDouble()
        val half = ceil(BUTTON_DP * density / 2).toInt()
        val r = fitRadius(n, span, radiusDp(n) * density.toDouble(), BUTTON_DP * density.toDouble(), bottom - top - 2 * half)
        val dir = if (side == DockSide.Right) -1 else 1
        // First round the offset and then subtract it, then the left and right sides will be strictly mirrored.
        val raw = List(n) { i ->
            val theta = Math.toRadians(if (n == 1) 0.0 else -span / 2 + i * span / (n - 1))
            ArcSpot(cx + dir * (cos(theta) * r).roundToInt(), cy + (sin(theta) * r).roundToInt())
        }
        val upper = raw.first().y - half
        val lower = raw.last().y + half
        // First move up until the bottom edge does not come out of the bottom, then move down until the upper edge does not come out of the top, the last step wins.
        var shift = minOf(0, bottom - lower)
        if (upper + shift < top) shift = top - upper
        return raw.map { it.copy(y = it.y + shift) }
    }

    /**
   * Aactual radius (pixels): The top and bottom of the center of the button can occupy [room] height. If it can be placed, use the original radius [nominal]; if it cannot be placed, shrink it to just right.,
   * But not less than the radius of the center of two adjacent buttons that is exactly one button diameter [button] apart. The rounding difference will be about 1px, leaving 1p at each end.x。
     */
    private fun fitRadius(n: Int, span: Double, nominal: Double, button: Double, room: Int): Double {
        if (n < 2) return nominal
        val reach = sin(Math.toRadians(span / 2))
        if (2 * reach * nominal <= room) return nominal
        val floor = button / (2 * sin(Math.toRadians(span / (n - 1) / 2))) + 1
        return maxOf((room - 1) / (2 * reach), floor).coerceAtMost(nominal)
    }
}
