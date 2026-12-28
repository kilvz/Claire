package com.wangzan101.mika.core.model

import com.wangzan101.mika.core.model.AsyncVideoModel.Companion.at
import com.wangzan101.mika.core.model.AsyncVideoModel.Companion.origin
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/*
 * Each vendor's "submit → poll" video API, written per official docs (verified 2026-12). Flow and billing safety live in [AsyncVideoModel].
 * Only official addresses are accepted: the chat preset's address (compatible-mode path) or hosts named in the docs; relays and custom addresses are not.
 */

private fun hostOf(baseUrl: String) = baseUrl.trim().toHttpUrlOrNull()?.takeIf { it.isHttps && it.port == 443 }

/** Aspect ratio → "widthxheight", picking the size by resolution. */
private fun sizeOf(aspect: String, resolution: String, sep: String = "x"): String {
    val hd = resolution == "1080p"
    val (w, h) = when (aspect) {
        "9:16" -> if (hd) 1080 to 1920 else 720 to 1280
        "1:1" -> if (hd) 1024 to 1024 else 960 to 960
        else -> if (hd) 1920 to 1080 else 1280 to 720
    }
    return "$w$sep$h"
}

// ───────────── Alibaba Cloud Bailian · Tongyi Wanxiang ─────────────

/**
 * Bailian Wanxiang: POST `/api/v1/services/aigc/video-generation/video-synthesis` (must include `X-DashScope-Async: enable`),
 * GET `/api/v1/tasks/{id}`, status PENDING / RUNNING / SUCCEEDED / FAILED / CANCELED / UNKNOWN, on success `output.video_url` (valid for 24 hours).
 * Text-to-video (t2v) sends `input.prompt` and `parameters.ratio`; image-to-video (i2v) takes the ratio from the first frame, 2.7 uses `input.media`, earlier versions use `input.img_url`.
 */
object DashScopeWan : VideoBackend {
    override val id = "dashscope-wan"
    override val modelHint = "wan2.7-t2v"
    override val models = listOf("wan2.7-t2v", "wan2.7-i2v")
    private val HOSTS = setOf("dashscope.aliyuncs.com", "dashscope-intl.aliyuncs.com")

    override fun serves(baseUrl: String) = hostOf(baseUrl)?.host in HOSTS

    override fun capabilities(model: String): VideoCapabilities {
        val i2v = "i2v" in model.lowercase()
        return VideoCapabilities(
            durations = 2..15, aspects = if (i2v) setOf("16:9", "9:16", "1:1") else setOf("16:9", "9:16", "1:1", "4:3", "3:4"),
            resolutions = setOf("720p", "1080p"), supportsFirstFrame = i2v, firstFrameKeepsAspect = i2v, supportsAudio = "wan2.7" in model,
        )
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = Model(endpoint, capabilities(endpoint.model))

    private class Model(e: VideoEndpoint, caps: VideoCapabilities) : AsyncVideoModel(e, caps, pollMs = 10_000) {
        private val root = origin(e.baseUrl)

        override fun submitRequest(request: VideoRequest, key: String): Request = post(
            "$root/api/v1/services/aigc/video-generation/video-synthesis", key,
            buildJsonObject {
                put("model", model)
                putJsonObject("input") {
                    put("prompt", request.prompt)
                    request.firstFrameDataUrl()?.let { image ->
                        if ("wan2.7" in model) putJsonArray("media") {
                            add(buildJsonObject { put("type", "first_frame"); put("url", image) })
                        } else put("img_url", image)
                    }
                }
                putJsonObject("parameters") {
                    put("resolution", request.resolution.uppercase())
                    put("duration", request.durationSec)
                    if (!capabilities.firstFrameKeepsAspect) put("ratio", request.aspect)
                    put("watermark", false)
                }
            },
            mapOf("X-DashScope-Async" to "enable"),
        )

        override fun jobIdOf(body: JsonObject) = body.at("output", "task_id")
        override fun pollRequest(jobId: String, key: String) = get("$root/api/v1/tasks/$jobId", key)
        override fun pollOf(body: JsonObject) = when (body.at("output", "task_status")) {
            "SUCCEEDED" -> body.at("output", "video_url")?.let { Poll.Done(it) } ?: Poll.Failed("no output.video_url")
            "FAILED", "CANCELED", "UNKNOWN" -> Poll.Failed(listOfNotNull(body.at("output", "code"), body.at("output", "message")).joinToString(": "))
            "RUNNING" -> Poll.Waiting(VideoJobStage.Running)
            else -> Poll.Waiting(VideoJobStage.Queued)
        }
    }
}

// ───────────── MiniMax · Hailuo ─────────────

/**
 * MiniMax Hailuo: POST `/v1/video_generation` → `task_id`; GET `/v1/query/video_generation?task_id=`,
 * status Preparing / Queueing / Processing / Success / Fail, on success returns `file_id`; then GET `/v1/files/retrieve?file_id=` to get `file.download_url`.
 * Duration is only 6s or 10s (10s only at 768P); text-to-video cannot pick a ratio (uses the provider default 16:9), image-to-video follows the first frame. Errors are in `base_resp`.
 */
object MiniMaxHailuo : VideoBackend {
    override val id = "minimax-hailuo"
    override val modelHint = "MiniMax-Hailuo-2.3"
    override val models = listOf("MiniMax-Hailuo-2.3", "MiniMax-Hailuo-02")
    private val HOSTS = setOf("api.minimax.cn", "api.minimaxi.com", "api.minimax.io", "api.minimax.chat")

