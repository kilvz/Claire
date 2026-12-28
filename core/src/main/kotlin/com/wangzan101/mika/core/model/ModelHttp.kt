package com.wangzan101.mika.core.model

import com.wangzan101.mika.core.net.jsonObjectOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Used by places outside the chat adapters that must report errors the same way (e.g. speech-to-text): send a request and convert the HTTP status and error content into a [ModelError].
 * The mapping was moved over from the adapters unchanged; the adapters call this instead so there are not two copies drifting apart.
 */
object ModelHttp {
    class Reply(val status: Int, val retryAfter: String?, val body: String) {
        val ok: Boolean get() = status in 200..299
    }

    /** Send the request and read the whole reply; a network failure throws [ModelError.Network], cancelling the coroutine cancels the request. */
    suspend fun send(http: OkHttpClient, request: Request): Reply =
        HttpSupport.execute(http, request).let { Reply(it.status, it.retryAfter, it.body) }

    /**
     * Error mapping shared by the four conversation protocols (Chat Completions, Responses, Anthropic, Gemini): the same gateway
     * reached over another protocol maps the same error to the same class, so compaction, retry and key rotation do not change with the protocol. Each protocol only adds its own few cases before or after it. Unrecognized is null, and the caller then
     * recognizes it in its own way, finally falling back to [fallback].
     *
     * First check whether the content says "this model won't work" ([ModelAccessErrors]) or reasoning effort was rejected ([reasoningEffortRejected]), then recognize by status and
     * content ([statusError]).
     */
    fun commonError(status: Int, retryAfter: String?, body: String, model: String, payloadIsContext: Boolean = true): ModelError? =
        ModelAccessErrors.of(status, body, model) ?: reasoningEffortRejected(status, body)
            ?: statusError(status, retryAfter, body, model, payloadIsContext)

    /**
     * The half of [commonError] that recognizes by status and content. Order matters: quota exhausted comes before 429 and 403 (403 / 429 with `insufficient_quota` is quota,
     * not an invalid key or rate limiting), and 401 is always a key problem.
     * [payloadIsContext]: whether HTTP 413 counts as context too long. A conversation request's size is the context, so yes; for audio/image upload endpoints (transcription, image generation...)
     * a 413 means the file is too large, so no.
     */
    fun statusError(status: Int, retryAfter: String?, body: String, model: String, payloadIsContext: Boolean = true): ModelError? = when {
        status == 400 && errorCode(body) in Refusal.ERROR_CODES -> ModelError.ContentRefused()
        status == 401 -> ModelError.Auth()
        status == 402 || QUOTA_USED_UP.any { it in body } -> ModelError.QuotaExceeded()
        status == 429 -> ModelError.RateLimited(HttpSupport.retryAfterMs(retryAfter, body))
        (status == 413 && payloadIsContext) || PROMPT_TOO_LONG in body || contextTooLong(status, body) -> ModelError.ContextTooLong()
        status == 404 -> ModelError.ModelNotFound(model, ModelAccessErrors.jsonDetail(body))
        status == 403 -> ModelError.Auth()
        status == 529 || OVERLOADED in body -> ModelError.Server(529)
        else -> null
    }

    /** Error mapping for conversation adapters: [commonError], unrecognized falls to [fallback]. */
    fun chatError(status: Int, retryAfter: String?, body: String, model: String): ModelError =
        commonError(status, retryAfter, body, model) ?: fallback(status, body)

    /**
     * Error mapping for OpenAI-compatible non-conversation endpoints (transcription, speech, image generation, video): the same set as conversation ([commonError]), except 413 is not context too long.
     * [model] is the requested model name. HTTP errors (>= 400) with no more specific meaning all map to [ModelError.Server] (MK-1 batch 2: classification by status code,
     * not by whether the body parses, so the fallback chain holds); only unparseable content on HTTP 200 is [ModelError.BadResponse].
     */
    fun openAiError(status: Int, retryAfter: String?, body: String, model: String): ModelError =
        commonError(status, retryAfter, body, model, payloadIsContext = false) ?: fallback(status, body)

