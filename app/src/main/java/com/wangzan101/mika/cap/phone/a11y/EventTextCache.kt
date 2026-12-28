package com.wangzan101.mika.cap.phone.a11y

import android.view.accessibility.AccessibilityEvent
import com.wangzan101.mika.core.device.access.AppAccessState
import com.wangzan101.mika.core.model.takeWhole

/**
 * Accessibility event text gap-filling cache.
 *
 * Some custom controls (e.g. the system calculator display, self-drawn input display boxes) always have empty `text` and `contentDescription` on their accessibility nodes,
 * but report the real text in text-changed or selection-changed events:
 * - The event callback thread only stores a lightweight event copy via [record] (bounded queue) and never calls cross-process queries such as `event.source`;
 * - Only when screen reading hits a non-password node with empty text and no description does the worker thread call [textFor] to lazily resolve backlogged events and update the cache;
 * - Password events, sensitive screens and disabled packages are neither queued nor cached; clearing text overwrites and removes the old value;
 * - When the pending queue overflows and drops the oldest event, the old cache of that window is invalidated immediately (all cleared if the window is unknown), avoiding stale text.
 */
internal class EventTextCache<E, K : Any>(
    private val maxPending: Int = DEFAULT_MAX_PENDING,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxWindowInvalidations: Int = DEFAULT_MAX_WINDOW_INVALIDATIONS,
    private val resolve: (E) -> ResolvedNode<K>?,
    private val dispose: (E) -> Unit = {},
) {
    init {
        require(maxPending > 0) { "maxPending must be positive" }
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(maxWindowInvalidations > 0) { "maxWindowInvalidations must be positive" }
    }

    /** Node that a lazily resolved event belongs to. */
    data class ResolvedNode<K : Any>(
        val key: K,
        val windowId: Int,
        val packageName: String?,
        val password: Boolean = false,
        val allowed: Boolean = true,
    )

    /** Update semantics extracted from the event text list. */
    sealed interface Extraction {
        data class Update(val text: String) : Extraction
        data object Clear : Extraction
        data object Ignore : Extraction
    }

    private class Pending<E>(
        val seq: Long,
        val windowId: Int,
        val packageName: String?,
        val text: String?,
        val event: E,
    )

    private class CachedEntry(
        val windowId: Int,
        val packageName: String?,
        val text: String,
        val seq: Long,
    )

    // Lock order is fixed as flushLock -> stateLock; the main thread's record()/clear() only take stateLock and never wait on cross-process resolution.
    private val flushLock = Any()
    private val stateLock = Any()
    private val pending = ArrayDeque<Pending<E>>()
    private val resolved = LinkedHashMap<K, CachedEntry>()
    private val windowInvalidatedSeq = LinkedHashMap<Int, Long>()
    private var globalInvalidatedSeq = 0L
    private var nextSeq = 0L
    private var flushingWindowId: Int? = null

    @Volatile
    private var hasAnyData = false

    /** O(1) lock-free fast path: true when the pending queue, resolved cache and in-flight refresh are all empty. */
    val isEmpty: Boolean
        get() = !hasAnyData

    /** Lightweight enqueue on the main thread; [text] being null means the text was cleared. When the queue is full, the oldest event is dropped and the old cache of its window is invalidated. */
    fun record(windowId: Int, packageName: String?, text: String?, event: E) {
        var dropped: Pending<E>? = null
        synchronized(stateLock) {
            if (pending.size >= maxPending) {
                dropped = pending.removeFirst().also {
                    invalidateWindowLocked(it.windowId, it.seq)
                }
            }
            val seq = ++nextSeq
            pending.addLast(Pending(seq, windowId, packageName, text, event))
            updateHasDataLocked()
        }
        dropped?.let { dispose(it.event) }
    }

    /**
     * Query the event gap-fill text for node [key]. Only when there are pending events for the target window ([windowId]) or an unknown window
     * does it locally drain and lazily resolve on the current (worker) thread, avoiding cross-process source node resolution for unrelated windows (e.g. typing on the user's home screen).
     * [allowRead] re-checks the sensitive screen and disabled app policies on read, so historical cache is not returned after policies tighten.
     */
    fun textFor(
        key: K,
        packageName: String? = null,
        windowId: Int = NO_WINDOW,
        allowRead: (String?) -> Boolean = { true },
    ): String? {
        if (isEmpty) return null
        var shouldFlush = false
        synchronized(stateLock) {
            if (needsFlushLocked(windowId)) {
                shouldFlush = true
            } else {
                return lookupLocked(key, packageName, allowRead)
            }
        }
        if (shouldFlush) flush(windowId)
        synchronized(stateLock) {
            return lookupLocked(key, packageName, allowRead)
        }
    }

    /** Clears the pending queue and resolved cache (called when the accessibility service disconnects or reconnects) and invalidates write-backs from an in-flight old batch. */
    fun clear() {
        val toDispose: List<Pending<E>>
        synchronized(stateLock) {
            toDispose = ArrayList(pending)
            pending.clear()
            resolved.clear()
            windowInvalidatedSeq.clear()
            globalInvalidatedSeq = ++nextSeq
            updateHasDataLocked()
        }
        for (item in toDispose) dispose(item.event)
    }

    private fun lookupLocked(
        key: K,
        packageName: String?,
        allowRead: (String?) -> Boolean,
    ): String? {
        val entry = resolved[key] ?: return null
        if (packageName != null && entry.packageName != null && entry.packageName != packageName) {
            return null
        }
        if (!allowRead(entry.packageName) || (packageName != null && !allowRead(packageName))) {
            resolved.remove(key)
            updateHasDataLocked()
            return null
        }
        return entry.text
    }

    private fun matchesWindow(eventWindowId: Int, targetWindowId: Int): Boolean =
        targetWindowId == NO_WINDOW || eventWindowId == NO_WINDOW || eventWindowId == targetWindowId

    private fun needsFlushLocked(targetWindowId: Int): Boolean {
        val active = flushingWindowId
        if (active != null && matchesWindow(active, targetWindowId)) return true
        return pending.any { matchesWindow(it.windowId, targetWindowId) }
    }

    private fun updateHasDataLocked() {
        hasAnyData = pending.isNotEmpty() || resolved.isNotEmpty() || flushingWindowId != null
    }

    private fun flush(targetWindowId: Int) {
        synchronized(flushLock) {
            val batch: List<Pending<E>>
            synchronized(stateLock) {
                if (pending.isEmpty()) {
                    updateHasDataLocked()
                    return
                }
                val selected = ArrayList<Pending<E>>()
                val remaining = ArrayDeque<Pending<E>>(pending.size)
                for (item in pending) {
                    if (matchesWindow(item.windowId, targetWindowId)) {
                        selected += item
                    } else {
                        remaining.addLast(item)
                    }
                }
                if (selected.isEmpty()) {
                    updateHasDataLocked()
                    return
                }
                pending.clear()
                pending.addAll(remaining)
                batch = selected
                flushingWindowId = targetWindowId
                updateHasDataLocked()
            }
            val outcomes = ArrayList<Pair<Pending<E>, ResolvedNode<K>?>>(batch.size)
            var index = 0
            try {
                while (index < batch.size) {
                    val item = batch[index]
                    index++
                    val node = try {
                        resolve(item.event)
                    } finally {
                        dispose(item.event)
                    }
                    outcomes += item to node
                }
            } catch (t: Throwable) {
                while (index < batch.size) {
                    dispose(batch[index].event)
                    index++
                }
                synchronized(stateLock) {
                    flushingWindowId = null
                    updateHasDataLocked()
                }
                throw t
            }
            synchronized(stateLock) {
                try {
                    for ((item, node) in outcomes) {
                        if (item.seq <= globalInvalidatedSeq) continue
                        if (item.windowId != NO_WINDOW && item.seq <= (windowInvalidatedSeq[item.windowId] ?: 0L)) continue
                        if (node == null) {
                            // If a clear event fails to resolve its source node, conservatively invalidate the old cache of its window to avoid leaving stale text
                            if (item.text == null) {
                                invalidateWindowLocked(item.windowId, item.seq)
                            }
                            continue
                        }
                        val winId = node.windowId.takeIf { it != NO_WINDOW } ?: item.windowId
                        if (winId != NO_WINDOW && item.seq <= (windowInvalidatedSeq[winId] ?: 0L)) continue
                        val existing = resolved[node.key]
                        if (existing != null && existing.seq >= item.seq) continue
                        if (node.password || !node.allowed || item.text == null) {
                            resolved.remove(node.key)
                        } else {
                            resolved.remove(node.key)
                            resolved[node.key] = CachedEntry(
                                windowId = winId,
                                packageName = node.packageName ?: item.packageName,
                                text = item.text,
                                seq = item.seq,
                            )
                            while (resolved.size > maxEntries) {
                                val eldest = resolved.entries.iterator().next().key
                                resolved.remove(eldest)
                            }
                        }
                    }
                    // Only prune invalidation watermarks strictly less than the earliest remaining pending sequence, to avoid wrongly deleting valid watermarks of windows not yet drained
                    val minPendingSeq = pending.firstOrNull()?.seq ?: Long.MAX_VALUE
                    windowInvalidatedSeq.entries.removeAll { it.value < minPendingSeq }
                } finally {
                    flushingWindowId = null
                    updateHasDataLocked()
                }
            }
        }
    }

    private fun invalidateWindowLocked(windowId: Int, upToSeq: Long) {
        if (windowId == NO_WINDOW) {
            if (upToSeq > globalInvalidatedSeq) globalInvalidatedSeq = upToSeq
            resolved.entries.removeAll { it.value.seq <= upToSeq }
            windowInvalidatedSeq.clear()
            return
        }
        val prev = windowInvalidatedSeq.remove(windowId) ?: 0L
        val next = maxOf(prev, upToSeq)
        windowInvalidatedSeq[windowId] = next
        while (windowInvalidatedSeq.size > maxWindowInvalidations) {
            val eldest = windowInvalidatedSeq.entries.iterator().next()
            windowInvalidatedSeq.remove(eldest.key)
            if (eldest.value > globalInvalidatedSeq) globalInvalidatedSeq = eldest.value
            resolved.entries.removeAll { it.value.seq <= eldest.value }
        }
        resolved.entries.removeAll { (it.value.windowId == windowId || it.value.windowId == NO_WINDOW) && it.value.seq <= next }
    }

    companion object {
        const val NO_WINDOW = -1
        const val DEFAULT_MAX_PENDING = 64
        const val DEFAULT_MAX_ENTRIES = 64
        const val DEFAULT_MAX_WINDOW_INVALIDATIONS = 64
        const val MAX_TEXT_CHARS = 2_000

        fun isTrackedEvent(eventType: Int): Boolean =
            eventType == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED ||
                eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED

        /**
         * Privacy and scope gate: only allow text/selection change events; skip password events, sensitive screens (including unknown package names) and disabled apps.
         */
        fun shouldCapture(
            eventType: Int,
            isPassword: Boolean,
            packageName: String?,
            ownPackage: String?,
            sensitiveUi: Boolean,
            access: AppAccessState?,
        ): Boolean {
            if (!isTrackedEvent(eventType)) return false
            if (isPassword) return false
            if (sensitiveUi && (packageName == null || packageName == ownPackage)) return false
            if (access != null && access.denial(packageName) != null) return false
            return true
        }

        /**
         * Extract valid text from the event:
         * - When non-empty text exists, return [Extraction.Update] (truncated to [MAX_TEXT_CHARS]);
         * - For text change events with empty text, always return [Extraction.Clear] to overwrite the old cache;
         * - For selection change events, if `segments` is empty and `itemCount > 0`, the view still has text but it was not attached to the selection event, so return [Extraction.Ignore];
         *   other empty-text selection changes (including explicit empty string or `itemCount <= 0`) return [Extraction.Clear].
         */
        fun extractText(
            eventType: Int,
            segments: List<CharSequence?>?,
            itemCount: Int = -1,
        ): Extraction {
            if (!isTrackedEvent(eventType)) return Extraction.Ignore
            val joined = segments.orEmpty()
                .mapNotNull { it?.toString()?.trim()?.takeIf(String::isNotEmpty) }
                .joinToString(" ")
            if (joined.isNotEmpty()) {
                return Extraction.Update(joined.takeWhole(MAX_TEXT_CHARS))
            }
            if (eventType == AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED &&
                segments.isNullOrEmpty() && itemCount > 0
            ) {
                return Extraction.Ignore
            }
            return Extraction.Clear
        }
    }
}
