package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.model.takeWhole
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/** One HTTP request. Header names are always lowercase; [remote] is the peer's address (rate limiting and recent connections are counted by it). */
class HttpRequest(
    val method: String,
    val path: String,
    val headers: Map<String, String>,
    val body: ByteArray,
    val remote: InetAddress,
    val query: String = "",
    /** Failure cooldown is recorded by it. For local listening it is the peer address; for requests forwarded through the gateway it is the caller address the gateway sees, recorded separately from the local address. */
    val source: String = remote.hostAddress ?: "?",
    /** Task ownership of the authenticated connection; adapter calls that did not go through RemoteAccess only use the compatibility scope. */
    val accessOwner: String? = null,
    /** Authorized via the web AI OAuth: which authorized client (its id and the name it reported); null when authenticated by token. */
    val accessClient: RemoteOAuth.ClientRef? = null,
    /** Whether this request's connection is still alive (close it when the peer gives up); requests relayed through the gateway have no connection to watch, so null. */
    val watch: ConnectionWatch? = null,
    /** Authenticated with its own token (issued by [TokenClients]): which AI's token (its id); null for other tokens. */
    val accessGrant: String? = null,
) {
    fun header(name: String): String? = headers[name.lowercase()]
    /** Standalone tokens identify the client by the id obtained from authentication. The gateway does not forward User-Agent, so one source may have several clients. */
    internal val grantKey: String? = accessGrant?.let { "grant:$it" }
    /** Without a standalone token, still remember the handshake name by source and User-Agent. */
    val connection: String get() = grantKey ?: header("user-agent")?.takeWhole(80)?.let { "$source|$it" } ?: source
    fun ownedBy(owner: String, client: RemoteOAuth.ClientRef? = null, grant: String? = null) =
        HttpRequest(method, path, headers, body, remote, query, source, owner, client, watch, grant)
    fun watched(watch: ConnectionWatch) = HttpRequest(method, path, headers, body, remote, query, source, accessOwner, accessClient, watch, accessGrant)
}

class HttpResponse(val status: Int, val body: ByteArray = ByteArray(0), val headers: Map<String, String> = emptyMap()) {
    companion object {
        fun json(status: Int, text: String, extra: Map<String, String> = emptyMap()) =
            HttpResponse(status, text.toByteArray(Charsets.UTF_8), mapOf("Content-Type" to "application/json") + extra)

        fun empty(status: Int, extra: Map<String, String> = emptyMap()) = HttpResponse(status, ByteArray(0), extra)
    }
}

/** The request itself breaks HTTP rules (too large, malformed): reply [status] directly and disconnect. */
class HttpProtocolException(val status: Int, message: String) : IOException(message)

/**
 * A minimal HTTP/1.1 server used only for computer connections: one port, one thread per connection, a cap on the number of connections, and
 * size caps on both request headers and bodies. Only Content-Length and chunked request bodies are recognised; no TLS (only used on LANs and
 * private networks, gated by an access token). [accept] decides by both addresses whether to accept this connection (if not, it is closed on
 * the spot, without writing a single byte).
 */
