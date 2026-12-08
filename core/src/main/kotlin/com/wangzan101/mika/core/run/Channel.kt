package com.wangzan101.mika.core.run

import com.wangzan101.mika.core.action.ConfirmChoice
import kotlinx.serialization.Serializable

@Serializable
data class ChannelPeer(val channelId: String, val peerId: String, val threadId: String)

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
 * 属于某个任务的送达编号:登记确认 `accepted:<任务>`、结果 `result:<任务>`(条件没满足时 `condition:<任务>`)、
 * 渠道里的提问 `ask:<任务>:<编号>`。渠道据此把同一任务的几条消息对上,不按对话猜。
 */
object RunDeliveryIds {
    fun accepted(runKey: String) = "accepted:$runKey"
    fun result(runKey: String) = "result:$runKey"
    fun condition(runKey: String) = "condition:$runKey"
    fun ask(runKey: String, id: String) = "ask:$runKey:$id"

    /** 这条送达所属任务的编号;不属于某个任务(或编号不是上面的样子)时为 null。 */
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

    /** 登记确认(任务的「正在思考」占位)。 */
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

/** 渠道的服务端明确回了「不收」(接口报错、鉴权失败):消息肯定没发出去。各渠道的接口异常实现它。 */
interface ChannelRejection

/**
 * 发送时抛出的异常算哪种结局,所有渠道共用:服务端明确拒了([ChannelRejection])算失败;
 * 别的 IO 异常(断网、超时、读响应出错、HTTP 状态不对)不知道对方收没收到,算不确定;其余(本地出错)算失败。
 * 取消照常抛出。
 */
fun sendOutcomeOf(e: Throwable): SendOutcome = when (e) {
    is kotlinx.coroutines.CancellationException -> throw e
    is ChannelRejection -> SendOutcome.Failed
    is java.io.IOException -> SendOutcome.Uncertain
    else -> SendOutcome.Failed
}

/** 渠道负责收发，不决定谁是主人、谁能批准。 */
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
