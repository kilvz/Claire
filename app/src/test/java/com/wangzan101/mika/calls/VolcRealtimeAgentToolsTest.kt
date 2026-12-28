package com.wangzan101.mika.calls

import com.wangzan101.mika.voice.model.RealtimeProtocol
import com.wangzan101.mika.core.assembly.DeskToolIndex
import com.wangzan101.mika.core.frontdesk.DeskPersona
import com.wangzan101.mika.core.frontdesk.DeskPrompt
import com.wangzan101.mika.core.prompt.PersonaPrompt
import com.wangzan101.mika.core.frontdesk.DeskToolSet
import com.wangzan101.mika.core.frontdesk.DeskTools
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.*
import org.junit.Test

/** Local real WebSocket tests for front desk tool registration; no credentials, provider calls or carrier calls. */
class VolcRealtimeAgentToolsTest {
    @Test fun deskToolsAreTheUserSetAndWordsGetAFullUtterance() {
        assertEquals(DeskTools.specs(DeskToolSet.User).map { it.getValue("name").jsonPrimitive.content }.toSet(), VolcRealtimeProtocol.deskToolNames)
        // Stopping a task also needs the user's original sentence; a long "stop that thing" must not be blocked by the whole-package limit
        for (name in listOf(DeskTools.DISPATCH, DeskTools.ADD, DeskTools.ANSWER, DeskTools.CANCEL)) {
            // The whole-package limit leaves headroom for fields other than the words (title, note) and for JSON escaping
            assertTrue(VolcRealtimeProtocol.maxArgumentCharsFor(name) > VolcRealtimeProtocol.MAX_UTTERANCE_CHARS + 2 * VolcRealtimeProtocol.MAX_FUNCTION_ARGUMENT_CHARS)
        }
        assertEquals(VolcRealtimeProtocol.MAX_FUNCTION_ARGUMENT_CHARS, VolcRealtimeProtocol.maxArgumentCharsFor("send_dtmf"))
    }

    @Test fun disabledAgentToolsSendNoUpdateAndKeepInstructionsUntouched() = runBlocking {
        fixture {
            val session = client.connect(credentials, RealtimeSessionConfig(systemPrompt = "照着说。"))
            val create = nextMessage()
            assertEquals("session.create", create.type)
            val created = create.getValue("session").jsonObject
            assertEquals("照着说。", created.getValue("instructions").jsonPrimitive.content)
            assertFalse(created.containsKey("tools"))
            assertTrue(messages.tryReceive().isFailure)
            finish(session)
        }
    }

    @Test fun enabledAgentToolsRegisterDeskToolsAndWaitForTheAck() = runBlocking {
        fixture(autoAck = false) {
            val connecting = async {
                client.connect(credentials, RealtimeSessionConfig(systemPrompt = "照着说。", agentTools = true))
            }
            val create = nextMessage()
            assertEquals("session.create", create.type)
            val created = create.getValue("session").jsonObject
            val instructions = created.getValue("instructions").jsonPrimitive.content
            // The foreground instructions come first, followed by the opening task board.
            assertTrue(instructions.startsWith(DeskPrompt.user(spoken = true, toolIndex = DeskToolIndex.text)))
            assertTrue(instructions.endsWith("照着说。"))
            assertFalse(created.containsKey("tools"))
            peer().send("""{"type":"session.created","session":{"id":"local"}}""")
            val update = nextMessage()
            assertEquals("session.update", update.type)
            val tools = update.getValue("session").jsonObject.getValue("tools").jsonArray
            assertEquals(JsonArray(DeskTools.specs(DeskToolSet.User)), tools)
            assertFalse(connecting.isCompleted)
            // event_id identifies this server event; it need not echo the request ID.
            peer().send("""{"type":"session.updated","event_id":"server-generated-update-event"}""")
            val session = withTimeout(3_000) { connecting.await() }
            assertTrue(session.sendGreeting("你好"))
            assertEquals("speech_text_buffer.commit", nextMessage().type)
            // A front-desk report takes the same path and reads out the sentence assembled in code verbatim.
            assertTrue(session.sendNotice("订日料那件，办好了"))
            val notice = nextMessage()
            assertEquals("speech_text_buffer.commit", notice.type)
            assertEquals("订日料那件，办好了", notice.getValue("text").jsonPrimitive.content)
            assertFalse(session.sendNotice(""))
            finish(session)
        }
    }

