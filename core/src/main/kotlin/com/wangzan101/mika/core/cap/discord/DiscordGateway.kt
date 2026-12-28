package com.wangzan101.mika.core.cap.discord

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Discord Gateway v10 WebSocket session with Heartbeat, Identify, Resume, and MESSAGE_CREATE dispatch
 * (DMs always; server channels only when [runSession] is called with `includeGuilds`).
 */
class DiscordGateway(
    /**The caller provides: NetProxy proxy settings, readTimeout set to 0, with ping (long connection).*/
    private val http: OkHttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    data class ResumeState(
        val sessionId: String? = null,
        val resumeGatewayUrl: String? = null,
        val seq: Int? = null,
    )

    sealed interface Event {
        data class Connected(val resumeState: ResumeState) : Event
        data class Message(val message: DiscordMessage) : Event
    }

    suspend fun runSession(
        gatewayUrl: String,
        rawToken: String,
        resume: ResumeState = ResumeState(),
        includeGuilds: Boolean = false,
        onEvent: suspend (Event) -> Unit,
    ): ResumeState = withContext(Dispatchers.IO) {
        val token = DiscordApi.sanitizeToken(rawToken)
        val seq = AtomicReference<Int?>(resume.seq)
        var sessionId = resume.sessionId
        var resumeUrl = resume.resumeGatewayUrl
        val ackPending = AtomicBoolean(false)
        val frames = Channel<GatewayFrame>(Channel.UNLIMITED)
        val closed = CompletableDeferred<CloseOutcome>()
        val activeWs = AtomicReference<WebSocket?>(null)
        val heartbeatSeq = AtomicInteger(0)

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                activeWs.set(webSocket)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { json.decodeFromString(GatewayFrame.serializer(), text) }.onSuccess {
                    // Record the heartbeat ack as soon as it arrives, without queueing it in the serial queue below: while a message callback is waiting for backfill or downloading images, an ack queued behind it has to wait for it to finish,
                    // and after one heartbeat period it is treated as missed and triggers a disconnect and reconnect
                    if (it.op == OP_HEARTBEAT_ACK) ackPending.set(false) else frames.trySend(it)
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, reason)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                frames.close()
                closed.complete(CloseOutcome(code, reason, null))
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                frames.close(t)
                closed.complete(CloseOutcome(-1, t.message.orEmpty(), t))
            }
        }

        val targetUrl = (resumeUrl?.takeIf { !sessionId.isNullOrBlank() } ?: gatewayUrl).let { base ->
            if (base.contains("v=10")) base else "${base.trimEnd('/')}/?v=10&encoding=json"
        }
        val ws = http.newWebSocket(Request.Builder().url(targetUrl).build(), listener)
        activeWs.set(ws)

        var heartbeatJob: Job? = null
        try {
            val scope = CoroutineScope(currentCoroutineContext())
            for (frame in frames) {
                frame.s?.let { seq.set(it) }
                when (frame.op) {
                    OP_HELLO -> {
                        val interval = (frame.d as? JsonObject)?.get("heartbeat_interval")?.jsonPrimitive?.longOrNull ?: 41_250L
                        heartbeatJob?.cancel()
                        heartbeatJob = scope.launch {
                            delay((interval / 4L).coerceIn(500L, 5_000L))
                            while (isActive) {
                                if (ackPending.getAndSet(true)) {
                                    ws.close(4000, "Heartbeat ACK missed")
                                    break
                                }
                                val beat = buildJsonObject {
                                    put("op", OP_HEARTBEAT)
                                    val s = seq.get()
                                    if (s != null) put("d", s) else put("d", null as String?)
                                }.toString()
                                if (!ws.send(beat)) break
                                heartbeatSeq.incrementAndGet()
                                delay(interval)
                            }
                        }
                        if (!sessionId.isNullOrBlank() && seq.get() != null) {
                            ws.send(buildResumePayload(token, sessionId!!, seq.get()!!))
                        } else {
                            ws.send(buildIdentifyPayload(token, includeGuilds))
                        }
                    }

                    OP_HEARTBEAT -> {
                        val beat = buildJsonObject {
                            put("op", OP_HEARTBEAT)
                            val s = seq.get()
                            if (s != null) put("d", s) else put("d", null as String?)
                        }.toString()
                        ws.send(beat)
                    }

                    OP_RECONNECT -> {
                        ws.close(1012, "Reconnect requested")
                        break
                    }

                    OP_INVALID_SESSION -> {
                        val resumable = (frame.d as? JsonPrimitive)?.booleanOrNull == true
                        if (!resumable) {
                            sessionId = null
                            resumeUrl = null
                            seq.set(null)
                        }
                        delay(1_500L)
                        if (!resumable) {
                            ws.send(buildIdentifyPayload(token, includeGuilds))
                        } else {
                            ws.close(4000, "Invalid resumable session")
                            break
                        }
                    }

                    OP_DISPATCH -> {
                        when (frame.t) {
                            "READY" -> {
                                val obj = frame.d as? JsonObject
                                sessionId = obj?.get("session_id")?.jsonPrimitive?.content
                                resumeUrl = obj?.get("resume_gateway_url")?.jsonPrimitive?.content
                                onEvent(Event.Connected(ResumeState(sessionId, resumeUrl, seq.get())))
                            }

                            "RESUMED" -> {
                                onEvent(Event.Connected(ResumeState(sessionId, resumeUrl, seq.get())))
                            }

                            "MESSAGE_CREATE" -> {
                                val d = frame.d ?: continue
                                val msg = runCatching { json.decodeFromJsonElement(DiscordMessage.serializer(), d) }.getOrNull() ?: continue
                                // When guild messages are not subscribed, only DMs are delivered; when subscribed (guild chat switch on), guild channel messages are delivered too — the channel decides whether to accept based on @ mentions and switches
                                if (!msg.author.bot && (msg.guildId == null || includeGuilds)) {
                                    onEvent(Event.Message(msg))
                                }
                            }
                        }
                    }
                }
            }
            val outcome = if (closed.isCompleted) closed.await() else CloseOutcome(1000, "", null)
            when (outcome.code) {
                4004 -> throw DiscordAuthException("Discord gateway authentication failed (4004)")
            }
            if (outcome.error != null && outcome.error !is CancellationException) {
                throw outcome.error
            }
        } finally {
            heartbeatJob?.cancel()
            activeWs.get()?.close(1000, "Session ended")
        }
        ResumeState(sessionId, resumeUrl, seq.get())
    }

    private fun buildIdentifyPayload(token: String, includeGuilds: Boolean = false): String = buildJsonObject {
        put("op", OP_IDENTIFY)
        put("d", buildJsonObject {
            put("token", token)
            put("intents", if (includeGuilds) GATEWAY_INTENTS or INTENT_GUILD_MESSAGES else GATEWAY_INTENTS)
            put("properties", buildJsonObject {
                put("os", "android")
                put("browser", "mika")
                put("device", "mika")
            })
        })
    }.toString()

    private fun buildResumePayload(token: String, sessionId: String, seq: Int): String = buildJsonObject {
        put("op", OP_RESUME)
        put("d", buildJsonObject {
            put("token", token)
            put("session_id", sessionId)
            put("seq", seq)
        })
    }.toString()

    @Serializable
    private data class GatewayFrame(
        val op: Int,
        val d: JsonElement? = null,
        val s: Int? = null,
        val t: String? = null,
    )

    private data class CloseOutcome(val code: Int, val reason: String, val error: Throwable?)

    companion object {
        private const val OP_DISPATCH = 0
        private const val OP_HEARTBEAT = 1
        private const val OP_IDENTIFY = 2
        private const val OP_RESUME = 6
        private const val OP_RECONNECT = 7
        private const val OP_INVALID_SESSION = 9
        private const val OP_HELLO = 10
        private const val OP_HEARTBEAT_ACK = 11

        /**
         *Just DIRECT_MESSAGES(1 shl 12). The message body in private messages is not restricted by the MESSAGE_CONTENT privileged intent,
         *There is no need for users to go to the developer backend to open it; applying for unopened privileged intents will instead be disconnected by the gateway with 4014。
         */
        const val GATEWAY_INTENTS = 1 shl 12
        const val INTENT_GUILD_MESSAGES = 1 shl 9
    }
}
