package com.wangzan101.mika.telegram

import android.util.Log
import com.wangzan101.mika.channel.ChannelGroupMentions
import com.wangzan101.mika.channel.ChannelInbox
import com.wangzan101.mika.channel.InboundMessage
import com.wangzan101.mika.channel.InboundPlan
import com.wangzan101.mika.channel.outboundImageName
import com.wangzan101.mika.channel.sendDelivery
import com.wangzan101.mika.channel.ChannelPlaceholders
import com.wangzan101.mika.core.cap.telegram.TelegramAccount
import com.wangzan101.mika.core.cap.telegram.TelegramApi
import com.wangzan101.mika.core.cap.telegram.TelegramMessage
import com.wangzan101.mika.core.cap.telegram.TelegramUpdate
import com.wangzan101.mika.core.run.ChannelPairing
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.SendOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/**
 * Telegram Bot API channel adapter implementing [Channel]. Private chats accept only the paired owner;
 * groups accept messages that @mention (or reply to) the bot when the group switches allow it
 * ([TelegramStore.groups]). Supports image send/receive + quoted replies, and delegates routing
 * and task execution to the shared [com.wangzan101.mika.core.run.ChannelGateway].
 */
class TelegramChannel(
    private val store: TelegramStore,
    private val api: TelegramApi,
    private val activeAsk: (String) -> Delivery.Ask? = { null },
    private val log: (String) -> Unit = { Log.i(TAG, it) },
    private val imageFiles: TelegramImageFiles? = null,
    private val imageFailureText: () -> String = { "The images could not be received. No task was started. Please resend fewer or smaller images." },
    private val reportImageFailure: (suspend (ChannelPeer, Delivery.Notice) -> Unit)? = null,
) : Channel {
    override val id = ID
    override val confirms = false
    override val supportsImages = true
    @Volatile private var sink: ChannelInputSink? = null
    private val pollLock = Mutex()
    private val placeholders = ChannelPlaceholders<Long>()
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
        account = { store.account()?.takeIf { peer.channelId == id && isAlive(peer) } },
        stillBound = { store.accepts(peer, it) },
        log = { message, _ -> log(message) },
        sendImage = { account, image -> sendImage(account, peer, image) },
        sendText = { account, text ->
            val chat = chatOf(peer, account)
            // In a topic group, fall back to the topic the message was sent in (the same meaning as Discord/Slack keeping it in the original string); null when not a topic group, so don't send
            val topic = topicOf(peer)
            if (delivery is Delivery.Progress) {
                runCatching { api.sendChatAction(account.botToken, chat, "typing", topic) }
            }
            api.sendMessage(account.botToken, chat, text, topic)
        },
        afterText = { account, sentId ->
            placeholders.sent(delivery, sentId)
            placeholders.retire(delivery) { api.deleteMessage(account.botToken, chatOf(peer, account), it) }
        },
    )

    private suspend fun sendImage(account: TelegramAccount, peer: ChannelPeer, delivery: Delivery.Image): SendOutcome {
        val files = imageFiles ?: return SendOutcome.Failed
        // Local image read failed: definitely not sent
        val bytes = try {
            files.read(delivery)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return SendOutcome.Failed
        }
        if (!store.accepts(peer, account)) return SendOutcome.Failed
        api.sendPhoto(account.botToken, chatOf(peer, account), bytes, photoFileName(delivery), messageThreadId = topicOf(peer))
        return SendOutcome.Delivered
    }

    /** The upload file name only takes the extension (exported images may be jpg, webp); the name itself is fixed so no arbitrary characters enter the request header. */
    private fun photoFileName(delivery: Delivery.Image): String {
        val ext = outboundImageName(delivery).substringAfterLast('.', "").lowercase()
        return "mika-image." + (ext.takeIf { it in PHOTO_EXTENSIONS } ?: "png")
    }

    suspend fun pollOnce(
        timeoutSeconds: Int = TelegramApi.DEFAULT_POLL_TIMEOUT_SEC,
    ): List<TelegramUpdate>? = pollLock.withLock {
        val input = sink ?: return@withLock null
        val account = store.account()?.takeIf { store.enabled() } ?: return@withLock null
        store.pending().forEach { pending ->
            if (!current(account, input)) return@withLock null
            if (!store.accepts(pending.peer, account)) {
                // Group chat switch is off, this side doesn't accept now: acknowledge and drop like Discord and Slack. Keeping it would make every poll exit early here, and even private messages wouldn't be received
                store.acknowledge(pending.messageId, account)
                return@forEach
            }
            dispatchPending(pending, account, input)
        }
        val buffered = store.bufferedAlbumUpdates()
        val updates = receiveUpdates(account, input, buffered.isNotEmpty(), timeoutSeconds) ?: return@withLock null
        if (store.account() != account || sink !== input || !store.enabled()) return@withLock null

        // When the page is full, later album messages may be blocked by pagination. Normal messages on the same page are handled as usual; album parts wait for the next page.
        val pageFull = updates.size >= TelegramApi.MAX_UPDATE_PAGE_SIZE
        val ready = if (pageFull) updates.filterNot { isAlbumUpdate(it) }
            else (buffered + updates).distinctBy { it.updateId }
        val deferred = if (pageFull) (buffered + updates.filter { isAlbumUpdate(it) }).distinctBy { it.updateId }
            else emptyList()
        val albums = mutableMapOf<Pair<Long, String>, MutableList<TelegramMessage>>()
        for (update in ready) {
            val message = update.message ?: continue
            val groupId = message.mediaGroupId ?: continue
            albums.getOrPut(message.chat.id to groupId) { mutableListOf() } += message
        }
        val processedAlbums = mutableSetOf<Pair<Long, String>>()
        for (update in ready) {
            val message = update.message ?: continue
            val groupId = message.mediaGroupId
            val parts = if (groupId == null) {
                listOf(message)
            } else {
                // The several photos of one album are several messages; combine them and handle as one
                val key = message.chat.id to groupId
                if (!processedAlbums.add(key)) continue
                albums.getValue(key).sortedBy { it.messageId }
            }
            if (!processIncoming(parts, account, input)) return@withLock null
        }
        val nextOffset = updates.maxOfOrNull { it.updateId + 1 } ?: store.offset()
        if (current(account, input)) store.savePoll(nextOffset, deferred, account)
        updates
    }

    /**
     * When an album is present, leave some arrival time for the following images; normal messages may be interleaved between them.
     * After a full page, the caller saves progress first, then fetches from the next offset.
     */
    private suspend fun receiveUpdates(
        account: TelegramAccount,
        input: ChannelInputSink,
        hasBufferedAlbum: Boolean,
        timeoutSeconds: Int,
    ): List<TelegramUpdate>? {
        val offset = store.offset()
        val timeout = if (hasBufferedAlbum) minOf(timeoutSeconds, 1) else timeoutSeconds
        var updates = api.getUpdatesCancellable(account.botToken, offset, timeout)
        if (!current(account, input)) return null
        if (updates.size >= TelegramApi.MAX_UPDATE_PAGE_SIZE) return updates
        if (!hasBufferedAlbum && updates.none { isAlbumUpdate(it) }) return updates
        repeat(ALBUM_SETTLE_ROUNDS) {
            delay(ALBUM_SETTLE_MS)
            if (!current(account, input)) return null
            // Re-fetch with the same offset: don't acknowledge updates not yet handed to a task; re-sent ones are deduped by update_id
            val more = api.getUpdatesCancellable(account.botToken, offset, timeout)
            if (!current(account, input)) return null
            val known = updates.mapTo(mutableSetOf()) { it.updateId }
            val fresh = more.filter { known.add(it.updateId) }
            if (fresh.isEmpty()) return updates
            updates = updates + fresh
            if (updates.size >= TelegramApi.MAX_UPDATE_PAGE_SIZE) return updates
        }
        return updates
    }

    /** Only checks whether it is an album; whether to accept is decided uniformly by [processIncoming], no separate admission rules here. */
    private fun isAlbumUpdate(update: TelegramUpdate): Boolean = update.message?.mediaGroupId != null

    /**
     * One message, or one album ([parts] are the several messages of the same album): the whole group registers only one entry and starts only one task.
 * When the group mixes in unsupported ones (video, file), those each register only a notice, while photos still start a task as usual.
     * Returns false when the receive state changed, so this round stops processing (incoming updates are not confirmed and are kept for the next catch-up).
     */
    private suspend fun processIncoming(
        parts: List<TelegramMessage>,
        account: TelegramAccount,
        input: ChannelInputSink,
    ): Boolean {
        val first = parts.first()
        val sender = first.from ?: return true
        if (sender.isBot) return true
        val userText = parts.firstNotNullOfOrNull { part -> part.userText().takeIf { it.isNotBlank() } }.orEmpty()
        val quotedText = parts.firstNotNullOfOrNull { part ->
            part.replyToMessage?.userText()?.takeIf { it.isNotBlank() }
        }
        val quotesMessage = parts.any { it.replyToMessage != null }
        val senderPeer: ChannelPeer
        val body: String
        when (first.chat.type) {
            "private" -> {
                if (sender.id != account.ownerUserId) return true
                senderPeer = store.messagePeer(account) ?: return false
                body = userText
            }
            "group", "supergroup" -> {
                // In groups only messages @Claire or replying to Claire are accepted; other messages are not persisted and get no reply
                body = ChannelGroupMentions.extractTelegramGroupText(userText, account.botUsername,
                    isReplyToBot = parts.any { it.replyToMessage?.from?.id == account.botId }) ?: return true
                if (ChannelGroupMentions.isBareMention(body,
                        hasAttachments = parts.any { directImageOf(it) != null || it.hasNonImageAttachment() },
                        quotesMessage = quotesMessage)) return true
                senderPeer = store.groups.peer(ID, sender.id.toString(), first.chat.id.toString()) ?: return true
            }
            else -> return true
        }

        // Regular topics are remembered too; null is left for schedules and old tasks with no bound reply position.
        val topic = parts.firstNotNullOfOrNull { it.topicId }
        val peer = senderPeer.copy(replyReference = topic?.toString() ?: "general")
        val rawText = composePromptText(body, quotedText)
        val askId = inbox.inputAskId(peer.threadId)
        val directImages = parts.mapNotNull { directImageOf(it) }
        // One album group can mix photos and videos. When the group has photos, the parts with no image but other attachments don't take part in the "can we accept it" check
        // (otherwise one video would make the whole group of photos count as unsupported); each of them gets its own hint reply; the photos and the group's caption (on whichever part it is written) still merge into one task
        val unsupportedParts = if (directImages.isEmpty()) emptyList() else
            parts.filter { directImageOf(it) == null && it.hasNonImageAttachment() }
        val kept = if (unsupportedParts.isEmpty()) parts else
            parts.filter { directImageOf(it) != null || !it.hasNonImageAttachment() }
        val lead = kept.first()
        val messageId = "tg-${lead.chat.id}-${lead.messageId}"
        if (store.hasMessage(messageId)) return true
        if (!current(account, input)) return false
        val alsoHandled = kept.drop(1).map { "tg-${it.chat.id}-${it.messageId}" }
        for (part in unsupportedParts) {
            val partId = "tg-${part.chat.id}-${part.messageId}"
            if (store.hasMessage(partId)) continue
            store.journal(inbox.notice(partId, peer, inbox.unsupportedText()), account)
            store.pending().firstOrNull { it.messageId == partId }?.let { dispatchPending(it, account, input) }
        }

        // When the replied-to message carries an unsupported attachment (voice, video, file...), the attachment can't enter the task: if this message has no image of its own, reply with a hint just as if it carried the unsupported attachment itself,
        // rather than silently dropping the attachment and starting a task from that text (same shape as the WeChat fix in #1535). When it has its own image, the image is the content, so start the task as usual
        val repliedUnsupported = directImages.isEmpty() &&
            parts.firstNotNullOfOrNull { it.replyToMessage }?.hasNonImageAttachment() == true
        // When this message has no image of its own, include the replied-to message's image (attached directly, or received earlier and recorded in the ledger)
        val images = resolveImages(kept, directImages, peer, account)
        val inbound = InboundMessage(
            messageId, peer, rawText,
            ownImages = directImages.isNotEmpty(),
            otherAttachments = kept.any { it.hasNonImageAttachment() } || repliedUnsupported,
            quotedImages = directImages.isEmpty() && images.isNotEmpty(),
            quotesMessage = quotesMessage,
        )
        when (val plan = inbox.plan(inbound, askId)) {
            is InboundPlan.Journal -> {
                // Skip bare `/start` pairing echoes once already paired.
                if (!plan.entry.noticeOnly && ChannelPairing.isStartCommand(rawText)) return true
                store.journal(plan.entry, account, alsoHandled = alsoHandled,
                    sourceImages = emptyList<SavedTelegramImage>().takeUnless { plan.entry.noticeOnly })
            }
            is InboundPlan.Images -> try {
                val files = imageFiles ?: throw IOException("Image storage unavailable")
                files.receive(account.botToken, peer, images) { stored ->
                    if (!current(account, input)) return@receive false
                    val entry = inbox.withImages(inbound, plan, stored.map { it.path to it.bytes }) ?: run {
                        store.acknowledge(messageId, account, alsoHandled)
                        return@receive false
                    }
                    store.journal(entry, account, alsoHandled = alsoHandled,
                        sourceImages = if (directImages.isEmpty()) emptyList() else stored)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (!current(account, input)) return false
                store.journal(inbox.notice(messageId, peer, imageFailureText()), account, alsoHandled = alsoHandled)
            }
        }
        if (!current(account, input)) return false
        store.pending().firstOrNull { it.messageId == messageId }?.let { dispatchPending(it, account, input) }
        return true
    }

    /** [body] is the text after stripping the group's @Claire; when another message is quoted, that text is appended after it. */
    private fun composePromptText(body: String, quoted: String?): String =
        if (quoted.isNullOrBlank()) body else if (body.isBlank()) quoted else "$body\n\n[Quoted: $quoted]"

    private fun resolveImages(
        parts: List<TelegramMessage>,
        direct: List<TelegramImageSource>,
        peer: ChannelPeer,
        account: TelegramAccount,
    ): List<TelegramImageSource> {
        if (direct.isNotEmpty()) return direct
        val replied = parts.firstNotNullOfOrNull { it.replyToMessage } ?: return emptyList()
        directImageOf(replied)?.let { return listOf(it) }
        val repliedId = "tg-${replied.chat.id}-${replied.messageId}"
        return store.sourceImages(peer, account, repliedId).orEmpty()
    }

    private fun directImageOf(message: TelegramMessage): DownloadTelegramImage? {
        val largest = message.photo?.maxByOrNull { it.width * it.height }
        if (largest != null) return DownloadTelegramImage(largest.fileId, "jpg")
        val doc = message.document ?: return null
        val mime = doc.mimeType.orEmpty().lowercase()
        if (!mime.startsWith("image/")) return null
        val ext = mime.substringAfter("image/").substringBefore(';').ifBlank { "jpg" }
        return DownloadTelegramImage(doc.fileId, if (ext == "jpeg") "jpg" else ext)
    }

    /** A turn in a group goes back to the group; a private chat goes back to the owner's private chat. */
    private fun topicOf(peer: ChannelPeer): Long? =
        if (peer.replyReference == null) store.lastTopic(peer) else peer.replyReference?.toLongOrNull()

    private fun chatOf(peer: ChannelPeer, account: TelegramAccount): Long = peer.group?.toLong() ?: account.ownerChatId

    private fun current(account: TelegramAccount, input: ChannelInputSink) =
        store.account() == account && sink === input && store.enabled()

    private suspend fun dispatchPending(pending: PendingTelegramMessage, account: TelegramAccount, input: ChannelInputSink) {
        if (!current(account, input) || !store.accepts(pending.peer, account)) return
        inbox.dispatch(pending, input, acknowledge = { if (current(account, input)) store.acknowledge(pending.messageId, account) })
    }

    companion object {
        const val ID = "telegram"
        private const val TAG = "MikaTelegram"
        /** Album parts arrive almost at once; wait a bit and then check for any remaining ones. */
        private const val ALBUM_SETTLE_MS = 500L
        /** Check at most this many more times: don't drag the turn out too long if the remaining ones never arrive. */
        private const val ALBUM_SETTLE_ROUNDS = 3
        private val PHOTO_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp", "gif")
    }
}
