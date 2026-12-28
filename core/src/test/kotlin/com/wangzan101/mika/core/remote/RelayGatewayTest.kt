package com.wangzan101.mika.core.remote

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.net.ServerSocket

class RelayGatewayTest {
    @Test fun productionRequiresHttpsOriginWithoutCredentialsOrQuery() {
        assertEquals("https://relay.example/", RelayGateway.parse("https://relay.example").toString())
        for (bad in listOf("http://relay.example", "http://127.0.0.1", "https://user:pass@relay.example", "https://relay.example/path", "https://relay.example?key=secret", "https://relay.example/#fragment")) {
            try { RelayGateway.parse(bad); fail("unsafe address accepted") } catch (_: IllegalArgumentException) { }
        }
    }

    @Test fun pairingSendsOnlyCodeAndChecksReturnedEndpoint() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse().setBody("""{"deviceToken":"${"d".repeat(43)}","mcpUrl":"${server.url("/mcp")}"}"""))
            val result = RelayGateway(server.url("/"), RelayGateway.http()).pair("one-time-code")
            val sent = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertEquals("one-time-code", sent.getValue("code").jsonPrimitive.content)
            assertEquals(setOf("code"), sent.keys)
            assertFalse(result.toString().contains(result.deviceToken))
        }
    }

    @Test fun redirectsNeverReceivePairingSecrets() = runBlocking {
        MockWebServer().use { server -> MockWebServer().use { other ->
            server.start(); other.start()
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", other.url("/pair")))
            try { RelayGateway(server.url("/"), RelayGateway.http()).pair("one-time-code"); fail() }
            catch (_: RelayGateway.Failure) { }
            assertEquals(0, other.requestCount)
        } }
    }

    @Test fun revokedGatewayCanBeForgottenWithoutClearingAnotherDevice() = runBlocking {
        MockWebServer().use { server ->
            server.start(); server.enqueue(MockResponse().setResponseCode(401))
            RelayGateway(server.url("/"), RelayGateway.http()).unpair("old-device-token")
            assertEquals("DELETE", server.takeRequest().method)
        }
    }

    /** A pairing code rejected by the gateway (401/403) is a different kind of failure from an unreachable gateway or another gateway error. */
    private suspend fun pairFailure(setup: (MockWebServer) -> Unit): RelayGateway.Failure {
        var failure: RelayGateway.Failure? = null
        MockWebServer().use { server ->
            server.start(); setup(server)
            try { RelayGateway(server.url("/"), RelayGateway.http()).pair("one-time-code") }
            catch (e: RelayGateway.Failure) { failure = e }
        }
        return requireNotNull(failure) { "pairing unexpectedly succeeded" }
    }

    @Test fun rejectedPairingCodeIsToldApartFromOtherFailures() = runBlocking {
        // The gateway explicitly rejects the pairing code: wrong, expired, or already used.
        for (code in listOf(401, 403)) assertTrue("HTTP $code",
            pairFailure { it.enqueue(MockResponse().setResponseCode(code).setBody("""{"error":"invalid_pairing_code"}""")) }.unauthorized)
        // Everything else counts as a generic failure: the gateway is already paired with another phone, or the response content is wrong.
        assertFalse(pairFailure { it.enqueue(MockResponse().setResponseCode(409).setBody("""{"error":"pairing_unavailable"}""")) }.unauthorized)
        assertFalse(pairFailure { it.enqueue(MockResponse().setResponseCode(200).setBody("""{"deviceToken":"short","mcpUrl":"https://elsewhere.example/mcp"}""")) }.unauthorized)
        // The gateway cannot be reached at all.
        val port = ServerSocket(0).use { it.localPort }
        var unreachable: RelayGateway.Failure? = null
        try { RelayGateway("http://127.0.0.1:$port/".toHttpUrl(), RelayGateway.http()).pair("one-time-code") }
        catch (e: RelayGateway.Failure) { unreachable = e }
        assertNotNull(unreachable)
        assertFalse(unreachable!!.unauthorized)
    }

    /**
     * The gateway's rate limiting for pairing (more than 5 attempts per minute from the same client) and a wrong pairing code both return 403, differing only in the error code in the body;
     * a 403 intercepted by an intermediary device doesn't even match the gateway's format. Only when the gateway explicitly says the pairing code is invalid does it count as a rejected pairing code.
     */
    @Test fun onlyTheGatewaysInvalidCodeCountsAsARejectedPairingCode() = runBlocking {
        assertFalse("rate limited", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"access_denied"}""")) }.unauthorized)
        assertFalse("blocked by a proxy", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("<html><body>403 Forbidden</body></html>")) }.unauthorized)
        assertFalse("empty body", pairFailure { it.enqueue(MockResponse().setResponseCode(403)) }.unauthorized)
        assertFalse("another gateway error", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"invalid_device_token"}""")) }.unauthorized)
        assertTrue("wrong code", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"invalid_pairing_code"}""")) }.unauthorized)
    }

    /**
     * When the gateway rate limits (more than 5 attempts per minute from the same client), the right thing to do is wait a minute, not check the address, network, and pairing code, so it counts as a separate kind.
     * Only the gateway's explicit access_denied counts as rate limiting: a rejected pairing code, a 403 intercepted by an intermediary device, other gateway errors, and other status codes do not count.
     */
    @Test fun onlyTheGatewaysAccessDeniedCountsAsRateLimitedPairing() = runBlocking {
        assertTrue("rate limited", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"access_denied"}""")) }.rateLimited)
        assertFalse("wrong code", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"invalid_pairing_code"}""")) }.rateLimited)
        assertFalse("blocked by a proxy", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("<html><body>403 Forbidden</body></html>")) }.rateLimited)
        assertFalse("empty body", pairFailure { it.enqueue(MockResponse().setResponseCode(403)) }.rateLimited)
        assertFalse("another gateway error", pairFailure { it.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"invalid_device_token"}""")) }.rateLimited)
        assertFalse("another status", pairFailure { it.enqueue(MockResponse().setResponseCode(409).setBody("""{"error":"access_denied"}""")) }.rateLimited)
    }
}
