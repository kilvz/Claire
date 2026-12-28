package com.wangzan101.mika.cap.phone.a11y

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Can switch channel when the system rejects it, or reports the gesture was cancelled (the app receives a cancel, not a tap). Window expiry, queue timeout and the like also mean nothing was sent, but the old coordinates can't be reused. */
internal enum class GestureDelivery {
    BLOCKED, NOT_SENT, UNCONFIRMED, COMPLETED;

    val sent get() = this == COMPLETED || this == UNCONFIRMED
}

internal fun Boolean.delivery() = if (this) GestureDelivery.COMPLETED else GestureDelivery.NOT_SENT

/** The assistant's synchronous call may disconnect only after the press. Only an explicit rejection allows switching channel. */
internal inline fun shellGesture(send: () -> Boolean): GestureDelivery = try {
    send().delivery()
} catch (e: CancellationException) {
    throw e
} catch (_: InterruptedException) {
    Thread.currentThread().interrupt()
    GestureDelivery.UNCONFIRMED
} catch (_: Exception) {
    GestureDelivery.UNCONFIRMED
}

/**
 * The main thread checks the window then calls the system directly. Cancelling the queue and starting the call compete for the same slot; Binder is only touched after winning it.
 * The call may already have taken effect before it returns; only an explicit false can change the result to not sent.
 */
internal class GestureAdmission {
    private enum class Phase { QUEUED, DISPATCHING, BLOCKED, REJECTED, UNCONFIRMED, COMPLETED }
    private val state = AtomicReference(Phase.QUEUED)

    fun stop(): GestureDelivery {
        state.compareAndSet(Phase.QUEUED, Phase.BLOCKED)
        state.compareAndSet(Phase.DISPATCHING, Phase.UNCONFIRMED)
        return when (state.get()) {
            Phase.BLOCKED -> GestureDelivery.BLOCKED
            Phase.REJECTED -> GestureDelivery.NOT_SENT
            Phase.COMPLETED -> GestureDelivery.COMPLETED
            else -> GestureDelivery.UNCONFIRMED
        }
    }

    suspend fun send(waitMs: Long, valid: () -> Boolean, dispatch: ((Boolean) -> Unit) -> Boolean): GestureDelivery {
        val callback = CompletableDeferred<Boolean>()
        if (!valid() || !state.compareAndSet(Phase.QUEUED, Phase.DISPATCHING)) return stop()
        val accepted = try {
            dispatch { callback.complete(it) }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            return stop()
        } catch (_: RuntimeException) {
            return stop()
        }
        if (!accepted) state.compareAndSet(Phase.DISPATCHING, Phase.REJECTED)
        else when (withTimeoutOrNull(waitMs) { callback.await() }) {
            true -> state.compareAndSet(Phase.DISPATCHING, Phase.COMPLETED)
            false -> state.compareAndSet(Phase.DISPATCHING, Phase.REJECTED)
            null -> Unit
        }
        return stop()
    }
}

/** The caller may stop waiting. A gesture already started waits independently for the callback or the time limit, then restores the overlay. */
internal suspend fun awaitGesture(
    waitMs: Long,
    valid: () -> Boolean,
    isolate: suspend (suspend () -> GestureDelivery) -> GestureDelivery,
    dispatch: ((Boolean) -> Unit) -> Boolean,
): GestureDelivery {
    val caller = currentCoroutineContext()
    caller.ensureActive()
    if (Thread.currentThread().isInterrupted) return GestureDelivery.BLOCKED
    val queued = TimeSource.Monotonic.markNow()
    val admission = GestureAdmission()
    val attempt = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).async {
        fun ready() = caller.isActive && !Thread.currentThread().isInterrupted &&
            queued.elapsedNow().inWholeMilliseconds < waitMs && valid()

        if (!ready()) return@async admission.stop()
        isolate {
            withContext(NonCancellable) { admission.send(waitMs, ::ready, dispatch) }
        }
    }
    try {
        return withTimeoutOrNull(waitMs) { attempt.await() } ?: admission.stop()
    } finally {
        admission.stop()
        attempt.cancel()
    }
}

/** Is the window under the touch point the same before and after; points that were unreadable from the start are not blocked. */
internal fun sameTarget(before: List<Int?>, now: List<Int?>): Boolean =
    before.withIndex().all { (i, id) -> id == null || id == now.getOrNull(i) }

/** Keep tokens only for screens with pending gestures. Window changes only touch this screen's token; when the screen id is unknown, touch all. */
internal class GestureWindows {
    private val tokens = ConcurrentHashMap<Int, Any>()

    fun snapshot(displayId: Int): () -> Boolean {
        val token = tokens.computeIfAbsent(displayId) { Any() }
        return { tokens[displayId] === token }
    }

    fun changed(displayId: Int) {
        if (displayId < 0) tokens.clear() else tokens.remove(displayId)
    }
}
