package com.wangzan101.mika.channel

import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.RunDeliveryIds
import com.wangzan101.mika.diag.MikaLog
import kotlinx.coroutines.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 *The "Thinking" placeholder is sent when registering a task in the remote channel. A new message will be sent for the results and questions (old messages will not be pushed if changed),
 *It will also be listed above the progress and pictures halfway through), and delete the placeholder for this task after sending it out. By task ([RunDeliveryIds]) instead of dialog,
 *Several tasks queued in the same conversation will be deleted separately; the record of this task will be cleared when the result is sent. [T] is the channel’s own news editor number。
 */
class ChannelPlaceholders<T : Any> {
    private val byRun = ConcurrentHashMap<String, T>()

    /** [delivery] Just sent with [messageId]; noted during registration confirmation.*/
    fun sent(delivery: Delivery, messageId: T?) {
        if (messageId == null || !RunDeliveryIds.isAccepted(delivery)) return
        RunDeliveryIds.runKey(delivery)?.let { byRun[it] = messageId }
    }

    /** The result or question has been sent as a new message: Delete the placeholder for this task. If you can't delete it, keep it.*/
    suspend fun retire(delivery: Delivery, delete: suspend (T) -> Unit) {
        if (delivery !is Delivery.Result && delivery !is Delivery.Ask) return
        val id = RunDeliveryIds.runKey(delivery)?.let(byRun::remove) ?: return
        try {
            delete(id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            MikaLog.w("MikaChannel", "placeholder not removed", e)
        }
    }
}
