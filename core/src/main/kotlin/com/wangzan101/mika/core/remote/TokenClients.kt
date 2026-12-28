package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.workspace.runCatchingLogged
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * An AI that connected with a token.
 * [name] is the name it reported itself (MCP handshake clientInfo, CLI X-Claire-Client, version stripped), empty if not reported;
 * [kind] says which kind of token it uses, deciding whether it can be removed individually; [source] is where the token issued to it came from (connection instructions, request header, config, command line).
 */
data class TokenClientInfo(
    val id: String, val name: String, val via: RemoteTransport, val firstAt: Long, val lastAt: Long,
    val kind: TokenKind = TokenKind.Own, val source: String? = null,
)

enum class TokenKind {
    /** Own token: issued when copying connection instructions, request header or config; one per AI, removing it revokes it. */
    Own,
    /** The old shared access token; removing it replaces it, disconnecting everyone using it. */
    Shared,
    /** Over USB (loopback token); unplugging disconnects it, not removed here. */
    Usb,
}

/**
 * AIs that connected with a token (not the web AI's authorization), listed on the "Let AI use Claire" page, each removable individually.
 * Every time connection instructions, the header value, MCP config or the CLI token is copied, [issue] a new token (only the digest is stored): whoever connects with it is one AI,
 * on first use its reported name and transport are recorded; removing it revokes the token. A copied but unused token expires after [UNUSED_MS], so invisible tokens don't stay valid forever.
 * Connections via the old shared access token or the USB token get one entry per name.
 * The name is self-reported, only to help recognise who it is, and takes no part in authentication. Last-used time is written to disk every ten minutes; the list in the UI updates every time.
 */
class TokenClients(
    private val load: () -> String? = { null },
    private val save: (String) -> Unit = {},
    private val clock: () -> Long = System::currentTimeMillis,
    private val random: SecureRandom = SecureRandom(),
) {
    @Serializable private data class Entry(
        val name: String = "", val via: String? = null, val firstAt: Long? = null, val lastAt: Long? = null,
        val id: String = "", val kind: String = "", val source: String? = null, val hash: String? = null, val createdAt: Long = 0,
    )
    @Serializable private data class Stored(val clients: List<Entry> = emptyList())

    private val map = LinkedHashMap<String, Entry>()
    private var lastSaved = 0L
    private val mutable = MutableStateFlow<List<TokenClientInfo>>(emptyList())
    /** Those that have connected (issued but unused tokens are not listed), most recently used first. */
    val clients: StateFlow<List<TokenClientInfo>> = mutable.asStateFlow()

    init {
        runCatching { load()?.let { json.decodeFromString<Stored>(it) } }.getOrNull()?.clients?.forEach { e ->
            // The previous version recorded shared and USB tokens by name only; fill in id and kind
            val kind = e.kind.ifEmpty { if (e.via == RemoteTransport.Usb.name) TokenKind.Usb.name else TokenKind.Shared.name }
            val id = e.id.ifEmpty { keyOf(kind, e.name) }
            map[id] = e.copy(id = id, kind = kind)
        }
        publish()
    }

    /** A new token, not yet valid: [issue] it when it is copied out. */
    fun newToken(): String = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

    /** Record a copied-out token; it works from now on; [source] is where it was copied from. */
    @Synchronized fun issue(token: String, source: String) {
        val now = clock()
        prune(now)
        val id = "t" + newToken().takeWhole(12)
        map[id] = Entry(id = id, kind = TokenKind.Own.name, source = source, hash = hash(token), createdAt = now)
        persist(now)
    }

    /** Which AI this token belongs to (its id); null if it wasn't issued, or was removed, or expired unused. */
    @Synchronized fun grantFor(token: String): String? {
        val now = clock()
        val h = hash(token)
        // Compare all of them; don't stop early on the first match
        var found: String? = null
        for (e in map.values) if (e.hash != null && RemoteAccess.same(e.hash, h) && !expired(e, now)) found = e.id
        return found
    }

    /** Record a sighting: own-token connections are recorded by [grant] (even if the name is unknown); shared and USB ones only when a name is known. */
    @Synchronized fun seen(rawName: String?, via: RemoteTransport, grant: String? = null, usb: Boolean = false) {
        val name = normalize(rawName)
        val now = clock()
        val id = grant ?: if (name.isEmpty()) return else keyOf(if (usb) TokenKind.Usb.name else TokenKind.Shared.name, name)
        val old = map[id]
        if (grant != null && old == null) return
        val kind = old?.kind ?: if (usb) TokenKind.Usb.name else TokenKind.Shared.name
        val next = (old ?: Entry(id = id, kind = kind)).let {
            it.copy(name = name.ifEmpty { it.name }, via = via.name, firstAt = it.firstAt ?: now, lastAt = now)
        }
        map[id] = next
        // First-time, renamed or transport-changed entries are saved at once; a mere reuse is saved every ten minutes
        if (old?.lastAt == null || old.via != via.name || old.name != next.name || now - lastSaved > SAVE_EVERY_MS) persist(now) else publish()
    }

    /** Remove one: its token is revoked immediately. For the shared token the caller replaces the token then calls [clearShared]. */
    @Synchronized fun remove(id: String): Boolean {
        if (map.remove(id) == null) return false
        persist(clock()); return true
    }

    /** The shared access token was replaced: everyone using it is disconnected and no longer listed. */
    @Synchronized fun clearShared() {
        if (map.entries.removeAll { it.value.kind == TokenKind.Shared.name }) persist(clock())
    }

    private fun expired(e: Entry, now: Long) = e.lastAt == null && now - e.createdAt > UNUSED_MS

    private fun prune(now: Long) {
        map.entries.removeAll { expired(it.value, now) }
        // Copied many times but never used: keep only the most recent ones
        val unused = map.values.filter { it.hash != null && it.lastAt == null }.sortedBy { it.createdAt }
        unused.take((unused.size - MAX_UNUSED + 1).coerceAtLeast(0)).forEach { map.remove(it.id) }
    }

    private fun persist(now: Long) {
        lastSaved = now
        runCatchingLogged("remote token clients write") { save(json.encodeToString(Stored.serializer(), Stored(map.values.toList()))) }
        publish()
    }

    private fun publish() {
        mutable.value = map.values.filter { it.lastAt != null }.sortedByDescending { it.lastAt }.map {
            TokenClientInfo(it.id, it.name, runCatching { RemoteTransport.valueOf(it.via!!) }.getOrDefault(RemoteTransport.Network),
                it.firstAt ?: it.lastAt!!, it.lastAt!!, runCatching { TokenKind.valueOf(it.kind) }.getOrDefault(TokenKind.Shared), it.source)
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        private const val SAVE_EVERY_MS = 10 * 60_000L
        /** How long a copied-out token stays valid without being used. */
        const val UNUSED_MS = 7 * 24 * 60 * 60_000L
        private const val MAX_UNUSED = 50

        /** Where it was copied from: connection instructions, header value, MCP config, command line. */
        const val FROM_MESSAGE = "message"
        const val FROM_HEADER = "header"
        const val FROM_CONFIG = "config"
        const val FROM_CLI = "cli"

        private fun keyOf(kind: String, name: String) = "${kind.lowercase()}:$name"

        private fun hash(token: String): String =
            Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8)))

        /** Strip the version from forms like "claude-code/2.1" or "mika-cli/0.1.62"; name length is capped, empty if none. */
        fun normalize(raw: String?): String = raw?.trim()?.substringBefore('/')?.trim()?.takeWhole(64).orEmpty()
    }
}
