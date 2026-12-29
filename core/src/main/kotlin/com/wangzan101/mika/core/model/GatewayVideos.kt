package com.wangzan101.mika.core.model

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request

/*
 * Video generation through multimodal gateways. Each adapter follows the gateway's documented asynchronous
 * submit/poll flow and shares the billing-safe AsyncVideoModel base class.
 */

private fun gatewayHost(baseUrl: String) = baseUrl.trim().toHttpUrlOrNull()?.takeIf { it.isHttps && it.port == 443 }

/** OpenRouter's asynchronous video API: POST /api/v1/videos, poll /api/v1/videos/{id}, then fetch the content. */
object OpenRouterVideos : VideoBackend {
    override val id = "openrouter-videos"
    override val modelHint = "google/veo-3.1"
    override val models = listOf("google/veo-3.1", "bytedance/seedance-2.0", "minimax/hailuo-3", "x-ai/grok-imagine-video")
    private val HOSTS = setOf("openrouter.ai", "eu.openrouter.ai", "us.openrouter.ai")

    override fun serves(baseUrl: String) = gatewayHost(baseUrl)?.host in HOSTS

    override fun capabilities(model: String): VideoCapabilities = VideoCapabilities(
        durations = 4..15,
        aspects = setOf("16:9", "9:16", "1:1", "4:3", "3:4"),
        resolutions = setOf("480p", "720p", "1080p"),
        supportsFirstFrame = true,
        firstFrameKeepsAspect = true,
        supportsAudio = true,
    )

    override fun create(endpoint: VideoEndpoint): VideoModel = Model(endpoint, capabilities(endpoint.model))

    private class Model(e: VideoEndpoint, caps: VideoCapabilities) : AsyncVideoModel(e, caps, pollMs = 10_000) {
        private val root = origin(e.baseUrl) + "/api/v1"

        override fun submitRequest(request: VideoRequest, key: String): Request = post("$root/videos", key, buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("duration", request.durationSec)
            put("resolution", request.resolution)
            put("aspect_ratio", request.aspect)
            request.firstFrameDataUrl()?.let { image ->
                putJsonArray("frame_images") {
                    add(buildJsonObject {
                        put("type", "image_url")
                        putJsonObject("image_url") { put("url", image) }
                        put("frame_type", "first_frame")
                    })
                }
            }
        })

        override fun jobIdOf(body: JsonObject) = body.at("id")

        override fun pollRequest(jobId: String, key: String) = get("$root/videos/$jobId", key)

        override fun pollOf(body: JsonObject): Poll = when (body.at("status")) {
            "completed" -> body.at("unsigned_urls")?.let { Poll.Done(it) }
                ?: body.at("urls")?.let { Poll.Done(it) }
                ?: Poll.Failed("no video output URL")
            "failed", "cancelled", "expired" -> Poll.Failed(body.at("error") ?: "video task failed")
            "in_progress" -> Poll.Waiting(VideoJobStage.Running)
            else -> Poll.Waiting(VideoJobStage.Queued)
        }

        override suspend fun output(url: String, key: String, jobId: String, durationMs: Long): VideoOutput =
            VideoOutput(bytes = downloadBytes(url, key), jobId = jobId, durationMs = durationMs)
    }
}

/** xAI video API: POST /v1/videos/generations, poll GET /v1/videos/{request_id}. */
object XaiVideos : VideoBackend {
    override val id = "xai-videos"
    override val modelHint = "grok-imagine-video-1.5"
    override val models = listOf("grok-imagine-video-1.5", "grok-imagine-video")
    private val HOSTS = setOf("api.x.ai", "api.grok.com")

    override fun serves(baseUrl: String) = gatewayHost(baseUrl)?.host in HOSTS

    override fun capabilities(model: String): VideoCapabilities = VideoCapabilities(
        durations = 1..15,
        aspects = setOf("16:9", "9:16", "1:1", "4:3", "3:4", "3:2", "2:3", "21:9"),
        resolutions = setOf("480p", "720p", "1080p"),
        supportsFirstFrame = true,
        firstFrameKeepsAspect = true,
        supportsAudio = true,
    )

    override fun create(endpoint: VideoEndpoint): VideoModel = Model(endpoint, capabilities(endpoint.model))

    private class Model(e: VideoEndpoint, caps: VideoCapabilities) : AsyncVideoModel(e, caps, pollMs = 8_000) {
        private val root = origin(e.baseUrl) + "/v1"

        override fun submitRequest(request: VideoRequest, key: String): Request = post("$root/videos/generations", key, buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("duration", request.durationSec)
            put("aspect_ratio", request.aspect)
            put("resolution", request.resolution)
            request.firstFrameDataUrl()?.let { image -> putJsonObject("image") { put("url", image) } }
        })

        override fun jobIdOf(body: JsonObject) = body.at("request_id")

