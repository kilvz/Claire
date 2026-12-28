package com.wangzan101.mika.cap.phone.a11y

import android.graphics.Rect
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.mika.core.screen.uistate.ActionResult
import com.wangzan101.mika.core.screen.uistate.BackAffordance
import com.wangzan101.mika.core.screen.uistate.DEFAULT_SWIPE_MS
import com.wangzan101.mika.core.screen.uistate.SystemCommandResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Actions such as tap / swipe / scroll / back: dispatch touches, clicks, scrolls and key presses, and verify the
 * result.
 * Fields and methods shared with [AndroidScreen] are accessed through [screen] as a forward reference.
 */
internal class ScreenActions(private val screen: AndroidScreen) {

    suspend fun systemCommand(command: String): SystemCommandResult? = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext null
        val result = screen.shell.runSystemCommand(screen.displayId, command)
        SystemCommandResult(result.getInt("exitCode", -1), result.getString("output").orEmpty())
    }

    // ---------- Actions ----------

    suspend fun tapRef(ref: String, snapshotId: String): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        val (node, relocatedTo) = screen.resolve(ref, snapshotId) ?: return@withContext ActionResult.Failed("ref_expired")
        val target = screen.ancestorOrSelf(node) { screen.isClickableTarget(it) }
        val rect = Rect().also(node::getBoundsInScreen)
        // Also take a look at the screen near the landing point: a small change like checking a checkbox cannot be seen in the thick grid of the entire screen.
        val clear = screen.clearOfKeyboard(rect)
        val spot = (clear ?: rect).let { it.centerX() to it.centerY() }
        val touchFallback: suspend (EventClock) -> GestureDelivery = { clock ->
            // The keyboard may only pop up after the tap, so check again before the retry; if fully covered, skip the retry to avoid hitting a key
            screen.clearOfKeyboard(rect)?.let { clock.mark(); touchIn(it) } ?: GestureDelivery.BLOCKED
        }
        if (target == null) {
            if (clear == null) return@withContext COVERED
            return@withContext screen.verified(relocatedTo = relocatedTo, spot = spot) { touchIn(clear) }
        }
        val outward = ClickFallback.mayBeOutward(ScreenReader.labelOf(node), node.viewIdResourceName) ||
            ClickFallback.mayBeOutward(ScreenReader.labelOf(target), target.viewIdResourceName)
        screen.verified(relocatedTo = relocatedTo, fallback = touchFallback, retryWhenUnchanged = !outward, spot = spot) {
            target.injectClick(screen.displayId).delivery()
        }
    }

    suspend fun tapXY(x: Int, y: Int): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        if (screen.underKeyboard(x, y)) return@withContext COVERED
        screen.verified(fallback = { clock -> screen.clickNodeAt(x, y, clock).delivery() }, spot = x to y) { screen.tapAt(x, y) }
    }

    suspend fun doubleTapRef(ref: String, snapshotId: String): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        val target = screen.resolve(ref, snapshotId) ?: return@withContext ActionResult.Failed("ref_expired")
        val rect = screen.clearOfKeyboard(Rect().also(target.first::getBoundsInScreen)) ?: return@withContext COVERED
        screen.verified(relocatedTo = target.second) { doubleTapAt(screen.pacing.within(rect.left, rect.top, rect.right, rect.bottom)) }
    }

    suspend fun doubleTapXY(x: Int, y: Int): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        if (screen.underKeyboard(x, y)) return@withContext COVERED
        screen.verified { doubleTapAt(screen.pacing.near(x, y)) }
    }

    /** Long press number: If the control has its own long press action, it will be sent. If not, just hold down [holdMs] in the center of the control.*/
    suspend fun longPressRef(ref: String, snapshotId: String, holdMs: Long): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        val (node, relocatedTo) = screen.resolve(ref, snapshotId) ?: return@withContext ActionResult.Failed("ref_expired")
        val rect = Rect().also(node::getBoundsInScreen)
        val clear = screen.clearOfKeyboard(rect)
        val at = clear?.let { screen.pacing.within(it.left, it.top, it.right, it.bottom) }
        val spot = (clear ?: rect).let { it.centerX() to it.centerY() }
        val target = screen.ancestorOrSelf(node) { screen.isLongClickableTarget(it) }
        if (target == null) {
            if (at == null) return@withContext COVERED
            return@withContext screen.verified(relocatedTo = relocatedTo, spot = spot) { screen.holdAt(at, holdMs) }
        }
        // The widget claims it took the long press but the screen didn't change (some apps handle press-and-hold themselves, the long-press action returns success but opens nothing): hold again in place once.
        // If the menu opened, the screen changed, so no retry happens and the just-opened menu won't be tapped away
        screen.verified(
            relocatedTo = relocatedTo,
            fallback = { clock -> if (at == null || screen.underKeyboard(at.first, at.second)) GestureDelivery.BLOCKED else { clock.mark(); screen.holdAt(at, holdMs) } },
            spot = spot,
        ) { target.injectClick(screen.displayId, AccessibilityNodeInfo.ACTION_LONG_CLICK).delivery() }
    }

    suspend fun longPressXY(x: Int, y: Int, holdMs: Long): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        if (screen.underKeyboard(x, y)) return@withContext COVERED
        screen.verified(spot = x to y) { screen.holdAt(screen.pacing.near(x, y), holdMs) }
    }

    // Double-click can only be two strokes in one gesture: it is sent in two times, and the callback delay in the middle may exceed the time limit for the system to recognize a double-click.
    internal suspend fun doubleTapAt(at: Pair<Int, Int>): GestureDelivery {
        val valid = screen.gestureTarget(at)
        delay(screen.pacing.approach())
        return screen.a11y.tapsResult(
            screen.displayId, at.first.toFloat(), at.second.toFloat(), 2, screen.pacing.doublePress(), screen.pacing.doubleGap(), valid,
        )
    }

    suspend fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long = DEFAULT_SWIPE_MS): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        screen.verified { screen.drag(listOf(x1 to y1, x2 to y2), durationMs, bow = true) }
    }

    suspend fun gesture(paths: List<List<Pair<Int, Int>>>, durationMs: Long): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        if (!validPaths(paths)) return@withContext ActionResult.Failed("invalid_gesture")
        screen.verified {
            // One finger follows the prepared path, with pacing shaping the speed; several fingers moving
            // together only get their duration varied a little
            if (paths.size == 1) return@verified screen.drag(paths.single(), durationMs, bow = false)
            multiFinger(paths, durationMs)
        }
    }

    /**
     * Multi-finger gestures are only dispatched, without waiting for the UI or verifying: for the real-time controlled virtual screen (its actions are injected directly, see SkydiveStage).
     * Path limits and dispatch method are the same as [gesture].
     */
    suspend fun multiFingerNow(paths: List<List<Pair<Int, Int>>>, durationMs: Long): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        if (!validPaths(paths)) return@withContext ActionResult.Failed("invalid_gesture")
        screen.markEventClock()
        if (multiFinger(paths, durationMs).sent) ActionResult.Ok() else ActionResult.Failed("action_failed")
    }

    private fun validPaths(paths: List<List<Pair<Int, Int>>>): Boolean =
        paths.isNotEmpty() && paths.size <= 2 && paths.none { it.size < 2 || it.size > 32 }

    /** Several fingers each follow their own path in one accessibility gesture. */
    private suspend fun multiFinger(paths: List<List<Pair<Int, Int>>>, durationMs: Long): GestureDelivery {
        val valid = screen.gestureTarget(*paths.map { it.first() }.toTypedArray())
        delay(screen.pacing.approach())
        return screen.a11y.gestureResult(screen.displayId, paths.map(screen::pathOf), screen.pacing.duration(durationMs), valid)
    }

    suspend fun scroll(ref: String?, snapshotId: String?, down: Boolean): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        var relocatedTo: String? = null
        val start = if (ref != null && snapshotId != null) {
            val target = screen.resolve(ref, snapshotId) ?: return@withContext ActionResult.Failed("ref_expired")
            relocatedTo = target.second
            target.first
        } else {
            screen.read().entries.firstOrNull { it.element.scrollable }?.node
        }
        val node = start?.let { screen.ancestorOrSelf(it) { n -> n.isScrollable } }
        if (node == null) {
            // When there is no scrollable view, fall back to a swipe in the middle of the screen
            val cx = screen.screenWidth / 2
            val (from, to) = if (down) screen.screenHeight * 3 / 4 to screen.screenHeight / 4 else screen.screenHeight / 4 to screen.screenHeight * 3 / 4
            val r = swipe(cx, from, cx, to)
            return@withContext if (r is ActionResult.Ok && relocatedTo != null) r.copy(relocated = true, relocatedTo = relocatedTo) else r
        }
        val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        screen.verified(relocatedTo = relocatedTo) { node.performAction(action).delivery() }
    }

    /**
     * While idling, scroll gently: slowly swipe [fraction] of the screen height down the middle of the scrollable
     * content that takes up most of the screen (a feed, an article), then settle before lifting the finger, without a
     * fling.
     * Does not scroll while the input method is up, an input field has focus, another window covers it (a dialog, an
     * overlay), or there is no scrollable content large enough.
     */
    suspend fun idleScroll(fraction: Double): Boolean = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay || screen.textInput.imeBox() != null || screen.focusedEditable() != null) return@withContext false
        if (ScreenReader.contentWindows(screen.windows()).count { it.type == AccessibilityWindowInfo.TYPE_APPLICATION } > 1) return@withContext false
        val area = screen.read().entries.filter { it.element.scrollable }
            .map { e -> android.graphics.Rect().also { e.node.getBoundsInScreen(it) } }
            .maxByOrNull { it.width().toLong() * it.height() } ?: return@withContext false
        if (area.width().toLong() * area.height() < screen.screenWidth.toLong() * screen.screenHeight * AndroidScreen.IDLE_MIN_AREA) return@withContext false
        val dist = (screen.screenHeight * kotlin.math.abs(fraction)).roundToInt().coerceAtMost(area.height() / 2)
        if (dist < AndroidScreen.IDLE_MIN_PX) return@withContext false
        val cx = area.centerX()
        val mid = area.centerY()
        // Looking further down (positive fraction) means moving the finger up
        val (from, to) = if (fraction > 0) mid + dist / 2 to mid - dist / 2 else mid - dist / 2 to mid + dist / 2
        screen.markEventClock()
        screen.drag(listOf(cx to from, cx to to), AndroidScreen.IDLE_SCROLL_MS, bow = true).sent
    }

    suspend fun back(): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        // Key injection → tap a back control on screen. Degrade step by step, and do not treat a single point
        // failure on some device as overall unavailability.
        // No longer fall back to performGlobalAction(GLOBAL_ACTION_BACK): it acts on the display the service
        // currently focuses, so when the focus is on the main screen it would back the main screen out one
        // level (#789).
        screen.verified(fallback = { clock -> tapBackControl(clock) }) {
            screen.injectKey(KeyEvent.KEYCODE_BACK).delivery()
        }
    }

    /** When back injection has no effect, tap the visible back control on screen. If no back control is recognized, return not sent. */
    internal suspend fun tapBackControl(clock: EventClock): GestureDelivery {
        // App UI follows the system language: in right-to-left languages the back key is at the top right
        val rtl = android.text.TextUtils.getLayoutDirectionFromLocale(java.util.Locale.getDefault()) == android.view.View.LAYOUT_DIRECTION_RTL
        val c = BackAffordance.find(screen.peek().elements, screen.screenWidth, screen.screenHeight, rtl) ?: return GestureDelivery.NOT_SENT
        clock.mark()
        return screen.tapAt(c.centerX, c.centerY)
    }

    suspend fun pressKey(keyCode: Int): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        screen.verified { screen.injectKey(keyCode).delivery() }
    }

    /** The built-in assistant currently only holds Ctrl. */
    suspend fun pressChord(modifiers: Set<com.wangzan101.mika.core.screen.uistate.KeyModifier>, keyCode: Int): ActionResult = withContext(Dispatchers.IO) {
        if (!screen.hasDisplay) return@withContext AndroidScreen.NO_APP_OPEN
        if (modifiers != setOf(com.wangzan101.mika.core.screen.uistate.KeyModifier.Control)) return@withContext ActionResult.Failed(com.wangzan101.mika.core.screen.uistate.CHORD_UNSUPPORTED)
        screen.verified { (screen.injectCtrlKey(keyCode) >= com.wangzan101.mika.cap.phone.shell.AsciiTextKeys.DISPATCHED).delivery() }
    }

    private suspend fun touchIn(rect: Rect): GestureDelivery =
        screen.touch(screen.pacing.within(rect.left, rect.top, rect.right, rect.bottom))

    private companion object {
        /** The spot to touch is under the IME: nothing was tapped; let the model hide the keyboard first and re-read the screen. */
        val COVERED = ActionResult.Failed("keyboard_covered", "Hide the keyboard (e.g. press Back) and read the screen again before tapping.")
    }
}
