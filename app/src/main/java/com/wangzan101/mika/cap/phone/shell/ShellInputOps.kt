package com.wangzan101.mika.cap.phone.shell

import com.wangzan101.mika.diag.MikaLog
import android.annotation.SuppressLint
import android.content.ComponentName
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.INJECT_MODE_WAIT_FOR_FINISH
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.STROKE_MAX_MS
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.STROKE_MAX_POINTS
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.TAG
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.TAP_MS
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.TASK_INFO
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.VIRTUAL_KEYBOARD
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.injectMode
import com.wangzan101.mika.cap.phone.shell.ShellService.Companion.sendPair
import com.wangzan101.mika.core.device.shell.KeyInjection
import com.wangzan101.mika.core.screen.uistate.PressKeys

// Assistant service: injecting keys and touches into a given display
internal inline fun ShellService.injectPair(down: InputEvent, up: InputEvent, displayId: Int, fallback: () -> Boolean): Boolean =
    sendPair({ inject(down, displayId) }, { inject(up, displayId) }, fallback)

/** Like [injectPair], but targeted at the focused window owned by [targetUid], bypassing the global input focus. */
internal inline fun ShellService.injectPairTo(down: InputEvent, up: InputEvent, displayId: Int, targetUid: Int, fallback: () -> Boolean): Boolean =
    sendPair({ injectTo(down, displayId, targetUid) }, { injectTo(up, displayId, targetUid) }, fallback)

@SuppressLint("PrivateApi")
internal fun ShellService.inject(event: InputEvent, displayId: Int, waitForFinish: Boolean = false): Boolean = try {
    awake.beforeUse(displayId)
    event.javaClass.getMethod("setDisplayId", Int::class.java).invoke(event, displayId)
    val manager = inputManager()
    (manager.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.java)
        .invoke(manager, event, injectMode(event is KeyEvent, waitForFinish)) as Boolean)
        .also { if (it) keyInjected(event) }
} catch (t: Throwable) {
    MikaLog.w(TAG, "injectInputEvent failed", t)
    keyRefused(event, t)
    false
}

/** Key injection succeeded: record it, so Claire can answer when asked why key injection failed ([KeyInjection]). */
internal fun ShellService.keyInjected(event: InputEvent) {
    if (event is KeyEvent) keyInjectResult = KeyInjection.OK
}

/** Key was refused by the system for missing permission (no INJECT_EVENTS, #1107): record it. Other failures (wrong focus, invalid event) leave the record unchanged. */
internal fun ShellService.keyRefused(event: InputEvent, t: Throwable) {
    if (event is KeyEvent && ShellService.deniedByPermission(t)) keyInjectResult = KeyInjection.DENIED
}

/**
 * Injects only into the focused window owned by [targetUid] and waits for handling to finish; the system refuses when
 * focus is not there, so the event never lands in another window. Uses the hidden overload
 * `injectInputEvent(event, mode, targetUid)` available since Android 13; without that overload nothing is injected.
 * On failure only the exception type is logged: the rejection reason carries no key information, but this path types
 * lock-screen credentials, so no extra information is left behind.
 */
@SuppressLint("PrivateApi")
internal fun ShellService.injectTo(event: InputEvent, displayId: Int, targetUid: Int): Boolean = try {
    awake.beforeUse(displayId)
    event.javaClass.getMethod("setDisplayId", Int::class.java).invoke(event, displayId)
    val manager = inputManager()
    (manager.javaClass.getMethod("injectInputEvent", InputEvent::class.java, Int::class.java, Int::class.java)
        .invoke(manager, event, INJECT_MODE_WAIT_FOR_FINISH, targetUid) as Boolean)
        .also { if (it) keyInjected(event) }
} catch (t: Throwable) {
    MikaLog.w(TAG, "targeted injectInputEvent failed: ${(t.cause ?: t).javaClass.simpleName}")
    keyRefused(event, t)
    false
}

/** Since API 34 the injection entry point is InputManagerGlobal; earlier it is InputManager. */
@SuppressLint("PrivateApi")
internal fun ShellService.inputManager(): Any = runCatching {
    Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null)
}.getOrNull() ?: Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null)!!

internal fun ShellService.sendKey(displayId: Int, keyCode: Int): Boolean {
    // Same allowlist as press_key: even if the caller is wrong, never send whole-device keys like volume, power or Home from here
    if (!PressKeys.isAllowed(keyCode)) {
        MikaLog.w(TAG, "refused key $keyCode")
        return false
    }
    val now = SystemClock.uptimeMillis()
    val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, 0, VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD)
    val up = KeyEvent.changeAction(down, KeyEvent.ACTION_UP)
    // The system routes keys by input focus and ignores the displayId on the event: without targeting they go to the main-screen focus and an app on the virtual display never gets Back.
    // When the uid of the top task on the virtual display resolves, inject directly to it; if targeted injection fails, fall back to untargeted injection (as the old path did), and only then to a shell command.
    // Log the channel actually used at each step to make Back injection failures easier to locate on a device (#622).
    val uid = topTaskUid(displayId)
    var channel = if (uid != null) "targeted" else "nontargeted"
    val ok = if (uid != null) {
        injectPairTo(down, up, displayId, uid) {
            channel = "nontargeted"
            injectPair(down, up, displayId) {
                channel = "shell"
                inputKeyevent(displayId, keyCode)
            }
        }
    } else {
        injectPair(down, up, displayId) {
            channel = "shell"
            inputKeyevent(displayId, keyCode)
        }
    }
    if (keyCode == KeyEvent.KEYCODE_BACK) {
        Log.i(TAG, "injectKey BACK display=$displayId uid=$uid channel=$channel ok=$ok state=$keyInjectResult")
    }
    return ok
}

