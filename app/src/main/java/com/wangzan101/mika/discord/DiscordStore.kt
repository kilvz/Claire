package com.wangzan101.mika.discord

import android.content.Context
import com.wangzan101.mika.channel.ChannelFiles
import com.wangzan101.mika.channel.ChannelGroups
import com.wangzan101.mika.channel.ChannelLedger
import com.wangzan101.mika.channel.PendingChannelMessage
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
data class DiscordAccount(
    val botToken: String,
    val botUserId: String,
    val botUsername: String,
    val botDisplayName: String = "",
    val applicationId: String,
    val ownerUserId: String,
    val ownerUsername: String = "",
    val dmChannelId: String,
    val enabled: Boolean = true,
)

@Serializable
private data class DiscordState(
    /** The most recent user message for each conversation: quote it when replying and let the reply hang below that message.*/
    val recentSources: Map<String, String> = emptyMap(),
    val pending: List<PendingChannelMessage> = emptyList(),
    val acknowledgedMessages: List<String> = emptyList(),
    val dmHistoryCursor: String? = null,
    val pendingHistoryFrom: String? = null,
) {
    fun ledger() = ChannelLedger(pending, acknowledgedMessages)
    fun with(ledger: ChannelLedger) = copy(pending = ledger.pending, acknowledgedMessages = ledger.acknowledged)
}

/** Discord account (encrypted) and inbox records (pending + acknowledged message ids). */
class DiscordStore internal constructor(
    private val dir: File,
    private val cipher: KeyCipher,
) {
    constructor(context: Context) : this(File(context.filesDir, "discord"), KeystoreKeyCipher("mika-discord-account"))

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val files = ChannelFiles(dir, cipher, json)

    private val _account = MutableStateFlow(files.readAccount(DiscordAccount.serializer()))
    val account: StateFlow<DiscordAccount?> = _account.asStateFlow()

    private var state = readState()

    /** Switch for @Claire in groups; the owner is the bound user. */
    val groups = ChannelGroups(File(dir, "group_policy.json")) { _account.value?.ownerUserId }

    @Synchronized fun current(): DiscordAccount? = _account.value

    /** If you change the owner or robot, start over from an empty inbox; rebind the same account to retain unprocessed messages.*/
    @Synchronized fun saveAccount(account: DiscordAccount) {
        val previous = _account.value
        if (previous == null || previous.ownerUserId != account.ownerUserId || previous.botUserId != account.botUserId) {
            writeState(DiscordState())
        }
        files.writeAccount(DiscordAccount.serializer(), account)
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

    /** Bound, enabled, and either the owner's DM conversation or a group peer still allowed by the group switch. */
    @Synchronized fun accepts(peer: ChannelPeer): Boolean {
        val acc = _account.value ?: return false
        if (!acc.enabled || peer.channelId != DiscordChannel.ID) return false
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

    @Synchronized fun hasMessage(messageId: String): Boolean = state.ledger().has(messageId)

    @Synchronized fun rememberSource(peer: ChannelPeer, messageId: String) {
        writeState(state.copy(recentSources = state.recentSources + (peerKey(peer) to messageId)))
    }

    @Synchronized fun lastSource(peer: ChannelPeer): String? = state.recentSources[peerKey(peer)]

    /** Each message is journaled only once; returns false if this peer isn't accepted now or the message was already recorded. */
    @Synchronized fun journal(entry: PendingChannelMessage): Boolean {
        if (!accepts(entry.peer) || hasMessage(entry.messageId)) return false
        val dmCursor = if (entry.peer.group == null) latestMessageId(state.dmHistoryCursor, entry.messageId) else state.dmHistoryCursor
        writeState(state.copy(dmHistoryCursor = dmCursor).with(state.ledger().journal(entry)))
        return true
    }

    @Synchronized fun pending(): List<PendingChannelMessage> = state.pending

    /** Retry from the original position while a catch-up is incomplete; live DMs still advance the highest persisted message id. */
    @Synchronized fun catchUpCursor(): String? = state.pendingHistoryFrom ?: state.dmHistoryCursor

    @Synchronized internal fun beginCatchUp(account: DiscordAccount): String? {
        if (current() != account) return null
        val after = catchUpCursor() ?: return null
        if (state.pendingHistoryFrom == null) writeState(state.copy(pendingHistoryFrom = after))
        return after
    }

    @Synchronized internal fun completeCatchUp(account: DiscordAccount, after: String) {
        if (current() == account && state.pendingHistoryFrom == after) {
            writeState(state.copy(pendingHistoryFrom = null))
        }
    }

    @Synchronized fun acknowledge(messageId: String, privateMessage: Boolean = false) {
        val dmCursor = if (privateMessage) latestMessageId(state.dmHistoryCursor, messageId) else state.dmHistoryCursor
        val ledger = state.ledger()
        if (dmCursor == state.dmHistoryCursor && ledger.settled(listOf(messageId))) return
        writeState(state.copy(dmHistoryCursor = dmCursor).with(ledger.acknowledge(listOf(messageId))))
    }

    @Synchronized fun clear() {
        files.deleteAccount()
        files.deleteState()
        state = DiscordState()
        _account.value = null
    }

    private fun readState(): DiscordState = runCatching {
        val text = files.stateText() ?: return@runCatching DiscordState()
        val raw = json.parseToJsonElement(text).jsonObject
        val saved = json.decodeFromJsonElement(DiscordState.serializer(), raw)
        if ("dmHistoryCursor" in raw) return@runCatching saved
        val lastDm = _account.value?.let { saved.recentSources["${it.ownerUserId}:${it.dmChannelId}"] }
            ?.takeIf { it in saved.acknowledgedMessages }
        val privateIds = saved.pending.filter { it.peer.group == null }.map { it.messageId } + listOfNotNull(lastDm)
        // Older acknowledgements have no source; when no persisted DM is found, keep the old catch-up cursor to avoid replaying tasks.
        saved.copy(dmHistoryCursor = privateIds.maxWithOrNull(MESSAGE_ORDER)
            ?: (saved.acknowledgedMessages + saved.pending.map { it.messageId }).maxWithOrNull(MESSAGE_ORDER))
    }.getOrElse { DiscordState() }

    private fun writeState(next: DiscordState) {
        files.writeState(DiscordState.serializer(), next)
        state = next
    }

    private fun latestMessageId(previous: String?, next: String): String =
        if (previous == null || MESSAGE_ORDER.compare(next, previous) > 0) next else previous

    private fun peerKey(peer: ChannelPeer) = "${peer.peerId}:${peer.threadId}"

    companion object {
        private val MESSAGE_ORDER = compareBy<String>({ it.length }, { it })
    }
}