    @Test fun blankPromptStillCarriesTheDeskPrompt() = runBlocking {
        fixture {
            val session = client.connect(credentials, RealtimeSessionConfig(agentTools = true))
            val create = nextMessage()
            assertEquals("session.create", create.type)
            val instructions = create.getValue("session").jsonObject.getValue("instructions").jsonPrimitive.content
            assertEquals(DeskPrompt.user(spoken = true, toolIndex = DeskToolIndex.text), instructions)
            assertEquals("session.update", nextMessage().type)
            finish(session)
        }
    }

    @Test fun phoneAndAgentToolsShareOneCompleteReplacementUpdate() = runBlocking {
        fixture {
            val session = client.connect(
                credentials,
                RealtimeSessionConfig(enablePhoneDtmf = true, agentTools = true),
            )
            assertEquals("session.create", nextMessage().type)
            val update = nextMessage()
            assertEquals("session.update", update.type)
            // tools is a complete replacement on the wire, so one update must carry the whole set.
            val names = update.getValue("session").jsonObject.getValue("tools").jsonArray
                .map { it.jsonObject.getValue("name").jsonPrimitive.content }
            assertEquals(listOf("send_dtmf", DeskTools.ASK_OWNER) + DeskTools.specs(DeskToolSet.User).map { it.getValue("name").jsonPrimitive.content }, names)
            assertTrue(messages.tryReceive().isFailure)
            finish(session)
        }
    }

    @Test fun agentToolsRideOnTheOpenAiProtocol() {
        val config = RealtimeSessionConfig(agentTools = true, protocol = RealtimeProtocol.OpenAiRealtime)
        val session = Json.parseToJsonElement(OpenAiCallProtocol.configure(config))
            .jsonObject.getValue("session").jsonObject
        val names = session.getValue("tools").jsonArray
            .map { it.jsonObject.getValue("name").jsonPrimitive.content }
        assertEquals(DeskTools.specs(DeskToolSet.User).map { it.getValue("name").jsonPrimitive.content }, names)
        // The front-desk instructions must be sent along on entry, otherwise the model won't know it should dispatch tasks
        val instructions = session.getValue("instructions").jsonPrimitive.content
        assertTrue(instructions.contains(DeskPrompt.user(spoken = true, persona = config.deskPersona, toolIndex = DeskToolIndex.text)))
    }

    @Test fun dispatchCallsArriveWithFullLengthWordsAndGetResults() = runBlocking {
        fixture {
            val session = connectAgent()
            val events = Channel<RealtimeEvent>(32)
            val collector = async { session.events.collect { events.send(it) } }
            // Longer than the 256-char DTMF argument cap, well within the 4096-char utterance cap.
            val utterance = "把这段话完整交给任务系统执行" + "，一字不落".repeat(500)
            peer().send(functionFrame(item("call-1", DeskTools.DISPATCH, """{"words":"$utterance","title":"转交"}""")))
            val call = nextEvent(events) as RealtimeEvent.FunctionCall
            assertEquals("call-1", call.callId)
            assertEquals(DeskTools.DISPATCH, call.name)
            assertEquals(utterance, call.arguments.getValue("words").jsonPrimitive.content)
            assertTrue(session.sendToolResult("call-1", buildJsonObject { put("ok", true); put("text", "已转交") }))
            val returned = nextMessage()
            assertEquals("conversation.item.create", returned.type)
            val item = returned.getValue("items").jsonArray.single().jsonObject
            assertEquals("call-1", item.getValue("call_id").jsonPrimitive.content)
            finish(session)
            withTimeout(3_000) { collector.await() }
        }
    }