/** Last resort: the `input keyevent` subprocess. It also needs INJECT_EVENTS; when refused, the output contains SecurityException. */
internal fun ShellService.inputKeyevent(displayId: Int, keyCode: Int): Boolean {
    val (code, output) = sh("input", "-d", "$displayId", "keyevent", "$keyCode")
    // Some versions still exit with code 0 when refused, so check the output first
    if (output.contains("SecurityException") || output.contains("INJECT_EVENTS")) {
        keyInjectResult = KeyInjection.DENIED
        return false
    }
    if (code == 0) keyInjectResult = KeyInjection.OK
    return code == 0
}

internal fun ShellService.sendCtrlKey(displayId: Int, keyCode: Int): Int {
    if (!ownDisplay(displayId)) return AsciiTextKeys.NOT_SENT
    if (keyCode != KeyEvent.KEYCODE_A && keyCode != KeyEvent.KEYCODE_V) {
        MikaLog.w(TAG, "refused ctrl key $keyCode")
        return AsciiTextKeys.NOT_SENT
    }
    val now = SystemClock.uptimeMillis()
    val meta = KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
    fun event(code: Int, action: Int, modifiers: Int) = KeyEvent(
        now, SystemClock.uptimeMillis(), action, code, 0, modifiers,
        VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD,
    )
    var modifierDown = false
    try {
        if (!inject(event(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.ACTION_DOWN, 0), displayId)) return AsciiTextKeys.NOT_SENT
        modifierDown = true
        if (!inject(event(keyCode, KeyEvent.ACTION_DOWN, meta), displayId)) return AsciiTextKeys.NOT_SENT
        val up = event(keyCode, KeyEvent.ACTION_UP, meta)
        return if (inject(up, displayId) || inject(up, displayId)) AsciiTextKeys.DISPATCHED else AsciiTextKeys.UNCONFIRMED
    } finally {
        if (modifierDown) {
            val up = event(KeyEvent.KEYCODE_CTRL_LEFT, KeyEvent.ACTION_UP, 0)
            if (ownDisplay(displayId) && !inject(up, displayId) && !inject(up, displayId)) {
                MikaLog.w(TAG, "could not release Ctrl on display $displayId")
            }
        }
    }
}

@SuppressLint("DiscouragedPrivateApi")
internal fun ShellService.sendAsciiText(displayId: Int, taskId: Int, packageName: String, text: String): Int {
    if (displayId <= Display.DEFAULT_DISPLAY || !ownDisplay(displayId) || taskId < 0 || !AsciiTextKeys.supports(text)) {
        return AsciiTextKeys.NOT_SENT
    }
    val (events, targetUid) = runCatching {
        val task = tasksOn(displayId).firstOrNull() ?: return AsciiTextKeys.NOT_SENT
        val top = TASK_INFO.getField("topActivity").get(task) as? ComponentName
        if (TASK_INFO.getField("taskId").getInt(task) != taskId || top?.packageName != packageName) {
            return AsciiTextKeys.NOT_SENT
        }
        val uid = if (Build.VERSION.SDK_INT >= 33) {
            val user = TASK_INFO.getField("userId").getInt(task)
            val pm = context.packageManager
            (pm.javaClass.getMethod("getPackageUidAsUser", String::class.java, Int::class.java, Int::class.java)
                .invoke(pm, packageName, 0, user) as Int).takeIf { it >= 0 } ?: return AsciiTextKeys.NOT_SENT
        } else null
        val keys = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray())
            ?.takeIf { it.isNotEmpty() } ?: return AsciiTextKeys.NOT_SENT
        keys to uid
    }.getOrElse { return AsciiTextKeys.NOT_SENT }

    for (event in events) {
        if (!ownDisplay(displayId) || (targetUid == null && topTaskId(displayId) != taskId)) {
            return AsciiTextKeys.UNCONFIRMED
        }
        event.source = InputDevice.SOURCE_KEYBOARD
        val sent = if (targetUid != null) injectTo(event, displayId, targetUid)
            else inject(event, displayId, waitForFinish = true)
        // A failed dispatch can leave a prefix. Never replay it through another input route.
        if (!sent) return AsciiTextKeys.UNCONFIRMED
    }
    return AsciiTextKeys.DISPATCHED
}

