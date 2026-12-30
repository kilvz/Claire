package com.wangzan101.mika.slack

import android.content.Context
import com.wangzan101.mika.channel.ChannelFiles
import com.wangzan101.mika.channel.ChannelGroups
import com.wangzan101.mika.channel.ChannelLedger
import com.wangzan101.mika.channel.PendingChannelMessage
import com.wangzan101.mika.core.cap.slack.SlackMessage
import com.wangzan101.mika.core.cap.slack.slackTsAfter
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.settings.KeystoreKeyCipher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import java.io.File

@Serializable
data class SlackAccount(
    val botToken: String,
    val appToken: String,
    val botUserId: String,
    val botName: String,
    val teamId: String,
    val teamName: String = "",
    val ownerUserId: String,
    val dmChannelId: String,
    val enabled: Boolean = true,
)

@Serializable
internal data class SlackIncoming(val message: SlackMessage, val askId: String?)

internal data class SlackCatchUpState(
    val dmCursor: String?,
    val threadCursors: Map<String, String> = emptyMap(),
    val lastDmThread: String? = null,
    val activeAskId: String? = null,
    val activeAskThreadTs: String? = null,
) {
    fun threadCursor(threadTs: String): String? = threadCursors[threadTs]
    fun askThread(askId: String?): String? = if (askId != null && askId == activeAskId) activeAskThreadTs else null
}

@Serializable
private data class SlackState(
    /**The message column (thread_ts) where the latest user message of each conversation is located: replies are hung under the same column; if they are not in the column, they are empty.*/
    val recentThreads: Map<String, String> = emptyMap(),
    val pending: List<PendingChannelMessage> = emptyList(),
    val acknowledgedMessages: List<String> = emptyList(),
    val incoming: List<SlackIncoming> = emptyList(),
    /** Socket events and the history API dedupe by ts. */
    val seenTs: List<String> = emptyList(),
    /** conversations.history only backfills the owner's top-level DMs, and the cursor only follows those messages. */
    val dmHistoryCursor: String? = null,
    /** Start of a top-level DM whose catch-up has started but not finished; live messages only advance dmHistoryCursor. */
    val pendingHistoryFrom: String? = null,
    /** Max reply ts collected per message thread in DMs: when backfilling replies on reconnect, only take those after it, to avoid repeatedly pulling old replies. */
    val dmThreadCursors: Map<String, String> = emptyMap(),
    /** Id of the latest follow-up ask sent in DMs and the message thread it lives in (a top-level ask records its own ts); catch-up after disconnect uses this to recover replies in that thread. */
    val activeAskId: String? = null,
    val activeAskThreadTs: String? = null,
) {
    fun ledger() = ChannelLedger(pending, acknowledgedMessages)
    fun with(ledger: ChannelLedger) = copy(pending = ledger.pending, acknowledgedMessages = ledger.acknowledged)
}

