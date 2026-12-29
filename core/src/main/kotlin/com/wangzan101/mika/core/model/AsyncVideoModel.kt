package com.wangzan101.mika.core.model

import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.Base64

/**
 * Common flow for video APIs of the "submit task → poll → get download URL" kind; each provider only implements how to submit, read the job id, poll and read the status.
 *
 * Billing safety is the same as [ArkSeedanceModel]: submission is never auto-resent (no retry on connection failure); if the connection drops after the request is sent, throw [VideoModelError.Unconfirmed];
 * Polling has an overall deadline and tolerates a few occasional network / 5xx / rate-limit errors. None of these providers document a cancel-task API, so when we give up locally the task still runs to completion on the provider side.
 */
abstract class AsyncVideoModel(
    protected val endpoint: VideoEndpoint,
    override val capabilities: VideoCapabilities,
    private val pollMs: Long = 5_000,
    private val timeoutMs: Long = 30 * 60_000,
) : VideoModel {
    override val name: String get() = endpoint.model
    protected val model: String get() = endpoint.model
    protected val json = Json { ignoreUnknownKeys = true }
    private val submitHttp = endpoint.http.newBuilder().retryOnConnectionFailure(false).build()

    /** One step read from polling. */
    sealed interface Poll {
        data class Done(val url: String) : Poll
        data class Failed(val reason: String) : Poll
        data class Waiting(val stage: VideoJobStage?) : Poll
    }

    /** Submit request; [key] is already resolved. */
    protected abstract fun submitRequest(request: VideoRequest, key: String): Request

    /** Read the job id from the submit response. */
    protected abstract fun jobIdOf(body: JsonObject): String?

    /** Request to poll the task once. */
    protected abstract fun pollRequest(jobId: String, key: String): Request

    /** Read the poll result; providers that need one more lookup after success to get the URL (MiniMax files) do it in [resolve]. */
    protected abstract fun pollOf(body: JsonObject): Poll

    /** After success, turn the provider's result into a downloadable URL; for most providers it is the URL itself. */
    protected open suspend fun resolve(done: String, key: String): String = done

    /** Response is 200 but the provider reports an error in the body (MiniMax's base_resp): return the error reason, or null if none. */
    protected open fun bodyError(body: JsonObject): String? = null

    override suspend fun generate(request: VideoRequest, onProgress: suspend (VideoJobStage) -> Unit): VideoOutput {
        check(request)
        val (jobId, key) = submit(request)
        onProgress(VideoJobStage.Submitted)
        val url = withTimeoutOrNull(timeoutMs) { poll(jobId, key, onProgress) }
            ?: throw VideoModelError.Timeout("video job did not finish within ${timeoutMs / 60_000} minutes")
        return output(resolve(url, key), key, jobId, request.durationSec * 1000L)
    }

    /** Turns the resolved result URL into the final output; subclasses that must download authenticated media override this. */
    protected open suspend fun output(url: String, key: String, jobId: String, durationMs: Long): VideoOutput =
        VideoOutput(url = url, jobId = jobId, durationMs = durationMs)

    /** Downloads a video URL with the same headers and key as the generation requests. */
    protected suspend fun downloadBytes(url: String, key: String): ByteArray = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val req = Request.Builder().url(url).get().build().withHeaders(endpoint.headers, key.ifBlank { null })
        endpoint.http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) throw VideoModelError.BadResponse("video download failed (HTTP ${resp.code})")
            resp.body?.bytes() ?: throw VideoModelError.BadResponse("empty video content")
        }
    }

    private suspend fun submit(request: VideoRequest): Pair<String, String> {
        val supplier = { endpoint.nextKey?.invoke()?.takeIf { it.isNotBlank() } ?: endpoint.apiKey }
        return withKeyRotationOnFailure(supplier, endpoint.keyLedger) { key ->
            val k = key.orEmpty()
            val r = try {
                HttpSupport.execute(submitHttp, submitRequest(request, k))
            } catch (e: ModelError.Network) {
                val c = e.cause
                if (c is UnknownHostException || c is ConnectException || c is NoRouteToHostException) throw e
                throw VideoModelError.Unconfirmed(e)
            }
            if (r.status !in 200..299) throw ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
            val body = parse(r.body)
            bodyError(body)?.let { throw VideoModelError.Failed(it) }
            val id = jobIdOf(body)?.takeIf { it.isNotBlank() } ?: throw VideoModelError.BadResponse("no task id")
            id to k
        }
    }

    private suspend fun poll(jobId: String, key: String, onProgress: suspend (VideoJobStage) -> Unit): String {
        var last: VideoJobStage = VideoJobStage.Submitted
        var errors = 0
        while (true) {
            delay(pollMs)
            val r = try {
                HttpSupport.execute(endpoint.http, pollRequest(jobId, key))
            } catch (e: ModelError) {
                if (e.transient() && ++errors <= MAX_POLL_ERRORS) continue
                throw e
            }
            if (r.status !in 200..299) {
                val error = ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
                if (error.transient() && ++errors <= MAX_POLL_ERRORS) continue
                throw error
            }
            errors = 0
            val body = parse(r.body)
            bodyError(body)?.let { throw VideoModelError.Failed(it) }
            when (val p = pollOf(body)) {
                is Poll.Done -> return p.url
                is Poll.Failed -> throw VideoModelError.Failed(p.reason.takeWhole(300).ifBlank { "video task failed" })
                is Poll.Waiting -> p.stage?.takeIf { it != last }?.let { last = it; onProgress(it) }
            }
        }
    }

    private fun check(request: VideoRequest) {
        if (request.prompt.isBlank()) throw VideoModelError.Unsupported("prompt is empty")
        if (request.durationSec !in capabilities.durationsFor(request.resolution)) {
            throw VideoModelError.Unsupported("duration ${request.durationSec}s is not supported at ${request.resolution}")
        }
        if (request.aspect !in capabilities.aspects) throw VideoModelError.Unsupported("aspect ${request.aspect} is not supported")
        if (request.resolution !in capabilities.resolutions) throw VideoModelError.Unsupported("resolution ${request.resolution} is not supported")
        if (request.firstFrame != null && !capabilities.supportsFirstFrame) throw VideoModelError.Unsupported("this model does not support a first frame")
    }

    private fun parse(body: String): JsonObject =
        runCatching { json.parseToJsonElement(body).jsonObject }.getOrElse { throw VideoModelError.BadResponse("bad response") }

    // ---- Shared helpers for all providers ----

    protected fun post(url: String, key: String, body: JsonObject, extra: Map<String, String> = emptyMap()): Request =
        Request.Builder().url(url).apply { extra.forEach { (k, v) -> header(k, v) } }
            .post(body.toString().toRequestBody(JSON_TYPE)).build().withHeaders(endpoint.headers, key)

    protected fun get(url: String, key: String): Request =
        Request.Builder().url(url).get().build().withHeaders(endpoint.headers, key)

    protected fun VideoRequest.firstFrameDataUrl(): String? = firstFrame?.let {
        "data:${(firstFrameMime ?: "image/jpeg").lowercase()};base64,${Base64.getEncoder().encodeToString(it)}"
    }

    companion object {
        private const val MAX_POLL_ERRORS = 5
        private val JSON_TYPE = "application/json".toMediaType()

        private fun ModelError.transient(): Boolean =
            this is ModelError.Network || this is ModelError.RateLimited || (this is ModelError.Server && status >= 500)

        /** Walk down [path] to get a string; for arrays take the first element. */
        internal fun JsonElement?.at(vararg path: String): String? {
            var cur: JsonElement? = this
            for (p in path) {
                if (cur is JsonArray) cur = cur.firstOrNull()
                cur = (cur as? JsonObject)?.get(p)
            }
            if (cur is JsonArray) cur = cur.firstOrNull()
            return (cur as? JsonPrimitive)?.contentOrNull
        }

        /** scheme + host (+ port) of the address; each provider's task API hangs off the root, not under the compatible address's path. */
        internal fun origin(baseUrl: String): String {
            val u = baseUrl.trim().toHttpUrlOrNull() ?: return baseUrl.trimEnd('/')
            return u.newBuilder().encodedPath("/").query(null).build().toString().trimEnd('/')
        }
    }
}
