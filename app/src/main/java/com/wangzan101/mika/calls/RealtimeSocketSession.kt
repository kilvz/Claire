package com.wangzan101.mika.calls

import com.wangzan101.mika.core.net.NetProxy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

/**
 * Where each provider differs on the connection skeleton. There is only one skeleton; the differences are spelled out here; when extracting the skeleton they were not unified into one value,
 * because there was no way to verify against real services which difference is intentional.
 */
internal data class RealtimeSocketRules(
    /** Once ending (farewell frame sent, or socket closing started), wait at most this long for the peer; disconnect when it expires. */
    val closeTimeoutMs: Long,
    /**
     * Peer closed the connection before the handshake completed: true always counts as a connection failure (even if the close code is 1000);
     * false only looks at the close code, treating 1000 as a normal end.
     */
    val closeDuringHandshakeFails: Boolean,
    /**
     * When the peer initiates a normal close: true makes the session start ending immediately (no more send/receive, watchdog starts);
     * false only replies with a close frame; the session keeps sending and receiving until the socket actually closes, with no watchdog.
     */
    val peerCloseStartsEnding: Boolean,
    /** Upper layer is slow and the event buffer is full: true drops even buffered events and only delivers the failure; false delivers the buffered ones as usual, then the failure. */
    val dropBufferedOnBackpressure: Boolean,
    /** When true, [RealtimeSocketSession.events] may only be collected once; a second collector errors immediately. */
    val singleCollector: Boolean,
)

/**
 * Connection skeleton for a WebSocket realtime session: connection phases, send queue limit, event backpressure, closing and the close watchdog.
 * Each protocol inherits it and only writes the handshake and codec ([onOpened], [onText]), driving the skeleton with [activate], [send], [publish] and a few ending actions.
 *
 * All callbacks and public methods of subclasses run under the same lock (the session object itself); public methods of subclasses must be marked `@Synchronized`.
 */
