package com.wangzan101.mika.core.search

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Brave Search API: `GET https://api.search.brave.com/res/v1/web/search?q=&count=`, header
 * `X-Subscription-Token` (not Bearer). Results are in `web.results[]` with title, url and description.
 */
class BraveSearch(
    apiKey: String,
    private val client: OkHttpClient = SearchHttp.shared,
    private val url: HttpUrl = URL.toHttpUrl(),
) : WebSearch {
    private val key = apiKey.trim()

    override suspend fun search(query: String, count: Int): WebSearchResult {
        SearchHttp.unusableKey(key)?.let { return it }
        val n = count.coerceIn(1, WebSearch.MAX_COUNT)
        val target = url.newBuilder().addQueryParameter("q", query).addQueryParameter("count", n.toString()).build()
        val request = Request.Builder().url(target)
            .header("Accept", "application/json")
            .header("Accept-Encoding", "gzip")
            .header("X-Subscription-Token", key)
            .get().build()
        return SearchHttp.call(client, request) { root -> parse(root, n) }
    }

    private fun parse(root: JsonObject, count: Int): WebSearchResult {
        val web = root["web"] as? JsonObject
        if (web == null) return WebSearchResult.Failure("invalid_response", "The Brave response has no web object.")
        val results = web["results"] as? JsonArray
            ?: return WebSearchResult.Failure("invalid_response", "The Brave response has no web.results array.")
        return WebSearchResult.Success(results.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            SearchHttp.hit(SearchHttp.text(o, "title"), SearchHttp.text(o, "url"), SearchHttp.text(o, "description"))
        }.take(count))
    }

    companion object {
        const val URL = "https://api.search.brave.com/res/v1/web/search"
    }
}
