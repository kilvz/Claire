package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.assembly.toolDispatcher
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.screen.uistate.ActionResult
import com.wangzan101.mika.core.screen.uistate.ScreenPort
import com.wangzan101.mika.core.screen.uistate.ScreenSnapshot
import com.wangzan101.mika.core.tool.FAILURE_MESSAGES
import com.wangzan101.mika.core.screen.uistate.KeyModifier
import com.wangzan101.mika.core.tool.FakeScreen
import com.wangzan101.mika.core.tool.execute
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.flow.first

class SkydiveTest {
    private fun cmds(vararg c: String) =
        """{"type":"computer.commands","batch_seq":1,"updates":[${c.mapIndexed { i, s -> """{"op":"ready","command_id":"c$i","command":$s}""" }.joinToString(",")}]}"""

    @Test fun parsesReadyCommandsAndSkipsPreviews() {
        val ev = SkydiveProtocol.parse("""{"type":"computer.commands","updates":[
            {"op":"delta","command_id":"p","command":{"type":"computer.text","text":"x"}},
            {"op":"ready","command_id":"a","command":{"type":"computer.move","x":{"absolute":10},"y":{"relative":-5}}},
            {"command_id":"b","command":{"type":"computer.key","name":"enter"}}]}""") as ServerEvent.Commands
        assertEquals(listOf("a", "b"), ev.commands.map { it.id })
        assertEquals(Command.Move(Coord(10.0, false), Coord(-5.0, true)), ev.commands[0].command)
        assertEquals(Command.Press("enter"), ev.commands[1].command)
    }

    @Test fun resultsUseFloatTimestampAndTopLevelCode() {
        val o = Json.parseToJsonElement(SkydiveProtocol.results(listOf(
            CommandResult("a", true, 5), CommandResult("b", false, 6, "x")))).jsonObject
        val r = o["results"]!!.jsonArray
        assertEquals("succeeded", r[0].jsonObject["status"]!!.jsonPrimitive.content)
        assertEquals("5.0", r[0].jsonObject["timestamp"]!!.jsonPrimitive.content)
        assertTrue("code" !in r[0].jsonObject)
        assertEquals("x", r[1].jsonObject["code"]!!.jsonPrimitive.content)
        assertTrue("event_id" in o)
    }

    /** Coordinates are given in frame pixels and converted by screen ratio; drag = a single swipe; scroll moves the finger in the opposite direction. */
    @Test fun driverMapsMouseToTouch() = runBlocking {
        val screen = FakeScreen()
        val d = SkydiveDriver(screen, 540, 1200, 1080, 2400)
        d.execute(Command.Click(Coord(100.0, false), Coord(200.0, false), "left"))
        d.execute(Command.Drag(null, null))
        d.execute(Command.Move(Coord(0.0, true), Coord(-300.0, true)))
        d.execute(Command.Release)
        d.execute(Command.Scroll(null, Coord(100.0, false), Coord(270.0, false), Coord(600.0, false)))
        d.execute(Command.Text("你好"))
        d.execute(Command.Press("cmd+enter"))
        assertEquals(listOf(
            "tapXY 200 400", "swipe 200 400 200 0", "swipe 540 1200 540 1000", "type null null 你好", "key 66",
        ), screen.calls)
    }

    /** When a scroll produces no on-screen displacement (cursor at the frame edge scrolling outward, moving less than one screen pixel), send no action at all and report no scroll in the receipt; never turn into a tap. */
    @Test fun scrollWithNowhereToGoSendsNothing() = runBlocking {
        val screen = FakeScreen()
        val d = SkydiveDriver(screen, 540, 1200, 1080, 2400)
        fun at(v: Double) = Coord(v, false)
        // Scroll(dx, dy, x, y): scroll outward on each of the four edges, plus one scroll of less than a screen pixel
        listOf(
            Command.Scroll(null, at(300.0), at(270.0), at(0.0)),
            Command.Scroll(null, at(-300.0), at(270.0), at(1199.0)),
            Command.Scroll(at(300.0), null, at(0.0), at(600.0)),
            Command.Scroll(at(-300.0), null, at(539.0), at(600.0)),
            Command.Scroll(null, at(0.1), at(270.0), at(600.0)),
        ).forEach { assertEquals(SkydiveDriver.NO_MOVEMENT, d.execute(it)) }
        assertEquals(emptyList<String>(), screen.calls)
    }

