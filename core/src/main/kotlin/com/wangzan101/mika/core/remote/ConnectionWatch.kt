package com.wangzan101.mika.core.remote

import kotlinx.coroutines.CompletableDeferred
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Whether a request's connection is still alive: [awaitGone] returns when the other side (or Tailscale/adb forwarding on its behalf) abandons the call and closes the connection.
 * Only calls that wait a long time watch it (watching starts the first time [awaitGone] is called); ordinary requests don't spend an extra thread. Requests forwarded through the gateway have no connection to watch and are null.
 */
class ConnectionWatch(private val begin: (ConnectionWatch) -> Unit) {
    private val gone = CompletableDeferred<Unit>()
    private val started = AtomicBoolean(false)

    suspend fun awaitGone() {
        if (started.compareAndSet(false, true)) begin(this)
        gone.await()
    }

    fun markGone() {
        gone.complete(Unit)
    }
}
