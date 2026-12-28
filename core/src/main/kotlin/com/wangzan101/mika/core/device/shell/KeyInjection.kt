package com.wangzan101.mika.core.device.shell

/**
 * Result of key injection by the built-in assistant (back, delete, Ctrl+A/V, keyboard typing), reported to Claire via `IMikaShell.keyInjectState` (#1107).
 * Injecting keys as the shell identity requires `INJECT_EVENTS`; some systems have a separate security switch in developer options (e.g. "USB debugging (Security settings)"),
 * and when it is off the shell lacks this permission, so every injection is rejected by the system with SecurityException. Taps and scrolling go through accessibility gestures first and are unaffected,
 * so only the key category fails; it must be recognised separately and the user told where to turn it on.
 */
object KeyInjection {
    /** No key has been injected yet, and no permission problem was detected. */
    const val UNKNOWN = 0
    /** The most recent key injection was delivered successfully. */
    const val OK = 1
    /** The most recent key injection was rejected by the system for missing permission. */
    const val DENIED = 2
    /** No key has been injected yet, but the assistant was found to lack INJECT_EVENTS (injection will most likely be rejected). */
    const val NOT_GRANTED = 3

    /** The line shown in "Copy diagnostics"; [state] null means the assistant is not connected or cannot be queried. */
    fun diagnostics(state: Int?): String = when (state) {
        null -> "unknown (helper not connected)"
        OK -> "ok"
        DENIED -> "DENIED by Android (helper lacks INJECT_EVENTS; a Developer options security switch is off)"
        NOT_GRANTED -> "not tried yet; helper lacks INJECT_EVENTS (key presses will likely be refused)"
        else -> "not tried yet"
    }
}
