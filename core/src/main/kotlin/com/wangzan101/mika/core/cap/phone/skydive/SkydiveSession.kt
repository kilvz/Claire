package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.screen.uistate.ActionResult
import com.wangzan101.mika.core.screen.uistate.ScreenPort

/** How a Skydive session ended. */
enum class SkydiveEnd {
    /** The model sent computer.stop: it thinks it's done. */
    Done,
    /** Time limit reached before finishing. */
    TimedOut,
    /** The server closed the session or the connection dropped. */
    Closed,
    /** The server reported an error (quota, parameters...), see [SkydiveOutcome.error]. */
    Failed,
    /** 403: ChatGPT refused. Either the account lacks Skydive permission or [SkydiveProtocol.CLIENT_VERSION] is too old; the response can't tell them apart. */
    NotEligible,
    /** Not signed in, or the sign-in expired. */
    SignInNeeded,
}

data class SkydiveOutcome(
    val end: SkydiveEnd,
    /** Executed commands, abbreviated in order ("tap (512,880)", "type 5 chars"...), keeping at most the latest [MAX_LOG] entries. */
    val actions: List<String>,
    val executed: Int,
    val failed: Int,
    /** What the server said (text events joined together), empty if none. */
    val said: String = "",
    /** Event types received but not handled (to see what else the server sent). */
    val otherEvents: Set<String> = emptySet(),
    val error: String? = null,
    val sessionId: String? = null,
    val elapsedMs: Long = 0,
    /** Preparing the phone screen before start failed (e.g. phone_unavailable); when non-null, [SkydiveOperate] returns with the unavailable semantics of a normal phone action. */
    val screenFailure: ActionResult.Failed? = null,
) {
    companion object { const val MAX_LOG = 40 }
}

/**
 * Run one Skydive: open a connection on [screen], handshake, hand it [goal], receive commands, execute them one by one and send receipts, until it says it's done, errors, disconnects, or [maxMs] elapses.
 * [onAction] is called once per executed command (for progress display). On cancellation the connection is closed too.
 */
class SkydiveSession(
    private val port: SkydivePort,
    private val screen: ScreenPort,
    private val model: String = SkydiveProtocol.DEFAULT_MODEL,
    private val now: () -> Long = System::currentTimeMillis,
    private val url: String = SkydiveProtocol.URL,
) {
    suspend fun run(goal: String, maxMs: Long, onAction: (String) -> Unit = {}): SkydiveOutcome {
        val started = now()
        val log = ArrayDeque<String>()
        var executed = 0
        var failed = 0
        val said = StringBuilder()
        val conn = when (val c = SkydiveConnection.open(port, screen, model, url, now)) {
            is Connected.Failed -> return SkydiveOutcome(c.end, emptyList(), 0, 0, error = c.detail, sessionId = c.sessionId, elapsedMs = now() - started, screenFailure = c.screenFailure)
            is Connected.Ok -> c.connection
        }
        fun outcome(end: SkydiveEnd, error: String? = null) = SkydiveOutcome(
            end, log.toList(), executed, failed, said.toString().trim().takeWhole(MAX_SAID), conn.otherEvents, error, conn.sessionId, now() - started,
        )
        conn.use {
            // First explain this is a phone (same primer as the live control page), then state the goal
            conn.say(SkydiveProtocol.phonePrimer(port.launcher != null) + "\n\n" + goal)
            val deadline = started + maxMs
            while (true) {
                val left = deadline - now()
                if (left <= 0) return outcome(SkydiveEnd.TimedOut)
                when (val ev = conn.next(left)) {
                    is Inbound.Commands -> {
                        val stop = conn.execute(ev.commands, after = { c, code ->
                            if (code == null) executed++ else failed++
                            describe(c, conn.driver, code)?.let { line ->
                                log.addLast(line)
                                while (log.size > SkydiveOutcome.MAX_LOG) log.removeFirst()
                                onAction(line)
                            }
                        })
                        if (stop) return outcome(SkydiveEnd.Done)
                    }
                    is Inbound.Ended -> return outcome(ev.end, ev.detail)
                    is Inbound.Said -> said.append(ev.text)
                    Inbound.Quiet -> return outcome(SkydiveEnd.TimedOut)
                    Inbound.Ignored -> Unit
                }
            }
        }
    }

    private fun describe(c: Command, d: SkydiveDriver, failure: String?): String? {
        val (x, y) = d.toScreen(d.cursorX, d.cursorY)
        val line = when (c) {
            is Command.Click -> "tap ($x,$y)"
            is Command.Release -> if (d.releasedDrag) "swipe to ($x,$y)" else return null
            is Command.Hotkey -> "hotkey ${c.name}"
            is Command.Hold -> "hold ${c.key}"
            is Command.Scroll -> "scroll at ($x,$y) by (${c.dx?.value?.toInt() ?: 0},${c.dy?.value?.toInt() ?: 0})"
            is Command.Text -> "type ${c.text.length} chars"
            is Command.Press -> "key ${c.key}"
            is Command.Key -> "key ${c.name}"
            is Command.LongPress -> "long press ($x,$y)"
            is Command.Unknown -> "unknown ${c.type}"
            Command.Stop -> "stop"
            else -> return null
        }
        return if (failure == null) line else "$line failed: $failure"
    }

    companion object {
        const val MAX_SAID = 2000
    }
}