class MiniHttpServer(
    private val bind: InetSocketAddress,
    private val handler: (HttpRequest) -> HttpResponse,
    private val accept: (local: InetAddress, remote: InetAddress) -> Boolean = { _, _ -> true },
    private val maxConnections: Int = 16,
    private val readTimeoutMs: Int = 30_000,
    private val onError: (Throwable) -> Unit = {},
) {
    private val running = AtomicBoolean(false)
    private val slots = Semaphore(maxConnections)
    private val open = java.util.Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap<Socket, Boolean>())
    @Volatile private var server: ServerSocket? = null

    /** The port actually listened on (when 0 is given, the system picks one). */
    val port: Int get() = server?.localPort ?: -1

    /** Bind the port and start accepting connections; binding failure throws (port already in use, etc.). */
    @Synchronized fun start() {
        check(!running.get()) { "already running" }
        val s = ServerSocket()
        s.reuseAddress = true
        try { s.bind(bind, 32) } catch (e: IOException) { s.close(); throw e }
        server = s
        running.set(true)
        Thread({ acceptLoop(s) }, "remote-accept").apply { isDaemon = true }.start()
    }

    @Synchronized fun stop() {
        running.set(false)
        runCatching { server?.close() }
        server = null
        open.forEach { runCatching { it.close() } }
        open.clear()
    }

    private fun acceptLoop(s: ServerSocket) {
        while (running.get()) {
            val socket = try { s.accept() } catch (e: IOException) { if (running.get()) onError(e); break }
            if (!accept(socket.localAddress, socket.inetAddress)) { runCatching { socket.close() }; continue }
            if (!slots.tryAcquire()) {
                runCatching { socket.soTimeout = 2_000; write(socket.getOutputStream(), HttpResponse.empty(503), close = true); socket.close() }
                continue
            }
            open += socket
            Thread({
                try { serve(socket) } finally {
                    open -= socket
                    runCatching { socket.close() }
                    slots.release()
                }
            }, "remote-conn").apply { isDaemon = true }.start()
        }
    }

    private fun serve(socket: Socket) {
        try {
            socket.soTimeout = readTimeoutMs
            socket.tcpNoDelay = true
            val input = BufferedInputStream(socket.getInputStream())
            val output = socket.getOutputStream()
            while (running.get()) {
                val request = try { readRequest(input, socket.inetAddress, output) ?: return } catch (e: HttpProtocolException) {
                    write(output, HttpResponse.empty(e.status), close = true)
                    return
                }
                val watcher = Watcher(socket, input, readTimeoutMs)
                val response = try { handler(request.watched(watcher.watch)) } catch (e: Exception) { onError(e); HttpResponse.empty(500) }
                    finally { watcher.stop() }
                val close = request.header("connection")?.split(',')
                    ?.any { it.trim().equals("close", ignoreCase = true) } == true
                write(output, response, close, headOnly = request.method == "HEAD")
                if (close) return
            }
        } catch (_: SocketException) {
        } catch (_: java.net.SocketTimeoutException) {
        } catch (e: IOException) {
            onError(e)
        }
    }

    /**
     * Watch a request's connection: while it is being handled, the peer closing the connection (read to EOF) counts as giving up. When a call that needs to wait asks ([ConnectionWatch.awaitGone]),
     * only then start a thread that reads in small chunks; if bytes arrive from the peer (the next request), put them back and stop watching. After handling, stop it first, then read the next request.
     */
    private class Watcher(private val socket: Socket, private val input: BufferedInputStream, private val readTimeoutMs: Int) {
        @Volatile private var stopped = false
        private var thread: Thread? = null
        val watch = ConnectionWatch { w ->
            synchronized(this) {
                if (stopped || thread != null) return@synchronized
                thread = Thread({ loop(w) }, "remote-watch").apply { isDaemon = true; start() }
            }
        }

        private fun loop(w: ConnectionWatch) {
            try {
                socket.soTimeout = TICK_MS
                while (!stopped) {
                    input.mark(1)
                    val b = try { input.read() } catch (_: java.net.SocketTimeoutException) { continue }
                    if (b < 0) { w.markGone(); return }
                    input.reset()
                    return
                }
            } catch (_: IOException) {
                w.markGone()
            }
        }

        fun stop() {
            val t = synchronized(this) { stopped = true; thread } ?: return
            t.join()
            runCatching { socket.soTimeout = readTimeoutMs }
        }

        companion object {
            /** How long a short read takes: stopping it waits at most this much longer. */
            const val TICK_MS = 100
        }
    }

    companion object {
        const val MAX_HEAD = 16 * 1024
        const val MAX_BODY = 256 * 1024

        /**
         * Read one request; returns null when the peer closed the connection before the request started. When the peer first asks whether it
         * may send a body (`Expect: 100-continue`, which command-line tools do when sending a somewhat larger body) and [output] is given,
         * answer "continue" first so it does not wait for nothing.
         */
        fun readRequest(input: InputStream, remote: InetAddress, output: OutputStream? = null): HttpRequest? {
            val head = readHead(input) ?: return null
            val lines = head.split("\r\n")
            val parts = lines.first().split(' ')
            if (parts.size != 3 || !parts[2].startsWith("HTTP/1.")) throw HttpProtocolException(400, "bad request line")
            val headers = HashMap<String, String>()
            for (line in lines.drop(1)) {
                if (line.isEmpty()) continue
                val colon = line.indexOf(':')
                if (colon <= 0) throw HttpProtocolException(400, "bad header")
                val name = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                // Merge headers with the same name; duplicate Content-Length headers with different values are treated as a bad request
                headers[name] = headers[name]?.let { old ->
                    if (name == "content-length" && old != value) throw HttpProtocolException(400, "conflicting length")
                    if (name == "content-length") old else "$old, $value"
                } ?: value
            }
            if (output != null && headers["expect"].equals("100-continue", ignoreCase = true)) {
                output.write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.ISO_8859_1))
                output.flush()
            }
            val body = when {
                headers["transfer-encoding"]?.lowercase()?.contains("chunked") == true -> readChunked(input)
                headers["content-length"] != null -> {
                    val n = headers["content-length"]!!.toLongOrNull() ?: throw HttpProtocolException(400, "bad length")
                    if (n < 0) throw HttpProtocolException(400, "bad length")
                    if (n > MAX_BODY) throw HttpProtocolException(413, "body too large")
                    readExactly(input, n.toInt())
                }
                else -> ByteArray(0)
            }
            val target = parts[1]
            return HttpRequest(parts[0], target.substringBefore('?'), headers, body, remote, target.substringAfter('?', ""))
        }

        private fun readHead(input: InputStream): String? {
            val buf = ByteArrayOutputStream()
            var matched = 0
            val end = byteArrayOf('\r'.code.toByte(), '\n'.code.toByte(), '\r'.code.toByte(), '\n'.code.toByte())
            while (matched < 4) {
                val b = input.read()
                if (b < 0) {
                    if (buf.size() == 0) return null
                    throw HttpProtocolException(400, "truncated head")
                }
                // Ignore extra blank lines between two requests
                if (buf.size() == 0 && (b == '\r'.code || b == '\n'.code)) continue
                buf.write(b)
                if (buf.size() > MAX_HEAD) throw HttpProtocolException(431, "head too large")
                matched = if (b.toByte() == end[matched]) matched + 1 else if (b.toByte() == end[0]) 1 else 0
            }
            return String(buf.toByteArray(), 0, buf.size() - 4, Charsets.ISO_8859_1)
        }

        private fun readExactly(input: InputStream, n: Int): ByteArray {
            val out = ByteArray(n)
            var off = 0
            while (off < n) {
                val r = input.read(out, off, n - off)
                if (r < 0) throw HttpProtocolException(400, "truncated body")
                off += r
            }
            return out
        }

        private fun readLine(input: InputStream): String {
            val sb = StringBuilder()
            while (true) {
                val b = input.read()
                if (b < 0) throw HttpProtocolException(400, "truncated chunk")
                if (b == '\n'.code) return sb.toString().trimEnd('\r')
                sb.append(b.toChar())
                if (sb.length > 1024) throw HttpProtocolException(400, "chunk line too long")
            }
        }

        private fun readChunked(input: InputStream): ByteArray {
            val out = ByteArrayOutputStream()
            while (true) {
                val size = readLine(input).substringBefore(';').trim().toIntOrNull(16) ?: throw HttpProtocolException(400, "bad chunk")
                // Check against the remaining budget, so that an overflow when adding cannot let an oversized chunk through and try to allocate memory.
                if (size < 0 || size > MAX_BODY - out.size()) throw HttpProtocolException(413, "body too large")
                if (size == 0) {
                    while (readLine(input).isNotEmpty()) Unit
                    return out.toByteArray()
                }
                out.write(readExactly(input, size))
                readLine(input)
            }
        }

        private val REASONS = mapOf(
            200 to "OK", 201 to "Created", 202 to "Accepted", 400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden",
            404 to "Not Found", 405 to "Method Not Allowed", 406 to "Not Acceptable", 409 to "Conflict", 413 to "Payload Too Large",
            415 to "Unsupported Media Type", 429 to "Too Many Requests", 431 to "Request Header Fields Too Large",
            500 to "Internal Server Error", 503 to "Service Unavailable",
        )

        /** HEAD keeps the response headers and length corresponding to the body, but does not send the body. */
        fun write(output: OutputStream, r: HttpResponse, close: Boolean, headOnly: Boolean = false) {
            val head = StringBuilder("HTTP/1.1 ${r.status} ${REASONS[r.status] ?: "Status"}\r\n")
            r.headers.forEach { (k, v) -> head.append(k).append(": ").append(v).append("\r\n") }
            head.append("Content-Length: ").append(r.body.size).append("\r\n")
            head.append("Cache-Control: no-store\r\n")
            if (close) head.append("Connection: close\r\n")
            head.append("\r\n")
            output.write(head.toString().toByteArray(Charsets.ISO_8859_1))
            if (!headOnly) output.write(r.body)
            output.flush()
        }
    }
}
