package com.wangzan101.mika.core.workspace

import com.wangzan101.mika.core.model.takeWhole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Where caught failures that are not rethrown leave a one-line log. core doesn't know Android's logging; at app startup [sink] is wired to its own log (same as `RoleCall.log`).
 * A line holds only "what happened, exception type, first line of the exception message", no user data like bodies or file contents.
 */
object FailureLog {
    private const val MESSAGE_MAX = 200

    @Volatile var sink: (String) -> Unit = { System.err.println(it) }

    fun note(what: String, error: Throwable) = sink(line(what, error))

    fun line(what: String, error: Throwable): String {
        val message = error.message?.lineSequence()?.firstOrNull()?.trim().orEmpty().takeWhole(MESSAGE_MAX)
        return "$what failed: ${error::class.java.simpleName}" + if (message.isEmpty()) "" else ": $message"
    }
}

/**
 * Catches failures like `runCatching` with the same return value, just also logs one line ([what] says what happened).
 * Used where a failure means the user sees something gone with no trace at all (disk writes); normal branches like "file missing means nothing there" don't use it.
 */
inline fun <T> runCatchingLogged(what: String, block: () -> T): Result<T> =
    runCatching(block).onFailure { FailureLog.note(what, it) }

/**
 * `runCatching` for suspend: when the caller itself is cancelled it rethrows as usual, not swallowed as an ordinary failure;
 * other failures (including timeouts set inside, cancellations from the peer dropping the connection) still go into [Result]. If [what] is given, a line is logged too.
 */
suspend inline fun <T> runSuspendCatching(what: String? = null, block: () -> T): Result<T> =
    try {
        Result.success(block())
    } catch (e: Throwable) {
        if (e is CancellationException) currentCoroutineContext().ensureActive()
        if (what != null) FailureLog.note(what, e)
        Result.failure(e)
    }
