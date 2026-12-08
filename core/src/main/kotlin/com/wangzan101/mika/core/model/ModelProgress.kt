package com.wangzan101.mika.core.model

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/**
 *Signs that a model call is still active: [HttpSupport] records every time an HTTP request is sent, a reply is received, and every byte of text (unsplit and streaming) comes.。
 *Put it in the calling coroutine context (retry, key change, and group transfer are all in the same coroutine and counted together); read-only counting, how to run without changing the call。
 */
internal class ModelProgress : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ModelProgress>

    private val count = AtomicLong()
    val ticks: Long get() = count.get()

    fun tick() {
        count.incrementAndGet()
    }
}

/**
 *Run [block], only truncate and return null if it makes no progress for [quietMs] milliseconds (see [ModelProgress])。
 *The calls that are in motion (still retrying, transferring in the group, and the stream is printing) are kept waiting; the only ones that can be cut off are those that have been silent and would have been hanging forever.。
 *The caller adds a margin to [quietMs] according to the read timeout of a request according to the model to be used: each request can wait for up to one read timeout, so those that can be answered before will not be intercepted.。
 */
internal suspend fun <T : Any> untilQuiet(quietMs: Long, block: suspend () -> T): T? = coroutineScope {
    val progress = ModelProgress()
    val call = async(progress) { block() }
    var seen: Long
    var done: T?
    do {
        seen = progress.ticks
        done = withTimeoutOrNull(quietMs) { call.await() }
    } while (done == null && progress.ticks != seen)
    if (done == null) call.cancel()
    done
}
