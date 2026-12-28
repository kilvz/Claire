package com.wangzan101.mika.core.remote

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.Writer
import java.net.InetAddress
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Remote connection for "Use Tailscale": the child process [binary] (libmikats.so built from companions/tailscale) uses the user's own Tailscale account
 * to get a public https address (Funnel) and forwards every request to the entry point listening only on local loopback here, which then hands it to [handler] — the same as requests coming through the self-hosted gateway
 * go through the same authentication gate. The child process does not recognise Claire and so rejects its requests: every request carries the [secret] given at startup (anything else is 403).
 *
 * Process events (login needed, Funnel needed, ready) become [state]; if the process exits unexpectedly it is restarted after a while, and the login state stays in [stateDir] and is not lost.
 * [network] is the current network JSON (interfaces, default interface, DNS); Android does not let the child process read it itself, so the app supplies it and supplies it again when the network changes.
 */
class TailscaleNode(
    private val binary: File,
    private val stateDir: File,
    private val scope: CoroutineScope,
    private val handler: (HttpRequest) -> HttpResponse,
    private val onError: (Throwable) -> Unit = {},
    private val hostname: String = "mika",
) {
    sealed interface State {
        data object Off : State
        data object Starting : State
        /** Waiting for the user to log in to Tailscale in the browser. */
        data class Login(val url: String) : State
        /** Logged in; waiting for the user to enable Funnel on the Tailscale web page ([url] is that page; empty if unavailable). */
        data class Funnel(val url: String, val user: String) : State
        /** [url] is the public address (https://<name>.<tailnet>.ts.net, without a trailing slash). */
        data class Ready(val url: String, val user: String) : State
        /** The process reported an error or exited unexpectedly; retrying. */
        data class Failed(val message: String) : State
    }

    @Serializable private data class Event(val state: String, val url: String = "", val user: String = "", val message: String = "")

    private val mutable = MutableStateFlow<State>(State.Off)
    val state: StateFlow<State> = mutable.asStateFlow()

    private val secret = ByteArray(32).also(SecureRandom()::nextBytes).let { Base64.getUrlEncoder().withoutPadding().encodeToString(it) }
    private var ingress: MiniHttpServer? = null
    private var process: Process? = null
    private var stdin: Writer? = null
    private var job: Job? = null
    @Volatile private var network = "{}"

    /** Starts the child process (does nothing if it is already running). */
    @Synchronized fun start(network: String) {
        this.network = network
        if (job?.isActive == true) return
        val server = ingress ?: MiniHttpServer(InetSocketAddress(LOOPBACK, 0), ::ingress,
            accept = { _, remote -> remote.isLoopbackAddress }, onError = onError).also { it.start(); ingress = it }
        mutable.value = State.Starting
        job = scope.launch {
            var backoff = 2_000L
            while (true) {
                val started = System.currentTimeMillis()
                val code = try { runOnce(server.port) } catch (e: Exception) {
                    // Cannot start (binary missing, no execute permission): treat as a failure as usual and retry after a while
                    onError(e); mutable.value = State.Failed(e.message ?: e::class.simpleName.orEmpty()); -1
                }
                if (code == null) return@launch // Stopped normally or logged out
                if (mutable.value !is State.Failed) mutable.value = State.Failed("exit $code")
                if (System.currentTimeMillis() - started > 60_000) backoff = 2_000L
                delay(backoff)
                backoff = (backoff * 2).coerceAtMost(60_000)
            }
        }
    }

    /** Runs the child process once until it exits; returns null if we were the ones who stopped it. */
    private fun runOnce(port: Int): Int? {
        stateDir.mkdirs()
        val p = synchronized(this) {
            if (job == null) return null
            ProcessBuilder(binary.absolutePath).apply {
                environment().putAll(mapOf("MIKA_TS_DIR" to stateDir.absolutePath, "MIKA_TS_UPSTREAM" to "127.0.0.1:$port",
                    "MIKA_TS_SECRET" to secret, "MIKA_TS_HOSTNAME" to hostname, "HOME" to stateDir.absolutePath))
                // Keep the latest copy of the child process's own log (login, Funnel, certificates) for troubleshooting; Android has no Redirect.DISCARD
                redirectError(ProcessBuilder.Redirect.to(File(stateDir.parentFile, "tailscale.log")))
            }.start().also { proc ->
                process = proc
                stdin = proc.outputStream.bufferedWriter()
                // The child process may exit right after starting (bad config, program error), in which case the pipe may already be broken:
                // Writing the first network line must not crash this round, otherwise we cannot read the real error it printed before exiting,
                // and the state would become Broken pipe instead of the message it reported.
                send("{\"net\":$network}")
            }
        }
        var loggedOut = false
        try {
            p.inputStream.bufferedReader().forEachLine { line ->
                val e = runCatching { json.decodeFromString<Event>(line) }.getOrNull() ?: return@forEachLine
                mutable.value = when (e.state) {
                    "login" -> State.Login(e.url)
                    "funnel" -> State.Funnel(e.url, e.user)
                    "ready" -> State.Ready(e.url.removeSuffix("/"), e.user)
                    "loggedOut" -> { loggedOut = true; State.Off }
                    else -> State.Failed(e.message)
                }
            }
        } catch (e: Exception) { onError(e) }
        val code = runCatching { p.waitFor() }.getOrDefault(-1)
        synchronized(this) {
            val stopped = job == null || process !== p
            if (process === p) { process = null; stdin = null }
            return if (stopped || loggedOut) null else code
        }
    }

    /** Network changed: hand the new network to the child process so it re-reads the interfaces and rebinds connections. */
    @Synchronized fun networkChanged(network: String) {
        this.network = network
        send("{\"net\":$network}")
    }

    /** Stops (login state is kept and reused next time). */
    fun stop() {
        val p = synchronized(this) {
            job?.cancel(); job = null
            ingress?.stop(); ingress = null
            process.also { process = null; stdin = null }
        }
        p?.let(::kill)
        mutable.value = State.Off
    }

    /** Logs out of Tailscale: has the child process deregister this device from the account (does not wait long if unreachable), then deletes the local login state. */
    fun logout() {
        val p = synchronized(this) {
            val p = process
            if (p != null) { job?.cancel(); job = null; send("{\"logout\":true}") }
            p
        }
        if (p != null && !p.waitFor(20, TimeUnit.SECONDS)) kill(p)
        stop()
        stateDir.deleteRecursively()
    }

    private fun send(line: String) {
        val out = stdin ?: return
        runCatching { out.write(line); out.write("\n"); out.flush() }
            .onFailure { runCatching { out.close() } }
    }

    private fun kill(p: Process) {
        // Closing stdin makes it exit on its own; if not, force kill
        runCatching { p.outputStream.close() }
        if (!p.waitFor(3, TimeUnit.SECONDS)) p.destroyForcibly()
    }

    /** Local loopback entry: only accepts requests carrying [secret]; the caller is replaced with the real public address on the Funnel side. */
    internal fun ingress(req: HttpRequest): HttpResponse {
        val given = req.header(HEADER_SECRET)
        if (given == null || !RemoteAccess.same(given, secret)) return HttpResponse.empty(403)
        val caller = req.header(HEADER_CALLER)?.takeIf { CALLER.matches(it) } ?: "?"
        val headers = req.headers - HEADER_SECRET - HEADER_CALLER
        // Same as coming through the gateway: peer address recorded as 0.0.0.0 (not loopback, USB token rejects it), source recorded as relay|caller
        // This loopback connection is opened by Tailscale on the peer's behalf: when the peer gives up it closes it, so we still see it
        return handler(HttpRequest(req.method, req.path, headers, req.body, ANY, req.query, source = "relay|$caller", watch = req.watch))
    }

    internal fun secretForTest() = secret

    companion object {
        const val BINARY = "libmikats.so"
        private const val HEADER_SECRET = "x-mika-tailscale"
        private const val HEADER_CALLER = "x-mika-caller"
        private val CALLER = Regex("[0-9A-Fa-f.:]{2,45}")
        private val ANY = InetAddress.getByAddress(byteArrayOf(0, 0, 0, 0))
        /** The child process connects to 127.0.0.1; Android's getLoopbackAddress() returns ::1, so hardcode it. */
        private val LOOPBACK = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        private val json = Json { ignoreUnknownKeys = true }
    }
}
