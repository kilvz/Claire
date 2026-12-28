package com.wangzan101.mika.chat.ui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.ViewTreeObserver
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import com.wangzan101.mika.cap.phone.display.PipInput
import com.wangzan101.mika.cap.phone.display.normalizeTouchCoord
import com.wangzan101.mika.cap.phone.display.scaleTouchToDisplay
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.hypot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val MAX_STREAM_POINTERS = 5

/**
 * When a single-finger stationary press exceeds this threshold (ms) without lifting or crossing `touchSlop`, immediately re-send `ACTION_DOWN` to the virtual screen:
 * - On shared-focus systems (Android 13 and below, or virtual screens without `OWN_FOCUS`), a finger touching the main screen triggers a
 *   SurfaceFlinger -> InputDispatcher focus steal at `+24~44ms` (the virtual screen window receives `FocusEvent(hasFocus=false)` and runs
 *   `View.onWindowFocusChanged(false)`, clearing `PFLAG_PRESSED` / `PFLAG_PREPRESSED` / long-press callbacks);
 * - `95ms` is later than the cross-screen focus switch window, and aligns with the native scrollable container `ViewConfiguration.getTapTimeout() (100ms)`,
 *   while leaving ample margin for the `500ms` in-place long press, so neither slow presses nor in-place long presses are interrupted by focus switching.
 */
internal const val HOLD_FLUSH_MS = 95L

/**
 * Minimum cross-screen focus settle wait (ms) before injecting a quick tap (not crossing `touchSlop` and lifting before [HOLD_FLUSH_MS]) into the virtual screen:
 * Ensures the main-screen finger has lifted and that the virtual screen's `Focus leaving` caused by the main screen, plus its main-thread `MSG_WINDOW_FOCUS_CHANGED(false)`, have been processed first,
 * before injecting a clean, undisturbed `ACTION_DOWN -> ACTION_UP` tap pair.
 */
internal const val FOCUS_SETTLE_MIN_MS = 65L

/** Upper bound (ms) for the cross-screen focus settle wait, preventing extreme frame drops from slowing tap response. */
internal const val FOCUS_SETTLE_MAX_MS = 110L

/** Extra margin (ms) reserved after the host window receives `onWindowFocusChanged(true)` for the virtual screen target process to consume the paired focus-loss message. */
internal const val POST_FOCUS_GAIN_MARGIN_MS = 25L

/** Press hold duration (ms) for virtual screen tap injection, aligned with the standard tap timing of `ShellService` and `GesturePacing`. */
internal const val TAP_HOLD_MS = 45L

/** Minimum lift-to-press gap (ms) between two consecutive gestures, compatible with the system `DOUBLE_TAP_MIN_TIME (40ms)` double-tap recognition. */
internal const val MIN_INTER_GESTURE_GAP_MS = 42L

/** Minimum press duration (ms) guaranteed on lift for a stationary tap whose `ACTION_DOWN` was already flushed early. */
internal const val MIN_TAP_DURATION_MS = 45L

internal class TouchEventPacket(
    val controlVersion: Long,
    val action: Int,
    val downTime: Long,
    val eventTime: Long,
    val pointerIds: IntArray,
    val normXs: FloatArray,
    val normYs: FloatArray,
    val movedBeyondSlop: Boolean = false,
    val isDeferredTap: Boolean = false,
)

internal data class PointerSample(
    val id: Long,
    val x: Float,
    val y: Float,
    val pressed: Boolean,
    val canceled: Boolean = false,
)

internal class ActiveSlot(
    val slot: Int,
    var normX: Float,
    var normY: Float,
)

