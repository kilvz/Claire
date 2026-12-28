package com.wangzan101.mika.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyPoolManagerTest {
    @Test fun registeringUnchangedKeysPreservesRotationAndCooldown() {
        val manager = KeyPoolManager(clock = { 1_000L })
        val selected = (1..3).map {
            manager.register("p", "keyA,keyB,keyC")
            manager.getActiveKey("p")
        }
        assertEquals(listOf("keyA", "keyB", "keyC"), selected)
        manager.markRateLimited("p", "keyA", 10_000L)
        manager.register("p", "keyA,keyB,keyC")
        assertEquals("keyC", manager.getActiveKey("p"))
        manager.register("p", "keyA,keyB,keyC")
        assertEquals("keyB", manager.getActiveKey("p"))
    }


    @Test
    fun parseKeysHandlesMultipleFormats() {
        val manager = KeyPoolManager()

        // Comma separated
        val comma = manager.parseKeys("key1, key2,  key3 ")
        assertEquals(listOf("key1", "key2", "key3"), comma)

        // Newline separated
        val newline = manager.parseKeys("keyA\nkeyB\r\nkeyC")
        assertEquals(listOf("keyA", "keyB", "keyC"), newline)

        // Semicolon separated
        val semicolon = manager.parseKeys("keyX; keyY; keyZ")
        assertEquals(listOf("keyX", "keyY", "keyZ"), semicolon)

        // JSON bracket format with quotes
        val bracket = manager.parseKeys("[\"key_1\", \"key_2\"]")
        assertEquals(listOf("key_1", "key_2"), bracket)

        // Deduplication and empty string filtering
        val dedup = manager.parseKeys("k1, k1, , k2, \n, k1")
        assertEquals(listOf("k1", "k2"), dedup)

        // Null or blank
        assertTrue(manager.parseKeys(null).isEmpty())
        assertTrue(manager.parseKeys("   ").isEmpty())
    }

    @Test
    fun getActiveKeyRotatesRoundRobin() {
        var fakeTime = 1000L
        val manager = KeyPoolManager(clock = { fakeTime })

        manager.register("provider1", "keyA, keyB")

        assertEquals("keyA", manager.getActiveKey("provider1"))
        assertEquals("keyB", manager.getActiveKey("provider1"))
        assertEquals("keyA", manager.getActiveKey("provider1"))
    }

    @Test
    fun rateLimitedKeyBypassedAndAutoRecovers() {
        var fakeTime = 1000L
        val manager = KeyPoolManager(clock = { fakeTime }, defaultCooldownMs = 10_000L)

        manager.register("provider1", "key1, key2")

        // First is key1
        assertEquals("key1", manager.getActiveKey("provider1"))

        // Key1 hits 429
        manager.markRateLimited("provider1", "key1", retryAfterMs = 5_000L)

        // Immediate next call MUST be key2
        assertEquals("key2", manager.getActiveKey("provider1"))
        assertEquals("key2", manager.getActiveKey("provider1"))

        // Now key2 also hits 429
        manager.markRateLimited("provider1", "key2", retryAfterMs = 10_000L)

        // Both are in cooldown, pool exhausted
        assertNull(manager.getActiveKey("provider1"))

        // Advance time past key1's reset (5,000ms)
        fakeTime += 6_000L
        assertEquals("key1", manager.getActiveKey("provider1"))

        // Advance time past key2's reset (10,000ms)
        fakeTime += 5_000L
        assertEquals(setOf("key1", "key2"), usableKeys(manager, "provider1"))
    }

    @Test
    fun exhaustedKeyNeverRecovers() {
        var fakeTime = 1000L
        val manager = KeyPoolManager(clock = { fakeTime })

        manager.register("provider1", "badKey, goodKey")
        manager.markExhausted("provider1", "badKey")

        assertEquals("goodKey", manager.getActiveKey("provider1"))

        // Advance time far into future
        fakeTime += 100_000_000L
        assertEquals("goodKey", manager.getActiveKey("provider1"))
    }

    @Test
    fun rejected401MarksExhaustedInsteadOfCooldown() {
        var fakeTime = 1000L
        val manager = KeyPoolManager(clock = { fakeTime }, defaultCooldownMs = 10_000L)

        manager.register("provider1", "badKey, goodKey")
        assertEquals("badKey", manager.getActiveKey("provider1"))

        // A bad key hitting 401 is exhaustion, not a rate-limit cooldown
        manager.markRejected("provider1", "badKey", status = 401, retryAfterMs = 5_000L)
        assertEquals("goodKey", manager.getActiveKey("provider1"))

        // It does not come back once the cooldown elapses (exhaustion is permanent)
        fakeTime += 100_000L
        assertEquals("goodKey", manager.getActiveKey("provider1"))
    }

    @Test
    fun rejected403MarksExhausted() {
        val manager = KeyPoolManager()
        manager.register("provider1", "bannedKey, goodKey")
        manager.getActiveKey("provider1") // next up is bannedKey

        manager.markRejected("provider1", "bannedKey", status = 403)
        assertEquals("goodKey", manager.getActiveKey("provider1"))
    }

    @Test
    fun rejected429StillCooldownsAndRecovers() {
        var fakeTime = 1000L
        val manager = KeyPoolManager(clock = { fakeTime }, defaultCooldownMs = 10_000L)

        manager.register("provider1", "key1, key2")
        assertEquals("key1", manager.getActiveKey("provider1"))

        // A 429 is still a temporary cooldown; rotation comes back to it once the cooldown expires
        manager.markRejected("provider1", "key1", status = 429, retryAfterMs = 5_000L)
        assertEquals("key2", manager.getActiveKey("provider1"))
        fakeTime += 6_000L
        assertEquals("key1", manager.getActiveKey("provider1"))
    }

    /** Rejected-key list reported to the UI: keys marked exhausted by 401/403 are included, rate-limited cooling ones are not, and other pools' keys don't leak in; 429 cooldowns remain unaffected as before. */
    @Test fun rejectedKeysAreReportedUntilEnabledAgain() {
        var fakeTime = 1_000L
        val manager = KeyPoolManager(clock = { fakeTime }, defaultCooldownMs = 10_000L)
        manager.register("provider1", "key1, key2, key3")
        manager.register("provider2", "other")

        manager.markRejected("provider1", "key1", status = 401)
        manager.markRejected("provider1", "key2", retryAfterMs = 5_000L, status = 429)
        assertEquals(mapOf("provider1" to setOf("key1")), manager.rejected.value)

        manager.reactivate("provider1")
        assertEquals(emptyMap<String, Set<String>>(), manager.rejected.value)
        // Only the rejected key1 is restored; key2 is still cooling down, so the other two keys are usable in the pool
        assertEquals(setOf("key1", "key3"), (1..4).map { manager.getActiveKey("provider1") }.toSet())
        // The restored key gets rejected again and is reported once more
        manager.markRejected("provider1", "key1", status = 403)
        assertEquals(mapOf("provider1" to setOf("key1")), manager.rejected.value)
    }

    /**
     * A key marked rejected returns to rotation as soon as it succeeds once: when the pool has no usable key, requests fall back to the marked one, and a success must clear the "rejected" flag.
     * Exercises the same path the request path actually uses: fetch from the pool on demand, and the rotation entry records through [KeyPoolManager.ledger].
     */
    @Test fun aKeyThatSucceedsIsNoLongerRejected() = kotlinx.coroutines.test.runTest {
        val manager = KeyPoolManager(defaultCooldownMs = 10_000L)
        manager.register("provider1", listOf("key1", "key2"))
        manager.markRejected("provider1", "key1", status = 401)
        manager.markRejected("provider1", "key2", status = 429)
        assertNull(manager.getActiveKey("provider1"))

        val next = { manager.getActiveKey("provider1") ?: "key1" }
        assertEquals("ok", withKeyRotationOnFailure(next, manager.ledger("provider1")) { "ok" })
        assertEquals(emptyMap<String, Set<String>>(), manager.rejected.value)
        assertEquals(setOf("key1"), (1..3).map { manager.getActiveKey("provider1") }.toSet())

        // A key in cooldown also comes back immediately once it succeeds; a success does not affect other pools
        manager.register("provider2", listOf("other"))
        manager.markRejected("provider2", "other", status = 403)
        manager.ledger("provider1").accepted("key2")
        assertEquals(setOf("key1", "key2"), usableKeys(manager, "provider1"))
        assertEquals(mapOf("provider2" to setOf("other")), manager.rejected.value)
    }

    /** Re-saving the same key after removal: it re-enters the pool and is no longer counted as rejected. */
    @Test fun savingTheKeysAgainClearsARejectedKey() {
        val manager = KeyPoolManager()
        manager.register("provider1", listOf("key1", "key2"))
        // Another provider's pool has a key with the same name: each provider's rejected list is independent
        manager.register("provider2", listOf("key1"))
        manager.markRejected("provider1", "key1", status = 401)
        manager.markRejected("provider2", "key1", status = 401)

        // Registering the same config repeatedly on request: rejected keys are not put back by this
        manager.register("provider1", "key1, key2")
        assertEquals(mapOf("provider1" to setOf("key1"), "provider2" to setOf("key1")), manager.rejected.value)

        manager.register("provider1", listOf("key2"))
        manager.register("provider1", listOf("key1", "key2"))
        assertEquals(mapOf("provider2" to setOf("key1")), manager.rejected.value)
        assertEquals(setOf("key1", "key2"), usableKeys(manager, "provider1"))
    }

    /** Keys currently available in the pool: take several rounds and see which ones appear. */
    private fun usableKeys(manager: KeyPoolManager, id: String): Set<String> =
        (1..6).mapNotNull { manager.getActiveKey(id) }.toSet()
}
