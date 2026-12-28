package com.wangzan101.mika.core.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException

/**
 * OpenAI's video API (`POST /v1/videos`, same as Sora 2). Based on the OpenAI docs (Video generation / Videos API):
 * - Submit: `model`, `prompt`, `seconds` ("4" / "8" / "12"), `size` (width x height: 720x1280, 1280x720; sora-2-pro also has 1024x1792, 1792x1024);
 *   With a first frame use multipart, the file goes in `input_reference` (the image must match the size, providers reject mismatches, Claire does not crop).
 * - Poll `GET /videos/{id}`: queued / in_progress / completed / failed; when done, `GET /videos/{id}/content` fetches the MP4. On giving up, `DELETE /videos/{id}`.
 * Address matching: only the official OpenAI `https://api.openai.com`. "OpenAI-compatible" providers whose address ends with `/v1` (Moonshot, Groq, Mistral,
 * xAI, OpenRouter, etc.) mostly have no `/videos`; matching by path would list them all as video-capable and 404 once selected; to use compatible gateways, add an explicit switch later.
 */
object OpenAiVideos : VideoBackend {
    override val id = "openai-videos"
    override val modelHint = "sora-2"
    override val models = listOf("sora-2", "sora-2-pro")

    /** The docs accept only these three durations; the seconds given by the tool are sent as the nearest one. */
    internal val SECONDS = listOf(4, 8, 12)

    override fun serves(baseUrl: String): Boolean {
        val url = baseUrl.trim().toHttpUrlOrNull() ?: return false
        if (!url.isHttps) return false
        return url.host == "api.openai.com" && url.port == 443
    }

    override fun capabilities(model: String): VideoCapabilities = VideoCapabilities(
        durations = SECONDS.first()..SECONDS.last(),
        aspects = setOf("16:9", "9:16"),
        resolutions = if ("pro" in model.trim().lowercase()) setOf("720p", "1080p") else setOf("720p"),
        supportsFirstFrame = true,
        firstFrameKeepsAspect = false,
        supportsAudio = false,
    )

    /** Nearest duration; on a tie take the longer one. */
    internal fun seconds(requested: Int): Int = SECONDS.minByOrNull { kotlin.math.abs(it - requested) * 2 - (if (it > requested) 1 else 0) }!!

    /** "1080p" exists only for pro, mapping to 1792x1024 / 1024x1792 in the docs. */
    internal fun size(aspect: String, resolution: String): String {
        val portrait = aspect == "9:16"
        return if (resolution == "1080p") (if (portrait) "1024x1792" else "1792x1024") else (if (portrait) "720x1280" else "1280x720")
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = OpenAiVideosModel(
        endpoint.baseUrl, endpoint.apiKey, endpoint.model, capabilities(endpoint.model), endpoint.http, endpoint.headers,
        keySupplier = endpoint.nextKey, keyLedger = endpoint.keyLedger,
    )
}

/**
 * Billing safety follows [ArkSeedanceModel]: submission is not auto-retried, a dropped connection throws [VideoModelError.Unconfirmed]; on giving up, best-effort DELETE.
 * When the completed response carries a link (some gateways give url / video_url) on a different host, hand it to the caller to download; otherwise fetch `/videos/{id}/content` with the key.
 */
class OpenAiVideosModel(
    baseUrl: String,
    private val apiKey: String,
    private val model: String,
    override val capabilities: VideoCapabilities,
    private val http: OkHttpClient,
    private val headers: Map<String, String> = emptyMap(),
    private val pollMs: Long = 5_000,
    private val timeoutMs: Long = 30 * 60_000,
    private val keySupplier: (() -> String?)? = null,
    /** Each key's result is reported to the key pool ledger: rejections (429/401/403) with the HTTP status code, successes reported too (see [KeyLedger]). */
    private val keyLedger: KeyLedger? = null,
) : VideoModel {
    override val name: String get() = model
    private fun resolveKey(): String = keySupplier?.invoke()?.takeIf { it.isNotBlank() } ?: apiKey
    private val root = baseUrl.trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonType = "application/json".toMediaType()
    private val submitHttp = http.newBuilder().retryOnConnectionFailure(false).build()

    override suspend fun generate(request: VideoRequest, onProgress: suspend (VideoJobStage) -> Unit): VideoOutput {
        if (request.prompt.isBlank()) throw VideoModelError.Unsupported("prompt is empty")
        val seconds = OpenAiVideos.seconds(request.durationSec)
        // After the job is created, polling, downloading and cancelling all use the key from submission: querying with another key, the provider won't recognise the same job
        val submitted = submit(request, seconds)
        val jobId = submitted.jobId
        val done = try {
            onProgress(VideoJobStage.Submitted)
            withTimeoutOrNull(timeoutMs) { poll(jobId, submitted.key, onProgress) }
        } catch (e: CancellationException) {
            abandon(jobId, submitted.key); throw e
        } catch (e: Exception) {
            if (e !is VideoModelError.Failed && e !is VideoModelError.Timeout) abandon(jobId, submitted.key)
            throw e
        }
        if (done == null) {
            abandon(jobId, submitted.key)
            throw VideoModelError.Timeout("video job did not finish within ${timeoutMs / 60_000} minutes")
        }
        val durationMs = seconds * 1000L
        val link = done.url?.let { absolute(it) }
        if (link != null && link.host != root.toHttpUrlOrNull()?.host) return VideoOutput(url = link.toString(), jobId = jobId, durationMs = durationMs)
        // A link on the same gateway may need auth: download it ourselves with the key
        return VideoOutput(bytes = download(link?.toString() ?: "$root/videos/$jobId/content", submitted.key), jobId = jobId, durationMs = durationMs)
    }

    /**
     * Submit: when a key from the pool is rejected (429/401/403), record it and retry with the next key; a dropped network or uncertain submission result ([VideoModelError.Unconfirmed])
     * is not a key issue, so throw as before, so the caller doesn't treat it as not submitted and resend.
     */
    private suspend fun submit(request: VideoRequest, seconds: Int): Submitted = withKeyRotationOnFailure(::resolveKey, keyLedger) { key ->
        val size = OpenAiVideos.size(request.aspect, request.resolution)
        val first = request.firstFrame
        val body = if (first == null) buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("seconds", seconds.toString())
            put("size", size)
        }.toString().toRequestBody(jsonType) else {
            val mime = (request.firstFrameMime ?: "image/jpeg").lowercase()
            val ext = when (mime) { "image/png" -> "png"; "image/webp" -> "webp"; else -> "jpg" }
            MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("model", model)
                .addFormDataPart("prompt", request.prompt)
                .addFormDataPart("seconds", seconds.toString())
                .addFormDataPart("size", size)
                .addFormDataPart("input_reference", "first_frame.$ext", first.toRequestBody(mime.toMediaType()))
                .build()
        }
        val req = Request.Builder().url("$root/videos")
            .post(body).build().withHeaders(headers, key)
        val r = try {
            HttpSupport.execute(submitHttp, req)
        } catch (e: ModelError.Network) {
            val c = e.cause
            if (c is UnknownHostException || c is ConnectException || c is NoRouteToHostException) throw e
            throw VideoModelError.Unconfirmed(e)
        }
        if (r.status !in 200..299) throw ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
        val o = parse(r.body)
        Submitted(str(o, "id") ?: throw VideoModelError.BadResponse("no video id"), key.orEmpty())
    }

