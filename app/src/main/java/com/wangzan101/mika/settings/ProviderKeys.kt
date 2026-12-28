package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.KeyLedger
import com.wangzan101.mika.core.model.KeyPoolManager
import kotlinx.coroutines.flow.StateFlow

// Provider storage: adding, removing and rotating API keys, and allowance connections
/** All configured keys of the provider (KeyPool). */
fun ProviderStore.providerKeys(providerId: String): List<String> {
    val raw = providerKey(providerId) ?: return emptyList()
    return KeyPoolManager.shared.parseKeys(raw)
}

/** Appends a new key to the provider's key pool. */
fun ProviderStore.addProviderKey(providerId: String, newKey: String) {
    synchronized(this) {
        val current = providerKeys(providerId)
        val added = KeyPoolManager.shared.parseKeys(newKey)
        val combined = (current + added).distinct()
        setKey(providerId, combined.joinToString(", "))
    }
}

/** Removes the given key from the provider's key pool. */
fun ProviderStore.removeProviderKey(providerId: String, keyToRemove: String) {
    synchronized(this) {
        val current = providerKeys(providerId)
        val remaining = current.filterNot { it == keyToRemove }
        setKey(providerId, remaining.joinToString(", "))
    }
}

/** The provider's currently active usable key (preferring automatic rotation in the KeyPool, avoiding rate-limited keys). */
fun ProviderStore.activeApiKey(providerId: String): String? {
    val raw = providerKey(providerId) ?: return null
    KeyPoolManager.shared.register(providerId, raw)
    return KeyPoolManager.shared.getActiveKey(providerId) ?: providerKeys(providerId).firstOrNull()
}

/**
 *Each time a request is made, a key is taken and given to the pool for rotation: if there are available keys in the pool, give them to the one in the pool. When they are cooled down/exhausted, they will fall back to the first key and report the error truthfully.。
 * When upstream rejects this key (see [com.wangzan101.mika.core.model.keyRejectionOf]), record it by status (429 cooldown, 401/403 exhausted),
 * and on success restore it to available (falling back to a key that was marked counts too). null when no key is stored.
 *The dialogue model and non-dialogue capabilities (pictures, reading aloud, video, decision-making, search and grounding) all get the key here, so as not to send out the entire string connected by commas/line breaks as one。
 */
fun ProviderStore.keyRotation(providerId: String): ProviderKeyRotation? {
    if (providerKey(providerId) == null) return null
    return ProviderKeyRotation(
        nextKey = { activeApiKey(providerId) },
        keyLedger = KeyPoolManager.shared.ledger(providerId),
    )
}

/** The two things a request needs for key pool rotation: fetch the next key now, and the ledger for each key used (rejected → cooldown/exhausted, success → restored to available). */
class ProviderKeyRotation(
    val nextKey: () -> String?,
    val keyLedger: KeyLedger,
)

/**This model configures the Key of the service provider it belongs to. Dynamically prioritize returning healthy active keys from the KeyPool.*/
fun ProviderStore.apiKey(configId: String): String? =
    _configs.value.firstOrNull { it.id == configId }?.let { activeApiKey(it.providerId) }

/** The provider's raw key. When it cannot be decrypted (e.g. the system cleared the keystore) it counts as having no key. */
fun ProviderStore.providerKey(providerId: String): String? {
    val enc = synchronized(this) { keys[providerId] } ?: return null
    return runCatching { String(cipher.decrypt(decode(enc))) }.getOrNull()
}

/**Only configure the key for the service provider that still matches the quota query; when there are multiple keys, only one key from the pool will be taken, and the entire string cannot be sent out as one key.*/
internal fun ProviderStore.allowanceKey(provider: Provider, revision: Long): String? = synchronized(this) {
    if (matchesAllowanceConnection(provider, revision)) providerKeys(provider.id).firstOrNull() else null }

internal fun ProviderStore.matchesAllowanceConnection(provider: Provider, revision: Long): Boolean {
    val current = provider(provider.id) ?: return false
    return current.baseUrl == provider.baseUrl && current.kind == provider.kind && current.signIn == provider.signIn &&
        (_providerKeyRevisions.value[provider.id] ?: 0L) == revision
}

/** Whether this provider has a key stored (local services may leave it blank). */
fun ProviderStore.hasKey(providerId: String): Boolean = synchronized(this) { providerId in keys }

/**
 * Keys in each provider's pool that upstream rejected (401/403) and that no longer take part in rotation in this run (provider id → rejected keys);
 * gone after re-saving this provider's key or re-enabling it. See [KeyPoolManager.rejected].
 */
val ProviderStore.rejectedProviderKeys: StateFlow<Map<String, Set<String>>> get() = KeyPoolManager.shared.rejected

/** Let this provider's rejected keys take part in rotation again. */
fun ProviderStore.reactivateProviderKeys(providerId: String) = KeyPoolManager.shared.reactivate(providerId)

internal fun ProviderStore.setKey(providerId: String, apiKey: String) {
    keys = if (apiKey.isEmpty()) keys - providerId else keys + (providerId to encode(cipher.encrypt(apiKey.toByteArray())))
    writeAtomically(keyFile, keysJson())
    val revisions = _providerKeyRevisions.value
    _providerKeyRevisions.value = revisions + (providerId to ((revisions[providerId] ?: 0L) + 1))
    KeyPoolManager.shared.register(providerId, apiKey)
}

/** Replaces a provider's key (all models under it use this one). */
fun ProviderStore.updateProviderKey(providerId: String, apiKey: String) {
    synchronized(this) {
        if (provider(providerId) != null) setKey(providerId, apiKey)
    }
}