        override fun pollRequest(jobId: String, key: String) = get("$root/videos/$jobId", key)

        override fun pollOf(body: JsonObject): Poll = when (body.at("status")) {
            "done", "completed" -> body.at("video", "url")?.let { Poll.Done(it) } ?: Poll.Failed("no video URL")
            "failed", "error" -> Poll.Failed(body.at("error", "message") ?: "video task failed")
            "in_progress", "running" -> Poll.Waiting(VideoJobStage.Running)
            else -> Poll.Waiting(VideoJobStage.Queued)
        }
    }
}

/** OrcaRouter's async video API: POST /v1/videos (OrcaVideo 1.0), poll GET /v1/videos/{id}. */
object OrcaRouterVideos : VideoBackend {
    override val id = "orcarouter-videos"
    override val modelHint = "orca/orcavideo-1.0"
    override val models = listOf("orca/orcavideo-1.0")

    override fun serves(baseUrl: String) = gatewayHost(baseUrl)?.host == "api.orcarouter.ai"

    override fun capabilities(model: String): VideoCapabilities = VideoCapabilities(
        durations = 4..15,
        aspects = setOf("16:9", "9:16", "1:1", "4:3", "3:4", "3:2", "2:3"),
        resolutions = setOf("720p"),
        supportsFirstFrame = false,
        firstFrameKeepsAspect = false,
        supportsAudio = true,
    )

    override fun create(endpoint: VideoEndpoint): VideoModel = Model(endpoint, capabilities(endpoint.model))

    private class Model(e: VideoEndpoint, caps: VideoCapabilities) : AsyncVideoModel(e, caps, pollMs = 10_000) {
        private val root = origin(e.baseUrl) + "/v1"

        override fun submitRequest(request: VideoRequest, key: String): Request = post("$root/videos", key, buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("seconds", request.durationSec.toString())
            putJsonObject("metadata") { put("ratio", request.aspect) }
        })

        override fun jobIdOf(body: JsonObject) = body.at("id")

        override fun pollRequest(jobId: String, key: String) = get("$root/videos/$jobId", key)

        override fun pollOf(body: JsonObject): Poll = when (body.at("status")) {
            "completed" -> body.at("metadata", "url")?.let { Poll.Done(it) } ?: Poll.Failed("no video URL")
            "failed" -> Poll.Failed(body.at("error", "message") ?: "video task failed")
            "in_progress" -> Poll.Waiting(VideoJobStage.Running)
            else -> Poll.Waiting(VideoJobStage.Queued)
        }
    }
}


/** Tencent TokenHub Hunyuan video API: POST /v1/wand/hunyuan-video/generation, poll /v1/wand/hunyuan-video/tasks/{id}. */
object HunyuanVideo : VideoBackend {
    override val id = "hunyuan-video"
    override val modelHint = "hy-video-v1.5"
    override val models = listOf("hy-video-v1.5")
    private val HOSTS = setOf("tokenhub.tencentmaas.com", "tokenhub-intl.tencentcloudmaas.com")

    override fun serves(baseUrl: String) = gatewayHost(baseUrl)?.host in HOSTS

    override fun capabilities(model: String): VideoCapabilities = VideoCapabilities(
        durations = 5..5,
        aspects = setOf("16:9", "9:16", "1:1", "4:3", "3:4"),
        resolutions = setOf("720p"),
        supportsFirstFrame = true,
        firstFrameKeepsAspect = true,
        supportsAudio = true,
    )

    override fun create(endpoint: VideoEndpoint): VideoModel = Model(endpoint, capabilities(endpoint.model))

    private class Model(e: VideoEndpoint, caps: VideoCapabilities) : AsyncVideoModel(e, caps, pollMs = 8_000) {
        private val root = origin(e.baseUrl)

        override fun submitRequest(request: VideoRequest, key: String): Request = post("$root/v1/wand/hunyuan-video/generation", key, buildJsonObject {
            put("model", model)
            put("prompt", request.prompt)
            put("duration", request.durationSec)
            if (request.firstFrame == null) put("aspect_ratio", request.aspect)
            put("resolution", request.resolution)
            request.firstFrameDataUrl()?.let { image -> put("image", image) }
        })

        override fun jobIdOf(body: JsonObject) = body.at("task_id")

        override fun pollRequest(jobId: String, key: String) = get("$root/v1/wand/hunyuan-video/tasks/$jobId", key)

        override fun pollOf(body: JsonObject): Poll = when (body.at("status")) {
            "succeeded" -> body.at("videos", "url")?.let { Poll.Done(it) } ?: Poll.Failed("no video URL")
            "failed" -> Poll.Failed(body.at("error", "message") ?: "video task failed")
            "running" -> Poll.Waiting(VideoJobStage.Running)
            else -> Poll.Waiting(VideoJobStage.Queued)
        }
    }
}
