package com.wangzan101.mika.core.search

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Serper Google Search API: `POST https://google.serper.dev/search`, header `X-API-KEY`,
 * request body `{"q","num"}`. Organic results are in `organic[]` with title, link and snippet.
 */
class SerperSearch(
    apiKey: String,
    private val client: OkHttpClient = SearchHttp.shared,
    private val url: HttpUrl = URL.toHttpUrl(),
) : WebSearch {
    private val key = apiKey.trim()

    override suspend fun search(query: String, count: Int): WebSearchResult {
        SearchHttp.unusableKey(key)?.let { return it }
        val n = count.coerceIn(1, WebSearch.MAX_COUNT)
        val body = buildJsonObject {
            put("q", query)
            put("num", n)
        }
        val request = Request.Builder().url(url).header("X-API-KEY", key).post(SearchHttp.json(body)).build()
        return SearchHttp.call(client, request) { root -> parse(root, n) }
    }

    private fun parse(root: JsonObject, count: Int): WebSearchResult {
        val results = root["organic"] as? JsonArray
            ?: return WebSearchResult.Failure("invalid_response", "The Serper response has no organic array.")
        return WebSearchResult.Success(results.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            SearchHttp.hit(SearchHttp.text(o, "title"), SearchHttp.text(o, "link"), SearchHttp.text(o, "snippet"))
        }.take(count))
    }

    companion object {
        const val URL = "https://google.serper.dev/search"
    }
}
