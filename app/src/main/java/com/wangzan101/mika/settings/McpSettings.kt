package com.wangzan101.mika.settings

import com.wangzan101.mika.core.remote.RemoteOwnership
import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.security.SecureRandom
import java.util.Base64

/**
 * Settings for computer connections (MCP): the switch and port are stored in one small JSON file (if it cannot be read, treated as off);
 * the access token is encrypted with [KeyCipher] like provider keys and stored in a separate file, generated the first time it is needed.
 * Off by default.
 */
class McpSettings(
    private val dir: File, private val cipher: KeyCipher, private val random: SecureRandom = SecureRandom(),
    /** Legacy versions recorded task ownership by token digest: at startup, hand out the current token's digest to migrate to the network token slot (same as [McpUsbSettings]). */
    migrateTaskOwner: (String) -> Unit = {},
) {
    private val file = File(dir, "mcp.json")
    private val tokenFile = File(dir, "mcp-token.bin")
    private val _enabled: MutableStateFlow<Boolean>
    @Volatile private var cachedToken: String? = null

    /** The port to listen on; [DEFAULT_PORT] is used when the file does not specify one. */
    val port: Int get() = portValue

    @Volatile private var portValue: Int

    init {
        val o = runCatching { Json.parseToJsonElement(file.readText()) as? JsonObject }.getOrNull()
        _enabled = MutableStateFlow((o?.get("enabled") as? JsonPrimitive)?.booleanOrNull ?: false)
        portValue = (o?.get("port") as? JsonPrimitive)?.intOrNull?.takeIf { it in PORT_RANGE } ?: DEFAULT_PORT
        if (tokenFile.isFile) runCatching { token() }.getOrNull()?.let { migrateTaskOwner(RemoteOwnership.of(it)) }
    }

    /** Changes the listening port (while computer connections are on, the caller rebinds and rewrites the connection info); [port] must be within [PORT_RANGE]. */
    @Synchronized fun setPort(port: Int) {
        require(port in PORT_RANGE) { "port must be in $PORT_RANGE" }
        if (port == portValue) return
        portValue = port
        save()
    }

    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    @Synchronized fun setEnabled(on: Boolean) {
        _enabled.value = on
        save()
    }

    /** The current access token; if there is none yet (or it cannot be read), generate one and store it. */
    @Synchronized fun token(): String {
        cachedToken?.let { return it }
        val stored = runCatching { if (tokenFile.isFile) String(cipher.decrypt(tokenFile.readBytes()), Charsets.UTF_8) else null }.getOrNull()
        return stored?.takeIf { it.length >= MIN_TOKEN }?.also { cachedToken = it } ?: regenerate()
    }

    /** Issue a new token: the old one is invalidated immediately, connected computers must switch to the new one to keep working; tasks already handed over still belong to the network token slot and remain visible to the new token. */
    @Synchronized fun regenerate(): String {
        val bytes = ByteArray(32).also(random::nextBytes)
        val token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        dir.mkdirs()
        AtomicFiles.write(tokenFile, cipher.encrypt(token.toByteArray(Charsets.UTF_8)), durable = false)
        cachedToken = token
        return token
    }

    @Synchronized private fun save() {
        dir.mkdirs()
        AtomicFiles.write(file, buildJsonObject {
            put("enabled", _enabled.value); put("port", port)
        }.toString(), durable = false)
    }

    companion object {
        const val DEFAULT_PORT = 8765
        /** Allowed port range; reading and writing use the same one. */
        val PORT_RANGE = 1024..65535
        private const val MIN_TOKEN = 32
    }
}
