package com.wangzan101.mika.task

import com.wangzan101.mika.R
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.Outbox
import com.wangzan101.mika.i18n.tr
import kotlinx.coroutines.CancellationException

// Task service: stop command from the channel owner

/**
 * Channel owner sent a stop command (#861): stop the running and queued tasks in this channel conversation. Only tasks in the same channel and same conversation are considered;
 * tasks on the phone, submitted from the computer, or in other conversations are untouched; tasks waiting for a human on the phone still go through cancel cleanup as usual.
 */
internal fun TaskService.stopChannelThread(channelId: String, threadId: String) {
    for (run in center.runs()) {
        val peer = run.channelPeer ?: continue
        if (peer.channelId != channelId || peer.threadId != threadId) continue
        if (center.cancelIfQueued(run)) cancelQueued(run) else run.cancel()
    }
    // Also withdraw same-conversation messages queued behind a stuck task, or they would start running again after the stop
    for (item in center.followUps.pendingFor(threadId)) {
        if (item.channelPeer?.channelId == channelId) center.followUps.cancel(item.id)
    }
}

internal fun ChannelPeer?.sameThread(peer: ChannelPeer) =
    this != null && channelId == peer.channelId && threadId == peer.threadId

/** Reply to the stop command: say how many were stopped, or say so plainly if none. Sent via the reliable delivery ledger; only one reply per command, and skip it if it cannot be sent. */
internal suspend fun replyStopped(outbox: Outbox, channel: Channel, peer: ChannelPeer, messageId: String, stopped: Int) {
    val text = if (stopped > 0) tr(R.string.channel_stop_reply, stopped) else tr(R.string.channel_stop_none)
    try {
        outbox.deliver(channel, peer, Delivery.Notice("stopped:${peer.channelId}:$messageId", peer.threadId, text))
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
    }
}