    /** Swipe without fling: duration scales with distance, slowing toward the endpoint, hold at the endpoint for HOLD_MS before lifting; at most 32 points per stroke. */
    @Test fun strokesSettleBeforeLift() {
        for (dist in listOf(80, 600, 2000)) {
            val (pts, ms) = SkydiveDriver.settledStroke(listOf(500 to 2000, 500 to 2000 - dist), 120)
            assertTrue(pts.size <= 32)
            assertEquals(500 to 2000 - dist, pts.last())
            val dt = ms.toDouble() / (pts.size - 1)
            val held = pts.takeLastWhile { it == pts.last() }.size - 1
            assertTrue("dist $dist hold ${held * dt}", held * dt >= SkydiveDriver.HOLD_MS - 1)
            // the last segment before the endpoint is slower than the first (fast then slow)
            val first = kotlin.math.abs(pts[1].second - pts[0].second)
            val lastMove = kotlin.math.abs(pts[15].second - pts[14].second)
            assertTrue(lastMove <= first)
        }
        val short = SkydiveDriver.settledStroke(listOf(0 to 0, 0 to 200), 0).second
        val long = SkydiveDriver.settledStroke(listOf(0 to 0, 0 to 1600), 0).second
        assertTrue(long > short)
    }

    /** Cmd+Space (Mac's Spotlight) and the Home key are remapped to this screen's own desktop. */
    @Test fun cmdSpaceMeansSearch() = runBlocking {
        val screen = FakeScreen()
        val shown = mutableListOf<Boolean>()
        val d = SkydiveDriver(screen, 540, 1200, 1080, 2400) { search -> shown += search; ActionResult.Ok() }
        assertEquals(null, d.execute(Command.Press("cmd+space")))
        assertEquals(null, d.execute(Command.Key("home")))
        val hotkey = """{"type":"computer.hotkey","name":"spotlight"}"""
        assertEquals(null, d.execute((SkydiveProtocol.parse(cmds(hotkey)) as ServerEvent.Commands).commands.single().command))
        assertEquals("unsupported_key", d.execute(Command.Hotkey("dictation")))
        assertEquals(listOf(true, false, true), shown)
        // The task's screen has no desktop of its own: honestly report it can't, rather than pressing the Home key that would bring the user's main screen back to the desktop
        assertEquals("no_home_screen", SkydiveDriver(screen, 540, 1200, 1080, 2400).execute(Command.Press("home")))
        // Failures such as desktop search field focus timeout are reported to the model as-is, never silently reported as success
        val failing = SkydiveDriver(screen, 540, 1200, 1080, 2400) { ActionResult.Failed("search_focus_timeout") }
        assertEquals("search_focus_timeout", failing.execute(Command.Press("cmd+space")))
        assertEquals("search_focus_timeout", failing.execute(Command.Hotkey("spotlight")))
        assertTrue(screen.calls.isEmpty())
    }

    /** Shortcuts are handed entirely to the screen, with Cmd treated as Ctrl; if it can't be pressed, fail — never type the characters in as text. */
    @Test fun shortcutsNeverBecomeText() = runBlocking {
        val chords = mutableListOf<Pair<Set<KeyModifier>, Int>>()
        val base = FakeScreen()
        val able = object : ScreenPort by base {
            override suspend fun pressChord(modifiers: Set<KeyModifier>, keyCode: Int): ActionResult {
                chords += modifiers to keyCode; return ActionResult.Ok()
            }
        }
        val d = SkydiveDriver(able, 540, 1200, 1080, 2400)
        for (k in listOf("cmd+a", "ctrl+C", "Command + v", "cmd+shift+z")) assertEquals(null, d.execute(Command.Press(k)))
        val ctrl = setOf(KeyModifier.Control)
        assertEquals(listOf(ctrl to 29, ctrl to 31, ctrl to 50, ctrl + KeyModifier.Shift to 54), chords)
        assertTrue(base.calls.isEmpty())
        assertEquals("key_chord_unsupported", SkydiveDriver(base, 540, 1200, 1080, 2400).execute(Command.Press("cmd+a")))
        assertEquals("unsupported_key", d.execute(Command.Press("cmd+,")))
        assertTrue(base.calls.isEmpty())
        for (k in listOf("a", "shift+a", "+", "-", "cmd+[", " ")) assertEquals(k, null, d.execute(Command.Press(k)))
        assertEquals(listOf("type null null a", "type null null A", "type null null +", "type null null -", "back", "key 62"), base.calls)
    }

