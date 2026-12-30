package com.wangzan101.mika.discord

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.channel.ChannelGroupMentions
import com.wangzan101.mika.channel.ChannelInbox
import com.wangzan101.mika.channel.InboundMessage
import com.wangzan101.mika.channel.InboundPlan
import com.wangzan101.mika.channel.outboundImageName
import com.wangzan101.mika.channel.sendDelivery
import com.wangzan101.mika.channel.ChannelPlaceholders
import com.wangzan101.mika.channel.PendingChannelMessage
import com.wangzan101.mika.core.cap.discord.DiscordApi
import com.wangzan101.mika.core.cap.discord.DiscordMessage
import com.wangzan101.mika.core.run.ChannelPairing
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.SendOutcome
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * Discord bot channel: DMs only accept the owner's; in server channels only messages that @Claire are accepted, and only when the group chat switch allows it ([DiscordStore.groups]).
 * Inbox rules (question numbering, stop, images that can't be fetched) go through the shared [ChannelInbox], consistent with WeChat and Telegram.
 */
class DiscordChannel(
    private val api: DiscordApi,
    private val store: DiscordStore,
    private val images: DiscordImages,
    private val imageDownloadLimit: () -> Long,
    private val imageFailureText: () -> String,
    activeAsk: (String) -> Delivery.Ask? = { null },
    reportImageFailure: (suspend (ChannelPeer, Delivery.Notice) -> Unit)? = null,
) : Channel {

    override val id: String = ID
    override val supportsImages: Boolean = true
    override val confirms: Boolean = false
    @Volatile private var sink: ChannelInputSink? = null
    private val placeholders = ChannelPlaceholders<String>()
    private val inbox = ChannelInbox(ID, activeAsk) { peer, notice ->
        reportImageFailure?.invoke(peer, notice) ?: send(peer, notice)
    }

    override fun isAlive(peer: ChannelPeer): Boolean = store.accepts(peer)

    override fun start(sink: ChannelInputSink): AutoCloseable {
        this.sink = sink
        return AutoCloseable { if (this.sink === sink) this.sink = null }
    }

    override fun acknowledge(messageId: String) = store.acknowledge(messageId)

    override suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome = sendDelivery(
        delivery,
        account = { store.current()?.takeIf { store.accepts(peer) } },
        stillBound = { store.accepts(peer) },
        log = ::logSend,
        sendImage = { account, image ->
            if (!images.verify(peer, image)) {
                MikaLog.w(TAG, "Skipping unverified outbound Discord image: ${image.uri}")
                return@sendDelivery SendOutcome.Failed
            }
            // Local image read failed: definitely not sent
            val bytes = try { images.read(peer, image) } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                MikaLog.w(TAG, "Failed to read outbound Discord image", e)
                return@sendDelivery SendOutcome.Failed
            }
            // Lands in the same place as text: images for a channel turn also quote the @Claire message
            api.sendPhoto(account.botToken, targetOf(peer), bytes, outboundImageName(image), replyToMessageId = replyTo(peer))
            SendOutcome.Delivered
        },
        sendText = { account, text ->
            if (delivery is Delivery.Progress) runCatching { api.sendTyping(account.botToken, targetOf(peer)) }
            api.sendMessage(account.botToken, targetOf(peer), text.trim(), replyTo(peer))
        },
        afterText = { account, sentId ->
            placeholders.sent(delivery, sentId)
            placeholders.retire(delivery) { api.deleteMessage(account.botToken, targetOf(peer), it) }
        },
    )

    /** Which message the reply quotes: in a group turn it's the @Claire one, in a DM it's the other party's latest. */
    private fun replyTo(peer: ChannelPeer): String? = peer.replyReference ?: store.lastSource(peer)

    /** Diagnostic log only records failed sends (with the exception). */
    private fun logSend(message: String, error: Exception?) {
        if (error != null) MikaLog.w(TAG, "Discord $message", error)
    }

    /** Which Discord channel to send to: a group turn goes back to that server channel, a DM goes back to the DM channel. */
    private fun targetOf(peer: ChannelPeer): String = peer.group ?: peer.threadId

    /**
     * A message received by the gateway. When not yet receiving (not registered with the gateway), don't process it and don't mark it, leaving it for replay after reconnect.
     * Messages in server channels that don't @Claire, or that the switch disallows, are ignored outright: not persisted, not acknowledged, no reply.
     */
    suspend fun handleIncoming(message: DiscordMessage) {
        val input = sink ?: return
        if (message.author.bot) return
        // Stickers live in sticker_items or the legacy stickers field; "@Claire + a sticker" must not be treated as a bare @ mention.
        val stickers = message.stickerItems.isNotEmpty() || message.stickers.isNotEmpty()
        val peer: ChannelPeer
        val body: String
        if (message.guildId == null) {
            if (!store.isOwner(message.author.id, message.channelId)) return
            peer = ChannelPeer(ID, message.author.id, message.channelId)
            body = message.content.trim()
        } else {
            val account = store.current() ?: return
            body = ChannelGroupMentions.extractUserIdMention(message.content, account.botUserId) ?: return
            peer = store.groups.peer(ID, message.author.id, message.channelId)?.copy(replyReference = message.id) ?: return
            if (ChannelGroupMentions.isBareMention(body, hasAttachments = message.attachments.isNotEmpty() || stickers,
                    quotesMessage = message.referencedMessage != null)) return
        }
        if (!store.accepts(peer) || store.hasMessage(message.id)) return

        if (ChannelPairing.isPairingCommand(body)) {
            store.acknowledge(message.id)
            return
        }
        store.rememberSource(peer, message.id)

        val ownImages = message.attachments.any { it.isImage() }
        val quoted = message.referencedMessage?.attachments.orEmpty()
        val inbound = InboundMessage(
            message.id, peer, composePromptText(message, body),
            ownImages = ownImages,
            // When the quoted message carries attachments we can't receive (files, voice...), those attachments can't enter the task: if this message has no images of its own, reply with the same hint as if it carried unreceivable attachments itself,
            // don't drop the attachments and start a task on that text (#1535, the same shape fixed for WeChat). When it has images of its own, the images are the content, so start the task as usual
            otherAttachments = stickers || message.attachments.any { !it.isImage() } || (!ownImages && quoted.any { !it.isImage() }),
            quotedImages = !ownImages && quoted.any { it.isImage() },
            quotesMessage = message.referencedMessage != null,
        )
        val pending = when (val plan = inbox.plan(inbound)) {
            is InboundPlan.Journal -> plan.entry
            is InboundPlan.Images -> try {
                val saved = images.saveIncoming(message, peer, imageDownloadLimit())
                if (saved.isEmpty()) throw IOException("No Discord image could be saved")
                inbox.withImages(inbound, plan, saved.map { it.workspacePath to it.bytes }) ?: run {
                    store.acknowledge(message.id)
                    return
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                inbox.notice(message.id, peer, imageFailureText())
            }
        }
        if (store.journal(pending)) dispatch(pending, input)
    }

    /**
     * After reconnecting, catch up on owner messages missed while offline: take the DM history after the last received one,
     * going through the same entry point as live messages ([handleIncoming]), deduplicating by message ID.
     */
    suspend fun catchUp() {
        sink ?: return
        val account = store.current()?.takeIf { it.enabled } ?: return
        val after = store.beginCatchUp(account) ?: return
        for (message in api.messagesAfter(account.botToken, account.dmChannelId, after)) {
            if (store.current() != account || sink == null) return
            handleIncoming(message)
        }
        store.completeCatchUp(account, after)
    }

    /** After connecting (or continuing to connect) to the gateway, submit the unconfirmed messages again.*/
    suspend fun replayPending() {
        val input = sink ?: return
        for (pending in store.pending()) {
            if (!store.accepts(pending.peer)) {
                store.acknowledge(pending.messageId)
                continue
            }
            dispatch(pending, input)
        }
    }

    private suspend fun dispatch(pending: PendingChannelMessage, input: ChannelInputSink) =
        inbox.dispatch(pending, input, acknowledge = { store.acknowledge(pending.messageId) })

    /** In server channels, [body] is the part left after removing @Claire. */
    private fun composePromptText(message: DiscordMessage, body: String = message.content.trim()): String {
        val quoted = message.referencedMessage?.content?.trim()?.takeIf { it.isNotEmpty() } ?: return body
        return if (body.isEmpty()) quoted else "> $quoted\n\n$body"
    }

    companion object {
        const val ID = "discord"
        private const val TAG = "DiscordChannel"
    }
}
