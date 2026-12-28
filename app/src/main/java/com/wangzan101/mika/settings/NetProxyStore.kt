package com.wangzan101.mika.settings

import android.content.Context
import com.wangzan101.mika.cap.web.WebProxy
import com.wangzan101.mika.core.net.NetProxy
import com.wangzan101.mika.core.net.ProxyAddress
import com.wangzan101.mika.core.workspace.AtomicFiles
import java.io.File

/**
 * Settings › Network proxy, of the form `http://[user:password@]host:port`; an empty string means none, i.e. a direct connection.
 * The address may contain credentials, so like provider keys it is encrypted with [KeyCipher] and stored in its own file; it never goes into the plaintext preferences, nor into the logs.
 *
 * Who uses it: Claire's own connections (model calls, listing models, account sign-in token exchange, update downloads, the built-in browser) go through [NetProxy], while loopback and LAN addresses connect directly;
 * commands in the file and compute environments receive it through an environment variable when networking is allowed (see `AndroidSandbox`).
 */
class NetProxyStore(
    private val dir: File,
    private val cipher: KeyCipher,
    /** Called after a new value is stored (so already established connections reconnect with the new settings). */
    private val onChange: () -> Unit = {},
) {
    private val file = File(dir, FILE)
    @Volatile private var cached: String? = null

    /** The stored proxy; an empty string when there is none or it cannot be decrypted (device changed, key gone). */
    @Synchronized fun get(): String {
        cached?.let { return it }
        val stored = runCatching { if (file.isFile) String(cipher.decrypt(file.readBytes()), Charsets.UTF_8) else "" }.getOrDefault("")
        return stored.also { cached = it }
    }

    /** Stores [proxy] (surrounding whitespace trimmed); an empty value deletes the file. The caller has already checked it with [valid]. */
    fun set(proxy: String) {
        synchronized(this) {
            val v = proxy.trim()
            require(valid(v)) { "not a proxy address" }
            if (v.isEmpty()) file.delete() else write(v)
            cached = v
        }
        onChange()
    }

    private fun write(v: String) {
        dir.mkdirs()
        AtomicFiles.write(file, cipher.encrypt(v.toByteArray(Charsets.UTF_8)), durable = false)
    }

    companion object {
        private const val FILE = "net-proxy.bin"
        private const val KEY_ALIAS = "mika-net-proxy"

        /** Empty string (not used), or a proxy address with scheme, host and port (http, https, socks5, socks5h), without a trailing path. */
        fun valid(proxy: String): Boolean = ProxyAddress.valid(proxy)

        /** Human-readable form: without credentials (that line is visible on the settings page at any time). */
        fun display(proxy: String): String = ProxyAddress.parse(proxy)?.display.orEmpty()

        @Volatile private var instance: NetProxyStore? = null

        /** The production instance; on first retrieval [NetProxy.shared] is wired to it. */
        fun get(context: Context): NetProxyStore = instance ?: synchronized(this) {
            instance ?: NetProxyStore(
                File(context.applicationContext.filesDir, "settings"), KeystoreKeyCipher(KEY_ALIAS),
                onChange = { NetProxy.shared.changed(); WebProxy.apply(context.applicationContext) },
            ).also { store ->
                instance = store
                NetProxy.sharedSource = store::get
            }
        }
    }
}
