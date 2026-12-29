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
 * Perplexity Search API: `POST https://api.perplexity.ai/search`, `Authorization: Bearer`,
 * request body `{"query","max_results"}`. Results are in `results[]` with title, url and snippet.
 */
class PerplexitySearch(
    apiKey: String,
    private val client: OkHttpClient = SearchHttp.shared,
    private val url: HttpUrl = URL.toHttpUrl(),
) : WebSearch {
    private val key = apiKey.trim()

    override suspend fun search(query: String, count: Int): WebSearchResult {
        SearchHttp.unusableKey(key)?.let { return it }
        val n = count.coerceIn(1, WebSearch.MAX_COUNT)
        val body = buildJsonObject {
            put("query", query)
            put("max_results", n)
        }
        val request = Request.Builder().url(url).header("Authorization", "Bearer $key").post(SearchHttp.json(body)).build()
        return SearchHttp.call(client, request) { root -> parse(root, n) }
    }

    private fun parse(root: JsonObject, count: Int): WebSearchResult {
        val results = root["results"] as? JsonArray
            ?: return WebSearchResult.Failure("invalid_response", "The Perplexity response has no results array.")
        return WebSearchResult.Success(results.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val snippet = SearchHttp.text(o, "snippet")
                .ifBlank { SearchHttp.text(o, "content") }
                .ifBlank { SearchHttp.text(o, "description") }
            SearchHttp.hit(SearchHttp.text(o, "title"), SearchHttp.text(o, "url"), snippet)
        }.take(count))
    }

    companion object {
        const val URL = "https://api.perplexity.ai/search"
    }
}
