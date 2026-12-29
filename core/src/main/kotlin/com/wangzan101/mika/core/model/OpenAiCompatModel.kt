package com.wangzan101.mika.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * An OpenAI Chat Completions compatible endpoint (DeepSeek/Qwen/Kimi/GLM/OpenRouter/local services, etc.). Differences are
 * expressed only through [capabilities].
 *
 *Each company places the thinking content in different places: `reasoning_content`, `reasoning`, or `content` is a block array, thinking is in the `thinking` block。
 *Note down which address and location the received thinking comes from ([ReasoningVia], exists [Part.Thinking.opaque]), and put the request with the tool back to its original place.:
 * Some service providers require the tool to think before and after calling it and then send it back. If not, it will be rejected. Only responses received from this address will be sent back, and thoughts received from other sources will not be sent.
 * (Service providers that do not recognize this field will not receive it). [reasoningField] is the reasoning field specified in the model list (`reasoning_content` or
 *`reasoning`): Thoughts that are clearly written and of unknown origin (history saved in the old version) are also returned according to this。
 *When the thinking intensity is selected, `reasoning_effort` will be sent separately; if the service provider does not write the level in the list, the value will not be received here.。
 *
 * The reply upper limit is only sent when the upper limit is specified in the model data. `max_tokens` ([OutputLimit.known]) is sent. If not specified, the server defaults. Everyone has different opinions on it
 *(O series only recognizes `max_completion_tokens`, some service providers have their own upper limit). When the caller only executes one tool call per round ([SingleToolCall])
 * Requests with tools send `parallel_tool_calls: false`, which many unofficial providers don't recognize. Such optional fields are dropped and resent when the server names them,
 * and this model omits them from then on (see [OptionalFields]), so they never make requests fail.
 * When [promptCacheKey] (the conversation's conversation id) is given, `prompt_cache_key` is sent; OpenAI-family endpoints use it to route requests of the same conversation to one place and hit the prompt cache;
 * It is also an optional field; providers that don't recognize it drop it as above.
 */
class OpenAiCompatModel(
    baseUrl: String,
    private val apiKey: String?,
    private val model: String,
    override val capabilities: Capabilities,
    private val http: OkHttpClient,
    reasoningField: String? = null,
    /** Headers sent with every request (client identification, session ids the provider requires, etc., see [ClientHeaders]); the key header is added by the adapter itself. */
    private val headers: Map<String, String> = emptyMap(),
    /** The thinking effort selected by the user (`reasoning_effort`); null means it is not sent. */
    private val reasoningEffort: String? = null,
    private val keySupplier: (() -> String?)? = null,
    /** Each key's result is reported to the key pool ledger: rejections (429/401/403) carry the HTTP status code, successes report once (see [KeyLedger]). */
    private val keyLedger: KeyLedger? = null,
    /** The conversation id sent as `prompt_cache_key`; null means it is not sent. */
    private val promptCacheKey: String? = null,
) : ChatAdapter() {
    override val name: String get() = model
    private val endpoint = baseUrl.trimEnd('/') + "/chat/completions"
    private val declaredVia = ReasoningVia.ofField(reasoningField)
    private val maxTokens = OutputLimit.known(capabilities)
    private val optional = OptionalFields()
    /**
     * This endpoint's non-streaming reply acknowledges "wants to call tools" (`finishReason: tool_calls`) but gives no `tool_calls`
     * (the non-streaming channel conversion of compatible endpoints like AgentScope Platform is flawed). Once set, all requests go streaming, since the streaming channel is complete.
     */
    private val streamForToolCalls = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun resolveKey(): String? = keySupplier?.invoke()?.takeIf { it.isNotBlank() } ?: apiKey

    private companion object {
        val MARKABLE_ROLES = setOf("system", "user", "tool")
        val EPHEMERAL = buildJsonObject { put("type", "ephemeral") }
        /** The last item of an SSE stream: the reply counts as complete only once it arrives. */
        const val STREAM_DONE = "[DONE]"
        const val MAX_TOKENS = "max_tokens"
        const val PARALLEL_TOOL_CALLS = "parallel_tool_calls"
        const val PROMPT_CACHE_KEY = "prompt_cache_key"
        /** The usage option for streaming requests; some compatible endpoints can stream but don't recognize it. */
        const val STREAM_OPTIONS = "stream_options"
    }

    override suspend fun send(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
        // This endpoint acknowledges "wants to call tools" but gives no tool_calls (see [streamForToolCalls]): the streaming channel is complete,
        // so resend once via streaming and route this endpoint's requests through streaming from now on, not wasting another non-streaming request.
        if (streamForToolCalls.get()) return sendStreaming(system, messages, tools) {}
        // Tool calls leaked into the body text (see [LeakedToolMarkup]) are repaired first before judging: those do have calls, so they don't count as "no tool_calls"
        val reply = LeakedToolMarkup.repair(completeOnce(system, messages, tools))
        if (reply.stopReason == StopReason.ToolUse && reply.parts.none { it is Part.ToolCall }) {
            streamForToolCalls.set(true)
            return sendStreaming(system, messages, tools) {}
        }
        return reply
    }

    /** One non-streaming request; if the reply is actually SSE, read it as a stream and assemble it. */
    private suspend fun completeOnce(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
        val single = SingleToolCall.active()
        val response = requestWithKeyRotation(::resolveKey, keyLedger, ::mapError) { key ->
            withoutRejectedFields(tools, single) { omit -> HttpSupport.execute(http, request(system, messages, tools, stream = false, omit = omit, single = single, key = key)) }
        }
        val (status, retryAfter, text) = response
        if (status !in 200..299) throw mapError(status, retryAfter, text)
        // Some compatible endpoints do not honor OpenAI's defaults: they still answer with SSE even when streaming was not
        // requested (common for self-hosted services on a local network). Read it as a stream and concatenate; do not treat
        // `data:` as broken JSON.
        if (!looksLikeEvents(text)) return parse(text)
        val stream = OpenAiStream({}, ::parseUsage, ::thinking)
        response.replay(eventsOf(text), stream::accept)
        return stream.finish()
    }

    override suspend fun sendStreaming(
        system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
    ): ModelReply {
        var stream = OpenAiStream(onText, ::parseUsage, ::thinking)
        val single = SingleToolCall.active()
        val response = requestWithKeyRotation(::resolveKey, keyLedger, ::mapError) { key ->
            withoutRejectedFields(tools, single, stream = true) { omit ->
                stream = OpenAiStream(onText, ::parseUsage, ::thinking)
                HttpSupport.stream(http, request(system, messages, tools, stream = true, omit = omit, single = single, key = key), stream::accept)
            }
        }
        val (status, retryAfter, text) = response
        if (status !in 200..299) {
            // Compatible endpoints that don't support streaming can still complete the task via the original API; but an endpoint already switched to streaming because non-streaming lacked tool_calls
            // fails both ways, so report the error directly instead of resending back and forth between the two
            if (refusesStream(status, text)) {
                return whole(send(system, messages, tools), onText)
            }
            throw mapError(status, retryAfter, text)
        }
        if (text.isNotEmpty()) return whole(parse(text), onText)
        return stream.finish()
    }

    /** Send once; if an optional field included this time is named by the server, drop it and resend (see [OptionalFields]). [send] receives the fields to omit this time. */
    private suspend fun withoutRejectedFields(
        tools: List<ToolSpec>, single: Boolean, stream: Boolean = false, send: suspend (omit: Set<String>) -> RawResponse,
    ): RawResponse = optional.send(listOfNotNull(
        MAX_TOKENS.takeIf { maxTokens != null },
        PARALLEL_TOOL_CALLS.takeIf { single && tools.isNotEmpty() },
        PROMPT_CACHE_KEY.takeIf { promptCacheKey != null },
        STREAM_OPTIONS.takeIf { stream },
    ).map { OptionalFields.Field(it) }, {
        // The error says streaming is unsupported; leave it to [sendStreaming] to switch to non-streaming instead of stripping the field and streaming again
        !(stream && refusesStream(it.status, it.body)) && OptionalFields.unexplained(it, mapError(it.status, it.retryAfter, it.body))
    }, send)

    /** Streaming request rejected with an error mentioning stream: switch to non-streaming. Endpoints that already switched to streaming because non-streaming lacked tool_calls don't count; there is no other way out. */
    private fun refusesStream(status: Int, body: String): Boolean =
        status == 400 && body.contains("stream", ignoreCase = true) && !streamForToolCalls.get()

    private suspend fun request(
        system: String, messages: List<Message>, tools: List<ToolSpec>, stream: Boolean,
        omit: Set<String>, single: Boolean, key: String?,
    ): Request {
        val payload = buildJsonObject {
            put("model", model)
            if (MAX_TOKENS !in omit) maxTokens?.let { put(MAX_TOKENS, it) }
            reasoningEffort?.let { put("reasoning_effort", it) }
            // Thinking is replayed only in requests that carry tools (it must follow along step by step across tool calls); side calls without tools do not need it
            val replayReasoning = tools.isNotEmpty()
            // Trailing uncached messages that change every time do not take part: the moving cache mark lands before them
            val stable = messages.size - messages.takeLastWhile { it.uncached }.size
            val wire = listOf(buildJsonObject { put("role", "system"); put("content", system) }) +
                messages.take(stable).flatMap { serialize(it, replayReasoning) }
            val tail = messages.drop(stable).flatMap { serialize(it, replayReasoning) }
            put("messages", JsonArray((if (capabilities.promptCaching == PromptCaching.Explicit) withCacheMarks(wire) else wire) + tail))
            if (tools.isNotEmpty()) putJsonArray("tools") { tools.forEach { add(toolJson(it)) } }
            if (single && tools.isNotEmpty() && PARALLEL_TOOL_CALLS !in omit) put(PARALLEL_TOOL_CALLS, false)
            if (PROMPT_CACHE_KEY !in omit) promptCacheKey?.let { put(PROMPT_CACHE_KEY, it) }
            if (stream) {
                put("stream", true)
                if (STREAM_OPTIONS !in omit) putJsonObject(STREAM_OPTIONS) { put("include_usage", true) }
            } else {
                // Explicitly say no streaming: without this field some compatible endpoints answer with SSE by default
                put("stream", false)
            }
        }
        return Request.Builder().url(endpoint)
            .header("Accept", if (stream) "text/event-stream" else "application/json")
            .postInference(InferenceProtocol.Chat, payload)
            .build().withHeaders(headers, key)
    }

    /**
     * Explicit caching: marked on the system prompt (identical every time), then on the last message that can be marked (caching
     * the whole conversation up to this point; the next request whose beginning matches takes it from the cache). The server
     * searches backwards from the mark for an identical beginning, so earlier messages must not be rewritten.
     * String content is turned into a single text block before marking; assistant messages (which may hold only tool calls) are
     * not marked.
     */
    private fun withCacheMarks(wire: List<JsonObject>): List<JsonObject> {
        val last = wire.indexOfLast { (it["role"] as? JsonPrimitive)?.contentOrNull in MARKABLE_ROLES && it["content"] !is JsonNull }
        return wire.mapIndexed { i, m -> if (i == 0 || i == last) marked(m) else m }
    }

    private fun marked(m: JsonObject): JsonObject {
        val blocks = when (val c = m["content"]) {
            is JsonPrimitive -> listOf(buildJsonObject { put("type", "text"); put("text", c.content) })
            is JsonArray -> c.map { it.jsonObject }
            else -> return m
        }
        if (blocks.isEmpty()) return m
        val withMark = blocks.dropLast(1) + JsonObject(blocks.last() + ("cache_control" to EPHEMERAL))
        return JsonObject(m + ("content" to JsonArray(withMark)))
    }

    private fun mapError(status: Int, retryAfter: String?, body: String): ModelError = ModelHttp.chatError(status, retryAfter, body, model)

    private fun toolJson(t: ToolSpec): JsonObject = buildJsonObject {
        put("type", "function")
        putJsonObject("function") {
            put("name", t.name)
            put("description", t.description)
            put("parameters", schemaOf(t))
        }
    }

    /** One internal message may expand into several wire messages (each tool result gets its own; images can only go in user messages). */
    private fun serialize(m: Message, replayReasoning: Boolean): List<JsonObject> {
        if (m.role == Role.Assistant) return listOf(assistantJson(m, replayReasoning))
        val out = mutableListOf<JsonObject>()
        m.parts.filterIsInstance<Part.ToolResult>().forEach { r ->
            out += buildJsonObject {
                put("role", "tool"); put("tool_call_id", r.callId); put("content", r.content)
            }
        }
        val rest = m.parts.filter { it is Part.Text || it is Part.Image }
        if (rest.isNotEmpty()) {
            val role = if (m.role == Role.System) "system" else "user"
            val hasImage = rest.any { it is Part.Image } && capabilities.vision
            out += buildJsonObject {
                put("role", role)
                if (!hasImage) {
                    put("content", rest.joinToString("\n") { textOf(it) })
                } else {
                    putJsonArray("content") {
                        rest.forEach { p ->
                            add(buildJsonObject {
                                if (p is Part.Image) {
                                    put("type", "image_url")
                                    putJsonObject("image_url") { put("url", "data:${p.mime};base64,${p.pngBase64}") }
                                } else {
                                    put("type", "text"); put("text", textOf(p))
                                }
                            })
                        }
                    }
                }
            }
        }
        return out
    }

    private fun textOf(p: Part): String = when (p) {
        is Part.Text -> p.text
        is Part.Image -> IMAGE_OMITTED
        else -> ""
    }

    /** A piece of received thinking: records this endpoint and the position it was received at, so replay recognizes it. */
    private fun thinking(text: String, via: ReasoningVia) = Part.Thinking(text, via.tag(endpoint))

    /** The thinking of this assistant message that can be replayed to this endpoint, and where to put it: what was received from here goes back to its received position; unknown origin uses the field declared in the list; null if neither. */
    private fun replayable(m: Message): Pair<String, ReasoningVia>? {
        val parts = m.parts.filterIsInstance<Part.Thinking>()
        val own = parts.mapNotNull { p -> ReasoningVia.of(p.opaque, endpoint)?.let { p.text to it } }
        if (own.isNotEmpty()) return own.joinToString("") { it.first } to own.first().second
        val declared = declaredVia ?: return null
        val untagged = parts.filter { it.opaque == null }.joinToString("") { it.text }
        return if (untagged.isEmpty()) null else untagged to declared
    }

    private fun assistantJson(m: Message, replayReasoning: Boolean): JsonObject {
        val text = m.parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text }
        val calls = m.parts.filterIsInstance<Part.ToolCall>()
        val replay = if (replayReasoning) replayable(m) else null
        return buildJsonObject {
            put("role", "assistant")
            when {
                // The chunk-based provider wants the whole message replayed verbatim: thinking block first, text block after
                replay?.second == ReasoningVia.ThinkingChunks -> putJsonArray("content") {
                    addJsonObject {
                        put("type", "thinking")
                        putJsonArray("thinking") { addJsonObject { put("type", "text"); put("text", replay.first) } }
                    }
                    if (text.isNotEmpty()) addJsonObject { put("type", "text"); put("text", text) }
                }
                text.isEmpty() && calls.isNotEmpty() -> put("content", JsonNull)
                else -> put("content", text)
            }
            replay?.second?.field?.let { put(it, replay.first) }
            if (calls.isNotEmpty()) putJsonArray("tool_calls") {
                calls.forEach { c ->
                    add(buildJsonObject {
                        put("id", c.id); put("type", "function")
                        putJsonObject("function") { put("name", c.name); put("arguments", ToolArgs.wire(c.argsJson)) }
                    })
                }
            }
        }
    }

    /** Whether the whole reply is SSE (`data: …` items) or a single JSON document. */
    private fun looksLikeEvents(body: String): Boolean {
        val head = body.trimStart()
        return head.startsWith("data:") || head.startsWith("event:")
    }

    /** Splits a whole SSE reply into individual events; the content has already been fully received, so a missing end marker is appended and it counts as a normal finish. */
    private fun eventsOf(body: String): List<String> {
        val out = mutableListOf<String>()
        val framer = SseFramer()
        body.lineSequence().forEach { line -> framer.feed(line)?.let { out += it } }
        framer.flush()?.let { out += it }
        if (out.lastOrNull() != STREAM_DONE) out += STREAM_DONE
        return out
    }

    private fun parse(text: String): ModelReply {
        try {
            val root = json.parseToJsonElement(text).jsonObject
            val choice = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
                ?: throw ModelError.BadResponse("Missing choices")
            val msg = choice["message"]?.jsonObject ?: throw ModelError.BadResponse("Missing message")
            val parts = mutableListOf<Part>()
            ReasoningVia.fields.firstNotNullOfOrNull { via ->
                (msg[via.field!!] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { it to via }
            }?.let { (t, via) -> parts += thinking(t, via) }
            when (val content = ChatWire.content(msg)) {
                is JsonArray -> {
                    val chunks = ContentChunks.of(content)
                    if (chunks.thinking.isNotEmpty() && parts.isEmpty()) parts += thinking(chunks.thinking, ReasoningVia.ThinkingChunks)
                    if (chunks.text.isNotEmpty()) parts += Part.Text(chunks.text)
                }
                is JsonPrimitive -> content.contentOrNull?.takeIf { it.isNotEmpty() }?.let { parts += Part.Text(it) }
                else -> {}
            }
            ChatWire.toolCalls(msg)?.forEach { el ->
                val c = el.jsonObject
                val fn = c["function"]!!.jsonObject
                parts += Part.ToolCall(
                    c["id"]!!.jsonPrimitive.content,
                    fn["name"]!!.jsonPrimitive.content,
                    // Some adapters send an empty string for tools without arguments: treat it as `{}`, otherwise the caller's JSON parse fails
                    fn["arguments"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: "{}",
                )
            }
            val finish = ChatWire.finishReason(choice)
            Refusal.check(finish == Refusal.CHAT_FINISH || !(msg["refusal"] as? JsonPrimitive)?.contentOrNull.isNullOrEmpty())
            return ModelReply(parts, ChatWire.stop(finish, parts.any { it is Part.ToolCall }), parseUsage(root["usage"]))
        } catch (e: ModelError) {
            throw e
        } catch (e: Exception) {
            throw ModelError.BadResponse(e.message.orEmpty().takeWhole(200), e)
        }
    }

    private fun parseUsage(el: JsonElement?): Usage? {
        val u = el as? JsonObject ?: return null
        // snake_case is OpenAI's style; also accept camelCase (non-streaming replies from AgentScope Platform and the like)
        fun int(o: JsonObject?, vararg keys: String): Int? =
            keys.firstNotNullOfOrNull { k -> (o?.get(k) as? JsonPrimitive)?.intOrNull }
        // Compatible APIs have two possible cache-hit field names; take whichever is present
        val hit = int(u, "prompt_cache_hit_tokens")
        val miss = int(u, "prompt_cache_miss_tokens")
        val inT = int(u, "prompt_tokens", "promptTokens") ?: if (hit != null && miss != null) hit + miss else return null
        val outT = int(u, "completion_tokens", "completionTokens") ?: 0
        val detail = int(u["prompt_tokens_details"] as? JsonObject ?: u["promptTokensDetails"] as? JsonObject, "cached_tokens", "cachedTokens")
        val cached = maxOf(detail ?: 0, hit ?: 0).coerceAtMost(inT)
        // completion_tokens includes thinking; some providers report it separately in completion_tokens_details.reasoning_tokens
        val reasoning = (int(u["completion_tokens_details"] as? JsonObject ?: u["completionTokensDetails"] as? JsonObject, "reasoning_tokens", "reasoningTokens") ?: 0).coerceIn(0, outT)
        return Usage(inT, outT, cached, reasoning, cacheReported = detail != null || hit != null)
    }
}

/**
 * How fields in a Chat Completions reply are recognized, shared by the whole reply (`message`) and a streaming frame (`delta`): some compatible endpoints
 * (AgentScope Platform and the like) use camelCase fields; both halves read them through here, so we never fix only one half.
 */
private object ChatWire {
    /** Body text: `content`; when it's an empty string (not null) or missing, take `stringContent`. */
    fun content(msg: JsonObject): JsonElement? = when (val c = msg["content"]) {
        is JsonPrimitive -> c.takeIf { !it.contentOrNull.isNullOrEmpty() } ?: msg["stringContent"] ?: c
        else -> c ?: msg["stringContent"]
    }

    fun toolCalls(msg: JsonObject): JsonArray? = (msg["tool_calls"] ?: msg["toolCalls"]) as? JsonArray

    fun finishReason(choice: JsonObject): String? = ((choice["finish_reason"] ?: choice["finishReason"]) as? JsonPrimitive)?.contentOrNull

    /** Stop reason; if missing or unrecognized, having tool calls counts as tool use. */
    fun stop(finish: String?, hasCalls: Boolean): StopReason = when (finish) {
        "stop" -> StopReason.EndTurn
        "tool_calls", "function_call" -> StopReason.ToolUse
        "length" -> StopReason.MaxTokens
        else -> if (hasCalls) StopReason.ToolUse else StopReason.Other
    }
}

/** A Chat Completions delta can split one tool's name and arguments across several frames. */
private class OpenAiStream(
    private val onText: (String) -> Unit,
    private val usageOf: (JsonElement?) -> Usage?,
    private val thinkingOf: (String, ReasoningVia) -> Part.Thinking,
) {
    private data class Call(val id: StringBuilder = StringBuilder(), val name: StringBuilder = StringBuilder(),
        val args: StringBuilder = StringBuilder())

    private val json = Json { ignoreUnknownKeys = true }
    private val visible = StringBuilder()
    private val thinking = StringBuilder()
    private var thinkingVia: ReasoningVia? = null
    private val calls = sortedMapOf<Int, Call>()
    private var usage: Usage? = null
    private var reason: String? = null
    private var done = false
    private var chunks = 0
    private var refused = false

    fun accept(data: String): Boolean {
        if (data == "[DONE]") { done = true; return true }
        val root = try { json.parseToJsonElement(data).jsonObject }
        catch (e: Exception) { throw ModelError.BadResponse("Streaming response is not valid JSON", e, inStream = true) }
        //Some service streaming requests will return 200 when an error occurs at the beginning. Retry and backup must also be implemented based on the error type.
        ModelHttp.streamError(root)?.let { throw it }
        chunks++
        usageOf(root["usage"])?.let { usage = it }
        val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return false
        ChatWire.finishReason(choice)?.takeIf(String::isNotEmpty)?.let { reason = it }
        val delta = choice["delta"] as? JsonObject ?: return false
        if (!(delta["refusal"] as? JsonPrimitive)?.contentOrNull.isNullOrEmpty()) refused = true
        ReasoningVia.fields.forEach { via ->
            (delta[via.field!!] as? JsonPrimitive)?.contentOrNull?.let { appendThinking(it, via) }
        }
        when (val content = ChatWire.content(delta)) {
            is JsonArray -> {
                val chunks = ContentChunks.of(content)
                if (chunks.thinking.isNotEmpty()) appendThinking(chunks.thinking, ReasoningVia.ThinkingChunks)
                appendVisible(chunks.text)
            }
            is JsonPrimitive -> content.contentOrNull?.let(::appendVisible)
            else -> {}
        }
        ChatWire.toolCalls(delta)?.forEach { item ->
            val obj = item as? JsonObject ?: return@forEach
            val index = (obj["index"] as? JsonPrimitive)?.intOrNull ?: return@forEach
            val call = calls.getOrPut(index, ::Call)
            (obj["id"] as? JsonPrimitive)?.contentOrNull?.let { call.id.append(it) }
            val fn = obj["function"] as? JsonObject
            (fn?.get("name") as? JsonPrimitive)?.contentOrNull?.let { call.name.append(it) }
            (fn?.get("arguments") as? JsonPrimitive)?.contentOrNull?.let { call.args.append(it) }
        }
        return done
    }

    /** Within one reply, thinking is recorded only at the position it is first received from (a provider does not switch positions; when both fields are present only one copy is kept). */
    private fun appendThinking(t: String, via: ReasoningVia) {
        if (t.isEmpty()) return
        if (thinkingVia == null) thinkingVia = via
        if (via == thinkingVia) thinking.append(t)
    }

    private fun appendVisible(t: String) {
        if (t.isEmpty()) return
        visible.append(t)
        onText(visible.toString())
    }

    fun finish(): ModelReply {
        // Receiving finish_reason counts as a complete reply: some compatible endpoints do not send [DONE]. Neither means the connection dropped mid-way
        if (!done && reason == null) throw ModelError.StreamCut()
        if (chunks == 0) throw ModelError.BadResponse("Streaming response has no content", inStream = true)
        Refusal.check(refused || reason == Refusal.CHAT_FINISH)
        val parts = buildList<Part> {
            thinkingVia?.takeIf { thinking.isNotEmpty() }?.let { add(thinkingOf(thinking.toString(), it)) }
            if (visible.isNotEmpty()) add(Part.Text(visible.toString()))
            calls.values.forEach { c ->
                if (c.name.isEmpty() || c.id.isEmpty()) throw ModelError.BadResponse("Tool call flow is missing name or number", inStream = true)
                add(Part.ToolCall(c.id.toString(), c.name.toString(), c.args.toString().ifEmpty { "{}" }))
            }
        }
        return ModelReply(parts, ChatWire.stop(reason, calls.isNotEmpty()), usage)
    }
}

/**
 * Where a compatible API puts thinking: [field] is the field name on the assistant message; [ThinkingChunks] means `content` is
 * a chunk array with thinking inside `thinking` blocks.
 * What is stored in [Part.Thinking.opaque] is `{"endpoint":…,"via":…}`.
 */
internal enum class ReasoningVia(val wire: String, val field: String?) {
    ReasoningContent("reasoning_content", "reasoning_content"),
    Reasoning("reasoning", "reasoning"),
    ThinkingChunks("thinking_chunks", null);

    fun tag(endpoint: String): String = buildJsonObject { put("endpoint", endpoint); put("via", wire) }.toString()

    companion object {
        /** The ones carried on message fields, recognized in this order (`reasoning_content` wins when both are present). */
        val fields = listOf(ReasoningContent, Reasoning)

        fun ofField(name: String?): ReasoningVia? = fields.firstOrNull { it.field == name }

        /** Gives its position when [opaque] is thinking received from [endpoint]; null for thinking from elsewhere or unrecognizable. */
        fun of(opaque: String?, endpoint: String): ReasoningVia? {
            val o = opaque?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() } ?: return null
            if ((o["endpoint"] as? JsonPrimitive)?.contentOrNull != endpoint) return null
            val via = (o["via"] as? JsonPrimitive)?.contentOrNull
            return entries.firstOrNull { it.wire == via }
        }
    }
}

/** When `content` is a chunk array: `text` blocks form the answer, and `thinking` blocks (which contain `text` blocks) form the thinking. Other blocks are not recognized. */
private class ContentChunks(val text: String, val thinking: String) {
    companion object {
        fun of(content: JsonArray): ContentChunks {
            val text = StringBuilder()
            val thinking = StringBuilder()
            content.forEach { el ->
                val c = el as? JsonObject ?: return@forEach
                when ((c["type"] as? JsonPrimitive)?.contentOrNull) {
                    "text" -> (c["text"] as? JsonPrimitive)?.contentOrNull?.let(text::append)
                    "thinking" -> when (val t = c["thinking"]) {
                        is JsonArray -> t.forEach { inner ->
                            ((inner as? JsonObject)?.get("text") as? JsonPrimitive)?.contentOrNull?.let(thinking::append)
                        }
                        is JsonPrimitive -> t.contentOrNull?.let(thinking::append)
                        else -> {}
                    }
                }
            }
            return ContentChunks(text.toString(), thinking.toString())
        }
    }
}
