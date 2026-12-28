package com.wangzan101.mika.core.cap.phone.skydive

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.UUID

/**
 * Wire protocol for ChatGPT Skydive (real-time computer operation): just the message shapes, no networking.
 *
 * One session: the client POSTs a WebRTC offer to `/realtime/sd` ([handshakeBody]) and gets back 201 and an answer; after that video (H.264),
 * audio (Opus) go over media tracks, and everything else is JSON over the ordered data channel `skydive_v1`:
 * - Downlink: `session.created`, `input.accepted`, `computer.commands` (a batch of commands to execute), `computer.safety.*`, `error`, `closed`...
 * - Uplink: `input.text.append` (text commands), `computer.command.results` (a receipt for each finished command).
 * The server only accepts macOS / Windows, so the phone reports as macOS; commands use desktop mouse/keyboard semantics and are mapped to touch by [SkydiveDriver].
 */
object SkydiveProtocol {
    const val URL = "https://chatgpt.com/realtime/sd"
    const val DATA_CHANNEL = "skydive_v1"
    const val USER_AGENT = "Skydive/1.0 (macOS) SkydiveEvents/1"
    /**
     * Version of the official macOS Skydive.app (CFBundleShortVersionString of `ChatGPT.app/Contents/Resources/Skydive.app`).
     * The server gates on it: when too old, plans opened up later (like Plus) get 403 on handshake, identical to "account not permitted".
     * This is the built-in floor; when rejected it asks [CLIENT_VERSION_URL] once for a newer one, so editing only that repo file also reaches people on an old Claire build.
     */
    const val CLIENT_VERSION = "26.1217.1002610"
    /** File in the repo holding the current client version: `{"client_version":"…"}`. */
    const val CLIENT_VERSION_URL = "https://raw.githubusercontent.com/kilvz/Claire/main/docs/skydive-client.json"
    const val DEFAULT_MODEL = "sd-fast"
    const val FAST_MODEL = "sd-ultrafast"

    /**
     * A note sent first on every connection (the user never sees it): the server thinks this is a Mac, and several things on a phone differ from a computer, so without it things stall.
     * Most important: tapping an input field on the virtual screen pops no keyboard and shows no cursor (the keyboard follows the user's main screen), so it can't tell it got focus and won't type.
     */
    private const val PHONE_PRIMER = "Setup note for this session (no action needed now, wait for the user's request): " +
        "the screen you see is an Android phone, not a Mac. Tap things with a single click. " +
        "After you click a text field, just type with computer.text: no on-screen keyboard and no text cursor will appear there, that is normal and the field is focused. " +
        "To send a chat message, click the app's Send button; Enter usually only inserts a new line. " +
        "To go back, click the app's back arrow at the top left or press Escape. To scroll, drag or use the scroll wheel."
    private const val WITH_LAUNCHER = " To open an app, press Cmd+Space, type its name and press Return; Home shows all apps."
    private const val WITHOUT_LAUNCHER = " There is no home screen or app search here: work in the app that is shown."

    /** [PHONE_PRIMER] plus how to open apps on this screen ([launcher]: whether it has its own home page). */
    fun phonePrimer(launcher: Boolean): String = PHONE_PRIMER + if (launcher) WITH_LAUNCHER else WITHOUT_LAUNCHER

    /** Handshake request headers (the few besides token and account). */
    fun headers(clientVersion: String = CLIENT_VERSION) = mapOf(
        "User-Agent" to USER_AGENT,
        "OAI-Client-Version" to clientVersion,
        "X-Skydive-Preview" to "1",
    )

    /** Version from the version file; null if the format is wrong. */
    fun parseClientVersion(body: String): String? =
        runCatching { (JSON.parseToJsonElement(body) as? JsonObject)?.str("client_version") }.getOrNull()?.takeIf { VERSION.matches(it) }

    /** Compares dot-separated numbers segment by segment; true if [a] is newer than [b]. */
    fun isNewer(a: String, b: String): Boolean {
        val x = a.split('.').map { it.toLongOrNull() ?: 0 }
        val y = b.split('.').map { it.toLongOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = (x.getOrNull(i) ?: 0).compareTo(y.getOrNull(i) ?: 0)
            if (d != 0) return d > 0
        }
        return false
    }

