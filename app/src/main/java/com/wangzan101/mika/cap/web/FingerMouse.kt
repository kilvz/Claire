package com.wangzan101.mika.cap.web

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.webkit.WebView
import com.wangzan101.mika.core.cap.web.cdp.CdpSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The tab's view. User touches enter through [dispatchTouchEvent] and pass [FingerMouse] first;
 * the Agent's native touches go through [injectTouch] and skip that layer.
 */
class TabWebView(context: Context) : WebView(context) {
    internal var finger: FingerMouse? = null

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
        finger?.dispatch(this, ev) { super.dispatchTouchEvent(it) } ?: super.dispatchTouchEvent(ev)

    fun injectTouch(ev: MotionEvent): Boolean = super.dispatchTouchEvent(ev)
}

/**
 * The user's finger on desktop-mode web pages (takeover UI, desktop-mode tabs in the browser page).
 *
 * Desktop-mode pages assume they have no touch capability (see DesktopProfile's identity patch), so drag-style controls (slider captcha, drag sorting, canvas) only listen to the mouse;
 * but a finger drag only produces touch events, and the kernel only synthesizes mouse down/up on a "tap", with no mousemove during the drag, so these controls cannot be dragged.
 *
 * Rule: on finger down, send it to the page as touch as usual, and ask the page whether this point can scroll horizontally and vertically; when the finger leaves the tap range, look at the drag direction —
 * if the page can scroll in that direction, this gesture stays touch (scrolling and panning after zoom work as before); if it cannot scroll, touch could do nothing anyway,
 * so cancel this touch and switch to a left-button mouse drag from the down point (sent via DevTools, so the page receives trusted mouse events) until the finger lifts.
 * Taps, long presses and multi-finger gestures are unchanged; mobile-mode pages are unchanged; with no DevTools session, or when the page has not answered in time, nothing changes.
 */
internal class FingerMouse(private val tab: WebTab, context: Context) {
    private enum class Mode { Touch, Undecided, Mouse }
    private class Probe(val scrollsX: Boolean, val scrollsY: Boolean, val cssWidth: Double)
    private class Step(val type: String, val x: Double, val y: Double)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    // The following are only touched on the main thread
    private var mode = Mode.Touch
    private var gesture = 0
    private var downX = 0f
    private var downY = 0f
    private var probe: Probe? = null
    private var session: CdpSession? = null
    private var steps: Channel<Step>? = null
    private var dragPointerId = 0
    private var lastMove = Step(MOVED, 0.0, 0.0)
    /** Factor converting view pixels to CSS pixels. */
    private var css = 1.0

