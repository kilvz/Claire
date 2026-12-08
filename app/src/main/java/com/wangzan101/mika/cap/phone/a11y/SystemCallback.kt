package com.wangzan101.mika.cap.phone.a11y

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Wait for a callback from the system, wait at most [timeoutMs]: when the callback arrives, hand over the value it gives; if the time limit has passed, it will not wait until the time limit is reached, and return null。
 *The system's notification is not guaranteed to arrive (the service is re-bound after the gesture is issued, and the target virtual screen is gone). Without this upper limit, the caller will always hang at this point.。
 *[start] is responsible for initiating; the [complete] it gets returns false to indicate that it is no longer waiting (the time limit has passed, or the coroutine has been canceled), and the caller will clean up the late results accordingly.。
 *When the coroutine is canceled, it ends with cancellation as usual, without waiting for the time limit. Pure logic, does not touch Android classes, uses virtual time in testing clock。
 */
internal suspend fun <T> awaitSystemCallback(timeoutMs: Long, start: (complete: (T) -> Boolean) -> Unit): T? =
    withTimeoutOrNull(timeoutMs) {
        suspendCancellableCoroutine { cont ->
            start { value ->
                if (cont.isActive) {
                    cont.resume(value)
                    true
                } else {
                    false
                }
            }
        }
    }

/** The extra margin left by the system beyond the time when it should respond: the notification runs on the main thread of the service, and it will be delayed when the interface is stuck.*/
internal const val SYSTEM_CALLBACK_GRACE_MS = 5_000L

/** To wait for the gesture result, you have to wait for the entire gesture: the latest one to end in each stroke (starting offset + duration), plus [SYSTEM_CALLBACK_GRACE_MS].*/
internal fun gestureResultWaitMs(strokes: List<Pair<Long, Long>>): Long =
    (strokes.maxOfOrNull { (startAt, duration) -> startAt + duration } ?: 0L) + SYSTEM_CALLBACK_GRACE_MS
