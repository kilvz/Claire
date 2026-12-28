package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.core.tool.StepTimer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Persistent clock of the most recent accessibility UI event on a display.
 * Continuously records the display's latest activity time and immediately wakes waiting coroutines when a new event arrives, instead of relying on timed polling to cold-wait from scratch.
 */
internal class EventClock(
    private val now: () -> Long,
) {
    private val lastAt = AtomicLong(UNSET)
    private val version = MutableStateFlow(0L)

    /** Record that a UI event or action happened right now, and immediately wake callers waiting for quiet. */
    fun mark() {
        val t = now()
        lastAt.updateAndGet { prev -> if (prev == UNSET || t > prev) t else prev }
        version.update { it + 1L }
    }

    /** Clear the historical timestamp when the service disconnects, reconnects or a display is released, so a blind period is not mistaken for quiet. */
    fun reset() {
        lastAt.set(UNSET)
        version.update { it + 1L }
    }

    /** How long since the most recent event; returns 0 when there is no observation baseline yet. */
    fun quietForMs(): Long {
        val last = lastAt.get()
        if (last == UNSET) return 0L
        return (now() - last).coerceAtLeast(0L)
    }

    /**
     * Wait until there are no new UI events for a continuous [quietMs]; returns true if that happens within [capMs].
     * When [fromNow] is true, count at least from this moment (for scenarios needing a fresh window, such as a second screen-reading observation), without rewriting the persistent timestamp.
     */
    suspend fun awaitQuiet(quietMs: Long, capMs: Long, fromNow: Boolean = false): Boolean =
        StepTimer.settle { quiet(quietMs, capMs, fromNow) }

    private suspend fun quiet(quietMs: Long, capMs: Long, fromNow: Boolean): Boolean {
        val target = quietMs.coerceAtLeast(0L)
        if (target == 0L) return true
        val cap = capMs.coerceAtLeast(0L)
        val start = now()
        while (true) {
            // Read version before lastAt: any mark()/reset() after this advances version, avoiding a lost wakeup.
            val seen = version.value
            val current = now()
            var last = lastAt.get()
            if (last == UNSET) {
                lastAt.compareAndSet(UNSET, current)
                last = lastAt.get()
                if (last == UNSET) last = current
            }
            val baseline = if (fromNow) maxOf(last, start) else last
            val quietFor = (current - baseline).coerceAtLeast(0L)
            if (quietFor >= target) return true
            val remainingCap = cap - (current - start)
            if (remainingCap <= 0L) return false
            val waitMs = minOf(target - quietFor, remainingCap)
            if (waitMs > 0L) {
                withTimeoutOrNull(waitMs) { version.first { it != seen } }
            }
        }
    }

    companion object {
        private const val UNSET = Long.MIN_VALUE
    }
}

/**
 * Persistently maintains an [EventClock] per display id.
 * Different displays do not interfere with each other; when no display is actively tracked, no extra event query is triggered.
 */
internal class DisplayEventClocks(
    private val now: () -> Long,
) {
    private val clocks = ConcurrentHashMap<Int, EventClock>()

    /** Whether any display is being tracked. */
    fun hasActive(): Boolean = clocks.isNotEmpty()

    /** Whether this display is being tracked (Claire is operating on it). */
    fun tracks(displayId: Int): Boolean = clocks.containsKey(displayId)

    /** Returns the persistent clock for [displayId]; an invalid display id returns an unregistered local clock. */
    fun clockFor(displayId: Int): EventClock {
        if (displayId < 0) return EventClock(now)
        return clocks.computeIfAbsent(displayId) { EventClock(now) }
    }

    /** Records an incoming accessibility UI event on [displayId]; unregistered displays are ignored without allocating a record. */
    fun onEvent(displayId: Int) {
        if (displayId < 0) return
        clocks[displayId]?.mark()
    }

    /** Removes the display's clock when it is released, and resets held references so later checks are not mistaken for quiet. */
    fun release(displayId: Int) {
        if (displayId < 0) return
        clocks.remove(displayId)?.reset()
    }

    /** Resets the clocks of all registered displays when the accessibility service disconnects or reconnects, keeping references so events keep arriving after reconnect. */
    fun resetAll() {
        clocks.values.forEach(EventClock::reset)
    }
}

/**
 * Lightweight windowId → displayId cache for API < 33.
 * While the window list is stable, high-frequency content events hit the in-memory map directly, avoiding repeated Binder IPC on the accessibility main thread;
 * the whole table is invalidated on window changes, service disconnect/reconnect or display release. Missed windowIds are refreshed in a controlled way once per invalidation cycle,
 * and when not found, an invalid display id is recorded to avoid leftover events from closed windows repeatedly triggering IPC.
 */
internal class WindowDisplayCache(
    private val invalidDisplay: Int = -1,
    private val maxMissRefreshes: Int = 8,
) {
    private class Snapshot(val displays: Map<Int, Int>, val missRefreshes: Int)

    private val epoch = AtomicLong()
    @Volatile private var current: Snapshot? = null

    fun invalidate() {
        epoch.incrementAndGet()
        current = null
    }

    fun resolve(windowId: Int, load: () -> Map<Int, Int>): Int {
        if (windowId < 0) return invalidDisplay
        current?.displays?.get(windowId)?.let { return it }
        synchronized(this) {
            val snap = current
            snap?.displays?.get(windowId)?.let { return it }
            if (snap != null && snap.missRefreshes >= maxMissRefreshes) return invalidDisplay
            val beforeEpoch = epoch.get()
            val fresh = load()
            val found = fresh[windowId]
            if (epoch.get() == beforeEpoch) {
                val next = if (found != null && snap == null) fresh else HashMap<Int, Int>(fresh.size + maxMissRefreshes + 1).apply {
                    snap?.displays?.forEach { (id, display) -> if (display == invalidDisplay) put(id, display) }
                    putAll(fresh)
                    if (found == null) put(windowId, invalidDisplay)
                }
                val misses = if (snap == null) 0 else snap.missRefreshes + 1
                current = Snapshot(next, misses)
            }
            return found ?: invalidDisplay
        }
    }
}
