package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.screen.uistate.ActionResult
import com.wangzan101.mika.core.screen.uistate.CdpKeys
import com.wangzan101.mika.core.screen.uistate.DOUBLE_TAP_UNSUPPORTED
import com.wangzan101.mika.core.screen.uistate.KeyModifier
import com.wangzan101.mika.core.screen.uistate.ScreenPort
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * Translates Skydive's desktop commands into touches on the phone screen (via [ScreenPort], the same path Claire uses to tap the screen itself).
 *
 * The model sees the video frame we send ([videoW]×[videoH]) and gives coordinates in frame pixels; the screen is [screenW]×[screenH], so they are scaled proportionally.
 * Mouse semantics mapped to touch:
 * - move only moves the cursor; click = tap at the cursor (moves there first if coordinates are given);
 * - drag presses down, later moves record the path, release lifts = one stroke; a drag starting at the screen edge is still one stroke, system gesture navigation recognises it on its own;
 * - scroll(dx, dy): the finger swipes (dx, dy) in the opposite direction from the cursor, positive dy means looking down (finger swipes up); when it cannot move (cursor at the frame edge and still scrolling outward) no action is sent, returns [NO_MOVEMENT];
 * - text types into the current input field; press presses a key (enter, backspace, back...), a single character is typed as text, a character with modifiers is a shortcut (see [press]);
 * - hold holds a key until release: modifiers are remembered and combined with the following press into a shortcut;
 * - sleep waits a while, wait does nothing, stop is handled by the conversation.
 */
