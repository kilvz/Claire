package com.wangzan101.mika.slack

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.channel.ChannelGroupMentions
import com.wangzan101.mika.channel.ChannelInbox
import com.wangzan101.mika.channel.InboundMessage
import com.wangzan101.mika.channel.InboundPlan
import com.wangzan101.mika.channel.outboundImageName
import com.wangzan101.mika.channel.sendDelivery
import com.wangzan101.mika.channel.ChannelPlaceholders
import com.wangzan101.mika.channel.PendingChannelMessage
import com.wangzan101.mika.core.cap.slack.SLACK_MENTION
import com.wangzan101.mika.core.cap.slack.SlackApi
import com.wangzan101.mika.core.cap.slack.SlackApiException
import com.wangzan101.mika.core.cap.slack.SlackAuthException
import com.wangzan101.mika.core.cap.slack.SlackHistoryBatch
import com.wangzan101.mika.core.cap.slack.SlackMessage
import com.wangzan101.mika.core.cap.slack.slackTsAfter
import com.wangzan101.mika.core.run.ChannelPairing
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.SendOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/**
 * Slack channel: DMs only accept messages the owner sends in the DM with the app; channels only accept @Claire messages (app_mention), and only when the group chat switch allows it
 * ([SlackStore.groups]). Inbox rules (question numbering, stop, image download failures) go through the shared [ChannelInbox], same as WeChat, Telegram and Discord.
 */