    override fun serves(baseUrl: String) = hostOf(baseUrl)?.host in HOSTS

    override fun capabilities(model: String): VideoCapabilities {
        val old = model.startsWith("T2V-01") || model.startsWith("I2V-01")
        val options = if (old) mapOf("720p" to setOf(6))
            else mapOf("768p" to setOf(6, 10), "1080p" to setOf(6))
        return VideoCapabilities(
            durations = if (old) 6..6 else 6..10, aspects = setOf("16:9"), resolutions = options.keys,
            supportsFirstFrame = true, firstFrameKeepsAspect = true, durationsByResolution = options,
        )
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = Model(endpoint, capabilities(endpoint.model))

    private class Model(e: VideoEndpoint, caps: VideoCapabilities) : AsyncVideoModel(e, caps, pollMs = 10_000) {
        private val root = origin(e.baseUrl) + "/v1"

        override fun submitRequest(request: VideoRequest, key: String): Request {
            return post("$root/video_generation", key, buildJsonObject {
                put("model", model)
                put("prompt", request.prompt)
                put("duration", request.durationSec)
                put("resolution", request.resolution.uppercase())
                request.firstFrameDataUrl()?.let { put("first_frame_image", it) }
            })
        }

        override fun bodyError(body: JsonObject): String? {
            val code = ((body["base_resp"] as? JsonObject)?.get("status_code") as? JsonPrimitive)?.intOrNull ?: return null
            return if (code == 0) null else "$code: ${body.at("base_resp", "status_msg").orEmpty()}"
        }

        override fun jobIdOf(body: JsonObject) = body.at("task_id")
        override fun pollRequest(jobId: String, key: String) = get("$root/query/video_generation?task_id=$jobId", key)
        override fun pollOf(body: JsonObject) = when (body.at("status")) {
            "Success" -> body.at("file_id")?.let { Poll.Done(it) } ?: Poll.Failed("no file_id")
            "Fail" -> Poll.Failed(body.at("base_resp", "status_msg").orEmpty())
            "Processing" -> Poll.Waiting(VideoJobStage.Running)
            else -> Poll.Waiting(VideoJobStage.Queued)
        }

        override suspend fun resolve(done: String, key: String): String {
            val r = HttpSupport.execute(endpoint.http, get("$root/files/retrieve?file_id=$done", key))
            if (r.status !in 200..299) throw ModelHttp.openAiError(r.status, r.retryAfter, r.body, model)
            val body = runCatching { json.parseToJsonElement(r.body) as JsonObject }.getOrNull()
            return body.at("file", "download_url") ?: throw VideoModelError.BadResponse("no file.download_url")
        }
    }
}

// ───────────── Zhipu · CogVideoX ─────────────

/**
 * Zhipu: POST `/api/paas/v4/videos/generations` → `id`; GET `/api/paas/v4/async-result/{id}`,
 * status PROCESSING / SUCCESS / FAIL; on success `video_result[0].url`. cogvideox-3 accepts 5 or 10 seconds; flash and earlier don't take a duration.
 */
object ZhipuCogVideo : VideoBackend {
    override val id = "zhipu-cogvideo"
    override val modelHint = "cogvideox-3"
    override val models = listOf("cogvideox-3", "cogvideox-flash")

