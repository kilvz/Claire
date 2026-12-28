package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.screen.uistate.ActionResult
import com.wangzan101.mika.core.screen.uistate.ScreenPort
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable

/** One thing received from the connection, already sorted by "what to do"; sessions with different usage ([SkydiveSession], [SkydiveLive]) only decide how to react. */
internal sealed interface Inbound {
    data class Commands(val commands: List<Pending>) : Inbound
    data class Said(val text: String) : Inbound
    /** The connection ends here. */
    data class Ended(val end: SkydiveEnd, val detail: String) : Inbound
    /** No message after waiting this long. */
    data object Quiet : Inbound
    /** Message that needs no handling (its type is recorded in [SkydiveConnection.otherEvents]). */
    data object Ignored : Inbound
}

internal sealed interface Connected {
    data class Ok(val connection: SkydiveConnection) : Connected
    data class Failed(val end: SkydiveEnd, val detail: String?, val sessionId: String? = null, val screenFailure: ActionResult.Failed? = null) : Connected
}

/**
 * A connected Skydive connection: handshake, receiving messages, executing commands and sending receipts all live here; shared by one-off sessions in tasks and the live control page.
 */
internal class SkydiveConnection private constructor(
    val sessionId: String,
    private val link: SkydiveLink,
    val driver: SkydiveDriver,
    private val now: () -> Long,
) : Closeable {
    /** Event types received but not handled (to see what else the server sends). */
    val otherEvents = linkedSetOf<String>()

    fun say(text: String): Boolean = link.send(SkydiveProtocol.textAppend(text))

    /** [wake] lets a live session recompute its wait time when the user speaks, without cancelling a command in progress. */
    suspend fun next(timeoutMs: Long? = null, wake: ReceiveChannel<Unit>? = null): Inbound {
        suspend fun receive(): String = if (wake == null) link.messages.receive() else select {
            wake.onReceive { "" }
            link.messages.onReceive { it }
        }
        val text = try {
            if (timeoutMs == null) receive()
            else withTimeoutOrNull(timeoutMs) { receive() } ?: return Inbound.Quiet
        } catch (e: ClosedReceiveChannelException) {
            return Inbound.Ended(SkydiveEnd.Closed, "connection_closed")
        }
        if (text.isEmpty()) return Inbound.Ignored
        return when (val ev = SkydiveProtocol.parse(text)) {
            is ServerEvent.Commands -> Inbound.Commands(ev.commands)
            is ServerEvent.Error -> {
                if (ev.code in QUOTA_ERRORS) {
                    Inbound.Ended(SkydiveEnd.Failed, listOfNotNull(ev.code, ev.message).joinToString(": ").takeWhole(300))
                } else {
                    otherEvents += "error:${ev.code}"
                    Inbound.Ignored
                }
            }
            ServerEvent.Closed -> Inbound.Ended(SkydiveEnd.Closed, "server_closed")
            is ServerEvent.Other -> {
                if (ev.type.isNotEmpty()) otherEvents += ev.type
                skydiveSpokenText(ev.raw)?.let { Inbound.Said(it) } ?: Inbound.Ignored
            }
            ServerEvent.SessionCreated, ServerEvent.InputAccepted, is ServerEvent.Safety -> Inbound.Ignored
        }
    }

    /**
     * Execute a batch of commands in order and send receipts; returns whether this batch contained "done" (computer.stop).
     * [skip] is asked once before each command: if it gives a reason, the command is not executed and the reason goes into the receipt. [before] and [after] are only called for commands actually executed.
     */
    suspend fun execute(
        commands: List<Pending>,
        skip: () -> String? = { null },
        before: (Command) -> Unit = {},
        after: (Command, String?) -> Unit = { _, _ -> },
    ): Boolean {
        val results = commands.map { p ->
            val code = skip()?.also { driver.letGo() } ?: run {
                before(p.command)
                try {
                    driver.execute(p.command, now)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    "error_${e.javaClass.simpleName}".takeWhole(60)
                }.also { after(p.command, it) }
            }
            CommandResult(p.id, code == null, now(), code)
        }
        if (results.isNotEmpty()) link.send(SkydiveProtocol.results(results))
        return commands.any { it.command == Command.Stop }
    }

    override fun close() = link.close()

    companion object {
        const val OPEN_TIMEOUT_MS = 15_000L
        /** Quota-exhausted kind: waiting won't help, the session ends here. Other errors are recorded and we keep going. */
        private val QUOTA_ERRORS = setOf("rate_limit_exceeded", "usage_limit_reached", "insufficient_quota")

        /** From fetching the token to opening the data channel. On failure the connection is already closed and the reason is in [Connected.Failed]; cancellation is rethrown as usual. */
        suspend fun open(port: SkydivePort, screen: ScreenPort, model: String, url: String, now: () -> Long): Connected {
            var link: SkydiveLink? = null
            var opened = false
            try {
                val creds = port.credentials()
                // Create the phone screen first if it doesn't exist yet (happens when a task uses Skydive as its first step; peek only looks, doesn't create), then read again to get the screen size
                val ready = screen.ensureDisplay()
                if (ready is ActionResult.Failed) return Connected.Failed(SkydiveEnd.Failed, ready.reason, screenFailure = ready)
                val snap = screen.peek()
                val l = port.open().also { link = it }
                val ok = when (val h = skydiveHandshake(port, l, creds, model, url)) {
                    null -> return Connected.Failed(SkydiveEnd.Failed, "bad_handshake_response")
                    is Handshake.Refused -> return Connected.Failed(h.end, h.detail)
                    is Handshake.Ok -> h
                }
                l.accept(ok.answer)
                if (!l.awaitOpen(OPEN_TIMEOUT_MS)) return Connected.Failed(SkydiveEnd.Closed, "data_channel_not_open", ok.sessionId)
                val driver = SkydiveDriver(screen, l.videoWidth, l.videoHeight, snap.width.coerceAtLeast(1), snap.height.coerceAtLeast(1), port.launcher)
                opened = true
                return Connected.Ok(SkydiveConnection(ok.sessionId, l, driver, now))
            } catch (e: CancellationException) {
                throw e
            } catch (e: SkydiveSignInNeeded) {
                return Connected.Failed(SkydiveEnd.SignInNeeded, e.message)
            } catch (e: Exception) {
                return Connected.Failed(SkydiveEnd.Failed, e.message ?: e.javaClass.simpleName)
            } finally {
                if (!opened) link?.close()
            }
        }
    }
}