    @Test fun fullLengthWordsWithTitleAndNoteArriveEvenWhenEscaped() = runBlocking {
        fixture {
            val session = connectAgent()
            val events = Channel<RealtimeEvent>(32)
            val collector = async { session.events.collect { events.send(it) } }
            val words = "订".repeat(VolcRealtimeProtocol.MAX_UTTERANCE_CHARS)
            val title = "题".repeat(VolcRealtimeProtocol.MAX_FUNCTION_ARGUMENT_CHARS)
            val note = "备".repeat(VolcRealtimeProtocol.MAX_FUNCTION_ARGUMENT_CHARS)
            // Some servers escape non-ASCII chars as \uXXXX, six characters per char
            fun escaped(text: String) = text.map { "\\u%04x".format(it.code) }.joinToString("")
            val raw = """{"words":"${escaped(words)}","title":"${escaped(title)}","note":"${escaped(note)}"}"""
            peer().send(functionFrame(item("full", DeskTools.DISPATCH, raw)))
            val call = nextEvent(events) as RealtimeEvent.FunctionCall
            assertEquals(words, call.arguments.getValue("words").jsonPrimitive.content)
            assertEquals(note, call.arguments.getValue("note").jsonPrimitive.content)
            finish(session)
            withTimeout(3_000) { collector.await() }
        }
    }

    private fun audio(type: String, response: String, request: String? = null) = buildJsonObject {
        put("type", type); put("response_id", response)
        request?.let { put("event_id", it) }
    }.toString()

    @Test fun aNoticeEndsSpokenOnlyWhenItsResponseFinishes() = runBlocking {
        fixture {
            val session = connectAgent()
            val events = Channel<RealtimeEvent>(32)
            val collector = async { session.events.collect { events.send(it) } }
            // The previous sentence is still playing: its finishing does not mean this report has finished. Wait until the client sees it start playing before delivering the report; that order holds on slow machines too
            peer().send(audio(VolcRealtimeProtocol.AUDIO_STARTED, "r0"))
            withTimeout(3_000) { while (events.receive() !is RealtimeEvent.AssistantAudioStarted) Unit }
            val ends = Channel<Boolean>(4)
            assertTrue(session.sendNotice("订日料那件,办好了") { ends.trySend(it) })
            val notice = nextMessage()
            assertEquals("speech_text_buffer.commit", notice.type)
            peer().send(audio(VolcRealtimeProtocol.AUDIO_DONE, "r0"))
            peer().send(audio(VolcRealtimeProtocol.AUDIO_STARTED, "r1", notice.getValue("event_id").jsonPrimitive.content))
            delay(200)
            assertTrue("the previous line finished and this one just started, so it is not done yet", ends.isEmpty)
            peer().send(audio(VolcRealtimeProtocol.AUDIO_DONE, "r1"))
            assertEquals(true, withTimeout(3_000) { ends.receive() })
            finish(session)
            withTimeout(3_000) { collector.await() }
        }
    }

    @Test fun aNoticeCutByTheUserOrACancelEndsUnspoken() = runBlocking {
        fixture {
            val session = connectAgent()
            val collector = async { session.events.collect {} }
            val ends = Channel<Boolean>(4)
            assertTrue(session.sendNotice("订日料那件,办好了") { ends.trySend(it) })
            assertEquals("speech_text_buffer.commit", nextMessage().type)
            peer().send(audio(VolcRealtimeProtocol.AUDIO_STARTED, "r1"))
            peer().send("""{"type":"${VolcRealtimeProtocol.USER_STARTED}","item_id":"u1"}""")
            assertEquals(false, withTimeout(3_000) { ends.receive() })
            // A server-side cancel of the reply also counts as not finished
            assertTrue(session.sendNotice("查天气那件,明天晴") { ends.trySend(it) })
            assertEquals("speech_text_buffer.commit", nextMessage().type)
            peer().send(audio(VolcRealtimeProtocol.AUDIO_STARTED, "r2"))
            peer().send(audio(VolcRealtimeProtocol.CANCELED, "r2"))
            assertEquals(false, withTimeout(3_000) { ends.receive() })
            finish(session)
            withTimeout(3_000) { collector.await() }
        }
    }

