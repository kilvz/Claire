package com.wangzan101.mika.core.model

import com.wangzan101.mika.core.net.jsonObjectOrNull
import com.wangzan101.mika.core.net.str
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The Bearer token sent with requests. A true [fresh] means the previous one was rejected (HTTP 401) and a new one must be
 * obtained first; if that fails a [ModelError] is thrown.
 * Null when there is no token (local services). When [refreshable] is false (a fixed API key), no retry happens after rejection.
 */
interface BearerToken {
    val refreshable: Boolean get() = false
    suspend fun get(fresh: Boolean): String?

    companion object {
        /** A fixed API key. */
        fun fixed(key: String?): BearerToken = object : BearerToken {
            override suspend fun get(fresh: Boolean): String? = key
        }
    }
}

/** OpenAI Responses' explicit speed tiers; when none is selected the server decides. */
enum class OpenAiServiceTier(val requestValue: String) {
    Fast("priority"),
    Ultrafast("ultrafast"),
}

/**
 * OpenAI Responses interface (`POST {base}/responses`), always streaming, does not store conversations on the server (`store:false`): put the context to be used every time
 *Send it in the `input` array, put the system prompt word in `instructions`, and change the system message in the conversation to developer message (some servers do not accept system message entries)。
 *The tool is a function tool (`strict:false`, Claire's parameter schema is not written in strict mode); the result is returned to the model in `function_call_output`。
 *Thinking intensity and speed are only sent `reasoning.effort` and `service_tier` respectively when the user selects them. Temperature is not sent; upper limit of recovery (`max_output_tokens`)
 *It will only be sent when the upper limit is specified in the model data ([OutputLimit.known]). The ChatGPT package will not be accepted or sent.。
 *
 * Thinking about the inference model: request the encrypted thinking content (`include: reasoning.encrypted_content`), which exists as is in the first tool call of this round
 *In [Part.ToolCall.opaque], when playing back, put it back to the front of the tool call, and the model will continue the idea of the previous step; for the round that only gives text answers, there is no need to continue thinking, and there is no need to continue thinking.。
 * When the caller executes only one tool call per turn ([SingleToolCall]), requests with tools send `parallel_tool_calls: false`.
 * `include`, `parallel_tool_calls`, `prompt_cache_key` and `max_output_tokens` are all optional fields: when the server names one, drop it and resend,
 * and this model omits it from then on (see [OptionalFields]).
 * When [promptCacheKey] (the conversation's session id [ModelSession.id]) is given, send `prompt_cache_key`: OpenAI routes requests to the same place by the prompt prefix and this key,
 * all users share the same system prompt and tools; without the key, the steps of one conversation land on different machines and the cache almost never hits.
 *
 * Success counts only on `response.completed` (or `response.incomplete`); a stream that disconnects before that is treated as a
 * network failure (and retried).
 * When [chatGptPlan] is true the request uses the user's ChatGPT plan quota: HTTP 429 means the quota is used up and 403 means
 * the account cannot be used this way; neither is retried.
 * [accountLogin] is the name of the other provider whose account was used to sign in (e.g. xAI): HTTP 403 means the subscription
 * tier cannot use this API ([ModelError.AccountPlanNotAllowed]).
 */
