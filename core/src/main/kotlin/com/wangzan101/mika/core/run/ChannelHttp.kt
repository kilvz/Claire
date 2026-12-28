package com.wangzan101.mika.core.run

import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Classifies channel API errors, shared by all four channels (WeChat, Telegram, Discord, Slack):
 * - [CredentialRejected]: credentials rejected (revoked, invalidated, expired); retrying won't help, rebind needed;
 * - [RateLimited]: rate limited; send again after the time the server says ([ChannelHttp.retryRateLimited]);
 * - [Rejected]: the server explicitly refuses it; retrying is the same;
 * - [Retryable]: network down, timeout, error reading response, unclear HTTP status; trying again later may work.
 */
enum class ChannelFailure { CredentialRejected, RateLimited, Rejected, Retryable }

/** Exceptions thrown by channel APIs implement it to say which class they are; each channel only writes "how to read the error code and wait time from the response". */
interface ChannelHttpError {
    val failure: ChannelFailure
    /** How long to wait before sending again on [ChannelFailure.RateLimited]; each channel computes it with its own bounds. */
    val retryAfterMs: Long get() = 0L
}

/** Which class this exception is; anything not thrown by a channel API (plain IO exceptions etc.) counts as [ChannelFailure.Retryable]. */
fun channelFailureOf(e: Throwable): ChannelFailure = (e as? ChannelHttpError)?.failure ?: ChannelFailure.Retryable

/** Shared HTTP exit for the four channel protocol clients: cancellable execution, one resend when rate limited, bounded response body read. */
object ChannelHttp {
    /**
     * Executes one request; [read] reads the response while it is still open (on OkHttp's thread). When the calling coroutine is cancelled the request is cancelled too (both while connecting and while reading the body),
     * the response is closed on every path; exceptions thrown by [read] are passed to the caller as-is.
     */
    suspend fun <T> await(client: OkHttpClient, request: Request, read: (Response) -> T): T =
        suspendCancellableCoroutine { continuation ->
            val call = client.newCall(request)
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    response.use {
                        if (!continuation.isActive) return
                        try {
                            val result = read(it)
                            if (continuation.isActive) continuation.resume(result)
                        } catch (e: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(e)
                        }
                    }
                }
            })
        }

    /**
     * When rate limited ([ChannelFailure.RateLimited]), wait once for the time given by the exception and resend the same request once; other errors, or a resend that is rejected again, are thrown as before.
     * When a long reply is sent in consecutive chunks, without waiting the whole reply from the second chunk on is recorded as a send failure. OkHttp's Call cannot be submitted twice, so [attempt] creates a new request each time.
     */
    suspend fun <T> retryRateLimited(attempt: suspend () -> T): T =
        try {
            attempt()
        } catch (e: IOException) {
            if (e !is ChannelHttpError || e.failure != ChannelFailure.RateLimited) throw e
            delay(e.retryAfterMs)
            attempt()
        }

    /** Reads the response body, at most [maxBytes] bytes; if the declared length or the bytes actually read exceed the limit, throws [IOException] ([what] goes into the message). */
    fun readAtMost(body: ResponseBody, maxBytes: Long, what: String): ByteArray {
        val declared = body.contentLength()
        if (declared > maxBytes) throw IOException("$what exceeds limit ($declared > $maxBytes)")
        return body.byteStream().use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                total += read
                if (total > maxBytes) throw IOException("$what exceeds limit ($total > $maxBytes)")
                out.write(buf, 0, read)
            }
            out.toByteArray()
        }
    }
}
