package com.wangzan101.mika.core.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Multi-Key Rotation and Cooldown Engine.
 *
 * Replaces static single-API-key bottlenecks with dynamic key-pooling:
 * - Parses single, comma-separated, semicolon-separated, or newline-delimited keys.
 * - Sanitizes invisible characters, trims, strips surrounding quotes, and verifies header legality.
 * - Rotates among active keys (round-robin / priority).
 * - Traps HTTP 429 rate-limits, marking the specific key as [KeyStatus.RateLimited] with cooldown,
 *   enabling immediate, sub-50ms rotation to the next active key.
 * - Automatically unfreezes keys once their cooldown timer expires.
 * - Distinguishes between temporary rate limits (429) and permanent authentication failures (401/403).
 * - Reports the keys the upstream rejected ([rejected]), and puts them back into the rotation on request ([reactivate])
 *   or once a request with that key succeeds ([recordSuccess]).
 */
class KeyPoolManager(
    private val clock: () -> Long = System::currentTimeMillis,
    private val defaultCooldownMs: Long = DEFAULT_COOLDOWN_MS,
) {
    enum class KeyStatus {
        Active,
        RateLimited,
        Exhausted,
    }

    data class KeyEntry(
        val key: String,
        @Volatile var status: KeyStatus = KeyStatus.Active,
        @Volatile var resetAtMillis: Long = 0L,
        @Volatile var failureCount: Int = 0,
        @Volatile var lastUsedMillis: Long = 0L,
    ) {
        val isUsable: Boolean get() = status == KeyStatus.Active
    }

    private val providerPools = ConcurrentHashMap<String, ProviderPool>()

    private val _rejected = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    /**
     * Keys in each provider pool that upstream rejected (401/403, marked [KeyStatus.Exhausted]) and that no longer take part in rotation (provider id → key),
     * the UI uses this to mark which key it is; keys in rate-limit cooldown come back on their own and are not listed here.
     */
    val rejected: StateFlow<Map<String, Set<String>>> = _rejected.asStateFlow()

    private class ProviderPool(
        val keys: List<KeyEntry>,
        val counter: AtomicInteger = AtomicInteger(0),
    )

    /**
     * Parses raw input into a list of clean, unique, header-legal API keys.
     * Accepts:
     * - Single key: "gsk_123"
     * - Comma-delimited: "gsk_1, gsk_2, gsk_3"
     * - Newline-delimited: "gsk_1\ngsk_2"
     * - Semicolon-delimited: "gsk_1; gsk_2"
     * - Surrounding quotes or brackets: '["key1", "key2"]' or "\"key1\", \"key2\""
     */
    fun parseKeys(raw: String?): List<String> {
        if (raw.isNullOrBlank()) return emptyList()
        val cleaned = raw
            .trim()
            .trimStart('[', '{', '(')
            .trimEnd(']', '}', ')')

        return cleaned
            .split(DELIMITER_REGEX)
            .map { it.trim().trim('"', '\'') }
            .map { ApiKeyText.accept(it).text.trim() }
            .filter { it.isNotBlank() && ApiKeyText.isHeaderLegal(it) }
            .distinct()
    }

    /**
     * Registers keys for a given [providerId].
     * Preserves existing status (e.g. cooldown timers) for keys that were already registered.
     */
    @Synchronized
    fun register(providerId: String, rawKeys: String) {
        register(providerId, parseKeys(rawKeys))
    }

    /**
     * Registers a list of sanitized keys for [providerId].
     * Keys already in the pool keep their state (e.g. cooldown timers). A key that is not in the pool yet
     * starts [KeyStatus.Active], so removing a rejected key and adding it back makes it take part again.
     */
    @Synchronized
    fun register(providerId: String, keys: List<String>) {
        if (keys.isEmpty()) {
            providerPools.remove(providerId)
            publish()
            return
        }
        val previous = providerPools[providerId]
        // The same configuration is registered repeatedly during requests; do not rebuild the pool and reset the round-robin counter.
        if (previous?.keys?.map { it.key } == keys) return
        val existing = previous?.keys?.associateBy { it.key }.orEmpty()
        val entries = keys.map { k ->
            existing[k]?.copy() ?: KeyEntry(key = k)
        }
        providerPools[providerId] = ProviderPool(entries)
        publish()
    }

    /**
     * Returns the next active, usable API key for [providerId].
     * Automatically unfreezes any [KeyStatus.RateLimited] keys whose cooldown has expired.
     * Returns null if all keys in the pool are exhausted or in cooldown.
     */
    @Synchronized
    fun getActiveKey(providerId: String): String? {
        val pool = providerPools[providerId] ?: return null
        val now = clock()

        // 1. Auto-unfreeze any rate-limited keys whose cooldown has elapsed
        for (entry in pool.keys) {
            if (entry.status == KeyStatus.RateLimited && now >= entry.resetAtMillis) {
                entry.status = KeyStatus.Active
                entry.resetAtMillis = 0L
                entry.failureCount = 0
            }
        }

        // 2. Filter available active keys
        val active = pool.keys.filter { it.isUsable }
        if (active.isEmpty()) return null

        // 3. Round-robin rotation among active keys
        val index = (pool.counter.getAndIncrement() and Int.MAX_VALUE) % active.size
        val chosen = active[index]
        chosen.lastUsedMillis = now
        return chosen.key
    }

    /**
     * Traps HTTP 429 (Too Many Requests) or quota exceeded.
     * Marks [key] under [providerId] as [KeyStatus.RateLimited] until [retryAfterMs] (or default cooldown) passes.
     */
    @Synchronized
    fun markRateLimited(providerId: String, key: String, retryAfterMs: Long? = null) {
        val pool = providerPools[providerId] ?: return
        val entry = pool.keys.firstOrNull { it.key == key } ?: return
        val now = clock()
        val cooldown = (retryAfterMs ?: defaultCooldownMs).coerceAtLeast(MIN_COOLDOWN_MS)

        entry.status = KeyStatus.RateLimited
        entry.resetAtMillis = now + cooldown
        entry.failureCount++
        publish()
    }

    /**
     * Marks [key] under [providerId] as permanently [KeyStatus.Exhausted] (e.g. 401 Unauthorized / Invalid Key).
     */
    @Synchronized
    fun markExhausted(providerId: String, key: String) {
        val pool = providerPools[providerId] ?: return
        val entry = pool.keys.firstOrNull { it.key == key } ?: return
        entry.status = KeyStatus.Exhausted
        entry.failureCount++
        publish()
    }

    /**
     * Pool-side handling after the upstream rejects a key (429/401/403): 429 is a temporary rate limit, cooled down for [retryAfterMs] (or the default);
     * 401/403 means the key is invalid or blocked, mark it [KeyStatus.Exhausted] with no revival, so a bad key is not picked by the round-robin again after each cooldown.
     */
    @Synchronized
    fun markRejected(providerId: String, key: String, status: Int, retryAfterMs: Long? = null) {
        if (status == 429) markRateLimited(providerId, key, retryAfterMs)
        else markExhausted(providerId, key)
    }

    /**
     * This key just succeeded: upstream accepts it, so if it was marked rejected (401/403) or still cooling down, restore it to [KeyStatus.Active] to rejoin rotation.
     * When the pool has no usable key, requests fall back to the marked one; if it succeeds, it shouldn't still be flagged as rejected.
     */
    @Synchronized
    fun recordSuccess(providerId: String, key: String) {
        val pool = providerPools[providerId] ?: return
        val entry = pool.keys.firstOrNull { it.key == key } ?: return
        val wasRejected = entry.status == KeyStatus.Exhausted
        entry.status = KeyStatus.Active
        entry.resetAtMillis = 0L
        entry.failureCount = 0
        entry.lastUsedMillis = clock()
        if (wasRejected) publish()
    }

    /** Ledger of this pool's key outcomes: rejections cool down or exhaust by status, success restores to usable. Every request through the key pool is recorded here. */
    fun ledger(providerId: String): KeyLedger = object : KeyLedger {
        override fun rejected(key: String, retryAfterMs: Long?, status: Int) = markRejected(providerId, key, status, retryAfterMs)
        override fun accepted(key: String) = recordSuccess(providerId, key)
    }

    /**
     * Total number of keys in the pool for [providerId].
     */
    fun keyCount(providerId: String): Int =
        providerPools[providerId]?.keys?.size ?: 0

    /**
     * Resets status for all keys under [providerId] (or all providers if null).
     */
    @Synchronized
    fun reset(providerId: String? = null) {
        if (providerId != null) {
            providerPools[providerId]?.keys?.forEach {
                it.status = KeyStatus.Active
                it.resetAtMillis = 0L
                it.failureCount = 0
            }
        } else {
            providerPools.values.forEach { pool ->
                pool.keys.forEach {
                    it.status = KeyStatus.Active
                    it.resetAtMillis = 0L
                    it.failureCount = 0
                }
            }
        }
        publish()
    }

    /** Let keys rejected by upstream under [providerId] rejoin rotation: try again when their turn comes, and mark them back if rejected again. */
    @Synchronized
    fun reactivate(providerId: String) {
        val pool = providerPools[providerId] ?: return
        pool.keys.filter { it.status == KeyStatus.Exhausted }.forEach {
            it.status = KeyStatus.Active
            it.failureCount = 0
        }
        publish()
    }

    /** Hand each pool's rejected keys to [rejected] subscribers; identical to last time doesn't count as an update. */
    private fun publish() {
        _rejected.value = buildMap {
            providerPools.forEach { (id, pool) ->
                val keys = pool.keys.filter { it.status == KeyStatus.Exhausted }.mapTo(mutableSetOf()) { it.key }
                if (keys.isNotEmpty()) put(id, keys)
            }
        }
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS = 60_000L // 60 seconds default backoff
        const val MIN_COOLDOWN_MS = 2_000L      // Minimum 2 seconds
        private val DELIMITER_REGEX = Regex("[,;\n\r]+")

        /** Global singleton instance shared across providers and models. */
        val shared by lazy { KeyPoolManager() }
    }
}
