package com.wangzan101.mika.cap.phone.a11y

import android.graphics.Path
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.mika.cap.phone.a11y.AndroidScreen.Companion.WEB_VIEW
import com.wangzan101.mika.core.cap.phone.GesturePacing
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

// Low-level touch: accessibility clicks and gestures, with touch injection by the built-in helper when those fail. All extensions on [AndroidScreen], same package.

internal fun AndroidScreen.isClickableTarget(node: AccessibilityNodeInfo): Boolean =
    node.isEnabled && (node.isClickable || node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_CLICK })

internal fun AndroidScreen.isLongClickableTarget(node: AccessibilityNodeInfo): Boolean =
    node.isEnabled && (node.isLongClickable || node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_LONG_CLICK })

/** When there is no response when clicking on the coordinates, the smallest clickable control at the point is checked and the click is redirected; when the external/irreversible button or large container is hit, the point is not filled.*/
internal fun AndroidScreen.clickNodeAt(x: Int, y: Int, clock: EventClock): Boolean {
    if (!hasDisplay || handedOver() || textInput.imeBounds()?.contains(x, y) == true) return false
    val window = ScreenReader.contentWindows(windows()).firstOrNull {
        Rect().also(it::getBoundsInScreen).contains(x, y)
    }?.takeIf { it.type == AccessibilityWindowInfo.TYPE_APPLICATION } ?: return false
    val entries = ScreenReader.read(listOf(window), screenWidth, screenHeight).entries
    val rect = Rect()
    val hitEntries = entries.filter { entry ->
        entry.node.getBoundsInScreen(rect)
        rect.intersect(0, 0, screenWidth, screenHeight) && rect.contains(x, y)
    }
    if (hitEntries.isEmpty()) return false
    if (hitEntries.any { ClickFallback.mayBeOutward(it.element.name, it.locator.resourceId, clickable = it.element.clickable) }) return false
    val seen = HashSet<AccessibilityNodeInfo>()
    val candidates = mutableListOf<ClickFallback.Candidate<AccessibilityNodeInfo>>()
    for (entry in hitEntries) {
        val target = ancestorOrSelf(entry.node) { isClickableTarget(it) } ?: continue
        if (!seen.add(target) || !target.isVisibleToUser) continue
        target.getBoundsInScreen(rect)
        if (!rect.intersect(0, 0, screenWidth, screenHeight) || rect.isEmpty) continue
        candidates += ClickFallback.Candidate(
            item = target,
            left = rect.left, top = rect.top, right = rect.right, bottom = rect.bottom,
            label = ScreenReader.labelOf(target).ifBlank { entry.element.name.ifBlank { null } },
            resourceId = target.viewIdResourceName ?: entry.locator.resourceId,
            scrollable = target.isScrollable,
            webView = target.className == WEB_VIEW,
        )
    }
    val picked = ClickFallback.pickTarget(x, y, screenWidth, screenHeight, candidates) ?: return false
    clock.mark()
    return picked.injectClick(displayId)
}

/** Prefer clicking the node (or its nearest clickable ancestor); otherwise gesture at its center, and finally inject a touch. */
internal suspend fun AndroidScreen.click(node: AccessibilityNodeInfo): Boolean {
    val target = ancestorOrSelf(node) { isClickableTarget(it) }
    if (target != null && target.injectClick(displayId)) return true
    val rect = clearOfKeyboard(Rect().also(node::getBoundsInScreen)) ?: return false
    return touch(pacing.within(rect.left, rect.top, rect.right, rect.bottom)).sent
}

private fun AndroidScreen.imePixels(): List<Int>? = textInput.imeBounds()?.let { listOf(it.left, it.top, it.right, it.bottom) }

/** The part of the control that is touchable (excluding what the keyboard covers); null when entirely under the keyboard, in which case a coordinate touch would hit a key. */
internal fun AndroidScreen.clearOfKeyboard(rect: Rect): Rect? =
    ClickFallback.clearOfKeyboard(imePixels(), listOf(rect.left, rect.top, rect.right, rect.bottom))?.let { (l, t, r, b) -> Rect(l, t, r, b) }

internal fun AndroidScreen.underKeyboard(x: Int, y: Int): Boolean = ClickFallback.underKeyboard(imePixels(), x, y)