    @Test fun aNoticeStillPendingWhenTheCallEndsEndsUnspoken() = runBlocking {
        fixture {
            val session = connectAgent()
            val ends = Channel<Boolean>(4)
            assertTrue(session.sendNotice("订日料那件,办好了") { ends.trySend(it) })
            assertEquals("speech_text_buffer.commit", nextMessage().type)
            finish(session)
            assertEquals(false, withTimeout(3_000) { ends.receive() })
        }
    }

    @Test fun oversizedOrMalformedDeskArgumentsAreAnsweredWithErrors() = runBlocking {
        fixture {
            val session = connectAgent()
            val events = Channel<RealtimeEvent>(32)
            val collector = async { session.events.collect { events.send(it) } }
            val cases = listOf(
                item("huge", DeskTools.DISPATCH, """{"words":"${"字".repeat(VolcRealtimeProtocol.maxArgumentCharsFor(DeskTools.DISPATCH))}","title":"x"}"""),
                item("empty", DeskTools.DISPATCH, """{"words":"","title":"x"}"""),
                item("missing", DeskTools.ANSWER, """{"words":"七点"}"""),
                item("extra", DeskTools.DISPATCH, """{"words":"帮我订个闹钟","title":"x","foo":"x"}"""),
                item("number", DeskTools.CANCEL, """{"task_id":1}"""),
                item("old", "mika_request", """{"utterance":"帮我订个闹钟"}"""),
                item("dtmf", "send_dtmf", """{"digits":"1"}"""),
                item("other", "dial_number", """{"number":"123"}"""),
            )
            for (case in cases) peer().send(functionFrame(case))
            val errors = (1..cases.size).map { nextMessage() }
            val contents = errors.flatMap { frame ->
                frame.getValue("items").jsonArray.map {
                    it.jsonObject.getValue("content").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content
                }
            }
            assertTrue(contents.all { it.contains("invalid_arguments") || it.contains("unsupported_tool") })
            assertTrue(contents.any { it.contains("unsupported_tool") })
            assertFalse(events.tryReceive().isSuccess)
            finish(session)
            withTimeout(3_000) { collector.await() }
        }
    }

    @Test fun phoneCallsOnlyLetAskOwnerThroughNotTheUserDeskTools() = runBlocking {
        fixture {
            val session = connectAgent(RealtimeSessionConfig(enablePhoneDtmf = true))
            val events = Channel<RealtimeEvent>(32)
            val collector = async { session.events.collect { events.send(it) } }
            peer().send(functionFrame(item("ask", DeskTools.ASK_OWNER, """{"question":"对方问能不能改到周日"}""")))
            val call = nextEvent(events) as RealtimeEvent.FunctionCall
            assertEquals(DeskTools.ASK_OWNER, call.name)
            assertEquals("对方问能不能改到周日", call.arguments.getValue("question").jsonPrimitive.content)
            // The user's front-desk dispatch tools are not registered during a call; the client answers unsupported_tool itself and does not pass it up
            peer().send(functionFrame(item("dispatch", DeskTools.DISPATCH, """{"words":"帮我订个位","title":"x"}""")))
            assertTrue(nextMessage().toString().contains("unsupported_tool"))
            assertFalse(events.tryReceive().isSuccess)
            // The only text this protocol can hand the model is the read-aloud speech_text_buffer: there is no cue input, so it returns false when it cannot speak and sends nothing
            assertFalse(session.sendCue("[提示] 主人回复：七点"))
            assertFalse(session.sendContext("[提示] 任务已完成"))
            finish(session)
            withTimeout(3_000) { collector.await() }
        }
    }

