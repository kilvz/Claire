package com.wangzan101.mika.core.run

/** The question is emitted by AgentLoop and delivered by the current channel; the answer still only comes back through RunInbox. */
interface Interaction {
    suspend fun publish(ask: Delivery.Ask): DeliveryState
    fun resolved(askId: String)
    /** The question is sent to the owner's message channel (not a card on the phone): tasks away from the phone (scheduled) can also ask the owner through it. */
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
    /** How a confirmation question is worded in the channel (tells the owner to reply "1" to approve); when null, send as-is. */
    private val confirmText: ((String) -> String)? = null,
) : Interaction {
    override suspend fun publish(ask: Delivery.Ask): DeliveryState {
        val worded = if (ask.kind == Delivery.Ask.Kind.Confirm && confirmText != null) ask.copy(text = confirmText.invoke(ask.text)) else ask
        return outbox.deliver(channel, peer, if (runKey == null) worded else worded.copy(id = RunDeliveryIds.ask(runKey, worded.id))).state
    }
    override fun resolved(askId: String) = Unit
}
