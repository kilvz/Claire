package com.wangzan101.mika.wechat

import android.util.Log
import com.wangzan101.mika.channel.ChannelInbox
import com.wangzan101.mika.channel.InboundMessage
import com.wangzan101.mika.channel.InboundPlan
import com.wangzan101.mika.channel.sendDelivery
import com.wangzan101.mika.core.agent.AttachmentLines
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.SendOutcome
import com.wangzan101.mika.core.cap.wechat.WechatApi
import com.wangzan101.mika.core.cap.wechat.WechatAccount
import com.wangzan101.mika.core.cap.wechat.WechatUserContent
import com.wangzan101.mika.core.cap.wechat.WechatUpdates
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** WeChat only adapts sending and receiving; owner verification, ask routing, and task execution all live in the generic channel layer. */
class WechatChannel(
    private val store: WechatStore,
    private val api: WechatApi,
    private val activeAsk: (String) -> Delivery.Ask? = { null },
    private val log: (String) -> Unit = { Log.i(TAG, it) },
    private val imageFiles: WechatImageFiles? = null,
    private val imageFailureText: () -> String = { "The images could not be received. No task was started. Please resend fewer or smaller images." },
    private val reportImageFailure: (suspend (ChannelPeer, Delivery.Notice) -> Unit)? = null,
) : Channel {
    override val id = ID
    override val confirms = false
    override val supportsImages = true
    @Volatile private var sink: ChannelInputSink? = null
    private val pollLock = Mutex()
    private val inbox = ChannelInbox(ID, activeAsk) { peer, notice ->
        reportImageFailure?.invoke(peer, notice) ?: send(peer, notice)
    }

    override fun isAlive(peer: ChannelPeer): Boolean {
        return store.accepts(peer)
    }

    override fun start(sink: ChannelInputSink): AutoCloseable {
        this.sink = sink
        return AutoCloseable { if (this.sink === sink) this.sink = null }
    }

    override fun acknowledge(messageId: String) = store.acknowledge(messageId)

    override suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome = sendDelivery(
        delivery,
        account = { store.account()?.takeIf { peer.channelId == id && isAlive(peer) } },
        stillBound = { store.accepts(peer, it) },
        log = { message, _ -> log(message) },
        sendImage = { account, image -> sendImage(account, peer, image) },
        sendText = { account, text -> api.sendText(account, peer.peerId, delivery.id, text, store.contextToken(peer.peerId)) },
        afterText = { _, _: Unit? -> },
    )

    private suspend fun sendImage(account: WechatAccount, peer: ChannelPeer, delivery: Delivery.Image): SendOutcome {
        val files = imageFiles ?: return SendOutcome.Failed
        // Nothing is visible in the chat until sendImage. An upload failure is a definite failure.
        val uploaded = try {
            val bytes = files.read(delivery)
            if (!store.accepts(peer, account)) return SendOutcome.Failed
            api.uploadImage(account, peer.peerId, bytes)
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { return SendOutcome.Failed }
        // Uploads may take time. Never send a completed old upload after pause/unbind/rebinding.
        if (!store.accepts(peer, account)) return SendOutcome.Failed
        api.sendImage(account, peer.peerId, delivery.id, uploaded, store.contextToken(peer.peerId))
        return SendOutcome.Delivered
    }

    /** First re-submit messages left unregistered last time, then fetch new messages; final idempotency is enforced at the task registry. */
    suspend fun pollOnce(): WechatUpdates? = pollLock.withLock {
        val input = sink ?: return@withLock null
        val account = store.account()?.takeIf { store.enabled() } ?: return@withLock null
        store.pending().forEach { pending ->
            if (!current(account, input) || !store.accepts(pending.peer, account)) return@withLock null
            dispatchPending(pending, account, input)
        }
        val updates = api.updatesCancellable(account, store.cursor())
        // The old request's result must not be written into the new session after a rebind or stop, nor advance the new account's cursor.
        if (store.account() != account || sink !== input || !store.enabled()) return@withLock null
        updates.msgs.forEach { message ->
            val owner = account.ownerId
            if (message.fromUserId != owner) return@forEach
            val content = message.userContent() ?: return@forEach
            val messageId = message.serverMessageId() ?: return@forEach
            val peer = store.messagePeer(account, message.contextToken) ?: return@withLock null
            // Check before downloading/importing: replay must reuse the journal's workspace paths.
            if (store.hasMessage(messageId)) return@forEach
            if (store.account() != account || sink !== input || !store.enabled()) return@withLock null
            val inbound = InboundMessage(
                messageId, peer, content.text,
                ownImages = content.images.isNotEmpty(),
                otherAttachments = content.unsupported,
                // The quoted message may be an image (carried directly in the quote, or received earlier and recorded in the ledger); parse it as an image first
                quotedImages = content.images.isEmpty() && content.references.isNotEmpty(),
                quotesMessage = content.references.isNotEmpty(),
            )
            when (val plan = inbox.plan(inbound)) {
                is InboundPlan.Journal -> store.journal(plan.entry, account, sourceImages = emptyList<SavedWechatImage>().takeUnless { plan.entry.noticeOnly })
                is InboundPlan.Images -> {
                    val images = resolveImages(content, peer, account)
                    if (images != null && images.isEmpty()) {
                        // The quote is not an image: receive it as text
                        if (content.text.isBlank()) return@forEach
                        store.journal(inbox.textEntry(inbound, plan.askId), account, sourceImages = emptyList())
                    } else try {
                        if (images == null) throw IOException("The original quoted message is unavailable")
                        val files = imageFiles ?: throw IOException("Image storage unavailable")
                        files.receive(peer, images) { stored ->
                            if (!current(account, input)) return@receive false
                            val entry = inbox.withImages(inbound, plan, stored.map { it.path to it.bytes }) ?: run {
                                store.acknowledge(messageId, account)
                                return@receive false
                            }
                            store.journal(entry, account, sourceImages = if (content.images.isEmpty()) emptyList() else stored)
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) {
                        if (!current(account, input)) return@withLock null
                        store.journal(inbox.notice(messageId, peer, imageFailureText()), account)
                    }
                }
            }
            if (!current(account, input)) return@withLock null
            store.pending().firstOrNull { it.messageId == messageId }?.let { dispatchPending(it, account, input) }
        }
        if (updates.cursor.isNotEmpty() && current(account, input)) store.saveCursor(updates.cursor, account)
        updates
    }

    /** An unresolved quote must never launch its caption with a guessed attachment. */
    private fun resolveImages(content: WechatUserContent, peer: ChannelPeer, account: WechatAccount): List<WechatImageSource>? {
        if (content.references.isEmpty()) return content.images.map(::DownloadWechatImage)
        return content.references.flatMap { ref ->
            val item = ref.item
            val inline = item?.imageItem
            val media = inline?.media
            when {
                item != null && item.type != 0 && item.type != 2 -> emptyList()
                inline != null && (!media?.fullUrl.isNullOrBlank() || !media?.encryptQueryParam.isNullOrBlank()) ->
                    listOf(DownloadWechatImage(inline))
                else -> ref.targetId()?.let { store.sourceImages(peer, account, it) }
                    ?: return null
            }
        }
    }

    private fun current(account: WechatAccount, input: ChannelInputSink) =
        store.account() == account && sink === input && store.enabled()

    private suspend fun dispatchPending(pending: PendingWechatMessage, account: WechatAccount, input: ChannelInputSink) {
        if (!current(account, input) || !store.accepts(pending.peer, account)) return
        val requireMatchingAsk = pending.requireMatchingAsk ?: (pending.replyToAskId != null &&
            AttachmentLines.parse(pending.text).files.any { (path, _) -> LEGACY_IMAGE_PATH.matches(path) })
        inbox.dispatch(pending, input, acknowledge = { if (current(account, input)) store.acknowledge(pending.messageId, account) },
            requireMatchingAsk = requireMatchingAsk)
    }

    companion object {
        const val ID = "wechat"
        private const val TAG = "MikaWechat"
        private val LEGACY_IMAGE_PATH = Regex("""/workspace/inbox/wechat-\d+(?: \(\d+\))?\.(?:png|jpe?g|gif|webp)""")
    }
}
