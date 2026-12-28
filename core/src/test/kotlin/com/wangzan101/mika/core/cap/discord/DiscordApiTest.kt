package com.wangzan101.mika.core.cap.discord

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscordApiTest {

    private val sampleToken = listOf(
        "testtoken_1234567890123456",
        "AbCdEf",
        "testsecret_12345678901234567890",
    ).joinToString(".")

    @Test fun tokenSanitizeAndValidation() {
        assertEquals(sampleToken, DiscordApi.sanitizeToken("  \"Bot $sampleToken\"  "))
        assertTrue(DiscordApi.isValidTokenFormat("Bot $sampleToken"))
        assertFalse(DiscordApi.isValidTokenFormat("not-a-valid-token"))
        assertFalse(DiscordApi.isValidTokenFormat("short.seg.tiny"))
    }

    @Test fun verifyBotAndSendMessageWithRateLimitRetry() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"id":"111","username":"mika_bot","global_name":"Claire","bot":true}"""))
            server.enqueue(MockResponse().setBody("""{"id":"222","name":"Claire App","flags":524288}"""))
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"retry_after":0.05}"""))
            server.enqueue(MockResponse().setBody("""{"id":"msg1"}"""))

            val api = DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/'))
            val identity = api.verifyBot("Bot $sampleToken")
            assertEquals("111", identity.user.id)
            assertEquals("222", identity.application.id)

            api.sendMessage(sampleToken, "chan1", "Hello", replyToMessageId = "prev")
            assertEquals(4, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test(expected = DiscordAuthException::class)
    fun unauthorizedThrowsDiscordAuthException() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"message":"401: Unauthorized"}"""))
            val api = DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/'))
            api.getCurrentUser("bad")
        } finally {
            server.shutdown()
        }
    }

    @Test fun gatewayDispatchesReadyAndDmMessagesOnly() = runTest {
        val server = MockWebServer()
        server.start()
        var identify = ""
        try {
            server.enqueue(
                MockResponse().withWebSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send("""{"op":10,"d":{"heartbeat_interval":60000}}""")
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            if (text.contains("\"op\":2")) {
                                identify = text
                                webSocket.send("""{"op":0,"s":1,"t":"READY","d":{"session_id":"sess1","resume_gateway_url":"${server.url("/")}"}}""")
                                // Guild message should be ignored by DM filter
                                webSocket.send("""{"op":0,"s":2,"t":"MESSAGE_CREATE","d":{"id":"m_guild","channel_id":"c1","guild_id":"g1","author":{"id":"u1","username":"alice"},"content":"guild"}}""")
                                // Bot DM should be ignored
                                webSocket.send("""{"op":0,"s":3,"t":"MESSAGE_CREATE","d":{"id":"m_bot","channel_id":"c1","author":{"id":"b1","username":"bot","bot":true},"content":"bot"}}""")
                                // Valid user DM
                                webSocket.send("""{"op":0,"s":4,"t":"MESSAGE_CREATE","d":{"id":"m_dm","channel_id":"dm1","author":{"id":"u1","username":"alice"},"content":"hello mika"}}""")
                                webSocket.close(1000, "done")
                            }
                        }
                    },
                ),
            )
            val gateway = DiscordGateway(OkHttpClient())
            val events = mutableListOf<DiscordGateway.Event>()
            val wsUrl = server.url("/").toString().replace("http://", "ws://")
            gateway.runSession(wsUrl, "token") { events += it }

            assertEquals(1, events.filterIsInstance<DiscordGateway.Event.Connected>().size)
            val msgs = events.filterIsInstance<DiscordGateway.Event.Message>()
            assertEquals(1, msgs.size)
            assertEquals("m_dm", msgs.single().message.id)
            assertEquals("hello mika", msgs.single().message.content)
            // DM content doesn't need the privileged MESSAGE_CONTENT intent: only request DIRECT_MESSAGES, so users don't have to enable it in the developer portal
            assertTrue(identify, identify.contains("\"intents\":4096"))
        } finally {
            server.shutdown()
        }
    }

    /** Heartbeat ACKs still count while the event callback is waiting for catch-up or downloading images: an ACK queued behind the callback isn't treated as missed and doesn't cause a disconnect. */
    @Test fun heartbeatAckCountsWhileTheEventCallbackIsBusy() = runTest {
        val server = MockWebServer()
        server.start()
        val beats = java.util.concurrent.atomic.AtomicInteger()
        var closeCode = 0
        try {
            server.enqueue(
                MockResponse().withWebSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send("""{"op":10,"d":{"heartbeat_interval":300}}""")
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            if (text.contains("\"op\":2")) {
                                webSocket.send("""{"op":0,"s":1,"t":"READY","d":{"session_id":"sess1","resume_gateway_url":"${server.url("/")}"}}""")
                            } else if (text.contains("\"op\":1")) {
                                webSocket.send("""{"op":11}""")
                                if (beats.incrementAndGet() == 4) webSocket.close(1000, "done")
                            }
                        }

                        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                            closeCode = code
                            webSocket.close(code, reason)
                        }
                    },
                ),
            )
            val wsUrl = server.url("/").toString().replace("http://", "ws://")
            DiscordGateway(OkHttpClient()).runSession(wsUrl, "token") {
                // The callback occupies the serial queue, spanning several heartbeat cycles
                if (it is DiscordGateway.Event.Connected) Thread.sleep(1_500)
            }
            assertTrue("heartbeats: ${beats.get()}", beats.get() >= 4)
            assertTrue("closed with $closeCode", closeCode != 4000)
        } finally {
            server.shutdown()
        }
    }

    /**
     * When guild messages are subscribed (guild-chat toggle on), messages in guild channels must also be handed to the caller: the channel layer then strips the @ mention and decides whether to accept based on the toggle.
     * The gateway itself only blocks messages sent by bot accounts.
     */
    @Test fun gatewayPassesGuildMessagesWhenSubscribed() = runTest {
        val server = MockWebServer()
        server.start()
        var identify = ""
        try {
            server.enqueue(
                MockResponse().withWebSocketUpgrade(
                    object : WebSocketListener() {
                        override fun onOpen(webSocket: WebSocket, response: Response) {
                            webSocket.send("""{"op":10,"d":{"heartbeat_interval":60000}}""")
                        }

                        override fun onMessage(webSocket: WebSocket, text: String) {
                            if (text.contains("\"op\":2")) {
                                identify = text
                                webSocket.send("""{"op":0,"s":1,"t":"READY","d":{"session_id":"sess1","resume_gateway_url":"${server.url("/")}"}}""")
                                // Message in a guild channel that @-mentions the bot
                                webSocket.send("""{"op":0,"s":2,"t":"MESSAGE_CREATE","d":{"id":"m_guild","channel_id":"c1","guild_id":"g1","author":{"id":"u1","username":"alice"},"content":"<@bot1> check battery"}}""")
                                // The bot's own message in the channel; not delivered
                                webSocket.send("""{"op":0,"s":3,"t":"MESSAGE_CREATE","d":{"id":"m_bot","channel_id":"c1","guild_id":"g1","author":{"id":"bot1","username":"bot","bot":true},"content":"done"}}""")
                                // DMs work as before
                                webSocket.send("""{"op":0,"s":4,"t":"MESSAGE_CREATE","d":{"id":"m_dm","channel_id":"dm1","author":{"id":"u1","username":"alice"},"content":"hello mika"}}""")
                                webSocket.close(1000, "done")
                            }
                        }
                    },
                ),
            )
            val gateway = DiscordGateway(OkHttpClient())
            val events = mutableListOf<DiscordGateway.Event>()
            val wsUrl = server.url("/").toString().replace("http://", "ws://")
            gateway.runSession(wsUrl, "token", includeGuilds = true) { events += it }

            val msgs = events.filterIsInstance<DiscordGateway.Event.Message>()
            assertEquals(listOf("m_guild", "m_dm"), msgs.map { it.message.id })
            // Request guild messages (1 shl 9) and direct messages (1 shl 12) together
            assertTrue(identify, identify.contains("\"intents\":4608"))
        } finally {
            server.shutdown()
        }
    }

    @Test fun sendMessageReturnsIdAndDeleteMessageDeletes() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"id":"msg-901","channel_id":"c1","content":"Claire is thinking…"}"""))
            server.enqueue(MockResponse().setResponseCode(204))

            val api = DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/'))
            assertEquals("msg-901", api.sendMessage("Bot token", "c1", "Claire is thinking…"))

            api.deleteMessage("Bot token", "c1", "msg-901")
            server.takeRequest()
            val req = server.takeRequest()
            assertEquals("DELETE", req.method)
            assertEquals("/api/v10/channels/c1/messages/msg-901", req.path)
        } finally {
            server.shutdown()
        }
    }

    /** When a long reply is split into several parts, each part references the same message: only the first part carries the reference, and the later parts are ordinary channel messages. */
    @Test fun longReplyReferencesTheSameMessageFromEveryPart() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"id":"msg-1"}"""))
            server.enqueue(MockResponse().setBody("""{"id":"msg-2"}"""))
            val api = DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/'))

            val first = api.sendMessage("Bot token", "c1", "a".repeat(2000) + "\n\n" + "b".repeat(100), replyToMessageId = "m-mention")

            assertEquals("msg-1", first)
            assertEquals(2, server.requestCount)
            repeat(2) {
                val body = server.takeRequest().body.readUtf8()
                assertTrue(body, body.contains("\"message_reference\":{\"message_id\":\"m-mention\""))
            }
        } finally {
            server.shutdown()
        }
    }

    /** A long reply without a reference stays a plain message as before. */
    @Test fun longReplyWithoutAReferenceStaysPlain() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setBody("""{"id":"msg-1"}"""))
            server.enqueue(MockResponse().setBody("""{"id":"msg-2"}"""))
            val api = DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/'))

            assertEquals("msg-1", api.sendMessage("Bot token", "c1", "a".repeat(2000) + "\n\n" + "b".repeat(100)))

            assertEquals(2, server.requestCount)
            repeat(2) {
                val body = server.takeRequest().body.readUtf8()
                assertFalse(body, body.contains("message_reference"))
            }
        } finally {
            server.shutdown()
        }
    }
}
