package com.wangzan101.mika.core.search

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Request shapes and parsing for the gateway search providers added in 4.1.0. */
class NewProviderSearchTest {
    private val client = OkHttpClient()

    private fun ok(body: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

    private fun withServer(response: MockResponse, block: suspend (MockWebServer) -> Unit) = runTest {
        val server = MockWebServer()
        server.enqueue(response)
        server.start()
        try { block(server) } finally { server.shutdown() }
    }

    @Test fun tavilySendsBearerAndParsesResults() = withServer(ok("""{"results":[
        {"title":"T1","url":"https://t.example","content":"C1"},
        {"title":"T2","url":"","content":"dropped"}]}""")) { server ->
        val result = TavilySearch(" tvly-key ", client, server.url("/search")).search("claire", 3)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/search", request.path)
        assertEquals("Bearer tvly-key", request.getHeader("Authorization"))
        val sent = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("claire", sent["query"]!!.jsonPrimitive.content)
        assertEquals(3, sent["max_results"]!!.jsonPrimitive.int)
        assertEquals(listOf(WebSearchHit("T1", "https://t.example", "C1")), (result as WebSearchResult.Success).hits)
    }

    @Test fun braveUsesSubscriptionTokenAndWebResults() = withServer(ok("""{"web":{"results":[
        {"title":"B1","url":"https://b.example","description":"D1"}]}}""")) { server ->
        val result = BraveSearch("brave-key", client, server.url("/res/v1/web/search")).search("claire", 2)
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/res/v1/web/search?q=claire&count=2", request.path)
        assertEquals("brave-key", request.getHeader("X-Subscription-Token"))
        assertEquals("application/json", request.getHeader("Accept"))
        assertEquals(listOf(WebSearchHit("B1", "https://b.example", "D1")), (result as WebSearchResult.Success).hits)
    }

    @Test fun serperUsesApiKeyHeaderAndOrganicResults() = withServer(ok("""{"organic":[
        {"title":"S1","link":"https://s.example","snippet":"Snippet"}]}""")) { server ->
        val result = SerperSearch("serper-key", client, server.url("/search")).search("claire", 4)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("serper-key", request.getHeader("X-API-KEY"))
        val sent = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("claire", sent["q"]!!.jsonPrimitive.content)
        assertEquals(4, sent["num"]!!.jsonPrimitive.int)
        assertEquals(listOf(WebSearchHit("S1", "https://s.example", "Snippet")), (result as WebSearchResult.Success).hits)
    }

    @Test fun perplexitySearchParsesResults() = withServer(ok("""{"results":[
        {"title":"P1","url":"https://p.example","snippet":"S1"},
        {"title":"P2","url":"https://p2.example","content":"S2"}]}""")) { server ->
        val result = PerplexitySearch("pplx-key", client, server.url("/search")).search("claire", 5)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("Bearer pplx-key", request.getHeader("Authorization"))
        val sent = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("claire", sent["query"]!!.jsonPrimitive.content)
        assertEquals(5, sent["max_results"]!!.jsonPrimitive.int)
        assertEquals(
            listOf(WebSearchHit("P1", "https://p.example", "S1"), WebSearchHit("P2", "https://p2.example", "S2")),
            (result as WebSearchResult.Success).hits,
        )
    }

    @Test fun zhipuSearchSendsEngineAndParsesResults() = withServer(ok("""{"search_result":[
        {"title":"Z1","link":"https://z.example","content":"C1"},
        {"title":"Z2","url":"https://z2.example","snippet":"C2"}]}""")) { server ->
        val result = ZhipuSearch("zhipu-key", client, server.url("/api/paas/v4/web_search")).search("claire", 3)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("Bearer zhipu-key", request.getHeader("Authorization"))
        val sent = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertEquals("search_std", sent["search_engine"]!!.jsonPrimitive.content)
        assertEquals("claire", sent["search_query"]!!.jsonPrimitive.content)
        assertEquals(
            listOf(WebSearchHit("Z1", "https://z.example", "C1"), WebSearchHit("Z2", "https://z2.example", "C2")),
            (result as WebSearchResult.Success).hits,
        )
    }

    @Test fun newProvidersRequireKeysAndRejectBadKeys() = runTest {
        for (p in listOf(WebSearchProvider.Tavily, WebSearchProvider.Brave, WebSearchProvider.Serper, WebSearchProvider.Perplexity, WebSearchProvider.Zhipu)) {
            assertEquals(WebSearchProvider.Problem.Key, p.problem("", ""))
            assertEquals(null, p.problem("", "key"))
        }
        val result = TavilySearch("bad key", client, "https://example.invalid/search".toHttpUrl()).search("q", 3)
        assertTrue(result is WebSearchResult.Failure)
    }
}
