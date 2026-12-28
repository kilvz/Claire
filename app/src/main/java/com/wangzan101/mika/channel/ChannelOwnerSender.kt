package com.wangzan101.mika.channel

import android.content.Context
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.core.cap.channel.ChannelOwnerPort
import com.wangzan101.mika.core.cap.channel.ChannelOwnerResult
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.DeliveryState
import com.wangzan101.mika.core.run.Outbox
import com.wangzan101.mika.diag.MikaLog
import kotlinx.coroutines.launch
import java.security.MessageDigest

/**
 * Time each channel owner last sent a message; used only to pick "which channel to send to when none is specified": the most recently active bound channel comes first.
 * Stored in SharedPreferences; if lost, the default channel just falls back to registration order.
 */
object ChannelActivity {
    private const val PREFS = "channel_activity"

    fun touch(context: Context, channelId: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putLong(channelId, System.currentTimeMillis()).apply()
    }

    fun lastActive(context: Context): Map<String, Long> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).all
            .mapNotNull { (k, v) -> (v as? Long)?.let { k to it } }.toMap()
}

/** Channel targets the owner can currently receive messages on, sorted by [lastActive] newest first (unrecorded ones follow in registration order). */
fun RemoteChannels.ownerTargets(lastActive: Map<String, Long>): List<ChannelPeer> =
    all.mapIndexedNotNull { index, entry ->
        runCatching { entry.runtime.ownerDeliveryPeer() }.getOrNull()?.let { Triple(it, lastActive[entry.id] ?: Long.MIN_VALUE, index) }
    }.sortedWith(compareByDescending<Triple<ChannelPeer, Long, Int>> { it.second }.thenBy { it.third }).map { it.first }

/**
 * Outlet for pushing owner results: snapshot the available targets at construction, re-read and compare on send — rebinding, disabling or thread failure mid-run all count as
 * unavailable and nothing is sent at all. Delivery goes through [Outbox]: the same run and same text is sent only once, and an unknown outcome is never auto-resent.
 */
class AndroidChannelOwnerPort internal constructor(
    private val targets: () -> List<ChannelPeer>,
    private val channelFor: (String) -> Channel?,
    private val outbox: Outbox,
    private val runKey: String,
) : ChannelOwnerPort {
    constructor(app: MikaApp, runKey: String) : this(
        { app.channels.ownerTargets(ChannelActivity.lastActive(app)) }, app.channels::channelFor, app.outbox, runKey,
    )

    private val expected: List<ChannelPeer> = targets()

    override fun channels(): List<String> = expected.map { it.channelId }

    override suspend fun send(text: String, channel: String?): ChannelOwnerResult {
        val peer = if (channel == null) expected.firstOrNull() else expected.firstOrNull { it.channelId == channel }
        if (peer == null) {
            return ChannelOwnerResult(ChannelOwnerResult.Status.Unavailable,
                if (channel == null) "No messaging chat is bound to the owner; nothing was sent."
                else "The owner has no bound $channel chat; nothing was sent. Bound: ${channels().joinToString().ifEmpty { "none" }}.")
        }
        val sink = channelFor(peer.channelId)
        if (sink == null || peer !in targets()) {
            return ChannelOwnerResult(ChannelOwnerResult.Status.Unavailable,
                "The ${peer.channelId} binding changed or was paused during this run; nothing was sent.")
        }
        val id = "owner-send:$runKey:${sha256(peer.channelId + peer.threadId + text)}"
        val record = outbox.deliver(sink, peer, Delivery.Result(id, peer.threadId, text))
        return when (record.state) {
            DeliveryState.Delivered -> ChannelOwnerResult(ChannelOwnerResult.Status.Delivered, "Sent via ${peer.channelId}.")
            DeliveryState.Uncertain -> ChannelOwnerResult(ChannelOwnerResult.Status.Uncertain,
                "The message was handed to ${peer.channelId} but delivery was not confirmed; it was not resent.")
            else -> ChannelOwnerResult(ChannelOwnerResult.Status.Failed,
                "The ${peer.channelId} channel did not accept the message.")
        }
    }
}

/**
 * Proactive push without the model (scheduled reminders, call summaries): only sent if the owner has a bound channel, to [preferred] (when still usable) or the default channel;
 * if nothing is bound, do nothing; local notifications stay as before. The same [key] is sent only once.
 */
fun pushToOwnerChannel(context: Context, key: String, text: String, preferred: ChannelPeer? = null) {
    val app = context.applicationContext as MikaApp
    app.appScope.launch {
        runCatching {
            val peer = app.ownerNoticePeer(preferred) ?: return@launch
            val state = app.channels.sendOwnerNotice(app.outbox, key, text, peer)
            if (state != DeliveryState.Delivered) MikaLog.w(TAG, "owner push to ${peer.channelId} ended $state")
        }.onFailure { MikaLog.w(TAG, "owner push failed", it) }
    }
}

internal fun MikaApp.ownerNoticePeer(preferred: ChannelPeer?): ChannelPeer? {
    val targets = channels.ownerTargets(ChannelActivity.lastActive(this))
    return preferred?.let { p -> targets.firstOrNull { it.channelId == p.channelId } } ?: targets.firstOrNull()
}

internal suspend fun RemoteChannels.sendOwnerNotice(outbox: Outbox, key: String, text: String, peer: ChannelPeer): DeliveryState {
    val runtime = runtimeFor(peer.channelId) ?: return DeliveryState.Failed
    if (runtime.ownerDeliveryPeer() != peer) return DeliveryState.Failed
    return outbox.deliver(runtime.channel, peer, Delivery.Notice("owner-push:$key:${peer.channelId}", peer.threadId, text)).state
}

private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
    .digest(text.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }.takeWhole(16)

private const val TAG = "MikaChannel"
