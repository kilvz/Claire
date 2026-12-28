package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.model.HttpSupport
import com.wangzan101.mika.core.model.takeWhole
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

internal sealed interface Handshake {
    data class Ok(val sessionId: String, val answer: String) : Handshake
    data class Refused(val end: SkydiveEnd, val detail: String) : Handshake
}

private val JSON_TYPE = "application/json".toMediaType()
private val JSON = Json { ignoreUnknownKeys = true }

/** Handshake: POST with an offer, get back the conversation id and answer; on 401 refresh the token and retry once; 403 may just mean the reported version is too old, so if a newer version number exists swap it in and retry once. Returns null if the response can't be read. */
internal suspend fun skydiveHandshake(port: SkydivePort, link: SkydiveLink, first: SkydiveCredentials, model: String, url: String): Handshake? {
    var creds = first
    var version = port.clientVersion
    var refreshed = false
    var updated = false
    while (true) {
        val body = SkydiveProtocol.handshakeBody(link.offerSdp, model).toString().toRequestBody(JSON_TYPE)
        val req = Request.Builder().url(url)
            .header("Authorization", "Bearer ${creds.accessToken}")
            .header("ChatGPT-Account-ID", creds.accountId)
            .header("Content-Type", "application/json")
            .apply { SkydiveProtocol.headers(version).forEach { (k, v) -> header(k, v) } }
            .post(body).build()
        val raw = HttpSupport.execute(port.http, req)
        when (raw.status) {
            200, 201 -> return SkydiveProtocol.parseHandshake(raw.body)?.let { (id, sdp) -> Handshake.Ok(id, sdp) }
            401 -> if (!refreshed) {
                refreshed = true
                creds = try { port.credentials(fresh = true) } catch (e: SkydiveSignInNeeded) {
                    return Handshake.Refused(SkydiveEnd.SignInNeeded, "http_401")
                }
            } else return Handshake.Refused(SkydiveEnd.SignInNeeded, "http_401")
            403 -> {
                val newer = if (updated) null else port.newerClientVersion()?.takeIf { SkydiveProtocol.isNewer(it, version) }
                if (newer == null) return Handshake.Refused(SkydiveEnd.NotEligible, "http_403 " + raw.body.takeWhole(200))
                updated = true
                version = newer
            }
            else -> return Handshake.Refused(SkydiveEnd.Failed, "http_${raw.status} " + raw.body.takeWhole(200))
        }
    }
}

/** Extract the text meant for a human to read/hear (transcript, text, delta) from the event. */
internal fun skydiveSpokenText(raw: String): String? {
    val v = runCatching { JSON.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return null
    for (k in listOf("transcript", "text", "delta")) {
        (v[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
    }
    return null
}