    /**
     * Recognition of error codes in errors (HTTP error `error.code` / `error.type`, error frames in streams) shared by the four protocols; [message] is the server's own wording.
     * Codes only one vendor has (subscription quota, model not found needing the model name...) are added by that vendor itself. Unrecognized is null.
     */
    fun codeError(code: String?, message: String? = null): ModelError? = when (code) {
        null -> null
        in Refusal.ERROR_CODES -> ModelError.ContentRefused()
        "context_length_exceeded" -> ModelError.ContextTooLong()
        "insufficient_quota" -> ModelError.QuotaExceeded()
        "rate_limit_error", "rate_limit_exceeded" -> ModelError.RateLimited(HttpSupport.retryAfterMs(null, message))
        OVERLOADED -> ModelError.Server(529, message)
        // OpenAI-compatible server_error and Anthropic api_error are both transient upstream failures, retryable like HTTP 5xx.
        "server_error", "api_error" -> ModelError.Server(500, message)
        else -> null
    }

    /** Wording in content saying account quota or balance is used up (OpenAI-family error codes, Anthropic's phrasing). */
    private val QUOTA_USED_UP = listOf("insufficient_quota", "credit balance is too low")
    /** Anthropic's wording for context too long; compatible gateways relaying its models copy it verbatim. */
    private const val PROMPT_TOO_LONG = "prompt is too long"
    private const val OVERLOADED = "overloaded_error"

    /** Closing fallback when each vendor's error mapping cannot identify the cause: 5xx is a server error, other >= 400 carry the error detail, otherwise the reply cannot be read. */
    fun fallback(status: Int, body: String): ModelError = when {
        status in 500..599 -> ModelError.Server(status)
        status >= 400 -> ModelError.Server(status, ModelAccessErrors.detail(body))
        else -> ModelError.BadResponse("HTTP $status ${body.takeWhole(200)}")
    }

    /**`error.code` (`error.type` if not available) in the error content; if not read, it is null.*/
    private fun errorCode(body: String): String? {
        val error = json.jsonObjectOrNull(body)?.get("error") as? JsonObject ?: return null
        return ((error["code"] ?: error["type"]) as? JsonPrimitive)?.contentOrNull
    }

    /**Error frames in HTTP 200 SSE are also handed over to retry and backup according to HTTP error classification.*/
    fun streamError(root: JsonObject): ModelError? {
        val error = root["error"] ?: return null
        val errorObject = error as? JsonObject
        val type = (errorObject?.get("type") as? JsonPrimitive)?.contentOrNull
            ?: (root["type"] as? JsonPrimitive)?.contentOrNull
        val detail = (errorObject?.get("message") as? JsonPrimitive)?.contentOrNull
        val code = (errorObject?.get("code") as? JsonPrimitive)?.contentOrNull
        if (code in Refusal.ERROR_CODES || type in Refusal.ERROR_CODES) return ModelError.ContentRefused()
        return codeError(code, detail) ?: codeError(type, detail)
            ?: if (saysContextTooLong(error.toString())) ModelError.ContextTooLong()
            else ModelError.BadResponse(error.toString().takeWhole(200))
    }

    /** An HTTP 400 error saying the request exceeds the model's context (see [saysContextTooLong]). Shared by the OpenAI-compatible, Responses and Anthropic APIs; a locally run service may expose all three. */
    fun contextTooLong(status: Int, body: String): Boolean = status == 400 && saysContextTooLong(body)

