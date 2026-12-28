package com.wangzan101.mika.channel

import com.wangzan101.mika.core.cap.channel.ChannelOwnerResult
import com.wangzan101.mika.core.run.Channel
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.DeliveryState
import com.wangzan101.mika.core.run.Outbox
import com.wangzan101.mika.core.run.SendOutcome
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Owner channel push: defaults to the most recently active channel, allows naming a channel, skips sending after a mid-way rebind, and sends the same text only once. All four channels share the same rules. */
class ChannelOwnerSenderTest {
    private class CountingChannel(override val id: String, var outcome: SendOutcome = SendOutcome.Delivered) : Channel {
        override val confirms = false
        val sent = mutableListOf<ChannelPeer>()
        override fun start(sink: ChannelInputSink) = AutoCloseable {}
        override suspend fun send(peer: ChannelPeer, delivery: Delivery): SendOutcome {
            sent += peer
            return outcome
        }
    }

    private val channels = listOf("wechat", "telegram", "discord", "slack").associateWith { CountingChannel(it) }
    private fun peer(id: String) = ChannelPeer(id, "owner", "$id-thread")

    @Test fun defaultsToMostRecentlyActiveBoundChannelAndHonoursNamedOne() = runTest {
        // registration order wechat, telegram, discord, slack; slack is the most recently active
        val runtimes = channels.keys.map { id -> RemoteChannel(id) { FakeRuntime(channels.getValue(id), peer(id)) } }
        val registry = RemoteChannels(runtimes)
        val targets = registry.ownerTargets(mapOf("slack" to 20L, "telegram" to 10L))
        assertEquals(listOf("slack", "telegram", "wechat", "discord"), targets.map { it.channelId })

        val port = AndroidChannelOwnerPort({ targets }, registry::channelFor, Outbox(), "run-1")
        assertEquals(ChannelOwnerResult.Status.Delivered, port.send("结果").status)
        assertEquals(1, channels.getValue("slack").sent.size)
        assertEquals(ChannelOwnerResult.Status.Delivered, port.send("结果", "discord").status)
        assertEquals(listOf(peer("discord")), channels.getValue("discord").sent)
    }

    @Test fun unboundOrRebindedChannelIsUnavailableWithoutSending() = runTest {
        var targets = listOf(peer("telegram"))
        val port = AndroidChannelOwnerPort({ targets }, { channels[it] }, Outbox(), "run-1")
        assertEquals(ChannelOwnerResult.Status.Unavailable, port.send("结果", "wechat").status)
        targets = listOf(ChannelPeer("telegram", "someone-else", "t2"))
        assertEquals(ChannelOwnerResult.Status.Unavailable, port.send("结果").status)
        assertEquals(0, channels.values.sumOf { it.sent.size })
    }

    @Test fun sameTextDeliversOnceAndUncertainIsNotResent() = runTest {
        val channel = channels.getValue("wechat").apply { outcome = SendOutcome.Uncertain }
        val port = AndroidChannelOwnerPort({ listOf(peer("wechat")) }, { channels[it] }, Outbox(), "run-1")
        assertEquals(ChannelOwnerResult.Status.Uncertain, port.send("结果").status)
        assertEquals(ChannelOwnerResult.Status.Uncertain, port.send("结果").status)
        assertEquals(1, channel.sent.size)
    }

    @Test fun reminderUsesTheConfirmedPeerAndPreservesTheOutboxReceipt() = runTest {
        val channel = channels.getValue("telegram")
        val target = peer("telegram")
        val registry = RemoteChannels(listOf(RemoteChannel("telegram") { FakeRuntime(channel, target) }))
        val outbox = Outbox()
        assertEquals(DeliveryState.Failed, registry.sendOwnerNotice(outbox, "r", "text", peer("wechat")))
        assertEquals(DeliveryState.Failed, registry.sendOwnerNotice(outbox, "r", "text", target.copy(threadId = "old")))
        assertEquals(DeliveryState.Delivered, registry.sendOwnerNotice(outbox, "r", "text", target))
        channel.outcome = SendOutcome.Uncertain
        repeat(2) { assertEquals(DeliveryState.Uncertain, registry.sendOwnerNotice(outbox, "r2", "text", target)) }
        assertEquals(listOf(target, target), channel.sent)
    }

    private class FakeRuntime(override val channel: Channel, private val peer: ChannelPeer) : ChannelRuntime {
        override val titleRes = 0
        override val service = android.app.Service::class.java
        override fun ensureRunning() {}
        override fun sync() = true
        override fun setEnabled(enabled: Boolean) {}
        override fun stop() {}
        override fun ownerDeliveryPeer() = peer
    }
}
