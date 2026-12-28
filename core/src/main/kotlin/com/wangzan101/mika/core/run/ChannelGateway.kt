package com.wangzan101.mika.core.run

import com.wangzan101.mika.core.action.ConfirmChoice

/**
 * 渠道入站在这里验主人、问题编号与确认权限；普通新消息始终新开任务,停止指令([ChannelCommands])和
 * 等同意时的回复(回「1」同意,别的都算不同意)除外。
 */
class ChannelGateway(
    private val owners: OwnerIdentity,
    private val activeAsk: (String) -> Delivery.Ask?,
    private val route: Route,
) {
    interface Route {
        suspend fun newTask(peer: ChannelPeer, messageId: String, text: String)
        suspend fun answer(threadId: String, askId: String, text: String): Boolean
        suspend fun confirm(threadId: String, askId: String, choice: ConfirmChoice): Boolean
        suspend fun stop(runId: RunId)
        suspend fun cancelAsk(threadId: String)
        /**
         * The owner sent a stop command ([ChannelCommands.isStop]): stop the running and queued tasks in this conversation, and reply if possible.
         * Channels that do not support it still treat the message as a new task.
         */
        suspend fun stopThread(peer: ChannelPeer, messageId: String, text: String) = newTask(peer, messageId, text)
    }

    fun start(channel: Channel): AutoCloseable = channel.start(ChannelInputSink { input ->
        if (input.peer.channelId != channel.id || !owners.isOwner(input.peer)) return@ChannelInputSink
        when (input) {
            is ChannelInput.Stop -> route.stop(input.runId)
            is ChannelInput.Text -> {
                // A stop command must not queue behind a stuck task (#861); an explicit reply to a Mika question is still handled as an answer
                if (input.replyToAskId == null && ChannelCommands.isStop(input.text)) {
                    route.stopThread(input.peer, input.messageId, input.text)
                    channel.acknowledge(input.messageId)
                    return@ChannelInputSink
                }
                val ask = activeAsk(input.peer.threadId)
                // 在等机主同意(拨号、重置清空):回「1」是同意,别的回复都是不同意,不另开任务
                if (ask?.kind == Delivery.Ask.Kind.Confirm && (input.replyToAskId == null || input.replyToAskId == ask.askId)) {
                    val approve = ChannelCommands.isApproval(input.text)
                    // 那次提问刚好结束了:「1」就此作罢,别的话照常当新任务
                    if (route.confirm(input.peer.threadId, ask.askId, if (approve) ConfirmChoice.Once else ConfirmChoice.Deny) || approve) {
                        channel.acknowledge(input.messageId)
                    } else route.newTask(input.peer, input.messageId, input.text)
                    return@ChannelInputSink
                }
                if (input.replyToAskId != null && ask?.askId == input.replyToAskId && ask.kind == Delivery.Ask.Kind.Input) {
                    if (route.answer(input.peer.threadId, ask.askId, input.text)) channel.acknowledge(input.messageId)
                } else if (input.replyToAskId != null && input.requireMatchingAsk) {
                    channel.acknowledge(input.messageId)
                } else {
                    if (ask != null) route.cancelAsk(input.peer.threadId)
                    route.newTask(input.peer, input.messageId, input.text)
                }
            }
            is ChannelInput.Confirm -> {
                val ask = activeAsk(input.peer.threadId)
                if (ask?.askId == input.askId && ask.kind == Delivery.Ask.Kind.Confirm && channel.confirms) {
                    route.confirm(input.peer.threadId, ask.askId, input.choice)
                }
            }
        }
    })
}