    /** HTTP 400 explicitly stating the reasoning effort parameter is invalid. Only the parameter name or a complete protocol field is accepted, no guessing from arbitrary "unsupported" text. */
    fun reasoningEffortRejected(status: Int, body: String): ModelError.ReasoningEffortRejected? {
        if (status != 400) return null
        val root = runCatching { json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        val error = root?.get("error") as? JsonObject
        val param = (error?.get("param") as? JsonPrimitive)?.contentOrNull ?: (root?.get("param") as? JsonPrimitive)?.contentOrNull
        val lower = body.lowercase()
        val namesParameter = param in setOf("reasoning.effort", "reasoning_effort") ||
            (param == null && ("reasoning.effort" in lower || "reasoning_effort" in lower))
        val rejected = listOf("invalid", "unsupported", "not supported", "unknown").any { it in lower }
        return if (namesParameter && rejected) ModelError.ReasoningEffortRejected(ModelAccessErrors.detail(body)) else null
    }

    /**
     * The error content says the request exceeds the model's context. Providers word it differently (`context_length_exceeded`, "maximum context length",
     * "exceeds the available context size", "is longer than the model's context length", "exceeds the context window",
     * "is greater than the context length", "is longer than the maximum model length" when images are attached…):
     * matches "exceed / longer than / larger than / greater than / max" followed shortly after (in the same sentence) by context length, size, limit, window or model length, case-insensitive;
     * the previously recognized `context_length` and "maximum context" are unchanged; also recognizes an older locally run service's "loaded with context length of only".
     * A mention of "context window" alone does not count: the error may echo wording from the request.
     */
    internal fun saysContextTooLong(text: String): Boolean = CONTEXT_TOO_LONG.containsMatchIn(text)

    private val CONTEXT_TOO_LONG = Regex(
        """(?:exceed|longer than|larger than|greater than|max)[^.\n]{0,40}?(?:context[ _](?:length|size|limit|window)|model[ _]length)|context_length|maximum context|context length of only""",
        RegexOption.IGNORE_CASE,
    )

    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Gemini responds to HTTP 400 (INVALID_ARGUMENT) for invalid Keys, and the reason is written in the content: `error.details[*].reason` Yes
     *`API_KEY_INVALID`, or `error.message` clearly says "API key not valid". Only these two types are considered Key invalid.;
     *Other 400s (illegal parameters, incorrectly written model names, rejected content, etc.) cannot be misjudged as authentication issues.。
     */
    fun isGeminiInvalidKey(status: Int, body: String): Boolean {
        if (status != 400) return false
        val error = json.jsonObjectOrNull(body)?.get("error") as? JsonObject
        val reasons = (error?.get("details") as? JsonArray)?.mapNotNull { detail ->
            ((detail as? JsonObject)?.get("reason") as? JsonPrimitive)?.contentOrNull
        }.orEmpty()
        if (reasons.any { it == "API_KEY_INVALID" }) return true
        val message = (error?.get("message") as? JsonPrimitive)?.contentOrNull ?: body
        return "API_KEY_INVALID" in message || "API key not valid" in message
    }

    /**Wrong mapping of Gemini native interfaces.*/
    fun geminiError(status: Int, retryAfter: String?, body: String, model: String): ModelError {
        val err = json.jsonObjectOrNull(body)?.get("error") as? JsonObject
        val st = (err?.get("status") as? JsonPrimitive)?.contentOrNull.orEmpty()
        val msg = (err?.get("message") as? JsonPrimitive)?.contentOrNull ?: body
        val lower = msg.lowercase()
        // Three Gemini-specific cases: an invalid key returns 400 + API_KEY_INVALID, not a problem with the request itself, so treat it as an auth failure; only a bad key gets exhausted and swapped for the next one;
        // the 429 for a model with zero quota is already mapped as unusable by the shared mapping; other 429s and RESOURCE_EXHAUSTED are treated as retryable rate limiting (its rate-limit and quota wording is mixed, so they cannot be reliably distinguished);
        // for context too long it says the token count is exceeded
        return commonError(status, retryAfter, body, model) ?: when {
            isGeminiInvalidKey(status, body) -> ModelError.Auth()
            st == "RESOURCE_EXHAUSTED" -> ModelError.RateLimited(HttpSupport.retryAfterMs(retryAfter, msg))
            status == 400 && lower.contains("token") &&
                (lower.contains("exceed") || lower.contains("too long") || lower.contains("maximum")) -> ModelError.ContextTooLong()
            else -> fallback(status, body)
        }
    }
}