class SlackChannel(
    private val api: SlackApi,
    private val store: SlackStore,
    private val images: SlackImages,
    private val imageDownloadLimit: () -> Long,
    private val imageFailureText: () -> String,
    private val activeAsk: (String) -> Delivery.Ask? = { null },
    reportImageFailure: (suspend (ChannelPeer, Delivery.Notice) -> Unit)? = null,
) : Channel {

    override val id: String = ID
    override val supportsImages: Boolean = true
    override val confirms: Boolean = false
    @Volatile private var sink: ChannelInputSink? = null
    private val inboxLock = Mutex()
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
                MikaLog.w(TAG, "Skipping unverified outbound Slack image: ${image.uri}")
                return@sendDelivery SendOutcome.Failed
            }
            // Local image read failed: definitely not sent
            val bytes = try { images.read(peer, image) } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                MikaLog.w(TAG, "Failed to read outbound Slack image", e)
                return@sendDelivery SendOutcome.Failed
            }
            // Lands in the same place as the text: images from that channel turn also go into the thread
            api.uploadImage(account.botToken, targetOf(peer), bytes, outboundImageName(image), threadTs = threadOf(peer))
            SendOutcome.Delivered
        },
        sendText = { account, text ->
            api.postMessage(account.botToken, targetOf(peer), text.trim(), threadOf(peer))
        },
        afterText = { account, sentTs ->
            if (delivery is Delivery.Ask && peer.group == null) {
                val askThread = threadOf(peer)?.takeIf { it.isNotBlank() } ?: sentTs
                if (!askThread.isNullOrBlank()) store.recordDmAskThread(delivery.askId, askThread, account)
            }
            placeholders.sent(delivery, sentTs)
            placeholders.retire(delivery) { api.deleteMessage(account.botToken, targetOf(peer), it) }
        },
    )

    /** Which thread the reply hangs in: in a group, the thread of the @Claire message; in a DM, the thread of the other party's latest message. */
    private fun threadOf(peer: ChannelPeer): String? = peer.replyReference ?: store.lastThread(peer)

    /** Diagnostic log only records failed sends (with the exception). */
    private fun logSend(message: String, error: Exception?) {
        if (error != null) MikaLog.w(TAG, "Slack $message", error)
    }

    /** Which Slack conversation to send to: a group turn goes back to that channel (in the thread of the @Claire message), a DM goes back to the DM. */
    private fun targetOf(peer: ChannelPeer): String = peer.group ?: peer.threadId

    /**
     * Who said this message, where, and what to do (in a channel, the part after removing @Claire). A DM must be from the owner;
     * in a channel it must @ Claire, the switch must allow it, and it must carry something (a bare @ doesn't count). Otherwise null and this message does nothing.
     */
    private fun addressed(message: SlackMessage, account: SlackAccount): Pair<ChannelPeer, String>? = when (message.channelType) {
        "im" -> ChannelPeer(ID, message.userId, message.channelId) to message.text.trim()
        SLACK_MENTION -> ChannelGroupMentions.extractUserIdMention(message.text, account.botUserId)
            ?.takeUnless { ChannelGroupMentions.isBareMention(it, hasAttachments = message.files.isNotEmpty(), quotesMessage = false) }
            ?.let { body ->
                val reply = message.threadTs?.takeIf { it.isNotBlank() } ?: message.ts.takeIf { it.isNotBlank() }
                store.groups.peer(ID, message.userId, message.channelId)?.copy(replyReference = reply)?.let { it to body }
            }
        else -> null
    }

    /**It only verifies and places the order, and the Socket will only confirm it after successful return. Downloading and delivery are left to the recipient coroutine.*/
    internal fun stageIncoming(message: SlackMessage, account: SlackAccount) {
        if (message.userId == account.botUserId) return
        val (peer, text) = addressed(message, account) ?: return
        if (store.current() != account || !store.accepts(peer)) return
        if (ChannelPairing.isPairingCommand(text)) return
        checkNotNull(sink) { "Slack inbox is not registered" }
        store.stage(SlackIncoming(message, inbox.inputAskId(peer.threadId)), peer, account)
    }

    /**
     * After reconnecting, catch up on owner DMs and related thread replies missed while offline:
     * - With a top-level cursor, first fetch `conversations.history` from the cursor, collecting top-level DMs and threads that already have replies in this history;
     * - If there is an unfinished DM follow-up or the latest DM itself is in a thread, and the parent message did not appear in this history,
     *   then additionally query `conversations.replies` for that thread (at most [MAX_CATCHUP_THREADS] threads per reconnect);
     * - Top-level DMs and thread replies are merged, deduplicated by ts and handed to [stageIncoming] oldest to newest, keeping the order consistent with live events.
     */
    internal suspend fun catchUp(account: SlackAccount, state: SlackCatchUpState = store.beginCatchUp(account)) {
        val after = state.dmCursor
        val activeAskId = activeAsk(account.dmChannelId)
            ?.takeIf { it.kind == Delivery.Ask.Kind.Input || it.kind == Delivery.Ask.Kind.Confirm }
            ?.askId
        val askThreadTs = store.askThread(activeAskId) ?: state.askThread(activeAskId)
        val lastDmThread = state.lastDmThread
        if (after == null && askThreadTs == null && lastDmThread == null) return

        val collected = linkedMapOf<String, SlackMessage>()
        val history = if (after != null) {
            api.historyAfterWithThreads(account.botToken, account.dmChannelId, after)
        } else {
            SlackHistoryBatch(emptyList())
        }
        for (message in history.messages) {
            if (message.ts.isNotBlank() && message.ts !in collected) collected[message.ts] = message
        }

        val threadsToFetch = linkedSetOf<String>()
        fun addTrackedThread(threadTs: String?) {
            if (threadTs.isNullOrBlank()) return
            // When the parent message was already returned in this conversations.history call, judge from its reply metadata directly; skip the extra request if there are no new replies
            if (threadTs in history.inspectedParentTs) {
                val latestReply = history.activeThreads[threadTs] ?: return
                if (hasNewerReply(threadTs, latestReply, state)) threadsToFetch += threadTs
            } else {
                threadsToFetch += threadTs
            }
        }

        addTrackedThread(askThreadTs)
        addTrackedThread(lastDmThread)
        val historyThreads = history.activeThreads.entries
            .filter { (threadTs, latestReply) -> hasNewerReply(threadTs, latestReply, state) }
            .sortedByDescending { it.value.toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO }
        for ((threadTs, _) in historyThreads) {
            if (threadsToFetch.size >= MAX_CATCHUP_THREADS) break
            threadsToFetch += threadTs
        }

        val checkedThreads = hashSetOf<String>()
        var foundAskThreadReply = false
        for (threadTs in threadsToFetch) {
            if (checkedThreads.size >= MAX_CATCHUP_THREADS) break
            checkedThreads += threadTs
            val added = fetchThreadReplies(account, threadTs, threadOldest(threadTs, state), collected)
            if (threadTs == askThreadTs && added > 0) foundAskThreadReply = true
        }

        // The follow-up is open and the follow-up thread itself got no new reply: the user may also have opened a message-thread reply by tapping their own last top-level DM (oldest excludes that message itself)
        if (!foundAskThreadReply && activeAskId != null && after != null &&
            checkedThreads.size < MAX_CATCHUP_THREADS &&
            after !in checkedThreads && after !in history.inspectedParentTs
        ) {
            checkedThreads += after
            fetchThreadReplies(account, after, threadOldest(after, state), collected)
        }

        for (message in collected.values.sortedBy { it.ts.toBigDecimalOrNull() }) {
            stageIncoming(message, account)
        }
        store.completeCatchUp(account, after)
    }

    private fun threadOldest(threadTs: String, state: SlackCatchUpState): String {
        val base = state.threadCursor(threadTs) ?: state.dmCursor ?: threadTs
        return if (slackTsAfter(threadTs, base)) threadTs else base
    }

    private fun hasNewerReply(threadTs: String, latestReply: String, state: SlackCatchUpState): Boolean {
        if (latestReply.isBlank()) return true
        return slackTsAfter(latestReply, threadOldest(threadTs, state))
    }

    private suspend fun fetchThreadReplies(
        account: SlackAccount,
        threadTs: String,
        oldestTs: String,
        collected: MutableMap<String, SlackMessage>,
    ): Int {
        return try {
            var added = 0
            for (reply in api.repliesAfter(account.botToken, account.dmChannelId, threadTs, oldestTs)) {
                if (reply.ts.isNotBlank() && reply.ts !in collected) {
                    collected[reply.ts] = reply
                    added++
                }
            }
            added
        } catch (e: CancellationException) {
            throw e
        } catch (e: SlackAuthException) {
            throw e
        } catch (e: SlackApiException) {
            if (e.errorCode in MISSING_THREAD_ERRORS) store.clearStaleThread(threadTs, account)
            MikaLog.w(TAG, "Slack thread catch-up failed for $threadTs: ${e.errorCode}", e)
            0
        } catch (e: Exception) {
            MikaLog.w(TAG, "Slack thread catch-up failed for $threadTs", e)
            0
        }
    }

    /**After connecting, unconfirmed messages are re-submitted first, and then the events of attachments that have not been downloaded are processed; the two receiving coroutines are serialized during network switching.*/
    internal suspend fun drainIncoming(account: SlackAccount, replayPending: Boolean = false) = inboxLock.withLock {
        val input = sink ?: return@withLock
        if (replayPending) {
            for (pending in store.pending()) {
                if (!current(account, input)) return@withLock
                if (store.accepts(pending.peer)) dispatch(pending, input)
                else store.acknowledge(pending.messageId)
            }
        }
        val queued = store.incoming()
        val ordered = if (replayPending) orderDirectMessages(queued, account.dmChannelId) else queued
        for (incoming in ordered) {
            if (!current(account, input)) return@withLock
            finishIncoming(incoming, account, input)
        }
    }

    /** Live DMs are also queued during catch-up. After merging, deliver in send time order; channel events and events without a valid time stay in place. */
    private fun orderDirectMessages(queued: List<SlackIncoming>, dm: String): List<SlackIncoming> {
        val timed = queued.mapIndexedNotNull { index, entry ->
            if (entry.message.channelId != dm) null
            else entry.message.ts.toBigDecimalOrNull()?.let { index to it }
        }
        if (timed.size < 2) return queued
        val ordered = queued.toMutableList()
        timed.sortedBy { it.second }.forEachIndexed { i, (source, _) ->
            ordered[timed[i].first] = queued[source]
        }
        return ordered
    }

    private suspend fun finishIncoming(incoming: SlackIncoming, account: SlackAccount, input: ChannelInputSink) {
        val message = incoming.message
        val (peer, text) = addressed(message, account)?.takeIf { store.accepts(it.first) } ?: run {
            store.discard(incoming, account)
            return
        }
        val inbound = InboundMessage(
            message.eventId, peer, text,
            ownImages = message.files.any { it.isImage() },
            otherAttachments = message.files.any { !it.isImage() },
            // Slack events don't carry the quoted message's files, so quoted images can't be counted; replying in a thread is equivalent to quoting that thread's message
            quotesMessage = message.threadTs != null,
        )
        val pending = when (val plan = inbox.plan(inbound, incoming.askId)) {
            is InboundPlan.Journal -> plan.entry
            is InboundPlan.Images -> try {
                val saved = images.saveIncoming(account.botToken, message, peer, imageDownloadLimit())
                if (saved.isEmpty()) throw IOException("No Slack image could be saved")
                inbox.withImages(inbound, plan, saved.map { it.workspacePath to it.bytes }) ?: run {
                    store.discard(incoming, account)
                    return
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                inbox.notice(message.eventId, peer, imageFailureText())
            }
        }
        if (current(account, input) && store.prepare(incoming, pending, account)) {
            dispatch(pending, input)
        }
    }

    private fun current(account: SlackAccount, input: ChannelInputSink): Boolean =
        sink === input && store.current() == account

    private suspend fun dispatch(pending: PendingChannelMessage, input: ChannelInputSink) =
        inbox.dispatch(pending, input, acknowledge = { store.acknowledge(pending.messageId) })

    companion object {
        const val ID = "slack"
        private const val TAG = "SlackChannel"
        internal const val MAX_CATCHUP_THREADS = 16
        private val MISSING_THREAD_ERRORS = setOf("thread_not_found", "message_not_found")
    }
}