    fun handshakeBody(offerSdp: String, model: String = DEFAULT_MODEL, reasoning: String = "low"): JsonObject = buildJsonObject {
        putJsonObject("session") {
            put("type", "skydive")
            put("model", model)
            putJsonObject("computer") {
                put("platform", "macos")
                put("reasoning_effort", reasoning)
                putJsonObject("drawing") { putJsonArray("supported") {} }
                putJsonArray("previews") {}
                putJsonObject("timing") { put("client_action_freshness", 1) }
            }
        }
        putJsonObject("transport") {
            put("type", "webrtc")
            put("sdp", offerSdp)
        }
    }

    /** Response to handshake 201: session id and answer SDP; null if unreadable. */
    fun parseHandshake(body: String): Pair<String, String>? {
        val root = runCatching { JSON.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        val id = ((root["session"] as? JsonObject)?.get("id") as? JsonPrimitive)?.contentOrNull ?: return null
        val sdp = ((root["transport"] as? JsonObject)?.get("sdp") as? JsonPrimitive)?.contentOrNull ?: return null
        return id to sdp
    }

    fun textAppend(text: String): String = buildJsonObject {
        put("type", "input.text.append")
        put("event_id", "event_" + UUID.randomUUID().toString().replace("-", ""))
        put("submission_id", UUID.randomUUID().toString())
        put("text", text)
        put("source", "typed")
    }.toString()

    fun results(results: List<CommandResult>): String = buildJsonObject {
        put("type", "computer.command.results")
        put("event_id", UUID.randomUUID().toString())
        put("results", buildJsonArray {
            results.forEach { r ->
                add(buildJsonObject {
                    put("command_id", r.commandId)
                    put("status", if (r.ok) "succeeded" else "failed")
                    // The server only accepts a millisecond timestamp with a decimal point (timestamp); other forms error
                    put("timestamp", r.timestampMs.toDouble())
                    if (!r.ok) put("code", r.code ?: "failed")
                })
            }
        })
    }.toString()

    /** One downlink message. Unknown types become [ServerEvent.Other] with the raw text kept (logged in the run record to see what else the server sends). */
    fun parse(text: String): ServerEvent {
        val v = runCatching { JSON.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return ServerEvent.Other("", text)
        return when (val type = v.str("type").orEmpty()) {
            "session.created" -> ServerEvent.SessionCreated
            "input.accepted" -> ServerEvent.InputAccepted
            "computer.commands" -> ServerEvent.Commands(readyCommands(v))
            "computer.safety.started" -> ServerEvent.Safety(started = true)
            "computer.safety.finished" -> ServerEvent.Safety(started = false)
            "error" -> (v["error"] as? JsonObject).let { e ->
                ServerEvent.Error(e?.str("code") ?: v.str("code"), e?.str("message") ?: v.str("message"))
            }
            "closed" -> ServerEvent.Closed
            else -> ServerEvent.Other(type, text)
        }
    }

    /** Commands with op=ready in `computer.commands` (op=delta is a streaming preview, not executed). */
    private fun readyCommands(v: JsonObject): List<Pending> {
        val list = (v["updates"] as? JsonArray) ?: return emptyList()
        return list.mapNotNull { e ->
            val u = e as? JsonObject ?: return@mapNotNull null
            val op = u.str("op").orEmpty()
            if (op.isNotEmpty() && op != "ready") return@mapNotNull null
            val id = u.str("command_id") ?: return@mapNotNull null
            val cmd = u["command"] as? JsonObject ?: return@mapNotNull null
            Pending(id, command(cmd))
        }
    }

    fun command(c: JsonObject): Command = when (c.str("type")) {
        "computer.move" -> Command.Move(c.coord("x"), c.coord("y"))
        "computer.click" -> Command.Click(c.coord("x"), c.coord("y"), c.str("button"))
        "computer.double_click" -> Command.Click(c.coord("x"), c.coord("y"), c.str("button"), count = 2)
        "computer.drag" -> Command.Drag(c.coord("x"), c.coord("y"))
        "computer.release" -> Command.Release
        "computer.scroll" -> Command.Scroll(c.coord("dx"), c.coord("dy"), c.coord("x"), c.coord("y"))
        "computer.sleep" -> Command.Sleep((c["ms"] as? JsonPrimitive)?.doubleOrNull?.toLong() ?: 0)
        "computer.press", "computer.key" -> Command.Press(c.key())
        "computer.hotkey" -> Command.Hotkey(c.key())
        "computer.hold" -> Command.Hold(c.key())
        "computer.text", "computer.type" -> Command.Text(c.str("text").orEmpty())
        "computer.stop" -> Command.Stop
        "computer.wait" -> Command.Wait
        "computer.long_press" -> Command.LongPress(c.coord("x"), c.coord("y"), (c["ms"] as? JsonPrimitive)?.longOrNull)
        "computer.back" -> Command.Key("back")
        "computer.home" -> Command.Key("home")
        else -> Command.Unknown(c.str("type").orEmpty())
    }

    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

    /** Which key: named keys go in key ("cmd", "tab"), typeable characters go in character ("a"). */
    private fun JsonObject.key(): String = str("key") ?: str("character") ?: str("name") ?: str("keys").orEmpty()

    /** Three ways to write a coordinate: `{"absolute":n}`, `{"relative":n}`, or a bare number (absolute). */
    private fun JsonObject.coord(key: String): Coord? = when (val e: JsonElement? = this[key]) {
        is JsonPrimitive -> e.doubleOrNull?.let { Coord(it, relative = false) }
        is JsonObject -> (e["absolute"] as? JsonPrimitive)?.doubleOrNull?.let { Coord(it, false) }
            ?: (e["relative"] as? JsonPrimitive)?.doubleOrNull?.let { Coord(it, true) }
        else -> null
    }

    private val JSON = Json { ignoreUnknownKeys = true }
    private val VERSION = Regex("""\d{1,9}(\.\d{1,9}){1,3}""")
}

/** One coordinate component: pixels on the video frame; when [relative], how far to move from the current cursor. */
data class Coord(val value: Double, val relative: Boolean)

/** One command for the server to execute and its id (receipts match by id). */
data class Pending(val id: String, val command: Command)

sealed interface Command {
    data class Move(val x: Coord?, val y: Coord?) : Command
    data class Click(val x: Coord?, val y: Coord?, val button: String?, val count: Int = 1) : Command
    data class Drag(val x: Coord?, val y: Coord?) : Command
    /** Release: both the left mouse button and any held key. */
    data object Release : Command
    /** Hold a key until [Release]; a combo is hold cmd, press a, release. */
    data class Hold(val key: String) : Command
    data class Scroll(val dx: Coord?, val dy: Coord?, val x: Coord?, val y: Coord?) : Command
    data class Sleep(val ms: Long) : Command
    data class Press(val key: String) : Command
    data class Text(val text: String) : Command
    data class LongPress(val x: Coord?, val y: Coord?, val ms: Long?) : Command
    /** Mac system hotkeys, given by name: spotlight has been seen on real devices. */
    data class Hotkey(val name: String) : Command
    /** System keys: back, home. */
    data class Key(val name: String) : Command
    /** The model thinks it's done. */
    data object Stop : Command
    /** Wait for the screen to change; do nothing locally. */
    data object Wait : Command
    data class Unknown(val type: String) : Command
}

data class CommandResult(val commandId: String, val ok: Boolean, val timestampMs: Long, val code: String? = null)

sealed interface ServerEvent {
    data object SessionCreated : ServerEvent
    data object InputAccepted : ServerEvent
    data class Commands(val commands: List<Pending>) : ServerEvent
    data class Safety(val started: Boolean) : ServerEvent
    data class Error(val code: String?, val message: String?) : ServerEvent
    data object Closed : ServerEvent
    data class Other(val type: String, val raw: String) : ServerEvent
}