    override fun serves(baseUrl: String): Boolean {
        val u = hostOf(baseUrl) ?: return false
        return (u.host == "open.bigmodel.cn" || u.host == "api.z.ai") && u.encodedPath.startsWith("/api/paas/")
    }

    override fun capabilities(model: String): VideoCapabilities {
        val v3 = model.lowercase() == "cogvideox-3"
        return VideoCapabilities(
            durations = if (v3) 5..10 else 5..6, aspects = setOf("16:9", "9:16", "1:1"),
            resolutions = if (v3) setOf("720p", "1080p") else setOf("720p"),
            supportsFirstFrame = true, firstFrameKeepsAspect = false, supportsAudio = v3,
            durationsByResolution = if (v3) mapOf("720p" to setOf(5, 10), "1080p" to setOf(5, 10)) else emptyMap(),
        )
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = Model(endpoint, capabilities(endpoint.model))

    private class Model(e: VideoEndpoint, caps: VideoCapabilities) : AsyncVideoModel(e, caps) {
        private val root = origin(e.baseUrl) + "/api/paas/v4"

        override fun submitRequest(request: VideoRequest, key: String) = post("$root/videos/generations", key, buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("size", sizeOf(request.aspect, request.resolution))
            if (capabilities.supportsAudio) {
                put("duration", request.durationSec)
                put("with_audio", true)
            }
            request.firstFrameDataUrl()?.let { put("image_url", it) }
        })

        override fun jobIdOf(body: JsonObject) = body.at("id")
        override fun pollRequest(jobId: String, key: String) = get("$root/async-result/$jobId", key)
        override fun pollOf(body: JsonObject) = when (body.at("task_status")) {
            "SUCCESS" -> body.at("video_result", "url")?.let { Poll.Done(it) } ?: Poll.Failed("no video_result.url")
            "FAIL" -> Poll.Failed(body.at("error", "message") ?: "video task failed")
            else -> Poll.Waiting(VideoJobStage.Running)
        }
    }
}

// ───────────── SiliconFlow ─────────────

/**
 * SiliconFlow: POST `/v1/video/submit` → `requestId`; POST `/v1/video/status` (body carries requestId),
 * status InQueue / InProgress / Succeed / Failed; on success `results.videos[0].url` (valid for 1 hour, caller downloads immediately).
 * Only 720P output (1280x720, 720x1280, 960x960), about 5 seconds per clip; image-to-video first frame only accepts base64.
 */
object SiliconFlowVideo : VideoBackend {
    override val id = "siliconflow-video"
    override val modelHint = "Wan-AI/Wan2.2-T2V-A14B"
    override val models = listOf("Wan-AI/Wan2.2-T2V-A14B", "Wan-AI/Wan2.2-I2V-A14B")

    override fun serves(baseUrl: String) = hostOf(baseUrl)?.host in setOf("api.siliconflow.cn", "api.siliconflow.com")

