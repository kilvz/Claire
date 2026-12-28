package com.wangzan101.mika.cap.phone.display

/* Conversion between touch points on the small window and virtual screen coordinates: the UI measures normalized coordinates, and at runtime they are restored by virtual screen size. */

/** Normalize a pixel position within the view to [0f, 1f]. */
fun normalizeTouchCoord(px: Float, extent: Int): Float {
    if (extent <= 0 || !px.isFinite()) return 0f
    return (px / extent.toFloat()).coerceIn(0f, 1f)
}

/** Scale a [0f, 1f] normalized coordinate to the virtual screen logical pixel range [0, displayExtent - 1]. */
fun scaleTouchToDisplay(norm: Float, displayExtent: Int): Float {
    if (displayExtent <= 1 || !norm.isFinite()) return 0f
    return (norm.coerceIn(0f, 1f) * (displayExtent - 1).toFloat()).coerceIn(0f, (displayExtent - 1).toFloat())
}
