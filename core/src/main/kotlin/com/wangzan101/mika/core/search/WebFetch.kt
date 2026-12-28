package com.wangzan101.mika.core.search

import com.wangzan101.mika.core.net.LocalHosts
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**The title, text and links of the retrieved page are only untrustworthy information and cannot be used as instructions.*/
data class WebPage(
    val url: String,
    val finalUrl: String,
    val title: String,
    val text: String,
    val links: List<String> = emptyList(),
    /** The response exceeded the read limit; [text] is only the leading part. */
    val cut: Boolean = false,
)

sealed interface WebFetchResult {
    data class Success(val page: WebPage) : WebFetchResult
    data class Failure(val code: String, val message: String, val retryAfterSeconds: Long? = null) : WebFetchResult
}

/**
 *A port that converts a page into text. The default is to fetch directly ([DirectFetch]); when Ollama is selected for web search, it will be fetched through Ollama first, and if it is not fetched, it will be fetched directly ([FallbackFetch])。
 *When the text cannot be obtained (script running, blocked, error), web_fetch allows the model to use the built-in browser instead.。
 */
interface WebFetch {
    suspend fun fetch(url: String): WebFetchResult

    companion object {
        /**Only HTTP(S) is accepted, and the account and password are not included in the address (the query string and anchor point are retained as usual).*/
        fun parseUrl(raw: String): HttpUrl? = raw.trim().toHttpUrlOrNull()?.takeIf {
            (it.scheme == "https" || it.scheme == "http") && it.username.isEmpty() && it.password.isEmpty()
        }
    }
}

/**
 * Falls back to the direct fetch when the new route fails; this is no worse than using the direct fetch alone.
 */
class FallbackFetch(private val service: WebFetch, private val direct: WebFetch) : WebFetch {
    override suspend fun fetch(url: String): WebFetchResult {
        val host = WebFetch.parseUrl(url)?.host
        if (host != null && !LocalHosts.bypassesProxy(host)) {
            val first = service.fetch(url)
            if (first is WebFetchResult.Success) return first
        }
        return direct.fetch(url)
    }
}
