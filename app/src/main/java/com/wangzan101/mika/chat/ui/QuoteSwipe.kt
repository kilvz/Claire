package com.wangzan101.mika.chat.ui

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaMotion
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs

/** Usually swipe past 88dp to quote. When a short reply hugs the starting edge, leave 8dp for release as much as possible. All distances are in dp. */
internal class QuoteSwipe(room: Float) {
    private val threshold = (room - 8f).coerceIn(36f, 88f)
    val travelAtThreshold = minOf(60f, threshold)
    var progress = 0f
        private set
    var shouldQuote = false
        private set
    private var signalled = false

    /** Dragging back within the threshold immediately retracts the highlight; crossing again can still quote, but only one vibration per press-to-release. */
    fun update(distance: Float, released: Boolean): Boolean {
        progress = (distance / threshold).coerceIn(0f, 2f)
        shouldQuote = released && progress >= 1f
        if (progress < 1f || signalled) return false
        signalled = true
        return true
    }
}

/** Opposite direction from the sidebar. Only moves the drawn content; the press position and long-press menu anchor stay in place. */
@Composable
internal fun Modifier.swipeToQuote(
    host: MessageMenuHost,
    key: String,
    bounds: State<Rect>,
    onQuote: () -> Unit,
): Modifier {
    val direction = LocalLayoutDirection.current
    val sign = if (direction == LayoutDirection.Rtl) 1f else -1f
    val view = LocalView.current
    val insets = WindowInsets.systemGestures
    val haptic = LocalHapticFeedback.current
    val reduceMotion = MikaTheme.reduceMotion
    val colors = MikaTheme.colors
    val icon = rememberVectorPainter(MikaIcons.Quote)
    // On recomposition of the same message only the release callback is updated; drag and rebound continue. Row keys are reused when switching conversations, distinguished by host.
    val latestQuote by rememberUpdatedState(onQuote)
    var progress by remember(host, key, direction, reduceMotion) { mutableFloatStateOf(0f) }
    var travel by remember { mutableFloatStateOf(0f) }
    var hintY by remember { mutableFloatStateOf(0f) }
    return pointerInput(host, key, direction, reduceMotion) {
        val edge = 24.dp.roundToPx()
        val slop = viewConfiguration.touchSlop
        coroutineScope {
            var rebound: Job? = null
            awaitEachGesture {
                // Long-press detection consumes the down. While moving, still let inner horizontal-scrolling code blocks, tables, etc. handle it first.
                val down = awaitFirstDown(requireUnconsumed = false)
                if (down.type != PointerType.Touch) return@awaitEachGesture
                val x = bounds.value.left + down.position.x
                val right = view.rootView.width - x
                if (x <= maxOf(edge, insets.getLeft(this, direction)) ||
                    right <= maxOf(edge, insets.getRight(this, direction))
                ) return@awaitEachGesture

                val swipe = QuoteSwipe(room = (if (sign < 0) x else right) / density)
                var dragging = false
                try {
                    while (true) {
                        val change = awaitPointerEvent().changes.singleOrNull() ?: break
                        if (change.id != down.id || change.isConsumed) break
                        val delta = change.position - down.position
                        val distance = sign * delta.x
                        if (!dragging) {
                            if (!change.pressed || change.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) break
                            if (maxOf(abs(delta.x), abs(delta.y)) < slop) {
                                awaitPointerEvent(PointerEventPass.Final)
                                if (change.isConsumed) break
                                continue
                            }
                            if (distance < slop || distance < 1.5f * abs(delta.y)) break
                            rebound?.cancel()
                            dragging = true
                            travel = minOf(size.width.toFloat(), swipe.travelAtThreshold * density)
                            hintY = down.position.y
                        }
                        change.consume()
                        if (swipe.update(distance / density, released = !change.pressed)) {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        progress = swipe.progress
                        if (swipe.shouldQuote) latestQuote()
                        if (!change.pressed) break
                    }
                } finally {
                    if (dragging) rebound = launch {
                        animate(progress, 0f, animationSpec = MikaMotion.switch(reduceMotion)) { value, _ -> progress = value }
                    }
                }
            }
        }
    }.drawWithContent {
        val p = progress
        if (p <= 0f) {
            drawContent()
            return@drawWithContent
        }
        // After reaching the threshold, yield only a little more. The arrow for long replies stays near the finger and won't run off screen.
        val shift = minOf(size.width, travel * minOf(p, 1f) + 12.dp.toPx() * maxOf(0f, p - 1f))
        val radius = minOf(16.dp.toPx(), size.height / 2)
        val x = if (sign < 0) size.width - shift / 2 else shift / 2
        val center = Offset(x, hintY.coerceIn(radius, size.height - radius))
        val ready = p >= 1f
        val tint = if (ready) colors.accent else colors.ink3
        val alpha = p.coerceAtMost(1f)
        val side = 20.dp.toPx()
        scale(-sign, 1f, center) {
            drawCircle(tint, radius, center, alpha = alpha * 0.14f)
            translate(center.x - side / 2, center.y - side / 2) {
                with(icon) { draw(Size(side, side), alpha, ColorFilter.tint(tint)) }
            }
        }
        translate(left = sign * shift) { this@drawWithContent.drawContent() }
    }
}