    /** The created task and the key used to create it. */
    private class Submitted(val jobId: String, val key: String)

    private class Done(val url: String?)

    private suspend fun poll(jobId: String, key: String, onProgress: suspend (VideoJobStage) -> Unit): Done {
        var last = VideoJobStage.Submitted
        var errors = 0
        while (true) {
            delay(pollMs)
            val r = try {
                HttpSupport.execute(http, video(jobId).get().build().withHeaders(headers, key))
            } catch (e: ModelError) {
                if (e.transient() && ++errors <= MAX_POLL_ERRORS) continue
                throw e
            }
            if (r.status !in 200..299) {
                val err = ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
                if (err.transient() && ++errors <= MAX_POLL_ERRORS) continue
                throw err
            }
            errors = 0
            val o = parse(r.body)
            when (str(o, "status")?.lowercase()) {
                "completed", "succeeded", "success" -> return Done(str(o, "url") ?: str(o, "video_url")
                    ?: listOf("result", "content", "data", "output").firstNotNullOfOrNull { k ->
                        (o[k] as? JsonObject)?.let { str(it, "url") ?: str(it, "video_url") }
                    })
                "failed", "error" -> {
                    val err = o["error"] as? JsonObject
                    throw VideoModelError.Failed((err?.let { str(it, "message") } ?: "video task failed").takeWhole(300))
                }
                "cancelled", "canceled" -> throw VideoModelError.Failed("video task was cancelled")
                "expired" -> throw VideoModelError.Timeout("video task expired")
                "queued", "pending", "submitted" -> if (last != VideoJobStage.Queued && last != VideoJobStage.Running) {
                    last = VideoJobStage.Queued; onProgress(last)
                }
                else -> if (last != VideoJobStage.Running) { last = VideoJobStage.Running; onProgress(last) }
            }
        }
    }

    private fun absolute(link: String): okhttp3.HttpUrl? {
        val base = root.toHttpUrlOrNull() ?: return link.toHttpUrlOrNull()
        return link.toHttpUrlOrNull() ?: base.resolve(link)
    }

    private suspend fun download(url: String, key: String): ByteArray {
        val req = Request.Builder().url(url)
            .get().build().withHeaders(headers, key)
        return try {
            withContext(Dispatchers.IO) {
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw ModelError.Server(resp.code, resp.body?.string()?.takeWhole(200))
                    val body = resp.body ?: throw VideoModelError.BadResponse("empty video content")
                    val out = ByteArrayOutputStream()
                    body.byteStream().use { input ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > MAX_VIDEO_BYTES) throw VideoModelError.BadResponse("video larger than ${MAX_VIDEO_BYTES / 1_000_000} MB")
                            out.write(buf, 0, n)
                        }
                    }
                    out.toByteArray()
                }
            }
        } catch (e: IOException) {
            throw HttpSupport.networkError(http, req, e)
        }
    }

    private suspend fun abandon(jobId: String, key: String) {
        withContext(NonCancellable) {
            withTimeoutOrNull(5_000L) { runCatching { HttpSupport.execute(http, video(jobId).delete().build().withHeaders(headers, key)) } }
        }
    }

    private fun video(jobId: String): Request.Builder = Request.Builder().url("$root/videos/$jobId")

    private fun parse(body: String): JsonObject =
        runCatching { json.parseToJsonElement(body).jsonObject }.getOrElse { throw VideoModelError.BadResponse("bad video response") }

    private fun str(o: JsonObject, key: String): String? = (o[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun ModelError.transient(): Boolean =
        this is ModelError.Network || this is ModelError.RateLimited || (this is ModelError.Server && status >= 500)

    companion object {
        private const val MAX_POLL_ERRORS = 5
        private const val MAX_VIDEO_BYTES = 300_000_000L
    }
}