/**
 * Focus-aware + touch deadzone clamping state machine (Focus-Safe Deferred Down + Touch-Slop Deadzone Clamping):
 * 1. **Pending Down**: when a finger lands on the main screen, do not immediately send `ACTION_DOWN` to the virtual screen, avoiding the
 *    virtual screen window's `onWindowFocusChanged(false)` clearing the tap/long-press pressed state caused by the main screen stealing focus on shared-focus systems;
 * 2. **Zero-latency unlock on swipe/multi-finger**: once [touchSlop] is crossed during the press or a second finger lands, immediately re-send the initial `ACTION_DOWN` followed by real-time
 *    `ACTION_MOVE` / `ACTION_POINTER_DOWN`, keeping 120Hz finger-following swipes and two-finger pinch zoom at zero latency;
 * 3. **Timed flush for in-place long press**: when a stationary press reaches [HOLD_FLUSH_MS], [flushPendingDown] re-sends `ACTION_DOWN`; cross-screen focus is now stable,
 *    so native press feedback and the 500ms long press trigger reliably;
 * 4. **Atomic settle for quick taps**: when the finger lifts within [HOLD_FLUSH_MS] without crossing the deadzone, ignore capacitive lift-off drift on the lift frame and emit an `isDeferredTap` packet,
 *    which a background coroutine injects as a precisely matched `ACTION_DOWN` + `ACTION_UP` after cross-screen focus settles.
 */
