package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.chat.ConversationStore
import kotlinx.coroutines.Job
import java.util.concurrent.ConcurrentHashMap

/** No conversation file exists before the first reply is written to disk. A wait timeout does not cancel the background task; track until the task truly ends. */
internal class PendingDeskReplies(private val store: ConversationStore) {
    private val counts = ConcurrentHashMap<Pair<String, Long>, Int>()

    fun track(id: String, epoch: Long, job: Job) {
        val key = id to epoch
        counts.compute(key) { _, n -> (n ?: 0) + 1 }
        job.invokeOnCompletion {
            counts.computeIfPresent(key) { _, n -> if (n == 1) null else n - 1 }
        }
    }

    fun replying(id: String): Boolean = counts.containsKey(id to store.epoch(id))

    // Check in-flight tasks first, then the file, so a task that writes to disk and finishes between the two checks isn't missed.
    fun available(id: String): Boolean = replying(id) || store.exists(id)
}
