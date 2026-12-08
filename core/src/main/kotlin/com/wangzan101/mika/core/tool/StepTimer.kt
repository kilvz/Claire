package com.wangzan101.mika.core.tool

import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 *Where time is spent in a tool call: waiting for the interface to stabilize ([settleMs]), typing paragraph by paragraph ([typeMs]), and reading the control tree、
 *Take a screenshot of the model, recognize the text on the screen, and the action itself (inject gestures, buttons, [Part.Gesture]). The execution entry is installed one (coroutine context) for each call,
 *The core and port are recorded in these places respectively; nothing is recorded when they are not installed (called elsewhere). Only enter the running record to see where the slowness is.。
 *
 *The items do not overlap with each other: only the outermost item is counted if it is nested within another item (waiting for the screen to stop in the interface before reading the screen or recognizing characters),
 *Therefore, the sum of the items does not exceed the time of this call. The rest is to find the control, check, and spell out the results.。
 *
 *[nanoTime] is the clock used for timing. Change it to a controllable one for testing.。
 */
class StepTimer(private val nanoTime: () -> Long = System::nanoTime) : AbstractCoroutineContextElement(StepTimer) {
    enum class Part { Settle, Type, Read, Shot, Ocr, Gesture }

    private val spent = Array(Part.entries.size) { AtomicLong() }
    private val depth = AtomicInteger()

    fun ms(part: Part): Long = spent[part.ordinal].get()
    val settleMs: Long get() = ms(Part.Settle)
    val typeMs: Long get() = ms(Part.Type)

    companion object Key : CoroutineContext.Key<StepTimer> {
        /**The time consumption of [block] is recorded in [part]; the time spent in another item is not recorded.*/
        suspend fun <T> measure(part: Part, block: suspend () -> T): T {
            val t = coroutineContext[StepTimer] ?: return block()
            if (t.depth.getAndIncrement() > 0) return try { block() } finally { t.depth.decrementAndGet() }
            val start = t.nanoTime()
            try {
                return block()
            } finally {
                t.spent[part.ordinal].addAndGet((t.nanoTime() - start) / 1_000_000)
                t.depth.decrementAndGet()
            }
        }

        /**Wait for the interface to be stable and wait for the interface to change.*/
        suspend fun <T> settle(block: suspend () -> T): T = measure(Part.Settle, block)

        /**Type paragraph by paragraph like a human.*/
        suspend fun <T> typing(block: suspend () -> T): T = measure(Part.Type, block)
    }
}
