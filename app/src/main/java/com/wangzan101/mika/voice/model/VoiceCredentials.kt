package com.wangzan101.mika.voice.model

import android.content.Context
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.settings.KeystoreKeyCipher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.util.Base64

/** Secret material exists only at resolution/use time. This is deliberately not a data class. */
class VoiceCredentials(apiKey: String = "", appId: String = "", accessKey: String = "") {
    val apiKey: String = apiKey
    val appId: String = appId
    val accessKey: String = accessKey

    val configured: Boolean
        get() = apiKey.isNotBlank() || (appId.isNotBlank() && accessKey.isNotBlank())

    override fun toString(): String = "VoiceCredentials(redacted)"
}

interface VoiceOwnedAccountSource {
    fun read(secretId: String): VoiceCredentials?
    fun credentialsConfigured(secretId: String): Boolean
    /** Non-secret revision token; implementations must derive it from ciphertext, never plaintext. */
    fun configurationToken(secretId: String): String
}

/**
 * Where the built-in account's secrets come from: normally just [store]. When the catalog holds a projection of legacy settings ([VoiceModelEnvironment]), the IDs migration assigned to legacy accounts
 * ([LegacyVoiceProjection.SECRET_PREFIX]) may not exist in [store] yet; they are read from legacy settings on demand ([legacy]) instead of being decrypted into memory ahead of time.
 * Before migration legacy settings are authoritative, so these IDs only resolve from legacy settings; after migration (catalog unreadable) [store] wins, then legacy settings.
 */
class LegacyAwareCredentials(private val store: VoiceOwnedAccountSource) : VoiceOwnedAccountSource {
    /** When a projection is active, supplies the secrets from legacy settings; null means no projection, only [store]. */
    @Volatile internal var legacy: (() -> Map<String, VoiceCredentials>)? = null
    /** The IDs that have secrets in the projection (IDs only, no secrets), for checks that don't decrypt. */
    @Volatile internal var legacyIds: Set<String> = emptySet()
    @Volatile internal var legacyOnly: Boolean = false

    private fun fromLegacy(secretId: String): Boolean = legacy != null && secretId.startsWith(LegacyVoiceProjection.SECRET_PREFIX)

    override fun read(secretId: String): VoiceCredentials? {
        if (!fromLegacy(secretId)) return store.read(secretId)
        if (!legacyOnly) store.read(secretId)?.let { return it }
        return runCatching { legacy?.invoke()?.get(secretId) }.getOrNull()?.takeIf { it.configured }
    }

    override fun credentialsConfigured(secretId: String): Boolean = configurationToken(secretId).isNotBlank()

    override fun configurationToken(secretId: String): String {
        if (!fromLegacy(secretId)) return store.configurationToken(secretId)
        if (!legacyOnly) store.configurationToken(secretId).takeIf { it.isNotBlank() }?.let { return it }
        return if (secretId in legacyIds) "legacy" else ""
    }
}

/** String backend containing only Base64-encoded ciphertext. */
interface VoiceCredentialBackend {
    fun read(secretId: String): String?
    fun write(secretId: String, value: String): Boolean
    fun delete(secretId: String)
}

class VoiceCredentialStore(
    private val backend: VoiceCredentialBackend,
    private val cipher: KeyCipher,
) : VoiceOwnedAccountSource {
    private val json = Json { ignoreUnknownKeys = true }

    @Synchronized
    fun save(secretId: String, credentials: VoiceCredentials) {
        require(validSecretId(secretId)) { "Invalid voice credential ID" }
        require(credentials.configured) { "Voice credentials are incomplete" }
        val plain = buildJsonObject {
            put("apiKey", credentials.apiKey)
            put("appId", credentials.appId)
            put("accessKey", credentials.accessKey)
        }.toString().toByteArray(Charsets.UTF_8)
        val encoded = try {
            Base64.getEncoder().encodeToString(cipher.encrypt(plain))
        } finally {
            plain.fill(0)
        }
        check(backend.write(secretId, encoded)) { "Voice credential write failed" }
    }

    @Synchronized
    override fun read(secretId: String): VoiceCredentials? {
        if (!validSecretId(secretId)) return null
        val encoded = backend.read(secretId) ?: return null
        val plain = try {
            cipher.decrypt(Base64.getDecoder().decode(encoded))
        } catch (_: Exception) {
            return null
        }
        return try {
            val obj = json.parseToJsonElement(String(plain, Charsets.UTF_8)).jsonObject
            VoiceCredentials(
                apiKey = obj.string("apiKey"),
                appId = obj.string("appId"),
                accessKey = obj.string("accessKey"),
            ).takeIf { it.configured }
        } catch (_: Exception) {
            null
        } finally {
            plain.fill(0)
        }
    }

    override fun credentialsConfigured(secretId: String): Boolean = read(secretId) != null

    @Synchronized
    override fun configurationToken(secretId: String): String {
        if (!validSecretId(secretId)) return ""
        val encrypted = backend.read(secretId) ?: return ""
        return MessageDigest.getInstance("SHA-256").digest(encrypted.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    @Synchronized
    fun delete(secretId: String) {
        if (validSecretId(secretId)) backend.delete(secretId)
    }

    private fun JsonObject.string(name: String): String =
        (this[name] as? JsonPrimitive)?.contentOrNull.orEmpty()

    companion object {
        private val SECRET_ID = Regex("[A-Za-z0-9._:-]{1,160}")

        fun create(context: Context): VoiceCredentialStore {
            val prefs = context.applicationContext.getSharedPreferences("mika_voice_model_accounts", Context.MODE_PRIVATE)
            return VoiceCredentialStore(
                backend = object : VoiceCredentialBackend {
                    override fun read(secretId: String): String? = prefs.getString(key(secretId), null)
                    override fun write(secretId: String, value: String): Boolean =
                        prefs.edit().putString(key(secretId), value).commit()
                    override fun delete(secretId: String) {
                        prefs.edit().remove(key(secretId)).apply()
                    }
                },
                cipher = KeystoreKeyCipher("mika-voice-model-accounts"),
            )
        }

        /** Credential ids accept only letters, digits and `._:-`, at most 160 characters. */
        internal fun validSecretId(secretId: String): Boolean = SECRET_ID.matches(secretId)

        private val SECRET_ID_UNSAFE = Regex("[^A-Za-z0-9._:-]")

        /**
         * Turns any name (a Chinese account name chosen by the user, a service ID containing `/`, ...) into a storable credential ID: [prefix] + [name] is returned as-is if already usable
         * (so previously stored keys are still found); otherwise other characters become `_`, it is truncated, and a digest of [name] is appended so two names never map to the same ID.
         * Anything using external input as a credential ID goes through here first, so [VoiceCredentialStore.save] won't throw because a name contains Chinese or spaces.
         */
        fun secretIdFor(name: String, prefix: String = ""): String {
            val plain = prefix + name
            if (validSecretId(plain)) return plain
            val digest = MessageDigest.getInstance("SHA-256").digest(name.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }.takeWhole(12)
            return prefix + name.replace(SECRET_ID_UNSAFE, "_").takeWhole(120) + "." + digest
        }
        private fun key(secretId: String) = "voice_owned_$secretId"
    }
}
