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
 * Zhipu BigModel Web Search API: `POST https://open.bigmodel.cn/api/paas/v4/web_search`,
 * `Authorization: Bearer`, request body `{"search_engine":"search_std","search_query":...,"count":...}`.
 * Results are in `search_result[]` (title, link, content/snippet).
 */
class ZhipuSearch(
    apiKey: String,
    private val client: OkHttpClient = SearchHttp.shared,
    private val url: HttpUrl = URL.toHttpUrl(),
) : WebSearch {
    private val key = apiKey.trim()

    override suspend fun search(query: String, count: Int): WebSearchResult {
        SearchHttp.unusableKey(key)?.let { return it }
        val n = count.coerceIn(1, WebSearch.MAX_COUNT)
        val body = buildJsonObject {
            put("search_engine", "search_std")
            put("search_query", query)
            put("count", n)
        }
        val request = Request.Builder().url(url).header("Authorization", "Bearer $key").post(SearchHttp.json(body)).build()
        return SearchHttp.call(client, request) { root -> parse(root, n) }
    }

    private fun parse(root: JsonObject, count: Int): WebSearchResult {
        val results = root["search_result"] as? JsonArray
            ?: root["results"] as? JsonArray
            ?: return WebSearchResult.Failure("invalid_response", "The Zhipu response has no search_result array.")
        return WebSearchResult.Success(results.mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val snippet = SearchHttp.text(o, "content")
                .ifBlank { SearchHttp.text(o, "snippet") }
                .ifBlank { SearchHttp.text(o, "summary") }
            SearchHttp.hit(SearchHttp.text(o, "title"), SearchHttp.text(o, "link").ifBlank { SearchHttp.text(o, "url") }, snippet)
        }.take(count))
    }

    companion object {
        const val URL = "https://open.bigmodel.cn/api/paas/v4/web_search"
    }
}