    @Test fun toolSetupTimeoutIsBoundedAndNeverRetries() = runBlocking {
        fixture(autoAck = true, ackTools = false, timeoutMs = 250) {
            val failure = runCatching { client.connect(credentials, RealtimeSessionConfig(agentTools = true)) }
                .exceptionOrNull()
            assertEquals(RealtimeException.Kind.TIMEOUT, (failure as RealtimeException).kind)
            assertEquals("session.create", nextMessage().type)
            assertEquals("session.update", nextMessage().type)
            assertEquals(1, server.requestCount)
        }
    }

    private val credentials = RealtimeCredentials(apiKey = "local-test-key")
    private val JsonObject.type get() = getValue("type").jsonPrimitive.content

    private fun item(id: String, name: String, arguments: String) = buildJsonObject {
        put("call_id", id); put("name", name); put("arguments", arguments)
    }

    private fun functionFrame(vararg items: JsonObject) = buildJsonObject {
        put("type", VolcRealtimeProtocol.FUNCTION_CALL)
        put("items", JsonArray(items.toList()))
    }.toString()

    private suspend fun nextEvent(events: Channel<RealtimeEvent>) = withTimeout(3_000) { events.receive() }

    private inner class Fixture(val server: MockWebServer, val client: RealtimeDialogueClient, val scope: CoroutineScope) : CoroutineScope by scope {
        val messages = Channel<JsonObject>(32)
        val socket = CompletableDeferred<WebSocket>()
        suspend fun peer() = withTimeout(3_000) { socket.await() }
        suspend fun nextMessage() = withTimeout(3_000) { messages.receive() }
        suspend fun connectAgent(config: RealtimeSessionConfig = RealtimeSessionConfig(agentTools = true)): RealtimeDialogueSession {
            val session = client.connect(credentials, config)
            assertEquals("session.create", nextMessage().type)
            assertEquals("session.update", nextMessage().type)
            return session
        }
        suspend fun finish(session: RealtimeDialogueSession) {
            session.close()
            assertEquals("session.close", nextMessage().type)
            withTimeout(3_000) { session.awaitClosed() }
        }
    }

    private suspend fun fixture(
        autoAck: Boolean = true,
        ackTools: Boolean = true,
        timeoutMs: Long = 3_000,
        block: suspend Fixture.() -> Unit,
    ) = coroutineScope {
        val server = MockWebServer()
        val http = OkHttpClient()
        val fixture = Fixture(server, RealtimeDialogueClient(http, server.url("/realtime").toString(), timeoutMs, 250), this)
        server.enqueue(MockResponse().withWebSocketUpgrade(object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { fixture.socket.complete(webSocket) }
            override fun onMessage(webSocket: WebSocket, text: String) {
                val frame = Json.parseToJsonElement(text).jsonObject
                check(fixture.messages.trySend(frame).isSuccess)
                when (frame.type) {
                    "session.create" -> if (autoAck) webSocket.send("""{"type":"session.created"}""")
                    "session.update" -> if (autoAck && ackTools) webSocket.send("""{"type":"session.updated"}""")
                    "session.close" -> webSocket.send("""{"type":"session.closed"}""")
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(code, null) }
        }))
        try { fixture.block() } finally {
            http.dispatcher.executorService.shutdownNow()
            http.connectionPool.evictAll()
            server.shutdown()
        }
    }

    // Realtime call front-desk instructions also carry the user's chosen persona: the form of address goes in the first sentence, the persona layer follows the front-desk instructions, and the opening task board comes last
    @Test fun realtimeDeskInstructionsCarryThePersona() {
        val layer = PersonaPrompt.layer("温柔", "说话温柔一点。", assistant = "小薇")!!
        val config = RealtimeSessionConfig(systemPrompt = "任务板", agentTools = true, deskPersona = DeskPersona("小薇", layer))
        val session = Json.parseToJsonElement(VolcRealtimeProtocol.create("e1", config)).jsonObject.getValue("session").jsonObject
        val instructions = session.getValue("instructions").jsonPrimitive.content
        assertEquals(DeskPrompt.user(spoken = true, persona = DeskPersona("小薇", layer), toolIndex = DeskToolIndex.text) + "\n\n任务板", instructions)
        assertTrue(instructions.contains(layer))
    }
}