internal fun ShellService.sendTap(displayId: Int, x: Int, y: Int): Boolean {
    val now = SystemClock.uptimeMillis()
    val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x.toFloat(), y.toFloat(), 0)
    val up = MotionEvent.obtain(now, now + TAP_MS, MotionEvent.ACTION_UP, x.toFloat(), y.toFloat(), 0)
    return try {
        down.source = InputDevice.SOURCE_TOUCHSCREEN
        up.source = InputDevice.SOURCE_TOUCHSCREEN
        if (!inject(down, displayId)) return exec("input", "-d", "$displayId", "tap", "$x", "$y") == 0
        // The Boolean API can only report false for rejection before the press. If the release is lost after the press, the caller treats the result as unknown.
        check(inject(up, displayId) || inject(up, displayId)) { "Tap release unconfirmed" }
        true
    } finally {
        down.recycle()
        up.recycle()
    }
}

internal fun ShellService.sendStroke(displayId: Int, xs: IntArray, ys: IntArray, times: LongArray): Boolean {
    if (!ownDisplay(displayId)) return false
    val n = times.size
    if (n < 2 || n > STROKE_MAX_POINTS || xs.size != n || ys.size != n || times[0] != 0L ||
        times.last() > STROKE_MAX_MS || (1 until n).any { times[it] < times[it - 1] }
    ) return false
    val down = SystemClock.uptimeMillis()
    fun event(i: Int, action: Int): MotionEvent {
        val props = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER }
        val coords = MotionEvent.PointerCoords().apply { x = xs[i].toFloat(); y = ys[i].toFloat(); pressure = 1f; size = 1f }
        return MotionEvent.obtain(down, down + times[i], action, 1, arrayOf(props), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
    }
    fun send(i: Int, action: Int): Boolean {
        val wait = down + times[i] - SystemClock.uptimeMillis()
        if (wait > 0) SystemClock.sleep(wait)
        val e = event(i, action)
        return try { inject(e, displayId) } finally { e.recycle() }
    }
    if (!send(0, MotionEvent.ACTION_DOWN)) return false
    for (i in 1 until n) send(i, MotionEvent.ACTION_MOVE)
    check(send(n - 1, MotionEvent.ACTION_UP) || send(n - 1, MotionEvent.ACTION_UP)) { "Stroke release unconfirmed" }
    return true
}

private const val TOUCH_MAX_POINTERS = 10
private val ALLOWED_TOUCH_ACTIONS = setOf(
    MotionEvent.ACTION_DOWN,
    MotionEvent.ACTION_UP,
    MotionEvent.ACTION_MOVE,
    MotionEvent.ACTION_CANCEL,
    MotionEvent.ACTION_POINTER_DOWN,
    MotionEvent.ACTION_POINTER_UP,
)

internal fun ShellService.sendTouchEvent(
    displayId: Int,
    action: Int,
    downTime: Long,
    eventTime: Long,
    pointerIds: IntArray?,
    xs: FloatArray?,
    ys: FloatArray?,
): Boolean {
    if (!ownDisplay(displayId)) return false
    val ids = pointerIds ?: return false
    val px = xs ?: return false
    val py = ys ?: return false
    val n = ids.size
    if (n !in 1..TOUCH_MAX_POINTERS || px.size != n || py.size != n) return false
    if (ids.any { it !in 0..31 } || ids.toSet().size != n || px.any { !it.isFinite() } || py.any { !it.isFinite() }) return false
    val masked = action and MotionEvent.ACTION_MASK
    if (masked !in ALLOWED_TOUCH_ACTIONS ||
        action and (MotionEvent.ACTION_MASK or MotionEvent.ACTION_POINTER_INDEX_MASK).inv() != 0) return false
    val actionIndex = (action and MotionEvent.ACTION_POINTER_INDEX_MASK) ushr MotionEvent.ACTION_POINTER_INDEX_SHIFT
    val validPointers = when (masked) {
        MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP -> n == 1 && actionIndex == 0
        MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> n >= 2 && actionIndex < n
        else -> actionIndex == 0
    }
    if (!validPointers) return false
    val now = SystemClock.uptimeMillis()
    val safeEventTime = if (eventTime > 0L) eventTime.coerceAtMost(now) else now
    val safeDownTime = if (downTime > 0L) downTime.coerceAtMost(safeEventTime) else safeEventTime
    val props = Array(n) { i ->
        MotionEvent.PointerProperties().apply {
            id = ids[i]
            toolType = MotionEvent.TOOL_TYPE_FINGER
        }
    }
    val coords = Array(n) { i ->
        val released = masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL ||
            (masked == MotionEvent.ACTION_POINTER_UP && i == actionIndex)
        MotionEvent.PointerCoords().apply {
            x = px[i]
            y = py[i]
            pressure = if (released) 0f else 1f
            size = 1f
        }
    }
    val ev = MotionEvent.obtain(
        safeDownTime,
        safeEventTime,
        action,
        n,
        props,
        coords,
        0,
        0,
        1f,
        1f,
        0,
        0,
        InputDevice.SOURCE_TOUCHSCREEN,
        0,
    ) ?: return false
    return try {
        // Up and cancel are handled before returning; move events keep being delivered asynchronously.
        inject(ev, displayId, waitForFinish = masked == MotionEvent.ACTION_UP || masked == MotionEvent.ACTION_CANCEL)
    } finally {
        ev.recycle()
    }
}
