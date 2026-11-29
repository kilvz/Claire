package com.wangzan101.mika.core.model

import java.net.SocketTimeoutException

/**
 * Counts the streaming read timeout in terms of data, covering a stall the socket read timeout cannot see
 * (see [HttpSupport.stream]). The socket read timeout only looks at whether bytes arrive: while a server
 * (or a gateway along the way) waits for upstream it periodically sends SSE comment keep-alives, so bytes keep
 * coming and the timeout never fires. This records when the last `data:` line arrived and compares that against
 * the following non-data lines (comments, blank lines, event / id / retry): past [limitMs] it returns the same
 * exception as a socket read timeout, which callers treat as a network timeout (retry, fail over).
 * [limitMs] is twice the read timeout rather than once: gateways also keep alive while the model is thinking
 * (OpenRouter's comments exist precisely to stop clients timing out), so long-thinking reasoning models behind
 * such gateways must not be cut off. A read timeout of 0 (unset) also makes [limitMs] 0, so nothing is checked.
 * Pure logic: the clock is supplied by [now] (monotonic, milliseconds); tests swap in a fixed value.
 */
internal class SseStallWatch(
    readTimeoutMs: Long,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val limitMs = readTimeoutMs * KEEP_ALIVE_PATIENCE
    private val readTimeoutSec = readTimeoutMs / 1000
    private var lastDataAt = now()

    /** Call after reading a data line. */
    fun onData() {
        lastDataAt = now()
    }

    /** Call after reading a non-data line: returns the exception to throw when more than [limitMs] has passed since the last data line, otherwise null. */
    fun stalled(): SocketTimeoutException? {
        if (limitMs <= 0) return null
        val withoutDataMs = now() - lastDataAt
        if (withoutDataMs < limitMs) return null
        return SocketTimeoutException(
            "no SSE data for ${withoutDataMs / 1000} s (read timeout ${readTimeoutSec} s, keep-alive lines only)",
        )
    }

    private companion object {
        /** How many read timeouts keep-alive lines may stretch the wait to. */
        const val KEEP_ALIVE_PATIENCE = 2L
    }
}