    /** As captured on a real device: a chord is three events — hold, press, release — and the character goes in character. */
    @Test fun heldKeysMakeShortcutsUntilReleased() = runBlocking {
        val chords = mutableListOf<Int>()
        val base = FakeScreen()
        val able = object : ScreenPort by base {
            override suspend fun pressChord(modifiers: Set<KeyModifier>, keyCode: Int): ActionResult { chords += keyCode; return ActionResult.Ok() }
        }
        val searches = mutableListOf<Boolean>()
        val d = SkydiveDriver(able, 540, 1200, 1080, 2400) { searches += it; ActionResult.Ok() }
        suspend fun run(vararg c: String) = (SkydiveProtocol.parse(cmds(*c)) as ServerEvent.Commands).commands.map { d.execute(it.command) }
        val cmd = """{"type":"computer.hold","key":"cmd"}"""
        val a = """{"type":"computer.press","character":"a"}"""
        val release = """{"type":"computer.release"}"""
        assertEquals(listOf(null, null, null, null), run(cmd, a, release, a))
        assertEquals(listOf(29), chords)
        assertEquals(listOf("type null null a"), base.calls)
        run(cmd, """{"type":"computer.press","key":"space"}""", release, cmd, """{"type":"computer.press","character":" "}""", release)
        assertEquals(listOf(true, true), searches)
        // Interrupted after hold, release never arrived: the next key press must not become a shortcut
        run(cmd); d.letGo(); run(a)
        assertEquals(listOf(29), chords)
        // Releasing a key is not a swipe; releasing a drag is
        run(cmd, release); assertEquals(false, d.releasedDrag)
        run("""{"type":"computer.drag"}""", """{"type":"computer.move","y":{"relative":-300}}""", release); assertEquals(true, d.releasedDrag)
        // when the newline sent as a character is a carriage return
        base.calls.clear(); run("""{"type":"computer.press","character":"\n"}"""); assertEquals(listOf("key 66"), base.calls)
    }

    @Test fun doubleClickUsesTheScreensOwnDoubleTap() = runBlocking {
        val base = FakeScreen()
        val twice = Command.Click(Coord(10.0, false), Coord(20.0, false), "left", count = 2)
        SkydiveDriver(base, 540, 1200, 1080, 2400).execute(twice)
        assertEquals(listOf("tapXY 20 40", "tapXY 20 40"), base.calls)
        base.calls.clear()
        val able = object : ScreenPort by base {
            override suspend fun doubleTapXY(x: Int, y: Int): ActionResult { base.calls += "double $x $y"; return ActionResult.Ok() }
        }
        SkydiveDriver(able, 540, 1200, 1080, 2400).execute(twice)
        assertEquals(listOf("double 20 40"), base.calls)
    }

    @Test fun clientVersionsCompareByNumber() {
        assertTrue(SkydiveProtocol.isNewer("26.1217.1002610", "26.1212.21740"))
        assertTrue(SkydiveProtocol.isNewer("27.1", "26.1217.1002610"))
        assertTrue(!SkydiveProtocol.isNewer("26.1217", "26.1217.0"))
        assertEquals("26.1301.5", SkydiveProtocol.parseClientVersion("""{"client_version":"26.1301.5","later":1}"""))
        assertEquals(null, SkydiveProtocol.parseClientVersion("""{"client_version":"x\ny"}"""))
        assertEquals(null, SkydiveProtocol.parseClientVersion("<html>"))
        // The copy in the repo must not be older than the built-in one
        val file = generateSequence(java.io.File("").absoluteFile) { it.parentFile }.map { java.io.File(it, "docs/skydive-client.json") }.first { it.exists() }
        val published = SkydiveProtocol.parseClientVersion(file.readText())!!
        assertTrue(!SkydiveProtocol.isNewer(SkydiveProtocol.CLIENT_VERSION, published))
    }

