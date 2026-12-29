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
 * Some gateways only say "the field is not supported" without saying which one. In that case, drop all optional fields not yet accepted and send again: if it still fails, return the original error and record nothing;
 * if it succeeds, use this response, and afterwards try adding back one field per request; fields the server accepts are carried as usual, and only the one it truly rejects is left out.
 *
 * Each task creates one model, shared with its subtasks, and several coroutines may use it at once.
 */
internal class OptionalFields(private val statuses: Set<Int> = setOf(400, 422)) {
    /**
     * An optional field. [name] is the name the adapter uses when sending the request; the server's error `error.param` is it, or one of [marks] appears in the content
     * (default is [name]), which counts as naming it.
     */
    class Field(val name: String, val marks: List<String> = listOf(name))

    /** Rejected by the server; never carried afterwards. */
    private val rejected: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Fields that succeeded while carried: if another unnamed error appears, it's not their fault. */
    private val accepted: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** Fields that only succeeded when removed together, and which one is rejected is unknown: leave them out for now, try adding back one per request. */
    private val suspects: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * Send once; [sent] are the optional fields this request will carry (already rejected ones need not be removed by yourself), [send] receives the names of fields not sent this time.
     * If a field is named, record it, drop it and resend, until the server stops naming it. If nothing is named and [unexplained] says this error's cause is unrecognizable, drop all and try once more.
     */
    suspend fun send(
        sent: List<Field>, unexplained: (RawResponse) -> Boolean, send: suspend (omit: Set<String>) -> RawResponse,
    ): RawResponse {
        val names = sent.map { it.name }
        while (true) {
            val restoring = names.firstOrNull { it in suspects }
            val omit = rejected + (suspects - setOfNotNull(restoring))
            val response = send(omit)
            if (response.status in 200..299) {
                val taken = names.filter { it !in omit }
                accepted += taken
                suspects -= taken.toSet()
                return response
            }
            if (response.status !in statuses) return response
            val param = paramOf(response.body)
            val named = sent.firstOrNull { f -> f.name !in omit && (param == f.name || f.marks.any { it in response.body }) }
            if (named != null) {
                rejected += named.name
                suspects -= named.name
                continue
            }
            val untried = names.filter { it !in omit && it !in accepted }
            // A different parameter was named, so it's not an optional field problem
            if (untried.isEmpty() || !param.isNullOrBlank() || !unexplained(response)) return response
            val retried = send(omit + untried)
            if (retried.status !in 200..299) return response
            if (untried.size > 1) suspects += untried else {
                rejected += untried
                suspects -= untried.toSet()
            }
            return retried
        }
    }

    companion object {
        /** [error] is the adapter's classification of this response: only the status code is known, the specific cause is unrecognizable (not context too long, model unavailable, content rejected...). */
        fun unexplained(response: RawResponse, error: ModelError): Boolean =
            error is ModelError.Server && error.status == response.status
    }

    private fun paramOf(body: String): String? {
        val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull() ?: return null
        return (((root["error"] as? JsonObject)?.get("param") ?: root["param"]) as? JsonPrimitive)?.contentOrNull
    }
}