    override fun capabilities(model: String): VideoCapabilities {
        val i2v = "I2V" in model
        return VideoCapabilities(
            durations = 5..5, aspects = setOf("16:9", "9:16", "1:1"), resolutions = setOf("720p"),
            supportsFirstFrame = i2v, firstFrameKeepsAspect = false, supportsAudio = false,
        )
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = Model(endpoint, capabilities(endpoint.model))

    private class Model(e: VideoEndpoint, caps: VideoCapabilities) : AsyncVideoModel(e, caps) {
        private val root = origin(e.baseUrl) + "/v1"

        override fun submitRequest(request: VideoRequest, key: String) = post("$root/video/submit", key, buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("image_size", sizeOf(request.aspect, "720p"))
            request.firstFrameDataUrl()?.let { put("image", it) }
        })

        override fun jobIdOf(body: JsonObject) = body.at("requestId")
        override fun pollRequest(jobId: String, key: String) =
            post("$root/video/status", key, buildJsonObject { put("requestId", jobId) })
        override fun pollOf(body: JsonObject) = when (body.at("status")) {
            "Succeed" -> body.at("results", "videos", "url")?.let { Poll.Done(it) } ?: Poll.Failed("no results.videos.url")
            "Failed" -> Poll.Failed(body.at("reason").orEmpty())
            "InProgress" -> Poll.Waiting(VideoJobStage.Running)
            else -> Poll.Waiting(VideoJobStage.Queued)
        }
    }
}

// ───────────── Kling ─────────────

/**
 * Kling's new API (API Key used directly as Bearer): POST `/text-to-video/{model}` or `/image-to-video/{model}`,
 * GET `/tasks?task_ids=`, status submitted / processing / succeeded / failed; on success `outputs[0].url`.
 * The docs list only one address, `api-singapore.klingai.com`; Kling has no chat API, so tapping it in the catalog or video page opens its own key-entry page.
 */
object KlingVideo : VideoBackend {
    override val id = "kling"
    override val modelHint = "kling-4.0"
    override val models = listOf("kling-4.0", "kling-4.0-flash")
    override val defaultBaseUrl = "https://api-singapore.klingai.com"

    override fun serves(baseUrl: String) = hostOf(baseUrl)?.host?.endsWith(".klingai.com") == true

    override fun capabilities(model: String): VideoCapabilities {
        val flash = "flash" in model.lowercase()
        return VideoCapabilities(
            durations = if (flash) 3..20 else 3..30, aspects = setOf("16:9", "9:16", "1:1", "4:3", "3:4", "21:9"),
            resolutions = if (flash) setOf("720p") else setOf("720p", "1080p"),
            supportsFirstFrame = true, firstFrameKeepsAspect = true, supportsAudio = false,
        )
    }

    override fun create(endpoint: VideoEndpoint): VideoModel = Model(endpoint, capabilities(endpoint.model))

    private class Model(e: VideoEndpoint, caps: VideoCapabilities) : AsyncVideoModel(e, caps, pollMs = 10_000) {
        private val root = origin(e.baseUrl)

        override fun submitRequest(request: VideoRequest, key: String): Request {
            val image = request.firstFrame?.let { java.util.Base64.getEncoder().encodeToString(it) }
            val settings = buildJsonObject {
                put("resolution", request.resolution)
                put("duration", request.durationSec)
                if (image == null) put("aspect_ratio", request.aspect)
            }
            val body = buildJsonObject {
                if (image == null) put("prompt", request.prompt)
                else putJsonArray("contents") {
                    add(buildJsonObject { put("type", "prompt"); put("text", request.prompt) })
                    add(buildJsonObject { put("type", "first_frame"); put("url", image) })
                }
                put("settings", settings)
                putJsonObject("options") { putJsonObject("watermark_info") { put("enabled", false) } }
            }
            val path = if (image == null) "text-to-video" else "image-to-video"
            return post("$root/$path/$model", key, body)
        }

        override fun jobIdOf(body: JsonObject) = body.at("data", "id")
        override fun pollRequest(jobId: String, key: String) = get("$root/tasks?task_ids=$jobId", key)
        override fun pollOf(body: JsonObject) = when (body.at("data", "status")) {
            "succeeded" -> body.at("data", "outputs", "url")?.let { Poll.Done(it) } ?: Poll.Failed("no outputs.url")
            "failed" -> Poll.Failed(body.at("data", "message").orEmpty())
            "processing" -> Poll.Waiting(VideoJobStage.Running)
            else -> Poll.Waiting(VideoJobStage.Queued)
        }
    }
}
