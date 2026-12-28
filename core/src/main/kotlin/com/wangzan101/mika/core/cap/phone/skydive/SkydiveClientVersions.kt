package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.model.HttpSupport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Skydive client version to report in the handshake: the built-in one and the last fetched one ([load]), take the newer.
 * Only ask when rejected ([fetch]): try [urls] in order (the official address and mirror in the same file); if none answers, keep the current one.
 */
class SkydiveClientVersions(
    private val http: OkHttpClient,
    private val urls: () -> List<String>,
    private val load: () -> String?,
    private val save: (String) -> Unit,
) {
    val current: String
        get() = load()?.takeIf { SkydiveProtocol.isNewer(it, SkydiveProtocol.CLIENT_VERSION) } ?: SkydiveProtocol.CLIENT_VERSION

    /** Ask once; if newer than the current one, record and return it, otherwise null. */
    suspend fun fetch(): String? {
        val found = withTimeoutOrNull(TOTAL_MS) { urls().firstNotNullOfOrNull { ask(it) } } ?: return null
        if (!SkydiveProtocol.isNewer(found, current)) return null
        save(found)
        return found
    }

    private suspend fun ask(url: String): String? = try {
        withTimeoutOrNull(EACH_MS) { HttpSupport.execute(http, Request.Builder().url(url).build()) }
            ?.takeIf { it.status == 200 }?.let { SkydiveProtocol.parseClientVersion(it.body) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val TOTAL_MS = 8_000L
        const val EACH_MS = 2_500L
    }
}
