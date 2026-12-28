package com.wangzan101.mika.cap.phone.skydive

import kotlin.math.hypot

/**
 * When a Skydive tap is slightly off, snap to the nearest tappable control (same idea as the retry tap in Claire tasks when a tap misses; works for all apps).
 * [targets] are the bounds of the tappable controls on screen (left, top, right, bottom, in pixels).
 * - The tap lands inside a control: tap as-is (null);
 * - It lands on empty space and a control is within [radius]: tap the center of the nearest control instead;
 * - Nothing nearby either: tap as-is (null), no guessing.
 */
internal object TapSnap {
    data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        fun contains(x: Int, y: Int) = x in left until right && y in top until bottom
        fun center() = (left + right) / 2 to (top + bottom) / 2
        /** Shortest distance from the point to this box (0 when inside). */
        fun distance(x: Int, y: Int): Double {
            val dx = maxOf(left - x, 0, x - (right - 1)).toDouble()
            val dy = maxOf(top - y, 0, y - (bottom - 1)).toDouble()
            return hypot(dx, dy)
        }
    }

    fun snap(x: Int, y: Int, targets: List<Box>, radius: Int): Pair<Int, Int>? {
        if (targets.any { it.contains(x, y) }) return null
        val nearest = targets.minByOrNull { it.distance(x, y) } ?: return null
        return if (nearest.distance(x, y) <= radius) nearest.center() else null
    }
}