class ResponsesModel(
    baseUrl: String,
    private val token: BearerToken,
    private val model: String,
    override val capabilities: Capabilities,
    private val http: OkHttpClient,
    private val chatGptPlan: Boolean = false,
    /**Each request carries headers (see [ClientHeaders]); the token header is added by the adapter itself.*/
    private val headers: Map<String, String> = emptyMap(),
    /** null uses the server default; when the server rejects the selected tier the error is reported as usual, without silently switching tiers and retrying. */
    private val reasoningEffort: String? = null,
    private val accountLogin: String? = null,
    private val serviceTier: OpenAiServiceTier? = null,
    /** Fixed API Key path: take one from the key pool for each request; null means use [token] (subscription login, account login). */
    private val keySupplier: (() -> String?)? = null,
    /** Each key's result is reported to the key pool ledger: on rejection (429/401/403) with the HTTP status code, on success just a ping (see [KeyLedger]). */
    private val keyLedger: KeyLedger? = null,
    /** The conversation session id sent as `prompt_cache_key`; null means don't send it. */
    private val promptCacheKey: String? = null,
) : ChatAdapter() {
    override val name: String get() = model
    private val endpoint = baseUrl.trim().trimEnd('/') + "/responses"
    private val maxOutputTokens = if (chatGptPlan) null else OutputLimit.known(capabilities)
    private val optional = OptionalFields()

    override suspend fun send(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
        sendStreaming(system, messages, tools) {}

    override suspend fun sendStreaming(
        system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
    ): ModelReply {
        var fresh = false
        val single = SingleToolCall.active() && tools.isNotEmpty()
        val supplier = keySupplier
        val sent = listOfNotNull(
            INCLUDE,
            PARALLEL_TOOL_CALLS.takeIf { single }?.let { OptionalFields.Field(it) },
            PROMPT_CACHE_KEY.takeIf { promptCacheKey != null }?.let { OptionalFields.Field(it) },
            MAX_OUTPUT_TOKENS.takeIf { maxOutputTokens != null }?.let { OptionalFields.Field(it) },
        )
        while (true) {
            var stream = ResponsesStream(onText, ::errorOf)
            val bearer = token.get(fresh)
            // The resend for a named optional field is innermost; the fixed-key resend with the next key wraps around it
            suspend fun send(key: String?): RawResponse = optional.send(sent,
                { OptionalFields.unexplained(it, httpError(it.status, it.retryAfter, it.body, errorBody(it.body))) }) { omit ->
                stream = ResponsesStream(onText, ::errorOf)
                HttpSupport.stream(http, request(key, system, messages, tools, omit, single), stream::accept)
            }
            val (status, retryAfter, text) = if (supplier == null) send(bearer) else {
                //Fixed Key: First classify according to the adapter's own statement (401 means that the key is rejected, insufficient balance, model has no rights, etc. are not counted),
                //Only with true authentication/true current limiting can the account be replaced and reissued according to the accounting in the pool. It is the same set as other conversation adapters.
                requestWithKeyRotation({ supplier.invoke()?.takeIf { it.isNotBlank() } ?: bearer }, keyLedger,
                    { status, retryAfter, text -> httpError(status, retryAfter, text, errorBody(text)) }, ::send)
            }
            if (status in 200..299) {
                if (text.isNotEmpty()) return whole(stream.fromBody(text), onText)
                return stream.finish()
            }
            // A 401 with a fixed key means this key was rejected, and the next key from the pool was already tried above; we only get here when no other key is available, so report the error as usual
            if (status == 401 && token.refreshable && !fresh) fresh = true
            else throw httpError(status, retryAfter, text, errorBody(text))
        }
    }

    /** [omit] is the set of optional fields not sent this time (see [OptionalFields]); [single] means the caller executes only one tool call per turn. */
    internal fun body(
        system: String, messages: List<Message>, tools: List<ToolSpec>, omit: Set<String> = emptySet(), single: Boolean = false,
    ): JsonObject =
        buildJsonObject {
            put("model", model)
            if (system.isNotEmpty()) put("instructions", system)
            put("input", JsonArray(messages.flatMap(::serialize)))
            if (tools.isNotEmpty()) putJsonArray("tools") { tools.forEach { add(toolJson(it)) } }
            if (single && tools.isNotEmpty() && PARALLEL_TOOL_CALLS !in omit) put(PARALLEL_TOOL_CALLS, false)
            put("store", false)
            put("stream", true)
            if (PROMPT_CACHE_KEY !in omit) promptCacheKey?.let { put(PROMPT_CACHE_KEY, it) }
            if (MAX_OUTPUT_TOKENS !in omit) maxOutputTokens?.let { put(MAX_OUTPUT_TOKENS, it) }
            reasoningEffort?.let { effort -> putJsonObject("reasoning") { put("effort", effort) } }
            serviceTier?.let { put("service_tier", it.requestValue) }
            if (INCLUDE.name !in omit) putJsonArray(INCLUDE.name) { add(ENCRYPTED_REASONING) }
        }

    private suspend fun request(
        bearer: String?, system: String, messages: List<Message>, tools: List<ToolSpec>, omit: Set<String>, single: Boolean,
    ): Request =
        Request.Builder().url(endpoint)
            .header("Accept", "text/event-stream")
            .postInference(InferenceProtocol.Responses, body(system, messages, tools, omit, single)) {
                if (chatGptPlan || endpoint.toHttpUrlOrNull()?.host == "api.openai.com") "openai" else "openai_compatible"
            }
            .build().withHeaders(headers, bearer)

    private fun toolJson(t: ToolSpec): JsonObject = buildJsonObject {
        put("type", "function")
        put("name", t.name)
        put("description", t.description)
        put("parameters", schemaOf(t))
        put("strict", false)
    }

    /** One internal message expands into several `input` items: the assistant's text, thinking and tool calls; each tool result gets its own item; text and images are combined into one message. */
    private fun serialize(m: Message): List<JsonObject> {
        if (m.role == Role.Assistant) return assistantItems(m)
        val out = mutableListOf<JsonObject>()
        m.parts.filterIsInstance<Part.ToolResult>().forEach { r ->
            out += buildJsonObject { put("type", "function_call_output"); put("call_id", r.callId); put("output", r.content) }
        }
        val rest = m.parts.filter { it is Part.Text || it is Part.Image }
        if (rest.isNotEmpty()) out += buildJsonObject {
            put("type", "message")
            put("role", if (m.role == Role.System) "developer" else "user")
            putJsonArray("content") {
                rest.forEach { p ->
                    addJsonObject {
                        if (p is Part.Image && capabilities.vision) {
                            put("type", "input_image"); put("image_url", "data:${p.mime};base64,${p.pngBase64}")
                        } else {
                            put("type", "input_text"); put("text", if (p is Part.Text) p.text else IMAGE_OMITTED)
                        }
                    }
                }
            }
        }
        return out
    }

    private fun assistantItems(m: Message): List<JsonObject> {
        val calls = m.parts.filterIsInstance<Part.ToolCall>()
        val reasoning = calls.mapNotNull { it.opaque }.flatMap { o ->
            runCatching { json.parseToJsonElement(o) as? JsonArray }.getOrNull().orEmpty().filterIsInstance<JsonObject>()
        }
        val text = m.parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text }
        return buildList {
            addAll(reasoning)
            if (text.isNotEmpty()) add(buildJsonObject {
                put("type", "message"); put("role", "assistant")
                putJsonArray("content") { addJsonObject { put("type", "output_text"); put("text", text) } }
            })
            calls.forEach { c ->
                add(buildJsonObject { put("type", "function_call"); put("call_id", c.id); put("name", c.name); put("arguments", ToolArgs.wire(c.argsJson)) })
            }
        }
    }

    internal data class ErrorBody(val code: String?, val message: String, val param: String?)

    private fun errorBody(text: String): ErrorBody? {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val e = root["error"] as? JsonObject
        if (e != null) return ErrorBody(e.str("code") ?: e.str("type"), e.str("message").orEmpty(), e.str("param"))
        return root.str("detail")?.let { ErrorBody(null, it, null) }
    }

    /**
     * `response.failed` / `error` in the stream, and `error.code` in the body when HTTP fails. First recognise the ones specific to this API (subscription quota, speed tier,
     * model not found); the rest go through the code table shared by the four protocols ([ModelHttp.codeError]). Unrecognised codes are null.
     * [retryAfter] is the HTTP `Retry-After` header (stream errors don't have one); how long to wait on rate limits looks at it first, then at "try again in Ns" in the message.
     */
    private fun errorOf(code: String?, message: String, param: String?, retryAfter: String? = null): ModelError? {
        if (serviceTier != null && param == "service_tier") {
            return ModelError.ServiceTierRejected(ModelAccessErrors.clip(message))
        }
        return when (code) {
            "subscription_sharing_usage_limit_exceeded" -> ModelError.ChatGptLimitReached()
            "subscription_sharing_user_not_eligible" -> ModelError.ChatGptNotEligible(message.takeWhole(200))
            // The server is temporarily unavailable: keep the login and try again later
            "subscription_sharing_usage_unavailable", "subscription_sharing_user_unavailable" -> ModelError.Server(503)
            "subscription_sharing_unsupported_capability" -> ModelError.BadResponse("The server does not support ${param ?: "an item"} in the request")
            "subscription_sharing_route_not_supported" -> ModelError.BadResponse("The server does not support this endpoint")
            "subscription_sharing_invalid_user", "chatpass_v2_scope_not_authorized", "chatpass_v2_invalid_authorization_context" ->
                ModelError.Auth()
            "rate_limit_exceeded" -> if (chatGptPlan) ModelError.ChatGptLimitReached() else ModelError.RateLimited(HttpSupport.retryAfterMs(retryAfter, message))
            "model_not_found" -> ModelError.ModelNotFound(model, ModelAccessErrors.clip(message))
            else -> ModelHttp.codeError(code, message)
        }
    }

    private fun httpError(status: Int, retryAfter: String?, body: String, err: ErrorBody?): ModelError =
        err?.let { errorOf(it.code, it.message, it.param, retryAfter) }
            // The account sign-in already verified the identity: a 403 with no recognizable error code means an insufficient plan tier, not a wrong key or a model that is not enabled
            ?: (if (status == 403 && accountLogin != null) ModelError.AccountPlanNotAllowed(accountLogin, err?.message.orEmpty().takeWhole(200)) else null)
            ?: ModelHttp.reasoningEffortRejected(status, body)
            ?: ModelAccessErrors.of(status, body, model)
            // ChatGPT plan: 403 means the account can't be used this way, 429 means the quota is maxed out; the rest is the same as other conversation protocols
            ?: (if (chatGptPlan && status == 403) ModelError.ChatGptNotEligible(err?.message.orEmpty().takeWhole(200)) else null)
            ?: (if (chatGptPlan && status == 429) ModelError.ChatGptLimitReached() else null)
            ?: ModelHttp.statusError(status, retryAfter, body, model)
            ?: ModelHttp.fallback(status, body)

    private companion object {
        const val ENCRYPTED_REASONING = "reasoning.encrypted_content"
        const val PARALLEL_TOOL_CALLS = "parallel_tool_calls"
        const val PROMPT_CACHE_KEY = "prompt_cache_key"
        const val MAX_OUTPUT_TOKENS = "max_output_tokens"
        /** The encrypted reasoning optional field: an error whose `error.param` is `include`, or whose body mentions `reasoning.encrypted_content`, counts as naming it. */
        val INCLUDE = OptionalFields.Field("include", listOf(ENCRYPTED_REASONING))
    }
}


