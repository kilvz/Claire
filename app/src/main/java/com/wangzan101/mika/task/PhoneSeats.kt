package com.wangzan101.mika.task

import kotlinx.coroutines.CompletableDeferred

/**
 * Phone seats: slots for "using the phone at the same time" (see docs/design/specs/2026-11-28-phone-seats-design.md).
 * Chatting, browsing the web and running a sandbox take no seat; a task [take]s one the first time it touches the phone and [release]s it when it wraps up.
 *
 * - [count] is read live every time. Lowering the setting does not take back seats already held; released seats are simply not handed to waiters until the number held drops below the new cap.
 * - When full, waiters queue first come, first served; a cancelled waiter leaves the queue, and a seat already handed to it passes to the next waiter instead of being swallowed.
 * - Every read and change happens inside `synchronized(this)`; [take]'s onWait is called outside the lock (callers publish UI state from inside it).
 */
class PhoneSeats(private val count: () -> Int) {
    private class Waiter(val owner: String) {
        val granted = CompletableDeferred<Unit>()
    }

    /** In the order seats were taken. */
    private val holding = LinkedHashSet<String>()
    private val queue = ArrayDeque<Waiter>()

    /**
     * Take a seat for [owner]. Returns right away if already held; takes a free seat immediately (when nobody is queued);
     * otherwise calls [onWait] once with the holders at that moment (in seat order), then suspends in the queue and returns when its turn comes.
     */
    suspend fun take(owner: String, onWait: (holders: List<String>) -> Unit) {
        val woken: List<Waiter>
        // Null means the seat was already obtained; otherwise the waiter queued and the holders at that moment.
        val queued: Pair<Waiter, List<String>>?
        synchronized(this) {
            if (owner in holding) return
            woken = fill()
            // fill may have just given the seat to the same owner waiting in the queue.
            queued = if (owner in holding) {
                null
            } else if (queue.isEmpty() && holding.size < count()) {
                holding += owner
                null
            } else {
                val waiter = Waiter(owner)
                queue.addLast(waiter)
                waiter to holding.toList()
            }
        }
        wake(woken)
        val (waiter, snapshot) = queued ?: return
        var got = false
        try {
            onWait(snapshot)
            waiter.granted.await()
            got = true
        } finally {
            if (!got) {
                // Cancelled (or onWait threw): remove it if still queued; if the seat was already handed over, release it and pass it to the next waiter.
                val next = synchronized(this) {
                    if (!queue.remove(waiter) && holding.remove(waiter.owner)) fill() else emptyList()
                }
                wake(next)
            }
        }
    }

    /** Release [owner]'s seat (a no-op if not held), handing the freed seat to the next waiter first come, first served. */
    fun release(owner: String) {
        val woken = synchronized(this) {
            if (holding.remove(owner)) fill() else emptyList()
        }
        wake(woken)
    }

    fun holders(): List<String> = synchronized(this) { holding.toList() }

    fun waiting(): List<String> = synchronized(this) { queue.map { it.owner } }

    fun holds(owner: String): Boolean = synchronized(this) { owner in holding }

    /** Inside the lock, assign free seats to waiters in queue order and return those to wake; waking happens outside the lock. */
    private fun fill(): List<Waiter> {
        val woken = mutableListOf<Waiter>()
        while (queue.isNotEmpty()) {
            val head = queue.first()
            // If the same owner already holds a seat, don't take another; just let it through.
            if (head.owner !in holding) {
                if (holding.size >= count()) break
                holding += head.owner
            }
            queue.removeFirst()
            woken += head
        }
        return woken
    }

    private fun wake(woken: List<Waiter>) {
        woken.forEach { it.granted.complete(Unit) }
    }
}
