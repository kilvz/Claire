package com.wangzan101.mika.core.model

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

/**
 * Server sends periodic SSE comments or empty `data:` events as keep-alive while waiting on upstream: bytes keep arriving, so the socket read timeout never fires.
 * A stream with only keep-alives and no data must end as a network timeout after twice the read timeout; a healthy stream with keep-alives interleaved between data is unaffected.
 */
class HttpSupportStreamStallTest {
    private val servers = mutableListOf<KeepAliveSseServer>()

    @After fun tearDown() { servers.forEach(Closeable::close) }

    private fun server(script: KeepAliveSseServer.Sink.() -> Unit) = KeepAliveSseServer(script).also(servers::add)

    private fun http(readTimeoutMs: Long = READ_TIMEOUT_MS) =
        OkHttpClient.Builder().readTimeout(readTimeoutMs, TimeUnit.MILLISECONDS).build()

    /** One protocol: the adapter, a full reply (the first few items carry text, the rest run to a terminal state; each item is its `data:` line), and the text obtained after reading it all. */
    private class Protocol(
        val name: String,
        val build: (KeepAliveSseServer, OkHttpClient) -> StreamingChatModel,
        val head: List<List<String>>,
        val tail: List<List<String>>,
        val text: String,
    )

    private val caps = Capabilities(toolCalls = true, vision = false, contextTokens = 32_000, reasoning = false)
    private val user = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.User))

    private val protocols = listOf(
        Protocol("Chat Completions", { s, http -> OpenAiCompatModel("${s.baseUrl}/v1", "k", "m", caps, http) },
            listOf(listOf("""{"choices":[{"delta":{"content":"完整"}}]}""")),
            listOf(
                listOf("""{"choices":[{"delta":{},"finish_reason":"stop"}],"usage":{"prompt_tokens":9,"completion_tokens":2}}"""),
                listOf("[DONE]"),
            ), "完整"),
        Protocol("Messages", { s, http -> AnthropicModel(s.baseUrl, "k", "m", caps, http) },
            listOf(
                listOf("""{"type":"message_start","message":{"usage":{"input_tokens":10,"output_tokens":0}}}"""),
                listOf("""{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}"""),
                listOf("""{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"完整"}}"""),
            ),
            listOf(
                listOf("""{"type":"message_delta","delta":{"stop_reason":"end_turn"},"usage":{"output_tokens":3}}"""),
                listOf("""{"type":"message_stop"}"""),
            ), "完整"),
        Protocol("Responses", { s, http -> ResponsesModel(s.baseUrl, BearerToken.fixed("k"), "m", caps, http) },
            listOf(listOf("""{"type":"response.output_text.delta","delta":"完整"}""")),
            listOf(
                listOf("""{"type":"response.completed","response":{"status":"completed","usage":{"input_tokens":12,"output_tokens":4,"input_tokens_details":{"cached_tokens":8}}}}"""),
            ), "完整"),
        Protocol("generateContent", { s, http -> GeminiModel(s.baseUrl, "k", "m", caps, http) },
            listOf(listOf("""{"candidates":[{"content":{"parts":[{"text":"你"}]}}],"usageMetadata":{"promptTokenCount":11,"candidatesTokenCount":1}}""")),
            listOf(
                listOf("""{"candidates":[{"content":{"parts":[{"text":"好"}]},"finishReason":"STOP"}]}"""),
                listOf("""{"usageMetadata":{"promptTokenCount":11,"candidatesTokenCount":4}}"""),
            ), "你好"),
    )

    private fun KeepAliveSseServer.Sink.events(list: List<List<String>>): Boolean =
        list.fold(true) { ok, lines -> ok && event(*lines.toTypedArray()) }

    /** The read loop throws on OkHttp's callback thread, and the exception is copied again when the coroutine resumes (stack recovery); the original hangs off cause, so walk the chain. */
    private fun isReadTimeout(error: Throwable?): Boolean =
        generateSequence(error) { it.cause }.any { it is SocketTimeoutException }

    private fun chain(error: Throwable?): String =
        generateSequence(error) { it.cause }.joinToString(" <- ") { "${it::class.java.name}: ${it.message}" }

    /** Start one server per protocol and run them concurrently. */
    private suspend fun each(
        script: (KeepAliveSseServer.Sink, Protocol) -> Unit,
        check: suspend (Protocol, KeepAliveSseServer, Long) -> Unit,
    ) {
        coroutineScope {
            protocols.map { p ->
                async {
                    val server = server { script(this, p) }
                    val began = System.nanoTime()
                    check(p, server, began)
                }
            }.awaitAll()
        }
    }

    /** Stream with only keep-alive (either right at the start, or after partial output): ends with a network timeout after twice the read timeout, and the client closes the connection. [keepAlive] sends one keep-alive. */
    private suspend fun assertOnlyKeepAliveTimesOut(keepAlive: KeepAliveSseServer.Sink.() -> Boolean) {
        val stalls = listOf(
            "开头只有保活" to { s: KeepAliveSseServer.Sink, _: Protocol -> while (keepAlive(s)) s.pause(50) },
            "输出到一半后只剩保活" to { s: KeepAliveSseServer.Sink, p: Protocol -> s.events(p.head); while (keepAlive(s)) s.pause(50) },
        )
        for ((scenario, script) in stalls) {
            each(script) { p, server, began ->
                val failure = try {
                    withTimeout(OUTER_TIMEOUT_MS) { p.build(server, http()).completeStreaming("s", user, emptyList()) {} }
                    null
                } catch (e: ModelError.Network) {
                    e
                }
                val label = "${p.name}·$scenario"
                assertNotNull("$label: 只有保活的流必须以网络超时结束", failure)
                assertTrue("$label: 要报成读超时,实际是 ${chain(failure)}", isReadTimeout(failure))
                val elapsedMs = (System.nanoTime() - began) / 1_000_000
                assertTrue("$label: 保活行要再等满一个读超时(共 ${2 * READ_TIMEOUT_MS} ms),实际 ${elapsedMs} ms", elapsedMs >= 2 * READ_TIMEOUT_MS)
                server.awaitClientClosed()
            }
        }
    }

    /** A stream with only keep-alive comments. */
    @Test fun keepAliveOnlyStreamTimesOutAtTwiceTheReadTimeout() = runBlocking {
        assertOnlyKeepAliveTimesOut { comment() }
    }

    /**
     * A stream with only empty `data:` events (the framing layer does not emit such events): it carries no content, so it must not let the stall watchdog think data is still arriving,
     * otherwise, when the gateway keeps sending keep-alives and the upstream is stuck, the reply hangs indefinitely.
     */
    @Test fun blankDataKeepAliveOnlyStreamTimesOutAtTwiceTheReadTimeout() = runBlocking {
        assertOnlyKeepAliveTimesOut { blankEvent() && blankEvent(spaced = true) }
    }

    /** Keep-alives interleaved between data, with gaps no longer than the read timeout: reads to completion as usual. */
    private suspend fun assertHealthyWithKeepAliveBetween(keepAlive: KeepAliveSseServer.Sink.() -> Unit) {
        each({ s, p ->
            (p.head + p.tail).forEach { lines ->
                if (!s.event(*lines.toTypedArray())) return@each
                repeat(4) { s.pause(150); s.keepAlive() }
            }
        }) { p, server, _ ->
            val reply = withTimeout(OUTER_TIMEOUT_MS) { p.build(server, http()).completeStreaming("s", user, emptyList()) {} }
            assertEquals(p.name, listOf(Part.Text(p.text)), reply.parts)
            assertEquals(p.name, StopReason.EndTurn, reply.stopReason)
            server.awaitClientClosed()
        }
    }

    /** Keep-alive comments between data: read through as usual. */
    @Test fun commentsBetweenDataLinesDoNotTimeOutAHealthyStream() = runBlocking {
        assertHealthyWithKeepAliveBetween { comment() }
    }

    /** Blank `data:` events between data: read through as usual; blank events are not emitted and do not trigger a stall. */
    @Test fun blankDataKeepAliveBetweenDataLinesDoesNotTimeOutAHealthyStream() = runBlocking {
        assertHealthyWithKeepAliveBetween { blankEvent() }
    }

    /** Client with read timeout 0 (no timeout): keep-alive waits indefinitely, same as before. */
    @Test fun zeroReadTimeoutKeepsWaiting() = runBlocking {
        val p = protocols[0]
        val server = server {
            repeat(30) { comment(); pause(50) }
            events(p.head + p.tail)
        }
        val reply = withTimeout(OUTER_TIMEOUT_MS) {
            p.build(server, http(readTimeoutMs = 0)).completeStreaming("s", user, emptyList()) {}
        }
        assertEquals(listOf(Part.Text(p.text)), reply.parts)
        server.awaitClientClosed()
    }

    /** Control: when the server stays completely silent, the socket read timeout still ends it; this path is unchanged. */
    @Test fun silentStreamStillTimesOutByTheSocketReadTimeout() = runBlocking {
        val p = protocols[0]
        val server = server { }
        val failure = try {
            withTimeout(OUTER_TIMEOUT_MS) { p.build(server, http()).completeStreaming("s", user, emptyList()) {} }
            null
        } catch (e: ModelError.Network) {
            e
        }
        assertNotNull("静默的流必须以网络超时结束", failure)
        assertTrue("要报成读超时,实际是 ${chain(failure)}", isReadTimeout(failure))
    }

    private companion object {
        const val READ_TIMEOUT_MS = 1_000L
        const val OUTER_TIMEOUT_MS = 10_000L
    }
}
