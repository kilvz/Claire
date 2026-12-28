package com.wangzan101.mika.channel

import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.SendOutcome
import com.wangzan101.mika.core.run.sendOutcomeOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Shared skeleton for `Channel.send`; all four channels go through it, and each channel only implements "how to send text" and "how to send an image":
 * - If it can't send right now (not bound, receiving turned off, this side doesn't accept it), record a failure directly;
 * - Between queueing and actually calling the API the binding may be paused or changed, so check again on the IO thread before sending ([stillBound]); don't send the stale delivery;
 * - Blank text is not sent and counts as delivered; [afterText] is still called as usual (cleanup such as deleting the "thinking" placeholder after the result is sent), and the returned message id is null;
 * - Thrown exceptions are classified by [sendOutcomeOf] (an explicit server rejection counts as failure, other IO exceptions count as uncertain);
 * - Each send logs one line with the outcome and elapsed time.
 *
 * [account]: the account that can currently send to this side, or null if it can't send. [sendImage] returns its own outcome: a local image read error definitely means nothing was sent, so record a failure.
 */
suspend fun <A : Any, M> sendDelivery(
    delivery: Delivery,
    account: () -> A?,
    stillBound: (A) -> Boolean,
    log: (message: String, error: Exception?) -> Unit,
    sendImage: suspend (A, Delivery.Image) -> SendOutcome,
    /** Sends a piece of text and returns the message id given by the channel (the first one's if split into several). */
    sendText: suspend (A, String) -> M?,
    afterText: suspend (A, M?) -> Unit = { _, _ -> },
): SendOutcome {
    val bound = account() ?: return SendOutcome.Failed
    return withContext(Dispatchers.IO) {
        val started = System.nanoTime()
        var error: Exception? = null
        val outcome = try {
            if (!stillBound(bound)) SendOutcome.Failed
            else when (delivery) {
                is Delivery.Image -> sendImage(bound, delivery)
                is Delivery.Ask -> text(bound, delivery.text, sendText, afterText)
                is Delivery.Result -> text(bound, delivery.text, sendText, afterText)
                is Delivery.Notice -> text(bound, delivery.text, sendText, afterText)
                is Delivery.Progress -> text(bound, delivery.text, sendText, afterText)
            }
        } catch (e: Exception) {
            error = e
            sendOutcomeOf(e)
        }
        log("${delivery::class.simpleName} send $outcome in ${(System.nanoTime() - started) / 1_000_000} ms", error)
        outcome
    }
}

private suspend fun <A, M> text(
    account: A, text: String, send: suspend (A, String) -> M?, after: suspend (A, M?) -> Unit,
): SendOutcome {
    after(account, if (text.isNotBlank()) send(account, text) else null)
    return SendOutcome.Delivered
}

/** File name used for an outbound image: the name in the delivery, otherwise the last segment of the URI, otherwise [fallback]. */
fun outboundImageName(image: Delivery.Image, fallback: String = "image.jpg"): String =
    image.name.ifBlank { image.uri.substringAfterLast('/') }.ifBlank { fallback }
