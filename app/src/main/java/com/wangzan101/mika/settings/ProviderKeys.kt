package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.KeyPoolManager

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
 * 每次请求现取一把密钥交给池轮换:池里有可用密钥给池里那把,全在冷却/耗尽时落回第一把如实报错。
 * 上游拒了这把(见 [com.wangzan101.mika.core.model.keyRejectionOf])时按状态记账(429 冷却、401/403 耗尽)。没存 Key 时为 null。
 * 对话模型和不走对话的能力(图片、朗读、视频、决策、搜索接地)都经这里取密钥,免得把逗号/换行连起来的整串当成一把发出去。
 */
fun ProviderStore.keyRotation(providerId: String): ProviderKeyRotation? {
    if (providerKey(providerId) == null) return null
    return ProviderKeyRotation(
        nextKey = { activeApiKey(providerId) },
        onKeyRejected = { key, retryAfterMs, status -> KeyPoolManager.shared.markRejected(providerId, key, status, retryAfterMs) },
    )
}

/** 一次请求按密钥池轮换用的两样:现取下一把密钥,和这把被拒时的记账。 */
class ProviderKeyRotation(
    val nextKey: () -> String?,
    val onKeyRejected: (key: String, retryAfterMs: Long?, status: Int) -> Unit,
)

/** 这个模型配置所属服务商的 Key。动态优先从 KeyPool 中返回健康的活跃密钥。 */
fun ProviderStore.apiKey(configId: String): String? =
    _configs.value.firstOrNull { it.id == configId }?.let { activeApiKey(it.providerId) }

/** The provider's raw key. When it cannot be decrypted (e.g. the system cleared the keystore) it counts as having no key. */
fun ProviderStore.providerKey(providerId: String): String? {
    val enc = synchronized(this) { keys[providerId] } ?: return null
    return runCatching { String(cipher.decrypt(decode(enc))) }.getOrNull()
}

/** 只为仍匹配这次额度查询的服务商配置取 Key;存着多把时只取池里的一把,不能把整串当成一把发出去。 */
internal fun ProviderStore.allowanceKey(provider: Provider, revision: Long): String? = synchronized(this) {
    if (matchesAllowanceConnection(provider, revision)) providerKeys(provider.id).firstOrNull() else null }

internal fun ProviderStore.matchesAllowanceConnection(provider: Provider, revision: Long): Boolean {
    val current = provider(provider.id) ?: return false
    return current.baseUrl == provider.baseUrl && current.kind == provider.kind && current.signIn == provider.signIn &&
        (_providerKeyRevisions.value[provider.id] ?: 0L) == revision
}

/** Whether this provider has a key stored (local services may leave it blank). */
fun ProviderStore.hasKey(providerId: String): Boolean = synchronized(this) { providerId in keys }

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
