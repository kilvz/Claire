package com.wangzan101.mika.core.cap.slack

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class SlackApiTest {

    @Test fun tokenValidationAndManifest() {
        val bot = "xoxb-1234567890-1234567890-abcdefghij"
        val app = "xapp-1-A0123456789-1234567890-abcdefghij"
        assertEquals(bot, SlackApi.sanitizeToken("  \"Bearer $bot\" "))
        assertTrue(SlackApi.isValidBotTokenFormat(bot))
        assertFalse(SlackApi.isValidBotTokenFormat(app))
        assertTrue(SlackApi.isValidAppTokenFormat(app))
        assertFalse(SlackApi.isValidAppTokenFormat(bot))
        assertTrue(SlackApi.appManifestJson().contains("\"socket_mode_enabled\": true"))
        assertTrue(SlackApi.appManifestJson().contains("\"message.im\""))
    }

    /** The manifest requests only the scopes DMs actually need: read DMs, reply, send/receive images; the DM entry point (Messages tab) must be enabled. */
    @Test fun manifestRequestsOnlyDmScopes() {
        val manifest = SlackApi.appManifestJson()
        val scopes = Regex("\"([a-z]+:[a-z.]+)\"").findAll(manifest).map { it.groupValues[1] }.toSet()
        assertEquals(setOf("chat:write", "im:history", "files:read", "files:write"), scopes)
        assertTrue(manifest.contains("\"messages_tab_enabled\": true"))
        assertTrue(manifest.contains("\"messages_tab_read_only_enabled\": false"))
    }

    /** Any "token can no longer be used" error is classified as an auth failure, which the runtime turns into "needs re-binding"; other errors are retried as usual. */
    @Test fun revokedOrInvalidTokensRaiseAuthException() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val api = SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/'))
            for (code in SlackApi.AUTH_ERRORS) {
                server.enqueue(MockResponse().setBody("""{"ok":false,"error":"$code"}"""))
                val e = assertThrows(SlackAuthException::class.java) {
                    kotlinx.coroutines.runBlocking { api.openSocketConnection("xapp-1-A0123456789-1234567890-abcdefghij") }
                }
                assertEquals(code, e.errorCode)
            }
            server.enqueue(MockResponse().setResponseCode(401))
            assertThrows(SlackAuthException::class.java) {
                kotlinx.coroutines.runBlocking { api.authTest("xoxb-1234567890-1234567890-abcdefghij") }
            }
            server.enqueue(MockResponse().setBody("""{"ok":false,"error":"ratelimited"}"""))
            assertThrows(SlackApiException::class.java) {
                kotlinx.coroutines.runBlocking { api.authTest("xoxb-1234567890-1234567890-abcdefghij") }
            }
        } finally {
            server.shutdown()
        }
    }

    /** When Slack sends disconnect (refresh connection), the session ends normally without throwing, and the caller reconnects based on that. */
    @Test fun disconnectEndsSessionNormally() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse().withWebSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send("""{"type":"hello"}""")
                            webSocket.send("""{"type":"disconnect","reason":"refresh_requested"}""")
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            webSocket.close(code, reason)
                        }
                    },
                ),
            )
            val events = mutableListOf<SlackSocket.Event>()
            SlackSocket(OkHttpClient()).runSession(server.url("/").toString().replace("http://", "ws://")) { events += it }
            assertEquals(listOf<SlackSocket.Event>(SlackSocket.Event.Connected), events)
        } finally {
            server.shutdown()
        }
    }

    @Test fun socketLeavesTheEnvelopeUnacknowledgedWhenSavingFails() = runTest {
        val closed = CountDownLatch(1)
        val acks = mutableListOf<String>()
        MockWebServer().use { server ->
            server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send("""{"envelope_id":"env-1","type":"events_api","payload":{"event_id":"Ev1","event":{"type":"message","channel_type":"im","channel":"D1","user":"U1","ts":"100.2","text":"hello"}}}""")
                }

                override fun onMessage(webSocket: WebSocket, text: String) { acks += text }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, reason) }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { closed.countDown() }
            }))
            val failed = runCatching {
                SlackSocket(OkHttpClient()).runSession(server.url("/").toString()) { event ->
                    if (event is SlackSocket.Event.Message) throw IOException("cannot save the event")
                }
            }.exceptionOrNull()

            assertEquals("cannot save the event", failed?.message)
            assertTrue("server received WebSocket close", closed.await(5, TimeUnit.SECONDS))
            assertTrue("failed writes must be retried by Slack: $acks", acks.isEmpty())
        }
    }

    @Test fun authTestAndPostMessageWithRetry() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"ok":true,"team":"Acme","user":"mika","team_id":"T1","user_id":"U_BOT"}"""))
            server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "1"))
            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"123.456"}"""))

            val api = SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/'))
            val id = api.authTest("xoxb-1234567890-1234567890-abcdefghij")
            assertEquals("U_BOT", id.userId)
            assertEquals("T1", id.teamId)

            val ts = api.postMessage("xoxb-1234567890-1234567890-abcdefghij", "D1", "hello", threadTs = "111.222")
            assertEquals("123.456", ts)
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    /** When a long reply is split into several parts, each part stays in the same thread, and the returned ts is still that of the first part. */
    @Test fun longReplyKeepsEveryPartInTheThread() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"1.1"}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"1.2"}"""))
            val api = SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/'))
            val text = "a".repeat(3900) + "\n\n" + "b".repeat(100)
            val ts = api.postMessage("xoxb-1234567890-1234567890-abcdefghij", "C1", text, threadTs = "111.222")
            assertEquals("1.1", ts)
            assertEquals(2, server.requestCount)
            repeat(2) {
                val body = server.takeRequest().body.readUtf8()
                assertTrue(body, body.contains("\"thread_ts\":\"111.222\""))
            }
        } finally {
            server.shutdown()
        }
    }

    @Test fun deleteMessageCallsChatDelete() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"ok":true}"""))
            val api = SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/'))
            api.deleteMessage("xoxb-1234567890-1234567890-abcdefghij", "D1", "123.456")
            val req = server.takeRequest()
            assertEquals("/api/chat.delete", req.path)
            assertTrue(req.body.readUtf8().contains("\"ts\":\"123.456\""))
        } finally {
            server.shutdown()
        }
    }

    @Test fun socketModeAcknowledgesEnvelopeAndFiltersDmOnly() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val acks = mutableListOf<String>()
            server.enqueue(
                MockResponse().withWebSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send("""{"type":"hello"}""")
                            // Channel message should be ignored
                            webSocket.send("""{"envelope_id":"env-1","type":"events_api","payload":{"team_id":"T1","event_id":"Ev1","event":{"type":"message","channel_type":"channel","channel":"C1","user":"U1","text":"hi"}}}""")
                            // Valid DM message
                            webSocket.send("""{"envelope_id":"env-2","type":"events_api","payload":{"team_id":"T1","event_id":"Ev2","event":{"type":"message","channel_type":"im","channel":"D1","user":"U1","text":"hello mika","ts":"100.2"}}}""")
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            acks += text
                            if (acks.size >= 2) webSocket.close(1000, "done")
                        }
                    },
                ),
            )
            val socket = SlackSocket(OkHttpClient())
            val events = mutableListOf<SlackSocket.Event>()
            val wsUrl = server.url("/").toString().replace("http://", "ws://")
            socket.runSession(wsUrl) { events += it }

            assertEquals(2, acks.size)
            assertTrue(acks[0].contains("env-1"))
            assertTrue(acks[1].contains("env-2"))
            val msgs = events.filterIsInstance<SlackSocket.Event.Message>()
            assertEquals(1, msgs.size)
            assertEquals("Ev2", msgs.single().message.eventId)
            assertEquals("hello mika", msgs.single().message.text)
        } finally {
            server.shutdown()
        }
    }

    /** The history API preserves the message column metadata of existing replies; the replies API paginates across pages by next_cursor (including falling back from newest to oldest page order), excludes the parent message and expired items, and dedupes and sorts by ts. */
    @Test fun historyAfterWithThreadsAndRepliesAfterPaginateWithCursorAndExcludeParent() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val api = SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/'))
            val bot = "xoxb-1234567890-1234567890-abcdefghij"
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"top","ts":"102.0"},
                {"type":"message","user":"U_BOT","bot_id":"B1","text":"Which one?","ts":"101.0","thread_ts":"101.0","reply_count":3,"latest_reply":"105.0"}
            ]}"""))
            val batch = api.historyAfterWithThreads(bot, "D1", "100.0")
            assertEquals(listOf("top"), batch.messages.map { it.text })
            assertEquals(mapOf("101.0" to "105.0"), batch.activeThreads)
            assertEquals(setOf("102.0", "101.0"), batch.inspectedParentTs)
            assertEquals("/api/conversations.history?channel=D1&oldest=100.0&limit=100", server.takeRequest().path)

            // Page 1 returns newer replies and provides next_cursor; page 2 falls back to older replies (including the parent message, old replies <= oldest, and duplicate ts); page 3 repeats the cursor and stops
            server.enqueue(MockResponse().setBody("""{"ok":true,"has_more":true,"response_metadata":{"next_cursor":"cur-2="},"messages":[
                {"type":"message","user":"U_BOT","bot_id":"B1","text":"Which one?","ts":"101.0","thread_ts":"101.0"},
                {"type":"message","user":"U_OWNER","text":"later reply","ts":"105.0","thread_ts":"101.0"},
                {"type":"message","user":"U_BOT","bot_id":"B1","text":"noted","ts":"104.0","thread_ts":"101.0"}
            ]}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true,"has_more":true,"response_metadata":{"next_cursor":"cur-2="},"messages":[
                {"type":"message","user":"U_BOT","bot_id":"B1","text":"Which one?","ts":"101.0","thread_ts":"101.0"},
                {"type":"message","user":"U_OWNER","text":"too old","ts":"101.5","thread_ts":"101.0"},
                {"type":"message","user":"U_OWNER","text":"earlier reply","ts":"102.5"},
                {"type":"message","user":"U_OWNER","text":"later reply dup","ts":"105.0","thread_ts":"101.0"}
            ]}"""))
            val replies = api.repliesAfter(bot, "D1", "101.0", "101.5", limit = 2)
            assertEquals(listOf("earlier reply", "later reply"), replies.map { it.text })
            assertEquals(listOf("101.0", "101.0"), replies.map { it.threadTs })
            assertEquals("/api/conversations.replies?channel=D1&ts=101.0&oldest=101.5&limit=2", server.takeRequest().path)
            assertEquals(
                "/api/conversations.replies?channel=D1&ts=101.0&oldest=101.5&limit=2&cursor=cur-2%3D",
                server.takeRequest().path,
            )
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }
}