internal suspend fun AndroidScreen.tapAt(x: Int, y: Int): GestureDelivery = touch(pacing.near(x, y))

/**
 *At this point, hold [holdMs] in place for milliseconds and then raise your hand (long press): hold the stroke with the same starting point and end point. When walking according to the rhythm, it will only lengthen but not shrink. short。
 *A rhythmic stroke is injected by the assistant at a time. When the injection cannot be completed, the accessibility gesture is returned. Press and hold for any length of time.。
 */
internal suspend fun AndroidScreen.holdAt(at: Pair<Int, Int>, holdMs: Long): GestureDelivery =
    drag(listOf(at, at), holdMs.coerceAtLeast(1), bow = false)

/** Before the pause prior to touching down, record which window each of [points] falls in; only tap if it is still that window when actually touching down (see [ScreenAccessibility.gestureWindow]). */
internal fun AndroidScreen.gestureTarget(vararg points: Pair<Int, Int>): () -> Boolean {
    val id = displayId
    val current = a11y.gestureWindow(id, points.asList())
    return { id >= 0 && id == displayId && !handedOver() && current() }
}

/** Click at this point: pause for a moment, then lower your finger and hold for a random moment. Built-in assistant injects touch when accessibility gestures fail.*/
internal suspend fun AndroidScreen.touch(at: Pair<Int, Int>): GestureDelivery {
    val valid = gestureTarget(at)
    val (x, y) = at
    delay(pacing.approach())
    val press = pacing.press()
    val result = a11y.tapsResult(displayId, x.toFloat(), y.toFloat(), 1, press, 0, valid)
    if (result != GestureDelivery.NOT_SENT) return result
    if (pacing.paced) {
        currentCoroutineContext().ensureActive()
        if (!valid()) return GestureDelivery.BLOCKED
        val point = GesturePacing.Point(x.toDouble(), y.toDouble(), 0)
        val stroke = injectStroke(listOf(point, point.copy(t = press)))
        if (stroke != GestureDelivery.NOT_SENT) return stroke
    }
    currentCoroutineContext().ensureActive()
    if (!valid()) return GestureDelivery.BLOCKED
    return shellGesture { shell.injectTap(displayId, x, y) }
}

/**
 * One finger slides along [points]. With pacing, schedule each point's time via [GesturePacing.stroke] and let the built-in helper inject them point by point (the app sees the real fast-then-slow speed);
 * when the helper cannot inject, fall back to an accessibility gesture along the same arc (the system moves at constant speed, just without the pacing). Without pacing, as before: an accessibility gesture follows the polyline at constant speed for the given duration.
 */
internal suspend fun AndroidScreen.drag(points: List<Pair<Int, Int>>, durationMs: Long, bow: Boolean): GestureDelivery {
    val valid = gestureTarget(points.first())
    if (!pacing.paced) return a11y.gestureResult(displayId, listOf(pathOf(points)), durationMs, valid)
    delay(pacing.approach())
    val stroke = pacing.stroke(points.map { it.first.toDouble() to it.second.toDouble() }, durationMs, bow, screenWidth to screenHeight)
    currentCoroutineContext().ensureActive()
    if (!valid()) return GestureDelivery.BLOCKED
    val result = injectStroke(stroke.points)
    if (result != GestureDelivery.NOT_SENT) return result
    val path = pathOf(stroke.points.map { it.x.roundToInt() to it.y.roundToInt() })
    return a11y.gestureResult(displayId, listOf(path), stroke.durationMs, valid)
}

internal fun AndroidScreen.injectStroke(points: List<GesturePacing.Point>): GestureDelivery = shellGesture {
    shell.injectStroke(
        displayId,
        IntArray(points.size) { points[it].x.roundToInt() },
        IntArray(points.size) { points[it].y.roundToInt() },
        LongArray(points.size) { points[it].t },
    )
}

internal fun AndroidScreen.pathOf(points: List<Pair<Int, Int>>) = Path().apply {
    moveTo(points.first().first.toFloat(), points.first().second.toFloat())
    points.drop(1).forEach { lineTo(it.first.toFloat(), it.second.toFloat()) }
}
