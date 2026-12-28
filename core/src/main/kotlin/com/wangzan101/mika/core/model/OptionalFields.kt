package com.wangzan101.mika.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * What if optional request fields (reply limit, disabling parallel tool calls, prompt cache key, streaming usage option, encrypted thinking...) are rejected by the server,
 * all four conversation adapters share one set: when the server returns one of [statuses] (default 400, or 422, e.g. Mistral doesn't accept extra fields) and names a field that was sent this time
 * (doesn't recognize the field, or the count exceeds this model's limit), drop it and resend; requests for this model won't carry it afterwards, using the server default; they won't make requests fail,
 * nor will every request first take a pointless 400. Each field is dropped at most once.
 *
 * Each task creates one model, shared with its subtasks, and several coroutines may use it at once.
 */
internal class OptionalFields(private val statuses: Set<Int> = setOf(400, 422)) {
    /**
     * An optional field. [name] is the name the adapter uses when sending the request; the server's error `error.param` is it, or one of [marks] appears in the content
     * (default is [name]), which counts as naming it.
     */
    class Field(val name: String, val marks: List<String> = listOf(name))

    private val rejected: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * Send once; [sent] are the optional fields this request will carry (already rejected ones need not be removed by yourself), [send] receives the names of fields not sent this time.
     * If named, record it, drop it and resend, until the server no longer names it.
     */
    suspend fun send(sent: List<Field>, send: suspend (omit: Set<String>) -> RawResponse): RawResponse {
        while (true) {
            val omit = rejected.toSet()
            val response = send(omit)
            if (response.status !in statuses) return response
            val param = paramOf(response.body)
            val named = sent.firstOrNull { f -> f.name !in omit && (param == f.name || f.marks.any { it in response.body }) }
                ?: return response
            rejected += named.name
        }
    }

    private fun paramOf(body: String): String? {
        val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        return (((root["error"] as? JsonObject)?.get("param") ?: root["param"]) as? JsonPrimitive)?.contentOrNull
    }
}