/**
 * Reads the Responses event stream: `response.output_text.delta` is text in pieces, `response.output_item.done` is one finished
 * item (message, tool call, thinking), `response.completed` / `response.incomplete` finish it, and `response.failed` / `error`
 * are failures.
 */
private class ResponsesStream(
    private val onText: (String) -> Unit,
    private val errorOf: (String?, String, String?) -> ModelError?,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val visible = StringBuilder()
    private val items = mutableListOf<JsonObject>()
    private var final: JsonObject? = null
    private var incomplete = false

    fun accept(data: String): Boolean {
        if (data == "[DONE]") return false
        val root = json.jsonObjectOrNull(data)
            ?: throw ModelError.BadResponse("Streaming response is not valid JSON", inStream = true)
        when (root.str("type")) {
            "response.output_text.delta" -> root.str("delta")?.takeIf { it.isNotEmpty() }?.let {
                visible.append(it)
                onText(visible.toString())
            }
            "response.output_item.done" -> (root["item"] as? JsonObject)?.let { items += it }
            "response.completed" -> final = root["response"] as? JsonObject ?: JsonObject(emptyMap())
            "response.incomplete" -> {
                final = root["response"] as? JsonObject ?: JsonObject(emptyMap())
                incomplete = true
            }
            "response.failed" -> throw failure((root["response"] as? JsonObject)?.get("error") as? JsonObject)
            "error" -> throw failure(root["error"] as? JsonObject ?: root)
        }
        return final != null
    }

    private fun failure(e: JsonObject?): ModelError {
        val code = e?.str("code")
        val message = e?.str("message").orEmpty()
        return errorOf(code, message, e?.str("param")) ?: ModelError.BadResponse(listOfNotNull(code, message.takeWhole(200)).joinToString(" "))
    }

    /** The server did not reply as a stream and returned the whole response object directly. */
    fun fromBody(text: String): ModelReply {
        val root = json.jsonObjectOrNull(text)
            ?: throw ModelError.BadResponse("The response content is not valid JSON")
        (root["error"] as? JsonObject)?.let { throw failure(it) }
        final = root
        incomplete = root.str("status") == "incomplete"
        return finish(streamed = false)
    }

    /**[streamed]: The content is saved from the event stream (if you can’t read the problem in the stream, see [ModelError.BadResponse.inStream]), it is not given in full.*/
    fun finish(streamed: Boolean = true): ModelReply {
        //The connection was disconnected before response.completed/response.incomplete.
        val response = final ?: throw ModelError.StreamCut()
        val output = items.ifEmpty { (response["output"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty() }
        val reasoning = mutableListOf<JsonObject>()
        val thinking = StringBuilder()
        val text = StringBuilder()
        var refusal = false
        val calls = mutableListOf<Part.ToolCall>()
        output.forEach { item ->
            when (item.str("type")) {
                "reasoning" -> {
                    (item["summary"] as? JsonArray)?.forEach { s -> (s as? JsonObject)?.str("text")?.let(thinking::append) }
                    // For replay: drop the id and status that only mean something on the server, keep the encrypted thinking
                    if (item["encrypted_content"] != null) reasoning += JsonObject(item - "id" - "status")
                }
                "message" -> (item["content"] as? JsonArray)?.forEach { c ->
                    val o = c as? JsonObject ?: return@forEach
                    when (o.str("type")) {
                        "output_text" -> o.str("text")?.let(text::append)
                        "refusal" -> refusal = true
                    }
                }
                "function_call" -> {
                    val id = item.str("call_id") ?: throw ModelError.BadResponse("Tool call missing number", inStream = streamed)
                    val name = item.str("name") ?: throw ModelError.BadResponse("Tool call is missing name", inStream = streamed)
                    calls += Part.ToolCall(id, name, item.str("arguments")?.ifEmpty { null } ?: "{}")
                }
            }
        }
        if (text.isEmpty() && visible.isNotEmpty()) text.append(visible)
        val reason = (response["incomplete_details"] as? JsonObject)?.str("reason")
        Refusal.check(refusal || (incomplete && reason == Refusal.CHAT_FINISH))
        val withReasoning = if (reasoning.isNotEmpty() && calls.isNotEmpty()) {
            listOf(calls.first().copy(opaque = JsonArray(reasoning).toString())) + calls.drop(1)
        } else calls
        val parts = buildList {
            if (thinking.isNotEmpty()) add(Part.Thinking(thinking.toString()))
            if (text.isNotEmpty()) add(Part.Text(text.toString()))
            addAll(withReasoning)
        }
        val stop = when {
            calls.isNotEmpty() -> StopReason.ToolUse
            incomplete && reason == "max_output_tokens" -> StopReason.MaxTokens
            incomplete -> StopReason.Other
            else -> StopReason.EndTurn
        }
        return ModelReply(parts, stop, usageOf(response["usage"]))
    }

    private fun usageOf(el: JsonElement?): Usage? {
        val u = el as? JsonObject ?: return null
        fun int(o: JsonObject?, k: String) = (o?.get(k) as? JsonPrimitive)?.intOrNull
        val input = int(u, "input_tokens") ?: return null
        val cached = int(u["input_tokens_details"] as? JsonObject, "cached_tokens")
        val output = int(u, "output_tokens") ?: 0
        val reasoning = (int(u["output_tokens_details"] as? JsonObject, "reasoning_tokens") ?: 0).coerceIn(0, output)
        return Usage(input, output, (cached ?: 0).coerceAtMost(input), reasoning, cacheReported = cached != null)
    }
}
