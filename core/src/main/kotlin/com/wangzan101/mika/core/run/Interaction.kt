package com.wangzan101.mika.core.run

/** The question is emitted by AgentLoop and delivered by the current channel; the answer still only comes back through RunInbox. */
interface Interaction {
    suspend fun publish(ask: Delivery.Ask): DeliveryState
    fun resolved(askId: String)
    /** 提问发到机主的消息渠道(不是手机上的卡片):不在手机旁的任务(定时)也能经它问机主。 */
    val remote: Boolean get() = false
}

/** Today the UI and notifications are shown by app state subscription, so publishing is treated as visible. */
object LocalInteraction : Interaction {
    override suspend fun publish(ask: Delivery.Ask) = DeliveryState.Delivered
    override fun resolved(askId: String) = Unit
}

class ChannelInteraction(
    private val outbox: Outbox,
    private val channel: Channel,
    private val peer: ChannelPeer,
    /**The task of asking the question ([RunDeliveryIds]); bringing the back channel can match the question with other information about this task.*/
    private val runKey: String? = null,
    override val remote: Boolean = false,
    /** 确认类提问在渠道里怎么说(告诉机主回「1」同意);为 null 时原样发。 */
    private val confirmText: ((String) -> String)? = null,
) : Interaction {
    override suspend fun publish(ask: Delivery.Ask): DeliveryState {
        val worded = if (ask.kind == Delivery.Ask.Kind.Confirm && confirmText != null) ask.copy(text = confirmText.invoke(ask.text)) else ask
        return outbox.deliver(channel, peer, if (runKey == null) worded else worded.copy(id = RunDeliveryIds.ask(runKey, worded.id))).state
    }
    override fun resolved(askId: String) = Unit
}
