package com.wangzan101.mika.core.model

import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Raw TCP server: accepts the request, sends the event-stream response headers, then writes the body chunk by chunk per [script]; keeps the connection open after writing until the client closes it.
 * For stall scenarios such as "server keeps sending keep-alives but no data". One connection per request.
 */
internal class KeepAliveSseServer(private val script: Sink.() -> Unit) : Closeable {
    /** The writing end of the body; each write method returns false once the client has disconnected, and the script ends accordingly. */
    class Sink(private val output: OutputStream) {
        fun line(text: String): Boolean = try {
            output.write((text + "\n").toByteArray(Charsets.UTF_8))
            output.flush()
            true
        } catch (_: IOException) {
            false
        }

        /** SSE comment line: keep-alive sent by gateways while waiting on upstream (OpenRouter's `: OPENROUTER PROCESSING`). */
        fun comment(): Boolean = line(": OPENROUTER PROCESSING")

        /** Event with blank data: some gateways keep alive with an empty `data:` line; when [spaced] is true it is written as `data: ` (with one space). */
        fun blankEvent(spaced: Boolean = false): Boolean = line(if (spaced) "data: " else "data:") && line("")

        /** One event: each element is the content of one `data:` line, followed by a trailing blank line. */
        fun event(vararg data: String): Boolean = data.fold(true) { ok, text -> ok && line("data: $text") } && line("")

        fun pause(ms: Long) = Thread.sleep(ms)
    }

    private val listener = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "keep-alive-sse-server").apply { isDaemon = true }
    }
    private val requestRead = CountDownLatch(1)
    @Volatile private var peer: Socket? = null
    private val task = executor.submit { serve() }

    val baseUrl = "http://${listener.inetAddress.hostAddress}:${listener.localPort}"

    fun awaitClientClosed() {
        try {
            task.get(5, TimeUnit.SECONDS)
        } catch (e: Exception) {
            throw AssertionError("客户端没有及时关闭连接", e)
        }
    }

    override fun close() {
        listener.close()
        peer?.close()
        executor.shutdownNow()
    }

    private fun serve() {
        try {
            listener.accept().use { socket ->
                peer = socket
                socket.soTimeout = 15_000
                val input = socket.getInputStream()
                readRequest(input)
                requestRead.countDown()
                val output = socket.getOutputStream()
                output.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: keep-alive\r\n\r\n".toByteArray(Charsets.UTF_8))
                output.flush()
                Sink(output).script()
                while (input.read() != -1) {
                    // Body finished writing; leave the connection for the client to close
                }
            }
        } catch (_: IOException) {
            // Client disconnected or timed out; this connection ends here
        } finally {
            requestRead.countDown()
        }
    }

    private fun readRequest(input: InputStream) {
        check(readLine(input).startsWith("POST "))
        var contentLength = 0
        while (true) {
            val line = readLine(input)
            if (line.isEmpty()) break
            val header = line.split(':', limit = 2)
            if (header.size == 2 && header[0].equals("Content-Length", ignoreCase = true)) {
                contentLength = header[1].trim().toInt()
            }
        }
        repeat(contentLength) { check(input.read() != -1) }
    }

    private fun readLine(input: InputStream): String {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val next = input.read()
            if (next == -1) throw EOFException("请求头不完整")
            if (next == '\n'.code) return String(bytes.toByteArray(), Charsets.ISO_8859_1).removeSuffix("\r")
            bytes.write(next)
        }
    }
}
