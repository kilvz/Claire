package com.wangzan101.mika.voice.vendors

import com.wangzan101.mika.calls.RealtimeEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okio.ByteString
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * When the server doesn't provide an id for functionCall, the session synthesizes one itself. The synthesized id must be new for each session: a call retry creates a new session,
 * while the safety gate (VoiceCallRequest) identifies replays by callId and doesn't reset across retries — both sessions count from "gemini-tool-1", so the first few dispatches after a retry get rejected as replays.
 */
class GeminiLiveCallIdsTest {
    private class FakeSocket : WebSocket {
        override fun request(): Request = Request.Builder().url("https://example.invalid/").build()
        override fun queueSize(): Long = 0
        override fun send(text: String): Boolean = true
        override fun send(bytes: ByteString): Boolean = true
        override fun close(code: Int, reason: String?): Boolean = true
        override fun cancel() {}
    }

    /** Opens a session, receives one tool call without an id, and returns the callId it got. */
    private suspend fun TestScope.firstFallbackCallId(): String {
        val session = GeminiLiveSession("gemini-3.8-live", "Kore", "sys", emptyList())
        val socket = FakeSocket()
        val received = mutableListOf<RealtimeEvent>()
        val collecting = backgroundScope.launch { session.events.collect { received += it } }
        val opened = Response.Builder().request(socket.request()).protocol(Protocol.HTTP_1_1).code(101).message("").build()
        session.listener.onOpen(socket, opened)
        session.listener.onMessage(socket, """{"setupComplete":{}}""")
        session.listener.onMessage(socket, """{"toolCall":{"functionCalls":[{"name":"desk_read","args":{}}]}}""")
        val call = withTimeout(5_000) {
            while (received.none { it is RealtimeEvent.FunctionCall }) delay(10)
            received.first { it is RealtimeEvent.FunctionCall } as RealtimeEvent.FunctionCall
        }
        session.close()
        collecting.cancel()
        return call.callId
    }

    @Test fun fallbackCallIdsDoNotRepeatAcrossSessions() = runTest {
        assertNotEquals(firstFallbackCallId(), firstFallbackCallId())
    }
}