    fun dispatch(view: WebView, ev: MotionEvent, pass: (MotionEvent) -> Boolean): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(view, ev)
            MotionEvent.ACTION_POINTER_DOWN -> if (mode == Mode.Undecided) mode = Mode.Touch
        }
        if (mode == Mode.Undecided) when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> decide(view, ev, pass)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> mode = Mode.Touch
        }
        if (mode != Mode.Mouse) return pass(ev)
        drag(ev)
        return true
    }

    private fun begin(view: WebView, ev: MotionEvent) {
        release()
        mode = Mode.Touch
        probe = null
        val g = ++gesture
        val s = (if (tab.devtools.isMobile(tab)) null else tab.devtools.session(tab)) ?: return
        if (view.width <= 0 || view.height <= 0) return
        session = s
        downX = ev.x
        downY = ev.y
        mode = Mode.Undecided
        view.evaluateJavascript("$PROBE(${ev.x / view.width},${ev.y / view.height})") { raw ->
            if (g == gesture) probe = parse(raw)
        }
    }

    // Finger left the tap range: decide whether this gesture is touch or a mouse drag
    private fun decide(view: WebView, ev: MotionEvent, pass: (MotionEvent) -> Boolean) {
        val dx = ev.x - downX
        val dy = ev.y - downY
        if (hypot(dx, dy) <= slop) return
        val p = probe
        if (p == null || (if (abs(dx) >= abs(dy)) p.scrollsX else p.scrollsY)) {
            mode = Mode.Touch
            return
        }
        val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
        pass(cancel)
        cancel.recycle()
        mode = Mode.Mouse
        dragPointerId = ev.getPointerId(0)
        css = p.cssWidth / view.width
        steps = Channel<Step>(Channel.UNLIMITED).also { ch ->
            val s = session ?: return@also
            scope.launch { send(s, ch) }
            ch.trySend(Step(PRESSED, downX * css, downY * css))
        }
    }

    private fun drag(ev: MotionEvent) {
        val ch = steps ?: return
        // With multiple pointers the index changes. Follow only the pointer that started the drag, and keep consuming remaining touches until the next DOWN after it lifts.
        val index = ev.findPointerIndex(dragPointerId)
        if (index < 0) {
            release()
            return
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> Unit
            MotionEvent.ACTION_POINTER_UP -> if (ev.actionIndex != index) return
            else -> return
        }
        lastMove = Step(MOVED, ev.getX(index) * css, ev.getY(index) * css)
        ch.trySend(lastMove)
        if (ev.actionMasked != MotionEvent.ACTION_MOVE) release()
    }

    private fun release() {
        val ch = steps ?: return
        steps = null
        ch.trySend(Step(RELEASED, lastMove.x, lastMove.y))
        ch.close()
    }

    // Send in order; for queued consecutive moves, only send the latest one
    private suspend fun send(s: CdpSession, ch: Channel<Step>) {
        var step = ch.receiveCatching().getOrNull()
        while (step != null) {
            val next = ch.tryReceive().getOrNull()
            if (step.type == MOVED && next?.type == MOVED) {
                step = next
                continue
            }
            val now = step
            runCatching {
                s.send(
                    "Input.dispatchMouseEvent",
                    buildJsonObject {
                        put("type", now.type); put("x", now.x * s.inputScale); put("y", now.y * s.inputScale)
                        put("button", "left"); put("buttons", if (now.type == RELEASED) 0 else 1)
                        put("clickCount", if (now.type == MOVED) 0 else 1)
                        put("pointerType", "mouse")
                    },
                    timeoutMs = SEND_TIMEOUT_MS,
                )
            }
            step = next ?: ch.receiveCatching().getOrNull()
        }
    }

    private fun parse(raw: String?): Probe? = runCatching {
        // evaluateJavascript wraps the string result in another JSON layer
        val o = Json.parseToJsonElement(Json.parseToJsonElement(raw!!).jsonPrimitive.content).jsonObject
        Probe(o.getValue("sx").jsonPrimitive.boolean, o.getValue("sy").jsonPrimitive.boolean, o.getValue("w").jsonPrimitive.double)
    }.getOrNull()

    private companion object {
        const val PRESSED = "mousePressed"
        const val MOVED = "mouseMoved"
        const val RELEASED = "mouseReleased"
        const val SEND_TIMEOUT_MS = 3_000L

        /**
         * At this point (given as a ratio of the view's width and height), can a horizontal and a vertical finger drag scroll the page: check whether the element at this point or any of its ancestors
         * (crossing same-origin frames and shadow roots) can scroll in that direction, and whether the page itself is larger than the visible area (panning after zooming also counts).
         * Also give how many CSS pixels wide the visible area is (used to convert coordinates).
         */
        val PROBE = """
(function (fx, fy) {
  try {
    var vv = window.visualViewport;
    var w = vv ? vv.width : innerWidth, h = vv ? vv.height : innerHeight;
    var x = fx * w + (vv ? vv.offsetLeft : 0), y = fy * h + (vv ? vv.offsetTop : 0);
    var sx = false, sy = false;
    function page(win, doc, vw, vh) {
      var se = doc.scrollingElement || doc.documentElement;
      var cs = [doc.documentElement, doc.body].filter(Boolean).map(function (e) { return win.getComputedStyle(e); });
      function open(p) { return cs.every(function (c) { return c[p] !== 'hidden' && c[p] !== 'clip'; }); }
      if (se.scrollWidth > vw + 1 && open('overflowX')) sx = true;
      if (se.scrollHeight > vh + 1 && open('overflowY')) sy = true;
    }
    if (w < innerWidth - 1) sx = true;
    if (h < innerHeight - 1) sy = true;
    var el = document.elementFromPoint(x, y);
    while (el && (el.tagName === 'IFRAME' || el.tagName === 'FRAME')) {
      var d = null;
      try { d = el.contentDocument; } catch (e) {}
      if (!d) break;
      var r = el.getBoundingClientRect();
      x -= r.left + el.clientLeft; y -= r.top + el.clientTop;
      var inner = d.elementFromPoint(x, y);
      if (!inner) break;
      el = inner;
    }
    while (el) {
      var doc = el.ownerDocument, win = doc.defaultView;
      for (var e = el; e && e !== doc.documentElement && e !== doc.body; e = e.parentElement || (e.parentNode && e.parentNode.host) || null) {
        var c = win.getComputedStyle(e);
        if (e.scrollWidth > e.clientWidth + 1 && /auto|scroll/.test(c.overflowX)) sx = true;
        if (e.scrollHeight > e.clientHeight + 1 && /auto|scroll/.test(c.overflowY)) sy = true;
      }
      if (win === window) { page(win, doc, w, h); break; }
      page(win, doc, win.innerWidth, win.innerHeight);
      el = win.frameElement;
    }
    return JSON.stringify({ sx: sx, sy: sy, w: w });
  } catch (e) { return null; }
})""".trim()
    }
}
