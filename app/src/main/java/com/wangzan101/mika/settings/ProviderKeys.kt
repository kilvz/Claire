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
 * 上游拒了这把(见 [com.wangzan101.mika.core.model.keyRejectionOf])时按状态记账(429 冷却、401/403 耗尽),
 * 用成功了把它恢复成可用(落回被标过的那把也算)。没存 Key 时为 null。
 *The dialogue model and non-dialogue capabilities (pictures, reading aloud, video, decision-making, search and grounding) all get the key here, so as not to send out the entire string connected by commas/line breaks as one。
 */
fun ProviderStore.keyRotation(providerId: String): ProviderKeyRotation? {
    if (providerKey(providerId) == null) return null
    return ProviderKeyRotation(
        nextKey = { activeApiKey(providerId) },
        keyLedger = KeyPoolManager.shared.ledger(providerId),
    )
}

/** 一次请求按密钥池轮换用的两样:现取下一把密钥,和每把用下来的记账(被拒冷却/耗尽,用成功了恢复可用)。 */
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
 * 各服务商池里被上游拒绝过(401/403)、这次运行里不再参与轮换的 Key(服务商 id → 被拒绝的 Key);
 * 重新保存这家的 Key 或重新启用后不再有。见 [KeyPoolManager.rejected]。
 */
val ProviderStore.rejectedProviderKeys: StateFlow<Map<String, Set<String>>> get() = KeyPoolManager.shared.rejected

/** 让这家服务商被拒绝过的 Key 重新参与轮换。 */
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