abstract class RealtimeSocketSession internal constructor(
    private val rules: RealtimeSocketRules,
) : CallRealtimeSession {
    /**
     * CONNECTING waiting for the socket to open → HANDSHAKING protocol handshake → ACTIVE can send and receive →
     * ENDING_SESSION farewell frame sent, waiting for peer confirmation → ENDING_SOCKET closing the socket → ENDED.
     */
    protected enum class Phase { CONNECTING, HANDSHAKING, ACTIVE, ENDING_SESSION, ENDING_SOCKET, ENDED }

    protected var phase = Phase.CONNECTING
        private set
    private var socket: WebSocket? = null
    private var closeWatchdog: Job? = null
    private val ready = CompletableDeferred<Unit>()
    private val closed = CompletableDeferred<Unit>()
    private val output = Channel<RealtimeEvent>(EVENT_BUFFER)
    private val collecting = AtomicBoolean(false)
    /** Buffered events are no longer delivered to the upper layer (we hung up, or dropped per rules on backpressure). */
    @Volatile protected var discardPending = false
        private set
    private var terminal: RealtimeEvent = RealtimeEvent.Closed

    /** Keep the collector responsive; overflowing the buffer ends the session. */
    final override val events: Flow<RealtimeEvent> = flow {
        if (rules.singleCollector) check(collecting.compareAndSet(false, true)) { "Realtime events have one consumer" }
        for (event in output) {
            if (discardPending || !deliverable(event)) continue
            onDeliver(event)
            emit(event)
        }
        emit(terminal)
    }

    internal val listener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) = opened(webSocket)
        override fun onMessage(webSocket: WebSocket, text: String) = received(text)
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = received(bytes)
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = closing(webSocket, code)
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = socketClosed(code)
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            val code = response?.code
            response?.close()
            val kind = when (code) {
                401, 403 -> RealtimeException.Kind.AUTH
                429 -> RealtimeException.Kind.RATE_LIMITED
                null -> RealtimeException.Kind.NETWORK
                else -> RealtimeException.Kind.PROVIDER
            }
            abort(RealtimeException(kind, code?.toLong()))
        }
    }

    // ---- Parts written by subclasses (all called under the lock)

    /** Socket just opened, phase is already HANDSHAKING: send the protocol's first frame (do nothing if there is none). */
    protected abstract fun onOpened()

    /** A text frame was received; only called while the session has not ended. Call [activate] when the handshake completes. */
    protected abstract fun onText(text: String)

    /** A binary frame was received; treated as a bad frame by default. */
    protected open fun onBinary(bytes: ByteString) = invalidFrame()

    /** Asked once more whether the event should still be delivered before handing it to the upper layer (on the collector's thread, not under the lock). */
    protected open fun deliverable(event: RealtimeEvent): Boolean = true

    /** The event is about to be delivered to the upper layer. */
    protected open fun onDeliver(event: RealtimeEvent) {}

    /** The session just ended (phase is already ENDED, socket not yet closed): clean up whatever the subclass has hanging. */
    protected open fun onEnded() {}

    // ---- Connection

    internal suspend fun awaitReady() = ready.await()

    /** Wait until the connection has really finished: the peer confirmed, or the watchdog timed out and disconnected. */
    override suspend fun awaitClosed() = closed.await()

    @Synchronized internal fun attach(webSocket: WebSocket) {
        if (phase == Phase.ENDED) webSocket.cancel() else socket = webSocket
    }

    @Synchronized private fun opened(webSocket: WebSocket) {
        if (phase != Phase.CONNECTING) { webSocket.cancel(); return }
        socket = webSocket
        phase = Phase.HANDSHAKING
        onOpened()
    }

    @Synchronized private fun received(text: String) {
        if (phase == Phase.ENDED) return
        onText(text)
    }

    @Synchronized private fun received(bytes: ByteString) {
        if (phase == Phase.ENDED) return
        onBinary(bytes)
    }

    /** Handshake complete: can send and receive, [awaitReady] returns. */
    protected fun activate() {
        phase = Phase.ACTIVE
        ready.complete(Unit)
    }

    // ---- Sending and events

    /** Send one frame. If the socket's pending queue exceeds the limit it counts as backpressure; if it can't be sent it counts as a disconnect; both end the session and return false. */
    protected fun send(frame: String): Boolean {
        val connection = socket
        if (connection != null && connection.queueSize() + frame.length <= MAX_SEND_QUEUE_BYTES && connection.send(frame)) return true
        val kind = if (connection != null && connection.queueSize() + frame.length > MAX_SEND_QUEUE_BYTES) {
            RealtimeException.Kind.BACKPRESSURE
        } else RealtimeException.Kind.NETWORK
        abort(RealtimeException(kind))
        return false
    }

    /** Hand an event to the upper layer; only while ACTIVE. If the buffer is full (the upper layer is slow), end the session instead of keeping stale audio to play later. */
    protected fun publish(event: RealtimeEvent) {
        if (phase == Phase.ACTIVE && output.trySend(event).isFailure) {
            end(RealtimeException(RealtimeException.Kind.BACKPRESSURE), cancelSocket = true, dropMedia = rules.dropBufferedOnBackpressure)
        }
    }

    /** An unreadable frame during handshake or call: end with a protocol error; ignore in other phases. */
    protected fun invalidFrame() {
        if (phase == Phase.HANDSHAKING || phase == Phase.ACTIVE) abort(RealtimeException(RealtimeException.Kind.PROTOCOL))
    }

    // ---- Teardown

    /** An error occurred: disconnect immediately. Errors after this side already hung up don't count as errors; deliver as a normal end to the upper layer. */
    @Synchronized internal fun abort(error: RealtimeException) {
        end(if (discardPending) null else error, cancelSocket = true)
    }

    /** First step of hanging up on this side: from now on buffered events are no longer delivered to the upper layer. */
    protected fun stopDelivering() {
        discardPending = true
    }

    /** For protocols with a farewell frame: after [farewell] is sent, wait for the peer's ack (the subclass calls [closeSocket] on ack), with the watchdog as fallback. */
    protected fun sayFarewell(farewell: () -> String) {
        phase = Phase.ENDING_SESSION
        if (send(farewell())) armCloseWatchdog()
    }

    /** Do the WebSocket close handshake, with the watchdog as fallback; if the socket can no longer be closed, disconnect and end directly. */
    protected fun closeSocket() {
        phase = Phase.ENDING_SOCKET
        if (socket?.close(1000, null) == true) armCloseWatchdog() else end(null, cancelSocket = true)
    }

    /** Don't wait for the peer: disconnect immediately and end normally. */
    protected fun hangUp() = end(null, cancelSocket = true)

    @Synchronized private fun closing(webSocket: WebSocket, code: Int) {
        if (phase == Phase.ENDED) return
        val handshaking = phase == Phase.CONNECTING || phase == Phase.HANDSHAKING
        if ((rules.closeDuringHandshakeFails && handshaking) || (!discardPending && code != 1000)) {
            abort(RealtimeException(RealtimeException.Kind.NETWORK, code.toLong()))
            return
        }
        if (rules.peerCloseStartsEnding) {
            phase = Phase.ENDING_SOCKET
            armCloseWatchdog()
        }
        webSocket.close(1000, null)
    }

    @Synchronized private fun socketClosed(code: Int) {
        val handshaking = phase == Phase.CONNECTING || phase == Phase.HANDSHAKING
        val expected = phase == Phase.ENDING_SOCKET || phase == Phase.ENDING_SESSION ||
            (code == 1000 && (phase == Phase.ACTIVE || (handshaking && !rules.closeDuringHandshakeFails)))
        end(if (expected) null else RealtimeException(RealtimeException.Kind.NETWORK, code.toLong()))
    }

    private fun armCloseWatchdog() {
        if (closeWatchdog != null) return
        closeWatchdog = background.launch {
            delay(rules.closeTimeoutMs)
            synchronized(this@RealtimeSocketSession) { end(null, cancelSocket = true) }
        }
    }

    private fun end(error: RealtimeException?, cancelSocket: Boolean = false, dropMedia: Boolean = false) {
        if (phase == Phase.ENDED) return
        phase = Phase.ENDED
        closeWatchdog?.cancel()
        onEnded()
        val connection = socket
        socket = null
        if (cancelSocket) connection?.cancel()
        if (dropMedia) discardPending = true
        terminal = error?.let(RealtimeEvent::Failed) ?: RealtimeEvent.Closed
        output.close()
        ready.completeExceptionally(error ?: RealtimeException(RealtimeException.Kind.NETWORK))
        closed.complete(Unit)
    }

    /** Scope for the watchdog and the subclass's scheduled cleanup; not tied to any one call. */
    protected val background: CoroutineScope get() = cleanupScope

    internal companion object {
        private const val EVENT_BUFFER = 32
        private const val MAX_SEND_QUEUE_BYTES = 32 * 1024 // Well below OkHttp's 16 MiB default WebSocket queue.
        private val cleanupScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** Shared connection settings for realtime sessions: 10s connect, ping every 15s; goes through Settings › Network proxy like other provider requests. */
        val defaultHttp: OkHttpClient = NetProxy.shared.client(
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .pingInterval(15, TimeUnit.SECONDS),
        )

        /** One connection per session: don't follow redirects, don't auto-retry on connection failure. */
        fun client(http: OkHttpClient): OkHttpClient = http.newBuilder().followRedirects(false).followSslRedirects(false)
            .retryOnConnectionFailure(false).build()

        /** Open the socket and wait for the handshake to complete; if it doesn't complete within [timeoutMs], errors midway, or is cancelled, tear down the session first and then throw. */
        suspend fun <S : RealtimeSocketSession> open(client: OkHttpClient, request: Request, session: S, timeoutMs: Long): S {
            try {
                session.attach(client.newWebSocket(request, session.listener))
                return withTimeoutOrNull(timeoutMs) { session.awaitReady(); session }
                    ?: throw RealtimeException(RealtimeException.Kind.TIMEOUT)
            } catch (error: CancellationException) {
                session.abort(RealtimeException(RealtimeException.Kind.NETWORK))
                throw error
            } catch (error: Exception) {
                val safe = (error as? RealtimeException) ?: RealtimeException(RealtimeException.Kind.NETWORK)
                session.abort(safe)
                throw safe
            }
        }
    }
}
