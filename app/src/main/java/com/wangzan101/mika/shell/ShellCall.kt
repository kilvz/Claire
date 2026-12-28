package com.wangzan101.mika.shell

import android.os.DeadObjectException
import android.os.RemoteException
import com.wangzan101.mika.core.workspace.FailureLog
import com.wangzan101.mika.diag.MikaLog
import java.util.concurrent.ConcurrentHashMap

/** Why an assistant call failed: helper process gone, system refused, something else. Callers still get the default value; this only distinguishes the cause and leaves one log line. */
enum class ShellFailure(val code: String) {
    /** Binder is broken: the helper process is gone. */
    HelperLost("helper_lost"),
    /** The system won't allow it (permissions, policy). */
    Refused("refused"),
    /** The helper is still alive; this call errored on its side. */
    Remote("remote_error"),
    Other("error"),
    ;

    companion object {
        fun of(error: Throwable): ShellFailure = when (error) {
            is DeadObjectException -> HelperLost
            is SecurityException -> Refused
            is RemoteException -> Remote
            else -> Other
        }
    }
}

/**
 * Call the built-in assistant once: returns the result on success, [default] on failure (same as the old `runCatching { shell.xxx }.getOrDefault(default)`),
 * and records which call, which kind of failure ([ShellFailure]), and what exception. [name] is the helper interface's method name.
 */
inline fun <T> shellCall(name: String, default: T, block: () -> T): T =
    try {
        block()
    } catch (e: Throwable) {
        ShellCalls.note(name, e)
        default
    }

object ShellCalls {
    private const val TAG = "MikaShell"
    /** The same call with the same failure kind logs only one line in this window: once the helper is gone, every poll fails. */
    private const val QUIET_MS = 10_000L

    private val last = ConcurrentHashMap<String, Long>()
    internal var clock: () -> Long = System::currentTimeMillis
    internal var log: (String) -> Unit = { MikaLog.w(TAG, it) }

    fun note(name: String, error: Throwable) {
        val failure = ShellFailure.of(error)
        val now = clock()
        val key = "$name/${failure.code}"
        val before = last.put(key, now)
        if (before != null && now - before < QUIET_MS) {
            last[key] = before
            return
        }
        log(FailureLog.line("shell call $name (${failure.code})", error))
    }

    internal fun reset() = last.clear()
}
