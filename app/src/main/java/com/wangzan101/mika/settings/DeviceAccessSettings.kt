package com.wangzan101.mika.settings

import com.wangzan101.mika.core.device.CredentialKind
import com.wangzan101.mika.core.device.DeviceAccessStore
import com.wangzan101.mika.core.device.DeviceCredential
import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.UUID

/**
 * [enabled]: "Phone operation › While locked › Wake screen and unlock", one switch governs all sources (UI, scheduled, desktop and web AI, chat apps), on by default.
 * [virtualDisplayWhileLocked]: "Handle on virtual screen while locked" — tasks from any source never physically unlock, only read and write on Claire's
 * hidden virtual screen; the phone stays locked and dark (reverting to the pre-0.1.62 approach). Independent of [enabled], on by default.
 * The two flags are still tracked separately: a single failure of a local task and of a remote source don't affect each other.
 */
data class DeviceAccessConfig(val enabled: Boolean = true,
    val virtualDisplayWhileLocked: Boolean = true,
    val kind: CredentialKind? = null, val blocked: Boolean = false, val localBlocked: Boolean = false,
    val revision: String = "")

/** All settings are written atomically and encrypted. Only the non-secret state flow is kept; decrypted credentials are never cached. Anything unreadable is treated as off. */
class DeviceAccessSettings(private val dir: File, private val cipher: KeyCipher) : DeviceAccessStore {
    private val file = File(dir, "device-access.bin")
    private val mutable = MutableStateFlow(runCatching { read()?.let(::configOf) ?: DeviceAccessConfig() }.getOrNull() ?: DeviceAccessConfig(enabled = false, virtualDisplayWhileLocked = false))
    val config = mutable.asStateFlow()
    override val enabled get() = config.value.enabled
    override val localEnabled get() = config.value.enabled
    override val credentialConfigured get() = config.value.kind != null
    override val attemptBlocked get() = config.value.blocked

    @Synchronized fun setEnabled(on: Boolean) {
        try { update(config.value.copy(enabled = on)) }
        catch (e: Exception) {
            // When permission is revoked, turn it off in-process even if the disk or the key is unavailable, so a save error does not leave an old usable permission behind.
            if (!on) { mutable.value = config.value.copy(enabled = false); file.delete() }
            throw e
        }
    }

    @Synchronized fun setVirtualDisplayWhileLocked(on: Boolean) {
        update(config.value.copy(virtualDisplayWhileLocked = on))
    }

    @Synchronized fun setCredential(kind: CredentialKind, value: String) {
        val chars = value.toCharArray()
        try { require(DeviceCredential.valid(kind, chars)) { "Unsupported credential format" } } finally { chars.fill('\u0000') }
        // Saving the credential again clears both latches at once: a new credential gets one fresh attempt on each path
        save(config.value.copy(kind = kind, blocked = false, localBlocked = false, revision = UUID.randomUUID().toString()), value)
    }

    @Synchronized fun clearCredential() { save(config.value.copy(kind = null, blocked = false, localBlocked = false, revision = ""), null) }

    @Synchronized override fun credential(): DeviceCredential? = runCatching {
        val o = read() ?: return null
        val c = configOf(o)
        if (c != config.value) return null
        c.kind?.let { DeviceCredential(it, (o.getValue("credential") as JsonPrimitive).content.toCharArray(), c.revision) }
    }.getOrNull()

    @Synchronized override fun beginAttempt(credential: DeviceCredential): Boolean {
        if (!enabled || attemptBlocked || config.value.revision != credential.revision || config.value.kind != credential.kind) return false
        update(config.value.copy(blocked = true))
        return true
    }

    /** The system rejected the key press and no credential key reached the lock screen: clear the placeholder set for this attempt (it was definitely on before the placeholder was set). */
    @Synchronized override fun releaseAttempt(local: Boolean) {
        update(if (local) config.value.copy(localBlocked = false) else config.value.copy(blocked = false))
    }

    /** The separate latch for on-device tasks: independent of the latch of [beginAttempt], also set before input and cleared on failure. */
    @Synchronized override fun beginLocalAttempt(): Boolean {
        if (!localEnabled || config.value.localBlocked || config.value.kind == null) return false
        update(config.value.copy(localBlocked = true))
        return true
    }

    @Synchronized override fun completeAttempt(credential: DeviceCredential) {
        // The latch exists because the credential might be wrong; a successful verification with the same revision disproves that, clearing both latches together
        if (config.value.revision == credential.revision) update(config.value.copy(blocked = false, localBlocked = false))
    }

    private fun read(): JsonObject? {
        if (!file.isFile) return null
        val bytes = cipher.decrypt(file.readBytes())
        return try { Json.parseToJsonElement(bytes.toString(Charsets.UTF_8)) as JsonObject } finally { bytes.fill(0) }
    }

    private fun configOf(o: JsonObject): DeviceAccessConfig {
        val kind = (o["kind"] as? JsonPrimitive)?.content?.let(CredentialKind::valueOf)
        val value = (o["credential"] as? JsonPrimitive)?.content
        val chars = value?.toCharArray()
        try { check(kind == null && value == null || kind != null && chars != null && DeviceCredential.valid(kind, chars)) }
        finally { chars?.fill('\u0000') }
        val revision = (o["revision"] as? JsonPrimitive)?.content.orEmpty()
        check(kind == null || revision.isNotEmpty())
        // Old files had two switches, remote and local: on if either is on or a lock screen password was saved
        fun flag(key: String) = (o[key] as? JsonPrimitive)?.booleanOrNull == true
        val enabled = (o["unlock"] as? JsonPrimitive)?.booleanOrNull ?: (flag("enabled") || flag("local_enabled") || kind != null)
        // 0.1.66 defaulted "handle on virtual screen while locked" to off and wrote false to the file; it now defaults to on, so old files without the migration flag are treated as on
        val vdlRaw = (o["virtual_display_while_locked"] as? JsonPrimitive)?.booleanOrNull
        val vdlMigrated = (o["vdl_migrated"] as? JsonPrimitive)?.booleanOrNull == true
        return DeviceAccessConfig(enabled = enabled,
            virtualDisplayWhileLocked = !vdlMigrated || vdlRaw != false,
            kind = kind,
            blocked = (o["blocked"] as? JsonPrimitive)?.booleanOrNull == true,
            localBlocked = (o["local_blocked"] as? JsonPrimitive)?.booleanOrNull == true, revision = revision)
    }

    private fun update(config: DeviceAccessConfig) {
        val c = credential()
        try {
            check(config.kind == null || c != null) { "Credential unavailable; configure it again on the phone" }
            save(config, c?.let { String(it.value) })
        } finally { c?.close() }
    }

    private fun save(config: DeviceAccessConfig, value: String?) {
        val bytes = buildJsonObject {
            put("unlock", config.enabled)
            put("virtual_display_while_locked", config.virtualDisplayWhileLocked)
            put("vdl_migrated", true)
            put("blocked", config.blocked); put("local_blocked", config.localBlocked); put("revision", config.revision)
            config.kind?.let { put("kind", it.name); put("credential", value) }
        }.toString().toByteArray(Charsets.UTF_8)
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        try {
            AtomicFiles.write(file, cipher.encrypt(bytes), durable = false, temp = tmp)
            mutable.value = config
        } finally { bytes.fill(0); tmp.delete() }
    }
}
