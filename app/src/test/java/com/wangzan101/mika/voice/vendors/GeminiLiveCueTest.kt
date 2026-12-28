package com.wangzan101.mika.voice.vendors

import com.wangzan101.mika.calls.RealtimeEvent
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okio.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The "are you still there" line before the call-silence timeout is handed to the session's sendCue. Gemini Live cues go through realtimeInput.text: the model reads it and says it in its own words.
 * The protocol doesn't number text inputs, so replies are matched in order — the turn where the model speaks first after sending and then finishes counts as done.
 */
class GeminiLiveCueTest {
    private class RecordingWebSocket : WebSocket {
        private val request = Request.Builder().url("https://example.test/live").build()
        val sent = CopyOnWriteArrayList<String>()

        override fun request() = request
        override fun queueSize() = 0L
        override fun send(text: String): Boolean = sent.add(text)
        override fun send(bytes: ByteString): Boolean = true
        override fun close(code: Int, reason: String?): Boolean = true
        override fun cancel() = Unit
    }

    private val pcm = Base64.getEncoder().encodeToString(ByteArray(32))

    /** Model speaks: a chunk of audio plus a reply transcription. */
    private fun speech() = """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000",""" +
        """"data":"$pcm"}}]},"outputTranscription":{"text":"Are you still there?"}}}"""
    private val done = """{"serverContent":{"turnComplete":true}}"""
    private val cut = """{"serverContent":{"interrupted":true}}"""

    /** A ready session: someone is consuming events (the channel has only 32 slots, so nobody consuming triggers backpressure); the socket only records frames sent after it became ready. */
    private class Live {
        val session = GeminiLiveSession("gemini-3.8-live", "Kore", "sys", emptyList())
        val socket = RecordingWebSocket()
        val events = CopyOnWriteArrayList<RealtimeEvent>()

        suspend fun open(collector: kotlinx.coroutines.CoroutineScope) {
            val response = Response.Builder().request(socket.request()).protocol(Protocol.HTTP_1_1).code(101).message("").build()
            collector.launch { session.events.collect { events += it } }
            session.listener.onOpen(socket, response)
            session.listener.onMessage(socket, """{"setupComplete":{}}""")
            socket.sent.clear()
        }

        fun hear(frame: String) = session.listener.onMessage(socket, frame)

        /** Text inputs that were sent out (excluding the opening greeting and the like). */
        fun liveTexts(): List<String> = socket.sent
            .map { Json.parseToJsonElement(it).jsonObject }
            .filter { "realtimeInput" in it }
            .map { it["realtimeInput"]!!.jsonObject["text"]!!.jsonPrimitive.content }
    }

    @Test fun cueGoesOutAsLiveTextAndEndsOnceTheReplyCompletes() = runBlocking {
        val live = Live().also { it.open(this) }
        try {
            val ended = mutableListOf<Boolean>()
            assertTrue(live.session.sendCue("Ask if the user is still there.") { ended += it })
            assertEquals(listOf("Ask if the user is still there."), live.liveTexts())
            live.hear(speech())
            assertNull("还在说,没结束", ended.firstOrNull())
            live.hear(done)
            assertEquals(listOf(true), ended)
        } finally {
            live.session.close()
        }
    }

    @Test fun cueSentWhileTheModelSpeaksWaitsForThatReplyToEnd() = runBlocking {
        val live = Live().also { it.open(this) }
        try {
            live.hear(speech()) // what the model is currently saying
            val ended = mutableListOf<Boolean>()
            assertTrue(live.session.sendCue("Ask.") { ended += it })
            live.hear(done) // the current utterance finished: the text input did not interrupt it, and this turn is not a reply to the cue
            assertTrue(ended.isEmpty())
            live.hear(speech())
            live.hear(done)
            assertEquals(listOf(true), ended)
        } finally {
            live.session.close()
        }
    }

    @Test fun replyCutByTheUserEndsTheCueAsNotSpokenOnce() = runBlocking {
        val live = Live().also { it.open(this) }
        try {
            val ended = mutableListOf<Boolean>()
            assertTrue(live.session.sendCue("Ask.") { ended += it })
            live.hear(speech())
            live.hear(cut)
            assertEquals(listOf(false), ended)
            live.hear(done) // the interrupted turn later also emits one turnComplete, and does not reply a second time
            live.hear(speech())
            live.hear(done)
            assertEquals(listOf(false), ended)
        } finally {
            live.session.close()
        }
    }

    @Test fun endingTheCallEndsThePendingCueAsNotSpoken() = runBlocking {
        val live = Live().also { it.open(this) }
        val ended = mutableListOf<Boolean>()
        assertTrue(live.session.sendCue("Ask.") { ended += it })
        live.session.close()
        assertEquals(listOf(false), ended)
    }

    @Test fun cueIsRefusedBeforeTheSessionIsReady() {
        val session = GeminiLiveSession("gemini-3.8-live", "Kore", "sys", emptyList())
        assertFalse(session.sendCue("Ask.") { throw AssertionError("没发出去就不该回") })
        session.close()
    }
}