/** Slack account (encrypted) and inbox records (pending + acknowledged event ids). */
class SlackStore internal constructor(
    private val dir: File,
    private val cipher: KeyCipher,
) {
    constructor(context: Context) : this(File(context.filesDir, "slack"), KeystoreKeyCipher("mika-slack-account"))

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val files = ChannelFiles(dir, cipher, json)

    private val _account = MutableStateFlow(files.readAccount(SlackAccount.serializer()))
    val account: StateFlow<SlackAccount?> = _account.asStateFlow()

    private var state = readState()

    /** Switch for @Claire in groups; the owner is the bound user. */
    val groups = ChannelGroups(File(dir, "group_policy.json")) { _account.value?.ownerUserId }

    @Synchronized fun current(): SlackAccount? = _account.value

    /**If you change the owner or application, start over from an empty inbox; rebind the same account to retain unprocessed messages.*/
    @Synchronized fun saveAccount(account: SlackAccount) {
        val previous = _account.value
        if (previous == null || previous.ownerUserId != account.ownerUserId || previous.botUserId != account.botUserId) {
            writeState(SlackState())
        }
        files.writeAccount(SlackAccount.serializer(), account)
        _account.value = account
    }

    @Synchronized fun setEnabled(enabled: Boolean) {
        val current = _account.value ?: return
        if (current.enabled != enabled) saveAccount(current.copy(enabled = enabled))
    }

    @Synchronized fun isOwner(userId: String, channelId: String): Boolean {
        val acc = _account.value ?: return false
        return acc.ownerUserId == userId && acc.dmChannelId == channelId
    }

    /** Bound, enabled, and either the owner's DM conversation or a group side the group switch still allows. */
    @Synchronized fun accepts(peer: ChannelPeer): Boolean {
        val acc = _account.value ?: return false
        if (!acc.enabled || peer.channelId != SlackChannel.ID) return false
        return if (peer.group != null) {
            groups.accepts(peer)
        } else {
            isOwner(peer.peerId, peer.threadId)
        }
    }

    /** Only the bound owner in their own DM conversation; group messages don't count. */
    @Synchronized fun canUnlock(peer: ChannelPeer?): Boolean {
        if (peer == null || peer.group != null || !accepts(peer)) return false
        return isOwner(peer.peerId, peer.threadId)
    }

    @Synchronized fun hasMessage(messageId: String): Boolean =
        state.ledger().has(messageId) || state.incoming.any { it.message.eventId == messageId }

    /**Write a snapshot first when receiving an event. After the Socket is confirmed and restarted, downloading and delivery can continue from here.*/
    @Synchronized internal fun stage(incoming: SlackIncoming, peer: ChannelPeer, account: SlackAccount): Boolean {
        if (current() != account || !accepts(peer) || hasMessage(incoming.message.eventId)) return false
        val ts = incoming.message.ts
        if (ts.isNotBlank() && ts in state.seenTs) return false
        val seen = if (ts.isBlank()) state.seenTs else (state.seenTs + ts).takeLast(ChannelLedger.MAX_ACKNOWLEDGED)
        val previous = state.dmHistoryCursor
        val threadTs = incoming.message.threadTs?.takeIf { it.isNotBlank() }
        val dmCursor = if (peer.group == null && (threadTs == null || threadTs == ts) && ts.isNotBlank() &&
            (previous == null || slackTsAfter(ts, previous))) ts else previous
        val threadCursors = if (peer.group == null && threadTs != null && threadTs != ts && ts.isNotBlank()) {
            putThreadCursor(state.dmThreadCursors, threadTs, ts)
        } else {
            state.dmThreadCursors
        }
        writeState(
            state.copy(
                incoming = state.incoming + incoming,
                seenTs = seen,
                dmHistoryCursor = dmCursor,
                dmThreadCursors = threadCursors,
            ),
        )
        return true
    }

    /** Offline catch-up starts after this; empty when no messages have been received yet (just paired), so nothing is backfilled. */
    @Synchronized internal fun catchUpCursor(): String? = state.pendingHistoryFrom ?: state.dmHistoryCursor

    /** Save the start point before connecting the socket; on failure, cancel or process restart, resume catch-up from the same position. */
    @Synchronized internal fun beginCatchUp(account: SlackAccount): SlackCatchUpState {
        val snapshot = catchUpState(account)
        if (current() == account && snapshot.dmCursor != state.pendingHistoryFrom) {
            writeState(state.copy(pendingHistoryFrom = snapshot.dmCursor))
        }
        return snapshot
    }

    @Synchronized internal fun completeCatchUp(account: SlackAccount, from: String?) {
        if (from != null && current() == account && state.pendingHistoryFrom == from) {
            writeState(state.copy(pendingHistoryFrom = null))
        }
    }

    /** Snapshot the catch-up start point before reconnecting (top-level cursor, per-thread cursors, recent DM thread and current ask thread), so real-time events right after connecting don't overwrite the missed window. */
    @Synchronized internal fun catchUpState(account: SlackAccount? = _account.value): SlackCatchUpState {
        val lastThread = account?.let { state.recentThreads[peerKey(ChannelPeer(SlackChannel.ID, it.ownerUserId, it.dmChannelId))] }
        return SlackCatchUpState(
            dmCursor = catchUpCursor(),
            threadCursors = state.dmThreadCursors,
            lastDmThread = lastThread,
            activeAskId = state.activeAskId,
            activeAskThreadTs = state.activeAskThreadTs,
        )
    }

    /** Record the parent message ts of a DM ask (an ask in a thread records the thread's parent ts; a top-level ask records its own ts). */
    @Synchronized internal fun recordDmAskThread(askId: String, threadTs: String, account: SlackAccount) {
        if (current() != account || askId.isBlank() || threadTs.isBlank()) return
        if (state.activeAskId == askId && state.activeAskThreadTs == threadTs) return
        writeState(state.copy(activeAskId = askId, activeAskThreadTs = threadTs))
    }

    @Synchronized internal fun askThread(askId: String?): String? =
        if (askId != null && askId == state.activeAskId) state.activeAskThreadTs else null

    /** When Slack explicitly reports a thread no longer exists (original message deleted), clear the stale reference and thread cursor, to avoid repeated requests on every reconnect or leftover invalid keys. */
    @Synchronized internal fun clearStaleThread(threadTs: String, account: SlackAccount) {
        if (current() != account || threadTs.isBlank()) return
        val key = peerKey(ChannelPeer(SlackChannel.ID, account.ownerUserId, account.dmChannelId))
        val nextRecent = if (state.recentThreads[key] == threadTs) state.recentThreads - key else state.recentThreads
        val nextCursors = if (threadTs in state.dmThreadCursors) state.dmThreadCursors - threadTs else state.dmThreadCursors
        val clearAsk = state.activeAskThreadTs == threadTs
        if (nextRecent == state.recentThreads && nextCursors == state.dmThreadCursors && !clearAsk) return
        writeState(
            state.copy(
                recentThreads = nextRecent,
                dmThreadCursors = nextCursors,
                activeAskId = if (clearAsk) null else state.activeAskId,
                activeAskThreadTs = if (clearAsk) null else state.activeAskThreadTs,
            ),
        )
    }

    @Synchronized internal fun incoming(): List<SlackIncoming> = state.incoming

    /**At the same time, the original event is replaced by a prepared message, and delivery can be continued when restarting.*/
    @Synchronized internal fun prepare(incoming: SlackIncoming, pending: PendingChannelMessage, account: SlackAccount): Boolean {
        if (current() != account || !accepts(pending.peer) || incoming !in state.incoming) return false
        val key = peerKey(pending.peer)
        // Replies in the channel go in the thread of the @Claire message, so they don't spam the channel
        val threadTs = incoming.message.threadTs ?: incoming.message.ts.takeIf { pending.peer.group != null && it.isNotBlank() }
        val threads = if (threadTs.isNullOrBlank()) state.recentThreads - key else state.recentThreads + (key to threadTs)
        writeState(state.copy(incoming = state.incoming - incoming, recentThreads = threads).with(state.ledger().journal(pending)))
        return true
    }

    @Synchronized fun lastThread(peer: ChannelPeer): String? = state.recentThreads[peerKey(peer)]

    @Synchronized fun pending(): List<PendingChannelMessage> = state.pending

    @Synchronized internal fun discard(incoming: SlackIncoming, account: SlackAccount) {
        if (current() == account && incoming in state.incoming) acknowledge(incoming.message.eventId)
    }

    @Synchronized fun acknowledge(messageId: String) {
        val ledger = state.ledger()
        if (ledger.settled(listOf(messageId)) && state.incoming.none { it.message.eventId == messageId }) return
        writeState(
            state.copy(incoming = state.incoming.filterNot { it.message.eventId == messageId })
                .with(ledger.acknowledge(listOf(messageId))),
        )
    }

    @Synchronized fun clear() {
        files.deleteAccount()
        files.deleteState()
        state = SlackState()
        _account.value = null
    }

    private fun readState(): SlackState = runCatching {
        val text = files.stateText() ?: return@runCatching SlackState()
        val raw = json.parseToJsonElement(text).jsonObject
        val saved = json.decodeFromJsonElement(SlackState.serializer(), raw)
        if ("dmHistoryCursor" in raw) return@runCatching saved
        val dm = saved.incoming.map { it.message }.filter {
            it.channelId == _account.value?.dmChannelId && (it.threadTs == null || it.threadTs == it.ts) && it.ts.isNotBlank()
        }.map { it.ts }.reduceOrNull { a, b -> if (slackTsAfter(b, a)) b else a }
        // ts already handled by the old ledger has no stored source; keep the original catch-up start point to avoid replaying historical tasks.
        saved.copy(dmHistoryCursor = dm ?: saved.seenTs.reduceOrNull { a, b -> if (slackTsAfter(b, a)) b else a })
    }.getOrElse { SlackState() }

    private fun writeState(next: SlackState) {
        files.writeState(SlackState.serializer(), next)
        state = next
    }

    private fun putThreadCursor(current: Map<String, String>, threadTs: String, ts: String): Map<String, String> {
        val prev = current[threadTs]
        if (prev != null && !slackTsAfter(ts, prev)) return current
        val updated = current + (threadTs to ts)
        if (updated.size <= MAX_THREAD_CURSORS) return updated
        return updated.entries
            .sortedBy { it.value.toBigDecimalOrNull() }
            .takeLast(MAX_THREAD_CURSORS)
            .associate { it.key to it.value }
    }

    private fun peerKey(peer: ChannelPeer) = "${peer.peerId}:${peer.threadId}"

    companion object {
        private const val MAX_THREAD_CURSORS = 64
    }
}
