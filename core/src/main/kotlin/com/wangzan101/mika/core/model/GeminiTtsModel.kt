package com.wangzan101.mika.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Gemini TTS: generateContent + `responseModalities: ["AUDIO"]` + a prebuilt voice in speechConfig.
 * The common response is raw PCM as `audio/L16`; here it is wrapped into WAV using the sample rate from the mime type, and other audio formats are recognized by their file header.
 */
class GeminiTtsModel(
    baseUrl: String = "https://generativelanguage.googleapis.com",
    private val apiKey: String,
    private val model: String,
    override val capabilities: TtsCapabilities,
    private val http: OkHttpClient,
    private val headers: Map<String, String> = emptyMap(),
    private val keySupplier: (() -> String?)? = null,
    /**When the key is rejected by the upstream (429/401/403), an HTTP status code callback is provided; the wiring department determines cooling (429) or exhaustion (401/403) based on the status.*/
    private val onKeyRejected: ((key: String, retryAfterMs: Long?, status: Int) -> Unit)? = null,
) : TtsModel {
    override val name: String get() = model
    //Remove the /v1beta at the end of the address to avoid spelling it like /v1beta/v1beta/models/…
    private val endpoint = baseUrl.trim().trimEnd('/').removeSuffix("/v1beta") + "/v1beta/models/$model:generateContent"
    private val json = Json { ignoreUnknownKeys = true }

    private fun resolveKey(): String = keySupplier?.invoke()?.takeIf { it.isNotBlank() } ?: apiKey

    override suspend fun synthesize(request: TtsRequest): TtsResponse {
        val text = request.text.trim()
        if (text.isEmpty()) throw TtsError.Unsupported("text is empty")
        if (text.length > capabilities.maxChars) throw TtsError.Unsupported("text is longer than ${capabilities.maxChars} characters")
        val voice = request.voice ?: capabilities.voices?.firstOrNull() ?: throw TtsError.Unsupported("voice is required")
        capabilities.voices?.let { if (voice !in it) throw TtsError.Unsupported("voice $voice is not supported") }
        val payload = buildJsonObject {
            putJsonArray("contents") {
                add(buildJsonObject {
                    putJsonArray("parts") { add(buildJsonObject { put("text", text) }) }
                })
            }
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") { add("AUDIO") }
                putJsonObject("speechConfig") {
                    putJsonObject("voiceConfig") {
                        putJsonObject("prebuiltVoiceConfig") { put("voiceName", voice) }
                    }
                }
            }
        }
        return withKeyRotationOnFailure(::resolveKey, onKeyRejected) { key ->
            val req = Request.Builder().url(endpoint)
                .withHeaders(headers)
                .headerOrReject("x-goog-api-key", key.orEmpty())
                .postInference(InferenceProtocol.Gemini, payload)
                .build()
            val response = HttpSupport.execute(http, req)
            if (response.status !in 200..299) {
                throw ModelHttp.geminiError(response.status, response.retryAfter, response.body, model)
            }
            parse(response.body)
        }
    }

    private fun parse(body: String): TtsResponse {
        val root = try { json.parseToJsonElement(body).jsonObject } catch (e: Exception) {
            throw ModelError.BadResponse(e.message.orEmpty().take(200), e)
        }
        Refusal.check(Refusal.geminiBlocked(root))
        val candidates = root["candidates"] as? JsonArray ?: throw ModelError.BadResponse("missing candidates")
        for (candidateEl in candidates) {
            val candidate = candidateEl as? JsonObject ?: continue
            val parts = (candidate["content"] as? JsonObject)?.get("parts") as? JsonArray
            parts?.forEach { partEl ->
                val inline = (partEl as? JsonObject)?.get("inlineData") as? JsonObject ?: return@forEach
                val data = (inline["data"] as? JsonPrimitive)?.contentOrNull ?: return@forEach
                val declared = (inline["mimeType"] as? JsonPrimitive)?.contentOrNull
                val bytes = decodeBase64Audio(data, declared)
                checkTtsSize(bytes)
                val pcm = declared?.contains("L16", ignoreCase = true) == true ||
                    declared?.contains("pcm", ignoreCase = true) == true
                return if (pcm) {
                    val rate = pcmRateOf(declared)
                    TtsResponse(wrapPcm16Wav(bytes, rate), "audio/wav", rate)
                } else {
                    val mime = audioMimeOrBad(bytes, declared)
                    TtsResponse(bytes, mime)
                }
            }
            val refused = (candidate["finishReason"] as? JsonPrimitive)?.contentOrNull in Refusal.GEMINI_FINISHES
            if (refused) throw ModelError.ContentRefused()
        }
        throw ModelError.BadResponse("no audio in response")
    }
}
