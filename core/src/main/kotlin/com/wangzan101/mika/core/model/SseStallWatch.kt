package com.wangzan101.mika.core.model

import java.net.SocketTimeoutException

/**
 * Streaming reply read timeout is measured by data; this covers a stall the socket read timeout cannot catch (see [HttpSupport.stream]).
 * The socket read timeout only looks at whether bytes arrive: while the server (or a gateway in between) waits on upstream it periodically sends SSE comment keep-alives, so bytes keep coming and it never fires.
 * Here we record the time of the most recent `data:` line with content; when other lines arrive afterwards (comments, blank lines, event / id / retry, events with blank data) we compare against it,
 * and if it exceeds [limitMs] we throw the same exception as the socket read timeout, so the caller handles it as a network timeout (retry, switch to fallback).
 * [limitMs] is twice the read timeout rather than once: gateways also keep alive while the model is thinking (OpenRouter's comments exist so clients don't time out),
 * so reasoning models that think for a long time must not be cut off through such gateways. When the read timeout is 0 (unset), [limitMs] is also 0 and no check is done.
 * Pure logic: the time comes from [now] (monotonic, milliseconds), replaced with a fixed value in tests.
 */
internal class SseStallWatch(
    readTimeoutMs: Long,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val limitMs = readTimeoutMs * KEEP_ALIVE_PATIENCE
    private val readTimeoutSec = readTimeoutMs / 1000
    private var lastDataAt = now()

    /** Call after reading a `data:` line with content. */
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