    /** If one address fails, try the next; a version not newer than the current one doesn't count; remember what was found and use it directly next time. */
    @Test fun clientVersionFallsThroughMirrorsAndIsRemembered() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setBody("""{"client_version":"99.1.1"}"""))
        server.enqueue(MockResponse().setBody("""{"client_version":"99.1.1"}"""))
        server.start()
        var saved: String? = "1.0"
        val urls = mutableListOf("/a", "/b").map { server.url(it).toString() }
        val v = SkydiveClientVersions(OkHttpClient(), { urls }, { saved }, { saved = it })
        assertEquals(SkydiveProtocol.CLIENT_VERSION, v.current)
        assertEquals("99.1.1", v.fetch())
        assertEquals("99.1.1", v.current)
        assertEquals(null, v.fetch())
        server.shutdown()
    }

    /** When refused, if asked for a newer version number, switch to it and retry once; if still refused, give up rather than retrying back and forth. */
    @Test fun refusedHandshakeRetriesOnceWithANewerVersion() = runBlocking {
        for (accepted in listOf(true, false)) {
            val server = MockWebServer()
            server.enqueue(MockResponse().setResponseCode(403).setBody("old"))
            server.enqueue(if (accepted) MockResponse().setResponseCode(201).setBody("""{"session":{"id":"s1"},"transport":{"sdp":"answer"}}""")
                else MockResponse().setResponseCode(403).setBody("no access"))
            server.start()
            val link = FakeLink()
            val port = object : SkydivePort {
                override val http = OkHttpClient()
                override suspend fun credentials(fresh: Boolean) = SkydiveCredentials("tok", "acc")
                override suspend fun newerClientVersion() = "99.1.1"
                override suspend fun open(): SkydiveLink = link
            }
            link.messages.send(cmds("""{"type":"computer.stop"}"""))
            val out = SkydiveSession(port, FakeScreen(), url = server.url("/sd").toString()).run("x", 5_000)
            assertEquals(if (accepted) SkydiveEnd.Done else SkydiveEnd.NotEligible, out.end)
            if (!accepted) assertTrue(out.error!!.contains("no access"))
            assertEquals(2, server.requestCount)
            assertEquals(SkydiveProtocol.CLIENT_VERSION, server.takeRequest().getHeader("OAI-Client-Version"))
            assertEquals("99.1.1", server.takeRequest().getHeader("OAI-Client-Version"))
            server.shutdown()
        }
    }

    @Test fun sessionRunsUntilStopAndAcks() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"session":{"id":"s1"},"transport":{"sdp":"answer"}}"""))
        server.start()
        val link = FakeLink()
        val port = object : SkydivePort {
            override val http = OkHttpClient()
            override suspend fun credentials(fresh: Boolean) = SkydiveCredentials("tok", "acc")
            override suspend fun open(): SkydiveLink = link
        }
        link.messages.send(cmds("""{"type":"computer.click","x":10,"y":20}"""))
        link.messages.send(cmds("""{"type":"computer.stop"}"""))
        val out = SkydiveSession(port, FakeScreen(), url = server.url("/realtime/sd").toString()).run("打开设置", 10_000)
        assertEquals(SkydiveEnd.Done, out.end)
        assertEquals(2, out.executed)
        val req = server.takeRequest()
        assertEquals("Bearer tok", req.getHeader("Authorization"))
        assertEquals("acc", req.getHeader("ChatGPT-Account-ID"))
        // The server gates access by client version; omitting or renaming the header is treated as lacking permission
        assertEquals(SkydiveProtocol.CLIENT_VERSION, req.getHeader("OAI-Client-Version"))
        assertTrue(req.body.readUtf8().contains("\"platform\":\"macos\""))
        assertEquals("answer", link.answer.await())
        assertTrue(link.sent[0].contains("input.text.append") && link.sent[0].contains("打开设置"))
        // First state that this is an Android phone: tapping the input field types directly, with no keyboard or text cursor
        assertTrue(link.sent[0].contains("Android phone") && link.sent[0].contains("no text cursor"))
        assertTrue(link.sent[1].contains("computer.command.results"))
        server.shutdown()
    }

    @Test fun forbiddenMeansNotEligible() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(403).setBody("forbidden"))
        server.start()
        val port = object : SkydivePort {
            override val http = OkHttpClient()
            override suspend fun credentials(fresh: Boolean) = SkydiveCredentials("tok", "acc")
            override suspend fun open(): SkydiveLink = FakeLink()
        }
        val out = SkydiveSession(port, FakeScreen(), url = server.url("/sd").toString()).run("x", 5_000)
        assertEquals(SkydiveEnd.NotEligible, out.end)
        server.shutdown()
    }

    /** On first run when no display exists yet, call ensureDisplay before peek/open to get the real screen size and start the stream normally to execute commands. */
    @Test fun sessionEnsuresDisplayBeforeOpeningAndReadsRealSize() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"session":{"id":"s1"},"transport":{"sdp":"answer"}}"""))
        server.start()
        val fake = FakeScreen()
        val order = mutableListOf<String>()
        var displayReady = false
        val screen = object : ScreenPort by fake {
            override suspend fun ensureDisplay(): ActionResult {
                order += "ensureDisplay"
                displayReady = true
                return ActionResult.Ok()
            }
            override suspend fun peek(): ScreenSnapshot {
                order += "peek"
                return ScreenSnapshot("peek", null, emptyList(), if (displayReady) 1080 else 100, if (displayReady) 2400 else 200, hasWindow = displayReady)
            }
        }
        val link = FakeLink()
        val port = object : SkydivePort {
            override val http = OkHttpClient()
            override suspend fun credentials(fresh: Boolean) = SkydiveCredentials("tok", "acc")
            override suspend fun open(): SkydiveLink {
                if (!displayReady) error("phone screen not ready")
                order += "open"
                return link
            }
        }
        link.messages.send(cmds("""{"type":"computer.click","x":10,"y":20}"""))
        link.messages.send(cmds("""{"type":"computer.stop"}"""))
        val out = SkydiveSession(port, screen, url = server.url("/realtime/sd").toString()).run("打开设置", 10_000)
        assertEquals(SkydiveEnd.Done, out.end)
        assertEquals(2, out.executed)
        assertEquals(listOf("ensureDisplay", "peek", "open"), order)
        assertEquals(listOf("tapXY 20 40"), fake.calls)
        server.shutdown()
    }

    /** skydive_operate returns cleanly with phone_unavailable when the display has not been created yet; once available, it creates the display lazily and also supports the normal path where the display already exists. */
    @Test fun skydiveOperateInitializesLazyDisplayAndReturnsPhoneUnavailableCleanly() = runBlocking {
        val fake = FakeScreen()
        var available = false
        var displayReady = false
        var opens = 0
        val screen = object : ScreenPort by fake {
            override suspend fun ensureDisplay(): ActionResult {
                if (!available) return ActionResult.Failed("phone_unavailable", "手机操作助手没在运行")
                displayReady = true
                return ActionResult.Ok()
            }
            override suspend fun peek(): ScreenSnapshot =
                ScreenSnapshot("peek", null, emptyList(), if (displayReady) 1080 else 100, if (displayReady) 2400 else 200, hasWindow = displayReady)
        }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(201).message("Created")
                .body("""{"session":{"id":"s1"},"transport":{"sdp":"answer"}}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val links = ArrayDeque<FakeLink>()
        val port = object : SkydivePort {
            override val http = http
            override suspend fun credentials(fresh: Boolean) = SkydiveCredentials("tok", "acc")
            override suspend fun open(): SkydiveLink {
                if (!displayReady) error("phone screen not ready")
                opens++
                return links.removeFirst()
            }
        }
        val dispatcher = toolDispatcher(screen, skydive = port)
        val call = Part.ToolCall("c1", "skydive_operate", """{"goal":"打开设置"}""")

        // Phone not ready: do not attempt to start the stream; return per existing phone_unavailable semantics
        val unavailable = dispatcher.execute(call)
        assertEquals("false", unavailable.content["ok"]!!.jsonPrimitive.content)
        assertEquals("phone_unavailable", unavailable.content["error"]!!.jsonPrimitive.content)
        val msg = unavailable.content["message"]!!.jsonPrimitive.content
        assertTrue(msg, FAILURE_MESSAGES.getValue("phone_unavailable") in msg && "手机操作助手没在运行" in msg)
        assertEquals(0, opens)
        assertFalse(displayReady)

        // First time no display is available: bring up the virtual display on demand and complete the operation
        available = true
        val first = FakeLink().apply {
            messages.send(cmds("""{"type":"computer.click","x":10,"y":20}"""))
            messages.send(cmds("""{"type":"computer.stop"}"""))
        }
        links += first
        val ok1 = dispatcher.execute(call)
        assertEquals("true", ok1.content["ok"]!!.jsonPrimitive.content)
        assertEquals("done", ok1.content["end"]!!.jsonPrimitive.content)
        assertEquals("2", ok1.content["executed"]!!.jsonPrimitive.content)
        assertTrue(displayReady)
        assertEquals(1, opens)
        assertEquals(listOf("tapXY 20 40"), fake.calls)

        // Regression for the normal path when the screen is already established
        val second = FakeLink().apply { messages.send(cmds("""{"type":"computer.stop"}""")) }
        links += second
        val ok2 = dispatcher.execute(Part.ToolCall("c2", "skydive_operate", """{"goal":"继续操作"}"""))
        assertEquals("true", ok2.content["ok"]!!.jsonPrimitive.content)
        assertEquals("done", ok2.content["end"]!!.jsonPrimitive.content)
        assertEquals(2, opens)
    }

    private class FakeLink : SkydiveLink {
        override val offerSdp = "offer"
        override val videoWidth = 540
        override val videoHeight = 1200
        val answer = CompletableDeferred<String>()
        val sent = mutableListOf<String>()
        override suspend fun accept(answerSdp: String) { answer.complete(answerSdp) }
        override suspend fun awaitOpen(timeoutMs: Long) = true
        override val messages = Channel<String>(Channel.UNLIMITED)
        override fun send(text: String): Boolean { sent += text; return true }
        override fun close() {}
    }
}

class SkydiveLiveTest {
    private class Link : SkydiveLink {
        override val offerSdp = "offer"
        override val videoWidth = 540
        override val videoHeight = 1200
        val sent = mutableListOf<String>()
        override suspend fun accept(answerSdp: String) {}
        override suspend fun awaitOpen(timeoutMs: Long) = true
        override val messages = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        var writable = true
        override fun send(text: String): Boolean { sent += text; return writable }
        override fun close() { messages.close() }
    }

    /** It doesn't necessarily send computer.stop when done: if no new instructions arrive for a while during work, it returns to "waiting for you to speak"; commands it sends after stopping are not executed. */
    @Test fun quietAfterWorkMeansDoneAndStopSkipsCommands() = kotlinx.coroutines.runBlocking {
        val server = okhttp3.mockwebserver.MockWebServer()
        server.enqueue(okhttp3.mockwebserver.MockResponse().setResponseCode(201).setBody("""{"session":{"id":"s"},"transport":{"sdp":"a"}}"""))
        server.start()
        val link = Link()
        val screen = com.wangzan101.mika.core.tool.FakeScreen()
        val port = object : SkydivePort {
            override val http = okhttp3.OkHttpClient()
            override suspend fun credentials(fresh: Boolean) = SkydiveCredentials("t", "a")
            override suspend fun open(): SkydiveLink = link
        }
        val live = SkydiveLive(port, screen, this, url = server.url("/sd").toString(), quietMs = 300)
        try {
            org.junit.Assert.assertTrue(live.start())
            // On connect, first send a phone description (typing directly into the input box, no keyboard or cursor), then the user's words
            org.junit.Assert.assertTrue(link.sent[0].contains("Android phone") && link.sent[0].contains("no text cursor"))
            // Let the receiving coroutine enter idle wait first. It must finish on time even with no server messages, and still receive commands in the next round.
            kotlinx.coroutines.yield()
            live.say("no response")
            kotlinx.coroutines.withTimeout(3000) { live.state.first { it == SkydiveLive.State.Idle(done = true) } }
            live.say("open settings")
            val cmd = """{"type":"computer.commands","updates":[{"op":"ready","command_id":"c1","command":{"type":"computer.click","x":10,"y":20}}]}"""
            link.messages.send(cmd)
            kotlinx.coroutines.withTimeout(3000) { live.state.first { it == SkydiveLive.State.Idle(done = true) } }
            org.junit.Assert.assertEquals(listOf("tapXY 20 40"), screen.calls)
            live.stop()
            link.messages.send(cmd.replace("c1", "c2"))
            kotlinx.coroutines.withTimeout(3000) { while (link.sent.none { """"command_id":"c2"""" in it }) kotlinx.coroutines.delay(20) }
            org.junit.Assert.assertTrue(link.sent.last().contains("stopped_by_user"))
            org.junit.Assert.assertEquals(1, screen.calls.size)
            link.writable = false
            live.say("disconnected")
            assertEquals(SkydiveLive.State.Ended(SkydiveEnd.Closed, "data_channel_not_open"), live.state.value)
        } finally {
            live.close()
            server.shutdown()
        }
    }

    @Test fun turnBoundariesReleaseKeysAndDiscardUnfinishedDrags() = runBlocking {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"session":{"id":"s"},"transport":{"sdp":"a"}}"""))
        server.start()
        val link = Link()
        val screen = FakeScreen()
        val port = object : SkydivePort {
            override val http = OkHttpClient()
            override suspend fun credentials(fresh: Boolean) = SkydiveCredentials("t", "a")
            override suspend fun open(): SkydiveLink = link
        }
        val live = SkydiveLive(port, screen, this, url = server.url("/sd").toString(), quietMs = 100)
        var seq = 0
        suspend fun command(cmd: String) {
            val id = "op_${++seq}"
            link.messages.send("""{"type":"computer.commands","updates":[{"op":"ready","command_id":"$id","command":$cmd}]}""")
            kotlinx.coroutines.withTimeout(3000) { while (id !in link.sent.last()) kotlinx.coroutines.yield() }
        }
        try {
            assertTrue(live.start())
            live.say("start")
            command("""{"type":"computer.hold","key":"shift"}""")
            live.stop()
            live.say("type")
            command("""{"type":"computer.press","key":"a"}""")
            assertEquals(listOf("type null null a"), screen.calls)

            command("""{"type":"computer.drag"}""")
            live.pause()
            live.resume("continue")
            command("""{"type":"computer.release"}""")
            assertEquals(1, screen.calls.size)

            command("""{"type":"computer.hold","key":"shift"}""")
            kotlinx.coroutines.withTimeout(3000) { live.state.first { it == SkydiveLive.State.Idle(done = true) } }
            live.say("again")
            command("""{"type":"computer.press","key":"b"}""")
            assertEquals("type null null b", screen.calls.last())
        } finally {
            live.close()
            server.shutdown()
        }
    }

    /**
     * When fetching the token a refresh is needed; if the refresh hits a failure that is not "must re-login" — such as no network or a 5xx from the token endpoint — treat it as a connection failure (Ended/Failed, with a reason),
     * and the exception must not escape from start() — the realtime control page's connect coroutine has no exception handler, so escaping means a crash (the task path is guarded by ToolDispatcher outside).
     */
    @Test fun tokenRefreshFailureEndsAsFailedInsteadOfEscaping() = runBlocking {
        val port = object : SkydivePort {
            override val http = OkHttpClient()
            override suspend fun credentials(fresh: Boolean): SkydiveCredentials = throw IllegalStateException("token http_500")
            override suspend fun open(): SkydiveLink = throw AssertionError("must not open a session")
        }
        val live = SkydiveLive(port, FakeScreen(), kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default), url = "http://127.0.0.1:1/sd")
        org.junit.Assert.assertFalse(live.start())
        assertEquals(SkydiveLive.State.Ended(SkydiveEnd.Failed, "token http_500"), live.state.value)
    }
}
