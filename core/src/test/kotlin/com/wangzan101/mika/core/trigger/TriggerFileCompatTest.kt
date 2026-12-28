package com.wangzan101.mika.core.trigger

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** Plan file format compatibility: fields added later all have defaults, old files still load, and unused fields are not written out. */
class TriggerFileCompatTest {
    @Test fun oldTriggerFileStillLoads() {
        // A plan file written before the miniapp fields were added (no miniappId, miniappFeed)
        val old = """{"triggers":[{"id":"t1","threadId":"th","goal":"看看天气","nextAtMs":1000,"intervalMs":60000}],""" +
            """"windows":[{"triggerId":"t1","dueAtMs":1000,"claimedAtMs":1000,"state":"Delivered"}]}"""
        val snapshot = Json.decodeFromString(TriggerSnapshot.serializer(), old)
        val t = snapshot.triggers.single()
        assertEquals("看看天气", t.goal)
        assertNull(t.miniappId)
        assertNull(t.miniappFeed)
        // Ordinary plans also omit these two keys when written back, so older app versions can still read them
        val written = Json.encodeToString(TriggerSnapshot.serializer(), snapshot)
        assertFalse(written, written.contains("miniapp"))
        assertEquals(snapshot, Json.decodeFromString(TriggerSnapshot.serializer(), written))
    }

    @Test fun miniappFieldsRoundTrip() {
        val t = TriggerDefinition("t1", "th", "记价格", 1000, intervalMs = 60_000, miniappId = "ledger-1a2b", miniappFeed = "bank")
        val back = Json.decodeFromString(TriggerDefinition.serializer(), Json.encodeToString(TriggerDefinition.serializer(), t))
        assertEquals(t, back)
    }
}
