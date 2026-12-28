package com.wangzan101.mika.settings

import android.content.Context
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.core.model.decision.DecisionConfig
import com.wangzan101.mika.core.model.decision.DecisionModel
import com.wangzan101.mika.core.miniapp.PageValues
import com.wangzan101.mika.core.model.KeyPoolManager
import com.wangzan101.mika.core.model.decision.DecisionProtocol
import com.wangzan101.mika.core.model.decision.GoogleDecisionModel
import com.wangzan101.mika.core.model.decision.SystemOneDecisionModel
import com.wangzan101.mika.core.model.usage.UsagePurpose
import com.wangzan101.mika.core.model.usage.UsageSink
import com.wangzan101.mika.core.model.usage.UsageSource
import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** Independent, opt-in decision service. Its key never enters the public state or the provider store. */
class DecisionSettings(
    private val dir: File,
    private val cipher: KeyCipher,
    private val usage: UsageSink = UsageSink { _, _ -> },
    /**When borrowing the Gemini service provider's key pool: take one now, and replace it with the next one if it is rejected; the key that is not connected to the pool (the key you filled in by yourself) is null.*/
    private val geminiKeyRotation: () -> ProviderKeyRotation? = { null },
    private val geminiKeyProvider: () -> String? = { null },
) {
    private val file = File(dir, "decision-model.bin")
    private val mutable = MutableStateFlow(runCatching { read()?.first }.getOrNull() ?: DecisionConfig())
    val state: StateFlow<DecisionConfig> = mutable.asStateFlow()

    @Synchronized fun apiKey(): String = runCatching {
        read()?.takeIf { it.first == state.value }?.second.orEmpty()
    }.getOrDefault("")

    fun storedGeminiApiKey(): String = runCatching { geminiKeyProvider()?.trim().orEmpty() }.getOrDefault("")

    private fun effectiveApiKey(config: DecisionConfig, explicitKey: String): String {
        val trimmed = explicitKey.trim()
        if (trimmed.isNotEmpty()) return trimmed
        return if (config.protocol == DecisionProtocol.Google) storedGeminiApiKey() else ""
    }

    fun canSave(config: DecisionConfig, apiKey: String): Boolean = valid(config, effectiveApiKey(config, apiKey))

    fun canTest(config: DecisionConfig, apiKey: String): Boolean =
        valid(config.copy(enabled = true), effectiveApiKey(config, apiKey))

    /** Write the complete encrypted record before publishing it to new tasks. No network request is made. */
    @Synchronized fun save(config: DecisionConfig, apiKey: String) {
        val next = config.copy(endpoint = config.endpoint.trim(), model = config.model.trim())
        val key = apiKey.trim()
        require(canSave(next, key)) { "Invalid decision model configuration" }
        val bytes = buildJsonObject {
            put("enabled", next.enabled)
            put("endpoint", next.endpoint)
            put("model", next.model)
            put("protocol", next.protocol.name)
            put("apiKey", key)
        }.toString().toByteArray(Charsets.UTF_8)
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        try {
            AtomicFiles.write(file, cipher.encrypt(bytes), durable = false, temp = tmp)
            mutable.value = next
            // Same as re-saving a provider Key: replaced Keys no longer carry state, newly added ones start as available
            KeyPoolManager.shared.register(EXPLICIT_KEY_POOL, KeyPoolManager.shared.parseKeys(key))
        } finally { bytes.fill(0); tmp.delete() }
    }

    /** Disabled, corrupt, unreadable or incomplete settings fall back to the existing models. */
    @Synchronized fun createModel(): DecisionModel? {
        val config = state.value
        if (!config.enabled) return null
        val key = apiKey()
        if (!canSave(config, key)) return null
        return runCatching { testModel(config, key) }.getOrNull()
    }

    /**
     * Unsaved synthetic probes use the same client and accounting, without enabling the service.
     *Both decision-making models are built here, covered by [PageValues.rendering]: the small application page fills in the target value and wraps it into untrusted data before sending it out, the same as [buildModel]。
     */
    internal fun testModel(config: DecisionConfig, apiKey: String): DecisionModel = PageValues.rendering(adapter(config, apiKey))

    private fun adapter(config: DecisionConfig, apiKey: String): DecisionModel {
        val resolvedKey = effectiveApiKey(config, apiKey)
        val protocol = if (config.protocol == DecisionProtocol.Google) {
            DecisionProtocol.Google
        } else {
            DecisionConfig.inferredProtocol(config.endpoint, config.model)
        }
        val normalized = config.copy(enabled = true, protocol = protocol)
        require(valid(normalized, resolvedKey)) { "Invalid decision model configuration" }
        val endpoint = normalized.endpoint.trim()
        val model = normalized.model.trim()
        // A self-entered Key may also be several keys joined by commas/semicolons: send only one of them, rotating through the pool, same for both protocols;
        // this pool shares the same ledger as the provider pool (rejected ones are marked, success restores them, can be re-enabled on the settings page). If Google has no self-entered key, borrow the Gemini provider's key pool
        val explicitKeys = KeyPoolManager.shared.parseKeys(apiKey)
        val key = explicitKeys.firstOrNull() ?: resolvedKey
        val pool = when {
            explicitKeys.isNotEmpty() -> explicitKeyRotation(explicitKeys)
            protocol == DecisionProtocol.Google -> geminiKeyRotation()
            else -> null
        }
        return when (protocol) {
            DecisionProtocol.Google -> {
                val source = UsageSource("google-decision", "Google", model, UsagePurpose.Other)
                GoogleDecisionModel(endpoint, key, model,
                    onUsage = { tokens, attempts -> usage.record(source, tokens, attempts) },
                    keySupplier = pool?.nextKey, keyLedger = pool?.keyLedger)
            }
            DecisionProtocol.SystemOne -> {
                val source = UsageSource("jev-decision", "Jev", model, UsagePurpose.Other)
                SystemOneDecisionModel(endpoint, key, model,
                    onUsage = { tokens, attempts -> usage.record(source, tokens, attempts) },
                    keySupplier = pool?.nextKey, keyLedger = pool?.keyLedger)
            }
        }
    }

    /**
     * Self-entered Keys form their own pool, sharing the same ledger as the provider pool: take one now, on rejection (429 cooldown, 401/403 exhausted) switch to the next, restore on success;
     * if the pool has none available, fall back to the first one and report the error as-is.
     */
    private fun explicitKeyRotation(keys: List<String>): ProviderKeyRotation {
        KeyPoolManager.shared.register(EXPLICIT_KEY_POOL, keys)
        return ProviderKeyRotation(
            nextKey = { KeyPoolManager.shared.getActiveKey(EXPLICIT_KEY_POOL) ?: keys.first() },
            keyLedger = KeyPoolManager.shared.ledger(EXPLICIT_KEY_POOL),
        )
    }

    /** Stored self-entered Keys (listed one by one when there are several); empty when borrowing the Gemini provider key. */
    fun explicitKeys(): List<String> = KeyPoolManager.shared.parseKeys(apiKey())

    /**
     * The self-entered Keys that were rejected by upstream (401/403) and no longer take part in rotation for this run, same source as provider details ([KeyPoolManager.rejected]);
     * when borrowing the Gemini provider key, rejected ones are marked in that provider's details.
     */
    val rejectedKeys: Flow<Set<String>> = KeyPoolManager.shared.rejected.map { it[EXPLICIT_KEY_POOL].orEmpty() }

    /** Re-enable the rejected self-entered Keys for rotation, same as "re-enable" in provider details. */
    fun reactivateKeys() = KeyPoolManager.shared.reactivate(EXPLICIT_KEY_POOL)

    private fun read(): Pair<DecisionConfig, String>? {
        if (!file.isFile) return null
        val bytes = cipher.decrypt(file.readBytes())
        try {
            val o = Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as JsonObject
            fun string(name: String) = (o.getValue(name) as JsonPrimitive).content
            val enabled = (o.getValue("enabled") as JsonPrimitive).booleanOrNull ?: error("Invalid enabled state")
            val endpoint = string("endpoint")
            val model = string("model")
            val protocol = (o["protocol"] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let { raw ->
                DecisionProtocol.entries.firstOrNull { it.name == raw }
            } ?: DecisionConfig.inferredProtocol(endpoint, model)
            val config = DecisionConfig(enabled, endpoint, model, protocol)
            val key = string("apiKey")
            check(canSave(config, key)) { "Invalid decision model configuration" }
            return config to key
        } finally { bytes.fill(0) }
    }

    companion object {
        @Volatile private var instance: DecisionSettings? = null
        private const val EXPLICIT_KEY_POOL = "decision-explicit-keys"

        fun get(context: Context): DecisionSettings = instance ?: synchronized(this) {
            val app = context.applicationContext
            instance ?: DecisionSettings(
                File(app.filesDir, "settings"),
                KeystoreKeyCipher("mika-decision-key"),
                (app as? MikaApp)?.usage ?: UsageSink { _, _ -> },
                geminiKeyRotation = { ProviderStore.get(app).geminiDeveloperKeyRotation() },
                geminiKeyProvider = { ProviderStore.get(app).geminiDeveloperApiKey() },
            ).also { instance = it }
        }

        fun valid(config: DecisionConfig, apiKey: String): Boolean =
            DecisionConfig.isValidEndpoint(config.endpoint.trim()) &&
                !(config.protocol == DecisionProtocol.Google && DecisionConfig.isAiPlatformEndpoint(config.endpoint)) &&
                config.model.isNotBlank() &&
                config.model.none(Char::isISOControl) &&
                apiKey.trim().all { it.code in 33..126 } &&
                (!config.enabled || apiKey.isNotBlank())
    }
}
