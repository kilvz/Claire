package com.wangzan101.mika.core.cap.mcp

import com.wangzan101.mika.core.net.awaitBody
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Failed to connect to an external MCP server (network, HTTP, JSON-RPC, or protocol mismatch). The message contains no tokens or request headers. */
class McpClientException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Minimal Streamable HTTP client for an external MCP server (2025-03-26).
 *
 * [connect] performs initialize / notifications/initialized / tools/list; afterwards [tools] returns the
 * catalog from when the session started and [call] only sends tools/call. The catalog is frozen at connect
 * time, as agreed with [McpEndpoint].
 *
 * Does not auto-retry a delivered tools/call (result unknown, avoid duplicate side effects); when the session is lost (404) throws [McpSessionLostException],
 * which [ResilientMcpEndpoint] re-handshakes and resends. Network, HTTP non-2xx and JSON-RPC errors are all turned into
 * [McpResult.isError] or [McpClientException], never thrown outside the task loop.
 * Custom headers such as tokens are only placed in the request and never logged.
 */
class HttpMcpEndpoint private constructor(
    override val serverId: String,
    private val url: HttpUrl,
    private val http: OkHttpClient,
    private val headers: suspend () -> Map<String, String>,
    private val protocolVersion: String,
    private val sessionId: String?,
    private val ids: AtomicLong,
    private val tools: List<McpToolDescriptor>,
    private val resources: List<McpResourceDescriptor>,
    private val prompts: List<McpPromptDescriptor>,
    private val timeoutSec: Int,
    val serverName: String?,
    override val instructions: String?,
    @Volatile private var lastHeaders: Map<String, String>,
) : McpRpcEndpoint {
    private val json = Json { ignoreUnknownKeys = true }
    //MCP endpoints should not rely on redirects; redirects are prohibited to avoid taking requests (including authentication headers) to other hosts.
    //The read timeout follows the server's timeoutSec and does not follow the read timeout of the shared client, otherwise the slow tool will fail early.
    private val client = http.newBuilder().readTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()
    private val link = McpLinkState()

    override val alive: Boolean get() = link.alive
    override fun tools(): List<McpToolDescriptor> = tools
    override fun resources(): List<McpResourceDescriptor> = resources
    override fun prompts(): List<McpPromptDescriptor> = prompts

    /** Close the session (if the server issued a session id); failures are ignored. */
    override fun close() {
        link.markLost(IOException("MCP connection closed"))
        val sid = sessionId ?: return
        runCatching {
            val request = Request.Builder().url(url).delete()
                .apply { lastHeaders.forEach { (k, v) -> header(k, v) } }
                .header("MCP-Session-Id", sid)
                .header("MCP-Protocol-Version", protocolVersion)
                .build()
            // Closing must not block the caller (settings screen / task teardown); failures are ignored
            client.newCall(request).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = Unit
                override fun onResponse(call: Call, response: Response) = response.close()
            })
        }
    }

    override suspend fun rpc(method: String, params: JsonObject): JsonObject {
        link.ensureAlive()
        val id = ids.incrementAndGet()
        val body = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            put("params", params)
        }
        val response = post(body.toString())
        // A request with a session id returning 404 = the server has dropped this session and the request was not processed; mark it lost and let the upper layer re-handshake and resend
        if (response.code == 404 && sessionId != null) {
            link.markLost(IOException("MCP session expired"))
            throw McpSessionLostException("MCP session expired (HTTP 404) for $method")
        }
        if (response.code !in 200..299) throw McpClientException("MCP server returned HTTP ${response.code} for $method")
        val message = parseMessages(response.body).firstOrNull { it.matchesId(id) }
            ?: throw McpClientException("MCP server returned no response for $method")
        val error = message["error"]
        if (error != null) {
            val msg = (error as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull ?: "JSON-RPC error"
            throw McpClientException("MCP server rejected $method: $msg")
        }
        return message["result"] as? JsonObject ?: throw McpClientException("MCP server returned no result for $method")
    }

    private suspend fun post(body: String): RawResponse {
        val builder = Request.Builder().url(url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .header("MCP-Protocol-Version", protocolVersion)
        sessionId?.let { builder.header("MCP-Session-Id", it) }
        // Request headers (including the OAuth token) are fetched fresh each time: tokens expire during long tasks, and the host refreshes them with its existing logic
        val current = headers().also { lastHeaders = it }
        current.forEach { (k, v) -> if (!k.equals("Content-Type", true) && !k.equals("Accept", true)) builder.header(k, v) }
        val request = builder.post(body.toRequestBody(JSON_MEDIA)).build()
        return client.newCall(request).awaitBody(timeoutSec) { response ->
            RawResponse(response.code, response.header("Mcp-Session-Id"), response.body?.string().orEmpty())
        }
    }

    private fun sseMessages(body: String): List<JsonObject> {
        val out = mutableListOf<JsonObject>()
        val data = StringBuilder()
        fun flush() {
            if (data.isNotEmpty()) {
                runCatching { json.parseToJsonElement(data.toString()) as? JsonObject }.getOrNull()?.let(out::add)
                data.clear()
            }
        }
        for (line in body.lineSequence()) {
            when {
                line.isBlank() -> flush()
                line.startsWith("data:") -> data.append(line.removePrefix("data:").trimStart())
            }
        }
        flush()
        return out
    }

    private fun parseMessages(body: String): List<JsonObject> {
        if (body.trimStart().startsWith("{")) {
            return listOfNotNull(runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull())
        }
        return sseMessages(body)
    }

    //The one with method is a request sent by the server, and its id is independent of our request number; the one with neither result nor error is not a reply.
    private fun JsonObject.matchesId(id: Long): Boolean =
        "method" !in this && ("result" in this || "error" in this) &&
            (this["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() == id

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Connect and read the tool catalog. The returned endpoint is already initialized; on failure
         * [Result.failure] holds a [McpClientException]. The name/version in [clientInfo] are only used for
         * initialize and play no part in authentication.
         */
        suspend fun connect(
            serverId: String,
            url: String,
            http: OkHttpClient = OkHttpClient(),
            headers: Map<String, String> = emptyMap(),
            timeoutSec: Int = 60,
            clientName: String = "Claire",
            clientVersion: String = "1",
            protocolVersion: String = MCP_PROTOCOL_VERSION,
            headerSource: (suspend () -> Map<String, String>)? = null,
        ): Result<HttpMcpEndpoint> = runCatching {
            val parsed = url.toHttpUrlOrNull() ?: throw McpClientException("invalid MCP server URL")
            require(timeoutSec in 1..600) { "timeoutSec must be 1..600" }
            // Fetch headers fresh on each request; the handshake uses the ones from this moment
            val source: suspend () -> Map<String, String> = headerSource ?: { headers }
            @Suppress("NAME_SHADOWING") val headers = source()
            val ids = AtomicLong(0)
            // initialize carries no session or version header; its reply gives the session id and negotiated version, which every later request includes
            var session: String? = null
            var negotiated: String? = null
            val request: suspend (String, JsonObject) -> JsonObject = { method, params ->
                val id = ids.incrementAndGet()
                val body = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("method", method)
                    put("params", params)
                }
                val response = postRaw(parsed, body.toString(), headers, timeoutSec, http, session, negotiated)
                if (response.code !in 200..299) throw McpClientException("MCP $method returned HTTP ${response.code}")
                val message = parseMessages(response.body).firstOrNull { it.matchesId(id) }
                    ?: throw McpClientException("MCP $method returned no response")
                message["error"]?.let { throw McpClientException("MCP $method rejected: ${mcpErrorMessage(it)}") }
                val result = message["result"] as? JsonObject ?: throw McpClientException("MCP $method returned no result")
                if (method == "initialize") {
                    session = response.sessionId
                    negotiated = (result["protocolVersion"] as? JsonPrimitive)?.contentOrNull ?: protocolVersion
                }
                result
            }
            val notify: suspend (String) -> Unit = { method ->
                val body = buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("method", method)
                    putJsonObject("params") {}
                }
                runCatching { postRaw(parsed, body.toString(), headers, timeoutSec, http, session, negotiated) }
                    .onFailure { if (it is CancellationException) throw it }
            }
            val handshake = mcpHandshake(protocolVersion, clientName, clientVersion, request, notify)

            HttpMcpEndpoint(
                serverId = serverId,
                url = parsed,
                http = http,
                headers = source,
                protocolVersion = handshake.protocolVersion,
                sessionId = session,
                ids = ids,
                tools = handshake.tools,
                resources = handshake.resources,
                prompts = handshake.prompts,
                timeoutSec = timeoutSec,
                serverName = handshake.serverName,
                instructions = handshake.instructions,
                lastHeaders = headers,
            )
        }.onFailure { if (it is CancellationException) throw it }

        private fun JsonObject.matchesId(id: Long): Boolean =
            "method" !in this && ("result" in this || "error" in this) &&
                (this["id"] as? JsonPrimitive)?.contentOrNull?.toLongOrNull() == id

        private fun parseMessages(body: String): List<JsonObject> {
            if (body.trimStart().startsWith("{")) {
                return listOfNotNull(runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull())
            }
            val out = mutableListOf<JsonObject>()
            val data = StringBuilder()
            fun flush() {
                if (data.isNotEmpty()) {
                    runCatching { json.parseToJsonElement(data.toString()) as? JsonObject }.getOrNull()?.let(out::add)
                    data.clear()
                }
            }
            for (line in body.lineSequence()) {
                when {
                    line.isBlank() -> flush()
                    line.startsWith("data:") -> data.append(line.removePrefix("data:").trimStart())
                }
            }
            flush()
            return out
        }

        private suspend fun postRaw(
            url: HttpUrl,
            body: String,
            headers: Map<String, String>,
            timeoutSec: Int,
            http: OkHttpClient,
            session: String? = null,
            protocolVersion: String? = null,
        ): RawResponse {
            val builder = Request.Builder().url(url)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
            if (protocolVersion != null) builder.header("MCP-Protocol-Version", protocolVersion)
            if (session != null) builder.header("MCP-Session-Id", session)
            headers.forEach { (k, v) -> if (!k.equals("Content-Type", true) && !k.equals("Accept", true)) builder.header(k, v) }
            val request = builder.post(body.toRequestBody(JSON_MEDIA)).build()
            val client = http.newBuilder().callTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
                .readTimeout(timeoutSec.toLong(), TimeUnit.SECONDS)
                .followRedirects(false).followSslRedirects(false).build()
            return client.newCall(request).awaitBody(timeoutSec) { response ->
                RawResponse(response.code, response.header("Mcp-Session-Id"), response.body?.string().orEmpty())
            }
        }

        private data class RawResponse(val code: Int, val sessionId: String?, val body: String)
    }
}

private val JSON_MEDIA = "application/json".toMediaType()

/** Wraps an OkHttp async call as a cancellable suspend function; cancelling cancels the underlying call. */
internal suspend fun Call.await(timeoutSec: Int): Response = suspendCancellableCoroutine { continuation ->
    timeout()?.timeout(timeoutSec.toLong(), TimeUnit.SECONDS)
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) continuation.resume(response) else response.close()
        }
    })
}

/** An SSE long-lived connection must not carry a whole-call timeout (it would cut the stream off after a while); wait only for the response headers, and let the protocol layer govern timeouts from then on. */
internal suspend fun Call.awaitStream(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (continuation.isActive) continuation.resume(response) else response.close()
        }
    })
}
