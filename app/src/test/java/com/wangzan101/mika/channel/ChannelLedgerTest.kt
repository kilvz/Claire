package com.wangzan101.mika.channel

import com.wangzan101.mika.core.run.ChannelPeer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Shared inbox ledger semantics for all four channels. */
class ChannelLedgerTest {
    private val peer = ChannelPeer("any", "owner", "thread")
    private fun entry(id: String) = PendingChannelMessage(id, peer, "task")

    @Test fun aMessageIsKnownWhilePendingAndAfterItIsAcknowledged() {
        val journaled = ChannelLedger().journal(entry("m1"), alsoHandled = listOf("m2"))
        assertTrue(journaled.has("m1") && journaled.has("m2"))
        assertFalse(journaled.has("m3"))
        assertFalse(journaled.settled(listOf("m1")))
        assertTrue(journaled.settled(listOf("m2")))

        val acknowledged = journaled.acknowledge(listOf("m1"))
        assertTrue(acknowledged.pending.isEmpty())
        assertEquals(listOf("m2", "m1"), acknowledged.acknowledged)
        assertTrue(acknowledged.settled(listOf("m1", "m2")))
        // Re-acknowledging moves it to the end without duplicating
        assertEquals(listOf("m1", "m2"), acknowledged.acknowledge(listOf("m2")).acknowledged)
    }

    @Test fun onlyTheMostRecentAcknowledgementsAreKept() {
        var ledger = ChannelLedger()
        repeat(ChannelLedger.MAX_ACKNOWLEDGED + 2) { ledger = ledger.acknowledge(listOf("m$it")) }
        assertEquals(ChannelLedger.MAX_ACKNOWLEDGED, ledger.acknowledged.size)
        assertFalse(ledger.has("m0") || ledger.has("m1"))
        assertTrue(ledger.has("m2"))
    }
}
