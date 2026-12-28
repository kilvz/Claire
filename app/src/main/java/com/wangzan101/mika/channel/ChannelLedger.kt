package com.wangzan101.mika.channel

import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.settings.KeyCipher
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Channel inbox ledger, same semantics for all four channels: [pending] are messages recorded but not yet turned into tasks, [acknowledged] are handled message ids
 * (keeps the most recent [MAX_ACKNOWLEDGED] in acknowledgement order, so cursor rollback, reconnect catch-up or process recovery never registers the same message twice).
 *
 * It is just a value: each channel's store (`state.json`) still has the `pending` and `acknowledgedMessages` columns, in the same file as the protocol cursor,
 * in the same atomic write; the store hands these two columns here to compute the next state, then writes it to disk together with its own cursor.
 */
data class ChannelLedger(
    val pending: List<PendingChannelMessage> = emptyList(),
    val acknowledged: List<String> = emptyList(),
) {
    /** This message has been recorded (pending or handled). */
    fun has(messageId: String): Boolean = messageId in acknowledged || pending.any { it.messageId == messageId }

    /** Record a pending entry; [alsoHandled] are ids counted as handled along with it (the rest of the same Telegram album). */
    fun journal(entry: PendingChannelMessage, alsoHandled: List<String> = emptyList()): ChannelLedger =
        copy(pending = pending + entry, acknowledged = acknowledgedWith(alsoHandled))

    /** [ids] are all acknowledged and not pending: acknowledging again changes nothing, no need to write to disk. */
    fun settled(ids: List<String>): Boolean = ids.all { id -> id in acknowledged && pending.none { it.messageId == id } }

    /** Acknowledge [ids]: remove from pending, move to the end of acknowledged. */
    fun acknowledge(ids: List<String>): ChannelLedger =
        copy(pending = pending.filterNot { it.messageId in ids }, acknowledged = acknowledgedWith(ids))

    private fun acknowledgedWith(ids: List<String>): List<String> =
        if (ids.isEmpty()) acknowledged else (acknowledged.filterNot { it in ids } + ids).takeLast(MAX_ACKNOWLEDGED)

    companion object {
        const val MAX_ACKNOWLEDGED = 512
    }
}

/**
 * The two files in a channel directory, same names and format for all four channels: `account.enc` (account credentials, encrypted) and `state.json` (ledger and protocol cursor, plain JSON).
 * Both are written atomically and flushed to storage. [json] is supplied by each channel (each differs in whether defaults are written; old files still read fine).
 */
class ChannelFiles(private val dir: File, private val cipher: KeyCipher, private val json: Json) {
    private val accountFile get() = File(dir, "account.enc")
    private val stateFile get() = File(dir, "state.json")

    init {
        // Unlock is now controlled by the unified "phone operation" switch; the legacy per-channel authorization file is no longer used
        runCatching { File(dir, "unlock.json").delete() }
    }

    /** null when there is no file, it cannot be decrypted or cannot be parsed (treated as not bound). */
    fun <A> readAccount(serializer: DeserializationStrategy<A>): A? = runCatching {
        if (!accountFile.isFile) return@runCatching null
        json.decodeFromString(serializer, cipher.decrypt(accountFile.readBytes()).decodeToString())
    }.onFailure { MikaLog.w(TAG, "Failed to read ${dir.name} account", it) }.getOrNull()

    fun <A> writeAccount(serializer: SerializationStrategy<A>, value: A) {
        dir.mkdirs()
        AtomicFiles.write(accountFile, cipher.encrypt(json.encodeToString(serializer, value).encodeToByteArray()), durable = true)
    }

    fun deleteAccount() { accountFile.delete() }

    /** Raw text of `state.json`; null when there is no file. */
    fun stateText(): String? = if (stateFile.isFile) stateFile.readText() else null

    fun <S> writeState(serializer: SerializationStrategy<S>, value: S) {
        dir.mkdirs()
        AtomicFiles.write(stateFile, json.encodeToString(serializer, value).encodeToByteArray(), durable = true)
    }

    fun deleteState() { stateFile.delete() }

    private companion object { const val TAG = "ChannelFiles" }
}
