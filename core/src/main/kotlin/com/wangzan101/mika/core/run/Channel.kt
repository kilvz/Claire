package com.wangzan101.mika.core.run

import com.wangzan101.mika.core.action.ConfirmChoice
import kotlinx.serialization.Serializable

/**
 * One party in a channel. Private chat: [peerId] is the other party, [threadId] is this conversation.
 * A turn of @Claire in a group chat: [group] is the group (channel) id, replies go there; [peerId] is the speaker; [threadId] is split by 「group + speaker」,
 * each person's tasks, questions and stops stay in their own conversation; one person's message cannot answer, stop or cancel another's. In a private chat [group] is null.
 */
@Serializable
data class ChannelPeer(
    val channelId: String,
    val peerId: String,
    val threadId: String,
    val group: String? = null,
    /**
     * The reply location fixed when a message triggers a task: Slack thread ts, Discord original message id, or Telegram topic. It belongs only to this reply, not to "who the other party is":
     * Places stored long-term and reused later (scheduled plans etc.) store [withoutReplyReference], otherwise every later reply lands under that original message again.
     */
    val replyReference: String? = null,
) {
    /** Only 「who the other party is and in which conversation」: used when storing this party long-term or comparing whether two are the same. */
    fun withoutReplyReference(): ChannelPeer = if (replyReference == null) this else copy(replyReference = null)
}

sealed interface Delivery {
    val id: String
    val threadId: String

    data class Ask(
        override val id: String, override val threadId: String, val askId: String,
        val kind: Kind, val text: String,
    ) : Delivery {
        enum class Kind { Input, Confirm, Takeover }
    }

    data class Result(
        override val id: String, override val threadId: String, val text: String,
        val restored: Boolean = false, val title: String = "Claire task result",
    ) : Delivery
    /** A file explicitly exported by this task; hosts resolve the opaque URI, never a model-supplied path. */
    data class Image(
        override val id: String, override val threadId: String,
        val uri: String, val name: String, val size: Long, val sha256: String? = null,
    ) : Delivery
    data class Progress(override val id: String, override val threadId: String, val text: String) : Delivery
    data class Notice(override val id: String, override val threadId: String, val text: String) : Delivery
}

/**
 *Delivery number belonging to a certain task: registration confirmation `accepted:<task>`, result `result:<task>` (`condition:<task>` when the conditions are not met)、
 *Question in the channel `ask:<task>:<number>`. Based on this, the channel matches several messages about the same task, and guesses are not based on the dialogue.。
 */
object RunDeliveryIds {
    fun accepted(runKey: String) = "accepted:$runKey"
    fun result(runKey: String) = "result:$runKey"
    fun condition(runKey: String) = "condition:$runKey"
    fun ask(runKey: String, id: String) = "ask:$runKey:$id"

    /**The number of the task to which this delivery belongs; it is null when it does not belong to a task (or the number is not as shown above).*/
    fun runKey(delivery: Delivery): String? {
        val prefixes = when (delivery) {
            is Delivery.Notice -> listOf("accepted:")
            is Delivery.Result -> listOf("result:", "condition:")
            is Delivery.Ask -> listOf("ask:")
            is Delivery.Image, is Delivery.Progress -> return null
        }
        val prefix = prefixes.firstOrNull { delivery.id.startsWith(it) } ?: return null
        return delivery.id.removePrefix(prefix).substringBefore(':').ifEmpty { null }
    }

    /**Registration confirmation ("Thinking" placeholder for task).*/
    fun isAccepted(delivery: Delivery) = delivery is Delivery.Notice && runKey(delivery) != null
}

sealed interface ChannelInput {
    val peer: ChannelPeer
    data class Text(
        override val peer: ChannelPeer, val messageId: String, val text: String, val replyToAskId: String? = null,
        val requireMatchingAsk: Boolean = false,
    ) : ChannelInput
    data class Confirm(override val peer: ChannelPeer, val askId: String, val choice: ConfirmChoice) : ChannelInput
    data class Stop(override val peer: ChannelPeer, val runId: RunId) : ChannelInput
}

fun interface ChannelInputSink { suspend fun receive(input: ChannelInput) }

enum class SendOutcome { Delivered, Failed, Uncertain }

/**The server of the channel clearly responded "not received" (interface error, authentication failure): the message must not have been sent. Each channel's interface exception implements it.*/
interface ChannelRejection

/**
 *What kind of outcome is the exception thrown when sending, shared by all channels: a clear rejection by the server ([ChannelRejection]) is considered a failure;
 *Other IO exceptions (network disconnection, timeout, read response error, incorrect HTTP status) are considered uncertain if the other party does not know whether they received it or not; the rest (local errors) are considered failures.。
 *Cancel throws as usual。
 */
fun sendOutcomeOf(e: Throwable): SendOutcome = when (e) {
    is kotlinx.coroutines.CancellationException -> throw e
    is ChannelRejection -> SendOutcome.Failed
    is java.io.IOException -> SendOutcome.Uncertain
    else -> SendOutcome.Failed
}

/**The channel is responsible for sending and receiving, and does not decide who is the owner or who can approve.*/
interface Channel {
    val id: String
    val supportsImages: Boolean get() = false
    /** Can answer payment confirmations in this channel (only payments ask, and approvals are given only on the phone). */
    val confirms: Boolean
    fun isAlive(peer: ChannelPeer): Boolean = true
    fun start(sink: ChannelInputSink): AutoCloseable
    /** Confirms that an inbound message has been persisted as a task; channels without a pending ledger need not implement it. */
    fun acknowledge(messageId: String) = Unit
    suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome
    /** Best-effort "typing..." while a task runs; channels without one ignore the call. */
    suspend fun typing(peer: ChannelPeer) {}
    /**
     * Whether an accepted task from this peer gets the "task registered"
     * notice. Defaults to true; Telegram allows it only for the first task
     * after setup, later tasks get no notice.
     */
    fun shouldAcknowledge(peer: ChannelPeer): Boolean = true
}

/** Pairing does not mean owner; only a bound peer can send messages to a Run. */
interface OwnerIdentity {
    fun isOwner(peer: ChannelPeer): Boolean
}

class MemoryOwnerIdentity : OwnerIdentity {
    private val owners = mutableSetOf<Pair<String, String>>()
    @Synchronized fun bind(peer: ChannelPeer) { owners += peer.channelId to peer.peerId }
    @Synchronized fun unbind(peer: ChannelPeer) { owners -= peer.channelId to peer.peerId }
    @Synchronized override fun isOwner(peer: ChannelPeer): Boolean = peer.channelId to peer.peerId in owners
}