internal class StreamTouchTracker(
    private val touchSlop: Float,
    private val controlVersion: Long,
) {
    private val active = LinkedHashMap<Long, ActiveSlot>()
    private var downTime: Long = 0L
    private var primaryId: Long = 0L
    private var startX: Float = 0f
    private var startY: Float = 0f
    private var slopUnlocked: Boolean = false
    private var downFlushed: Boolean = false

    val hasActivePointers: Boolean
        get() = active.isNotEmpty()

    val isDownFlushed: Boolean
        get() = downFlushed

    private fun allocSlot(): Int? {
        val used = active.values.mapTo(HashSet()) { it.slot }
        return (0 until MAX_STREAM_POINTERS).firstOrNull { it !in used }
    }

    private fun snapshotArrays(): Triple<IntArray, FloatArray, FloatArray> {
        val ordered = active.values.sortedBy { it.slot }
        val n = ordered.size
        val ids = IntArray(n) { ordered[it].slot }
        val xs = FloatArray(n) { ordered[it].normX }
        val ys = FloatArray(n) { ordered[it].normY }
        return Triple(ids, xs, ys)
    }

    private fun indexOfSlot(slot: Int): Int =
        active.values.sortedBy { it.slot }.indexOfFirst { it.slot == slot }

    fun onDown(
        id: Long,
        x: Float,
        y: Float,
        width: Int,
        height: Int,
        downTimeMs: Long,
    ) {
        active.clear()
        downTime = downTimeMs
        primaryId = id
        startX = x
        startY = y
        slopUnlocked = false
        downFlushed = false
        active[id] = ActiveSlot(
            slot = 0,
            normX = normalizeTouchCoord(x, width),
            normY = normalizeTouchCoord(y, height),
        )
    }

    /**
     * Flushes the pending `ACTION_DOWN` when a stationary press reaches [HOLD_FLUSH_MS], and aligns the gesture `downTime` to the flush moment,
     * so subsequent long-press timing (500ms) and the lift event share a consistent base time.
     */
    fun flushPendingDown(flushTimeMs: Long): TouchEventPacket? {
        if (active.isEmpty() || downFlushed) return null
        downFlushed = true
        downTime = maxOf(downTime, flushTimeMs)
        val (ids, xs, ys) = snapshotArrays()
        return TouchEventPacket(
            controlVersion = controlVersion,
            action = MotionEvent.ACTION_DOWN,
            downTime = downTime,
            eventTime = downTime,
            pointerIds = ids,
            normXs = xs,
            normYs = ys,
            movedBeyondSlop = slopUnlocked,
        )
    }

    fun onPointerEvent(
        changes: List<PointerSample>,
        width: Int,
        height: Int,
        eventTimeMs: Long,
    ): List<TouchEventPacket> {
        if (active.isEmpty()) return emptyList()
        if (changes.any { it.canceled }) {
            return listOfNotNull(cancelRemaining(eventTimeMs))
        }
        val out = ArrayList<TouchEventPacket>(4)

        // 0) Determine whether the dead zone is unlocked: multi-finger press unlocks immediately; a single finger unlocks only when it crosses touchSlop while held (pressed == true), ignoring capacitive lift-off drift at the moment of release
        if (!slopUnlocked) {
            if (changes.any { it.pressed && it.id !in active }) {
                slopUnlocked = true
            } else {
                val primary = changes.firstOrNull { it.id == primaryId }
                if (primary != null && primary.pressed && hypot(primary.x - startX, primary.y - startY) > touchSlop) {
                    slopUnlocked = true
                }
            }
        }

        // 0.5) Once the dead zone is unlocked during a press but ACTION_DOWN has not been sent yet, first send ACTION_DOWN at the initial press point, then follow with subsequent moves or multi-finger presses
        if (!downFlushed && slopUnlocked) {
            downFlushed = true
            val (dIds, dXs, dYs) = snapshotArrays()
            out += TouchEventPacket(
                controlVersion = controlVersion,
                action = MotionEvent.ACTION_DOWN,
                downTime = downTime,
                eventTime = downTime,
                pointerIds = dIds,
                normXs = dXs,
                normYs = dYs,
                movedBeyondSlop = true,
            )
        }

        // 1) After the dead zone is unlocked, sync the latest coordinates of present touch points; while locked, keep the initial press coordinates strictly unchanged
        var anyPressedPositionChanged = false
        if (slopUnlocked) {
            for (c in changes) {
                val existing = active[c.id] ?: continue
                val nx = normalizeTouchCoord(c.x, width)
                val ny = normalizeTouchCoord(c.y, height)
                if (nx != existing.normX || ny != existing.normY) {
                    existing.normX = nx
                    existing.normY = ny
                    if (c.pressed) {
                        anyPressedPositionChanged = true
                    }
                }
            }
        }

        // 2) Newly pressed finger -> ACTION_POINTER_DOWN
        var emittedPointerDown = false
        for (c in changes) {
            if (c.pressed && c.id !in active) {
                val slot = allocSlot() ?: continue
                active[c.id] = ActiveSlot(
                    slot = slot,
                    normX = normalizeTouchCoord(c.x, width),
                    normY = normalizeTouchCoord(c.y, height),
                )
                val idx = indexOfSlot(slot)
                if (idx >= 0 && active.size > 1) {
                    val (ids, xs, ys) = snapshotArrays()
                    val act = MotionEvent.ACTION_POINTER_DOWN or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    out += TouchEventPacket(controlVersion, act, downTime, maxOf(eventTimeMs, downTime), ids, xs, ys, slopUnlocked)
                    emittedPointerDown = true
                }
            }
        }

        // 3) Move event -> ACTION_MOVE (not sent inside the dead zone; no redundant 0ms-interval MOVE on the frame where the last finger lifts)
        val presentPressedIds = changes.filter { it.pressed }.mapTo(HashSet()) { it.id }
        if (downFlushed && slopUnlocked && anyPressedPositionChanged && !emittedPointerDown && presentPressedIds.isNotEmpty() && active.isNotEmpty()) {
            val (ids, xs, ys) = snapshotArrays()
            out += TouchEventPacket(
                controlVersion = controlVersion,
                action = MotionEvent.ACTION_MOVE,
                downTime = downTime,
                eventTime = maxOf(eventTimeMs, downTime),
                pointerIds = ids,
                normXs = xs,
                normYs = ys,
                movedBeyondSlop = true,
            )
        }

        // 4) Lifted or vanished finger -> ACTION_POINTER_UP / ACTION_UP (if DOWN has not been sent and the dead zone was not crossed, emit as an atomic delayed tap packet)
        val releasedIds = active.keys.filter { it !in presentPressedIds }
        for (rid in releasedIds) {
            val slotObj = active[rid] ?: continue
            if (active.size > 1) {
                val idx = indexOfSlot(slotObj.slot)
                val (ids, xs, ys) = snapshotArrays()
                active.remove(rid)
                if (idx >= 0 && downFlushed) {
                    val act = MotionEvent.ACTION_POINTER_UP or (idx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
                    out += TouchEventPacket(controlVersion, act, downTime, maxOf(eventTimeMs, downTime), ids, xs, ys, slopUnlocked)
                }
            } else {
                val (ids, xs, ys) = snapshotArrays()
                active.remove(rid)
                if (!downFlushed) {
                    out += TouchEventPacket(
                        controlVersion = controlVersion,
                        action = MotionEvent.ACTION_UP,
                        downTime = downTime,
                        eventTime = maxOf(eventTimeMs, downTime),
                        pointerIds = ids,
                        normXs = xs,
                        normYs = ys,
                        movedBeyondSlop = false,
                        isDeferredTap = true,
                    )
                } else {
                    out += TouchEventPacket(
                        controlVersion = controlVersion,
                        action = MotionEvent.ACTION_UP,
                        downTime = downTime,
                        eventTime = maxOf(eventTimeMs, downTime),
                        pointerIds = ids,
                        normXs = xs,
                        normYs = ys,
                        movedBeyondSlop = slopUnlocked,
                    )
                }
            }
        }

        return out
    }

    fun cancelRemaining(cancelTimeMs: Long): TouchEventPacket? {
        if (active.isEmpty()) return null
        val shouldSendCancel = downFlushed
        val (ids, xs, ys) = snapshotArrays()
        active.clear()
        downFlushed = false
        if (!shouldSendCancel) return null
        return TouchEventPacket(
            controlVersion = controlVersion,
            action = MotionEvent.ACTION_CANCEL,
            downTime = downTime,
            eventTime = maxOf(cancelTimeMs, downTime),
            pointerIds = ids,
            normXs = xs,
            normYs = ys,
            movedBeyondSlop = slopUnlocked,
        )
    }
}

private suspend fun consumeTouchChannel(
    channel: ReceiveChannel<TouchEventPacket>,
    input: PipInput,
    lastHostFocusGainUptimeMs: () -> Long,
) {
    var pending: TouchEventPacket? = null
    var streaming = false
    var gestureActive = false
    var activeVersion = 0L
    var activeDownTime = 0L
    var lastInjectedUpTime = 0L
    var fallbackMoved = false
    val fallbackPoints = ArrayList<Pair<Float, Float>>(32)

    suspend fun inject(packet: TouchEventPacket, action: Int, eventTime: Long): Boolean = input.injectTouch(
        packet.controlVersion, action, activeDownTime, eventTime, packet.pointerIds, packet.normXs, packet.normYs,
    )

    fun addFallbackPoint(packet: TouchEventPacket) {
        fallbackPoints += packet.normXs[0] to packet.normYs[0]
        fallbackMoved = fallbackMoved || packet.movedBeyondSlop
    }

    try {
        while (true) {
            var packet = pending ?: channel.receiveCatching().getOrNull() ?: break
            pending = null
            val action = packet.action and MotionEvent.ACTION_MASK
            // Only merge MOVE events of the same gesture; keep the order of down, up and multi-pointer changes.
            if (action == MotionEvent.ACTION_MOVE) {
                while (true) {
                    val next = channel.tryReceive().getOrNull() ?: break
                    if (next.action != MotionEvent.ACTION_MOVE || next.controlVersion != packet.controlVersion ||
                        next.downTime != packet.downTime) {
                        pending = next
                        break
                    }
                    packet = next
                }
            }
            if (packet.controlVersion != input.controlVersion) continue

            if (packet.isDeferredTap) {
                // Leave a gap between main-screen focus and consecutive taps. Recompute if focus changes while waiting.
                repeat(2) {
                    val focusGain = lastHostFocusGainUptimeMs()
                    val focusTarget = if (focusGain >= packet.downTime) {
                        (focusGain + POST_FOCUS_GAIN_MARGIN_MS).coerceAtMost(packet.downTime + FOCUS_SETTLE_MAX_MS)
                    } else 0L
                    val gapTarget = if (lastInjectedUpTime > 0L) lastInjectedUpTime + MIN_INTER_GESTURE_GAP_MS else 0L
                    val target = maxOf(packet.downTime + FOCUS_SETTLE_MIN_MS, focusTarget, gapTarget)
                    val wait = (target - SystemClock.uptimeMillis()).coerceAtMost(FOCUS_SETTLE_MAX_MS)
                    if (wait > 0L) delay(wait)
                }
                activeVersion = packet.controlVersion
                activeDownTime = SystemClock.uptimeMillis()
                gestureActive = true
                if (inject(packet, MotionEvent.ACTION_DOWN, activeDownTime)) {
                    delay(TAP_HOLD_MS)
                    val upTime = maxOf(SystemClock.uptimeMillis(), activeDownTime + TAP_HOLD_MS)
                    if (inject(packet, MotionEvent.ACTION_UP, upTime)) lastInjectedUpTime = upTime
                } else {
                    input.tap(packet.controlVersion, packet.normXs[0], packet.normYs[0])
                }
                gestureActive = false
                continue
            }

            if (action != MotionEvent.ACTION_DOWN && (!gestureActive || activeVersion != packet.controlVersion)) continue
            when (action) {
                MotionEvent.ACTION_DOWN -> {
                    activeVersion = packet.controlVersion
                    activeDownTime = if (lastInjectedUpTime > 0L && packet.downTime <= lastInjectedUpTime) {
                        maxOf(SystemClock.uptimeMillis(), lastInjectedUpTime)
                    } else packet.downTime
                    gestureActive = true
                    streaming = inject(packet, packet.action, activeDownTime)
                    fallbackPoints.clear()
                    fallbackMoved = false
                    if (!streaming) addFallbackPoint(packet)
                }
                MotionEvent.ACTION_UP -> {
                    if (streaming) {
                        var upTime = maxOf(packet.eventTime, activeDownTime)
                        if (!packet.movedBeyondSlop) {
                            upTime = maxOf(upTime, activeDownTime + MIN_TAP_DURATION_MS)
                            val wait = (upTime - SystemClock.uptimeMillis()).coerceAtMost(MIN_TAP_DURATION_MS)
                            if (wait > 0L) {
                                delay(wait)
                                upTime = maxOf(upTime, SystemClock.uptimeMillis())
                            }
                        }
                        if (inject(packet, packet.action, upTime)) lastInjectedUpTime = upTime
                    } else {
                        addFallbackPoint(packet)
                        if (fallbackMoved) {
                            val duration = (packet.eventTime - packet.downTime).coerceIn(80L, 600L)
                            input.swipe(packet.controlVersion, fallbackPoints, duration)
                        } else {
                            val (x, y) = fallbackPoints.first()
                            input.tap(packet.controlVersion, x, y)
                        }
                    }
                    gestureActive = false
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (streaming) {
                        input.cancelTouch(activeVersion, activeDownTime)
                        lastInjectedUpTime = SystemClock.uptimeMillis()
                    }
                    gestureActive = false
                }
                else -> {
                    if (streaming) inject(packet, packet.action, maxOf(packet.eventTime, activeDownTime))
                    else if (action == MotionEvent.ACTION_MOVE) addFallbackPoint(packet)
                }
            }
        }
    } finally {
        if (gestureActive) withContext(NonCancellable) { input.cancelTouch(activeVersion, activeDownTime) }
    }
}

/**
 * Real-time streaming multi-touch modifier for the virtual screen (used by the expanded [AgentPip]):
 * - Streams `DOWN` / `POINTER_DOWN` / `MOVE` / `POINTER_UP` / `UP` to [PipInput.injectTouch] in real time;
 * - Uses [StreamTouchTracker] together with host window focus monitoring to resolve cross-screen focus stealing on shared-focus systems, and applies touch dead-zone clamping,
 *   ensuring taps trigger reliably while preserving zero-latency swipes, in-place long presses and two-finger pinch zoom;
 * - Sends in order from a single background coroutine and automatically merges backlogged `MOVE` events, without blocking the UI main thread;
 * - Always sends `ACTION_CANCEL` on gesture interruption, coroutine cancellation or component unmount, so the virtual screen never keeps a stuck pressed state;
 * - If the underlying assistant has not been upgraded and does not support streaming injection, silently falls back to [PipInput.tap] / [PipInput.swipe].
 */
@Composable
internal fun Modifier.virtualScreenTouch(input: PipInput): Modifier {
    val hostView = LocalView.current
    val lastHostFocusGainUptimeMs = remember { AtomicLong(0L) }
    DisposableEffect(hostView) {
        val listener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (hasFocus) {
                lastHostFocusGainUptimeMs.set(SystemClock.uptimeMillis())
            }
        }
        hostView.viewTreeObserver.addOnWindowFocusChangeListener(listener)
        onDispose {
            hostView.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
        }
    }

    return this.pointerInput(input) {
        coroutineScope {
            val channel = Channel<TouchEventPacket>(Channel.UNLIMITED)
            val worker = launch(Dispatchers.IO) {
                consumeTouchChannel(
                    channel = channel,
                    input = input,
                    lastHostFocusGainUptimeMs = lastHostFocusGainUptimeMs::get,
                )
            }

            try {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    if (size.width <= 0 || size.height <= 0) return@awaitEachGesture

                    val tracker = StreamTouchTracker(viewConfiguration.touchSlop, input.controlVersion)
                    val holdStartedAt = SystemClock.uptimeMillis()
                    tracker.onDown(
                        id = down.id.value,
                        x = down.position.x,
                        y = down.position.y,
                        width = size.width,
                        height = size.height,
                        downTimeMs = down.uptimeMillis,
                    )

                    var finishedCleanly = false
                    try {
                        while (tracker.hasActivePointers) {
                            val event = if (!tracker.isDownFlushed) {
                                val elapsed = (SystemClock.uptimeMillis() - holdStartedAt).coerceAtLeast(0L)
                                val remainMs = (HOLD_FLUSH_MS - elapsed).coerceAtLeast(1L)
                                withTimeoutOrNull(remainMs) { awaitPointerEvent() }
                            } else {
                                awaitPointerEvent()
                            }

                            if (event == null) {
                                tracker.flushPendingDown(SystemClock.uptimeMillis())?.let { channel.trySend(it) }
                                continue
                            }

                            if (size.width <= 0 || size.height <= 0) break
                            val changes = event.changes
                            val samples = changes.map { c ->
                                PointerSample(
                                    id = c.id.value,
                                    x = c.position.x,
                                    y = c.position.y,
                                    pressed = c.pressed,
                                    canceled = c.isConsumed,
                                )
                            }
                            changes.forEach { if (!it.isConsumed) it.consume() }
                            val eventTime = changes.maxOfOrNull { it.uptimeMillis } ?: SystemClock.uptimeMillis()

                            val packets = tracker.onPointerEvent(
                                changes = samples,
                                width = size.width,
                                height = size.height,
                                eventTimeMs = eventTime,
                            )

                            for (pkt in packets) {
                                channel.trySend(pkt)
                                val maskedAction = pkt.action and MotionEvent.ACTION_MASK
                                if (maskedAction == MotionEvent.ACTION_UP || maskedAction == MotionEvent.ACTION_CANCEL) {
                                    finishedCleanly = true
                                }
                            }
                            if (samples.any { it.canceled }) {
                                finishedCleanly = true
                                break
                            }
                        }
                    } finally {
                        if (!finishedCleanly && tracker.hasActivePointers) {
                            tracker.cancelRemaining(SystemClock.uptimeMillis())?.let { channel.trySend(it) }
                        }
                    }
                }
            } finally {
                channel.close()
                worker.cancel()
            }
        }
    }
}