class SkydiveDriver(
    private val screen: ScreenPort,
    private val videoW: Int,
    private val videoH: Int,
    private val screenW: Int,
    private val screenH: Int,
    private val launcher: SkydiveLauncher? = null,
) {
    val videoWidth: Int get() = videoW
    val videoHeight: Int get() = videoH

    /** Cursor, in frame pixels. */
    var cursorX = videoW / 2.0
        private set
    var cursorY = videoH / 2.0
        private set
    private var drag: MutableList<Pair<Double, Double>>? = null
    private var dragStartedAt = 0L
    /** The last release let go of a drag, not a held key. */
    var releasedDrag = false
        private set
    /** Modifier keys currently held. */
    private var held = emptySet<KeyModifier>()

    /** Release held keys and any drag without committing: the following commands are not executed, their release may never arrive, so don't let the next key press become a shortcut. */
    fun letGo() {
        held = emptySet()
        drag = null
    }

    /** Executes one command; null on success, otherwise the error code for the receipt. */
    suspend fun execute(c: Command, now: () -> Long = System::currentTimeMillis): String? = when (c) {
        is Command.Move -> {
            moveTo(c.x, c.y)
            drag?.add(cursorX to cursorY)
            null
        }
        is Command.Click -> {
            moveTo(c.x, c.y)
            val (x, y) = toScreen(cursorX, cursorY)
            if (c.count < 2) screen.tapXY(x, y).code() else {
                val r = screen.doubleTapXY(x, y)
                // The screen side has no double tap: tap twice
                if ((r as? ActionResult.Failed)?.reason != DOUBLE_TAP_UNSUPPORTED) r.code()
                else screen.tapXY(x, y).code() ?: screen.tapXY(x, y).code()
            }
        }
        is Command.Drag -> {
            moveTo(c.x, c.y)
            drag = mutableListOf(cursorX to cursorY)
            dragStartedAt = now()
            null
        }
        Command.Release -> {
            val path = drag
            releasedDrag = path != null
            letGo()
            if (path == null) null else {
                val end = cursorX to cursorY
                if (path.last() != end) path += end
                stroke(path, (now() - dragStartedAt).coerceIn(MIN_STROKE_MS, MAX_STROKE_MS))
            }
        }
        is Command.Scroll -> {
            moveTo(c.x, c.y)
            val dx = c.dx?.value ?: 0.0
            val dy = c.dy?.value ?: 0.0
            if (dx == 0.0 && dy == 0.0) null else {
                val endX = (cursorX - dx).coerceIn(0.0, videoW - 1.0)
                val endY = (cursorY - dy).coerceIn(0.0, videoH - 1.0)
                // Cursor already at the frame edge and still scrolling outward, or the scroll is less than one screen pixel: nowhere for the finger to swipe. Send no action, report no movement truthfully
                if (toScreen(cursorX, cursorY) == toScreen(endX, endY)) NO_MOVEMENT
                else stroke(listOf(cursorX to cursorY, endX to endY), SCROLL_MS)
            }
        }
        is Command.Sleep -> {
            delay(c.ms.coerceIn(0, MAX_SLEEP_MS))
            null
        }
        is Command.Text -> if (c.text.isEmpty()) null else screen.typeText(null, null, c.text).code()
        is Command.Press -> press(c.key)
        // Holding a normal key has no extra meaning on a phone, just press it
        is Command.Hold -> {
            val m = MODIFIERS[c.key.trim().lowercase()]
            if (m == null) press(c.key) else { held = held + m; null }
        }
        is Command.Key -> press(c.name)
        is Command.Hotkey -> when (c.name.lowercase().filter { it.isLetterOrDigit() }) {
            "spotlight" -> showLauncher(search = true)
            "launchpad", "missioncontrol", "showdesktop" -> showLauncher(search = false)
            // Other names are tried as keys, unknown ones are reported truthfully
            else -> press(c.name)
        }
        is Command.LongPress -> {
            moveTo(c.x, c.y)
            val (x, y) = toScreen(cursorX, cursorY)
            screen.longPressXY(x, y, (c.ms ?: LONG_PRESS_MS).coerceIn(300, 3000)).code()
        }
        Command.Wait -> null
        Command.Stop -> { letGo(); null }
        is Command.Unknown -> "unsupported_command"
    }

    /**
     * Press a key. Modifiers may be held earlier via [Command.Hold] or written together ("cmd+a", "shift+a"). It thinks it is on a Mac, so Cmd on Android is Ctrl:
     * - Cmd/Ctrl+space (Spotlight) and home: this screen's own desktop page ([launcher]), if there is none report that it cannot be done; Cmd+[ is back;
     * - modifier + character: handed to the screen as a shortcut key press, if it cannot be pressed return failure, never type that character as text; a letter with only Shift is an uppercase letter;
     * - named keys like enter and arrows: a phone has no notion of modifiers with them, press the key itself only.
     */
    private suspend fun press(raw: String): String? {
        val spec = raw.trim()
        // "+" is itself a key
        val key = if (spec.endsWith("+")) "+" else spec.substringAfterLast('+').trim()
        val names = spec.dropLast(key.length).split('+').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        val mods = names.map { MODIFIERS[it] ?: return "unsupported_key" }.toSet() + held
        val norm = CHARACTER_KEYS[raw] ?: key.lowercase().replace("_", "").replace("-", "").ifEmpty { key }
        val code = KEYS[norm]
        return when {
            norm == "home" -> showLauncher(search = false)
            (norm == "space" || norm == "spacebar") && KeyModifier.Control in mods -> showLauncher(search = true)
            norm == "back" || norm == "escape" || norm == "esc" || (key == "[" && mods == setOf(KeyModifier.Control)) -> screen.back().code()
            code != null -> screen.pressKey(code).code()
            key.length != 1 -> "unsupported_key"
            mods.isEmpty() -> screen.typeText(null, null, key).code()
            mods == setOf(KeyModifier.Shift) && key[0].isLetter() -> screen.typeText(null, null, key.uppercase()).code()
            else -> {
                val named = CdpKeys.named(key) ?: return "unsupported_key"
                screen.pressChord(mods, named.androidKeyCode).code()
            }
        }
    }

    private suspend fun showLauncher(search: Boolean): String? =
        if (launcher == null) "no_home_screen" else launcher.show(search).code()

    /**
     * One stroke. On desktop, wheel and drag have no inertia — you move as much as you scroll; on a phone, the finger still carries speed when released, and the list flings on for a long stretch.
     * So: set the duration by distance (no longer a fixed short one), slow down toward the end, pause at the end before lifting, so the velocity is zero on release and it stops exactly where it is.
     * When the whole path lands on the same screen point, tap once: only drags get here (press and release in place, which is a click with a mouse); scrolling with nowhere to move doesn't come here.
     */
    private suspend fun stroke(path: List<Pair<Double, Double>>, durationMs: Long): String? {
        val pts = path.map { (x, y) -> toScreen(x, y) }
        if (pts.size < 2 || pts.distinct().size == 1) {
            val (x, y) = pts.first()
            return screen.tapXY(x, y).code()
        }
        val planned = settledStroke(pts, durationMs)
        val r = screen.gesture(listOf(planned.first), planned.second)
        if (r.isOk) return null
        return screen.swipe(pts.first().first, pts.first().second, pts.last().first, pts.last().second, planned.second).code()
    }

    private fun moveTo(x: Coord?, y: Coord?) {
        x?.let { cursorX = (if (it.relative) cursorX + it.value else it.value).coerceIn(0.0, videoW - 1.0) }
        y?.let { cursorY = (if (it.relative) cursorY + it.value else it.value).coerceIn(0.0, videoH - 1.0) }
    }

    fun toScreen(vx: Double, vy: Double): Pair<Int, Int> {
        val x = (vx * screenW / videoW).roundToInt().coerceIn(0, screenW - 1)
        val y = (vy * screenH / videoH).roundToInt().coerceIn(0, screenH - 1)
        return x to y
    }

    private val ActionResult.isOk: Boolean get() = this !is ActionResult.Failed

    private fun ActionResult.code(): String? = (this as? ActionResult.Failed)?.reason?.takeWhole(60)

    companion object {
        const val SCROLL_MS = 300L
        /** Error code in the receipt: this scroll had no movement on screen, nothing was sent. */
        const val NO_MOVEMENT = "no_movement"
        /** Stroke speed cap (pixels / ms): any faster and it can't brake before release. */
        const val STROKE_PX_PER_MS = 1.6
        const val MAX_MOVE_MS = 1200L
        /** How long to hold at the end before lifting. */
        const val HOLD_MS = 120L
        private const val MOVE_POINTS = 16

        /**
         * Lay a polyline out as evenly timed points: the first [MOVE_POINTS] points walk the path (fast then slow), the remaining points stay at the end ([HOLD_MS]),
         * at most 32 points in total. Returns (points, total duration). With injection that spaces timestamps evenly per point, those points at the end are the "hold a moment before lifting".
         */
        fun settledStroke(pts: List<Pair<Int, Int>>, requestedMs: Long): Pair<List<Pair<Int, Int>>, Long> {
            val seg = pts.zipWithNext { a, b -> kotlin.math.hypot((b.first - a.first).toDouble(), (b.second - a.second).toDouble()) }
            val total = seg.sum()
            val moveMs = maxOf(requestedMs, (total / STROKE_PX_PER_MS).toLong()).coerceIn(250L, MAX_MOVE_MS)
            fun at(d: Double): Pair<Int, Int> {
                var left = d
                for (i in seg.indices) {
                    if (left <= seg[i] || i == seg.lastIndex) {
                        val t = if (seg[i] == 0.0) 1.0 else (left / seg[i]).coerceIn(0.0, 1.0)
                        val a = pts[i]; val b = pts[i + 1]
                        return (a.first + (b.first - a.first) * t).roundToInt() to (a.second + (b.second - a.second) * t).roundToInt()
                    }
                    left -= seg[i]
                }
                return pts.last()
            }
            val move = (0 until MOVE_POINTS).map { i ->
                val t = i / (MOVE_POINTS - 1.0)
                at(total * (1 - (1 - t) * (1 - t)))
            }
            val dt = moveMs.toDouble() / (MOVE_POINTS - 1)
            val holdPoints = kotlin.math.ceil(HOLD_MS / dt).toInt().coerceIn(2, 32 - MOVE_POINTS)
            val all = move + List(holdPoints) { pts.last() }
            return all to (dt * (all.size - 1)).toLong()
        }
        const val MIN_STROKE_MS = 120L
        const val MAX_STROKE_MS = 2000L
        const val MAX_SLEEP_MS = 10_000L
        const val LONG_PRESS_MS = 800L

        /** The various names for modifier keys; Mac's Cmd becomes Android's Ctrl. */
        private val MODIFIERS = mapOf(
            "cmd" to KeyModifier.Control, "command" to KeyModifier.Control, "meta" to KeyModifier.Control, "super" to KeyModifier.Control,
            "ctrl" to KeyModifier.Control, "control" to KeyModifier.Control, "shift" to KeyModifier.Shift,
            "alt" to KeyModifier.Alt, "option" to KeyModifier.Alt, "opt" to KeyModifier.Alt,
        )

        /** Characters sent as text that are really keys. */
        private val CHARACTER_KEYS = mapOf(" " to "space", "\n" to "enter", "\r" to "enter", "\t" to "tab")

        /** Key name → Android KeyEvent keycode. */
        private val KEYS = mapOf(
            "enter" to 66, "return" to 66, "backspace" to 67, "delete" to 67, "del" to 67,
            "tab" to 61, "space" to 62, "spacebar" to 62,
            "up" to 19, "arrowup" to 19, "down" to 20, "arrowdown" to 20,
            "left" to 21, "arrowleft" to 21, "right" to 22, "arrowright" to 22,
            "pageup" to 92, "pagedown" to 93,
        )
    }
}
