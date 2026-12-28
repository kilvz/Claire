package com.wangzan101.mika.core.remote

import com.wangzan101.mika.core.net.awaitBody
import com.wangzan101.mika.core.net.str
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException

/** The remote gateway accepts only HTTPS origin addresses. HTTP loopback is opened explicitly for JVM integration tests only; the product has no downgrade switch. */
class RelayGateway(val url: HttpUrl, private val http: OkHttpClient) {
    class Failure(val unauthorized: Boolean = false, val rateLimited: Boolean = false) : IOException("Remote gateway request failed")

    suspend fun pair(code: String): RelayPairing {
        require(code.length in 8..64)
        val request = Request.Builder().url(url.newBuilder().encodedPath("/pair").build())
            .post(Json.encodeToString(PairRequest(code)).toRequestBody("application/json".toMediaType())).build()
        val result = exchange(request)
        val paired = runCatching { Json.decodeFromString<PairResponse>(result) }.getOrElse { throw Failure() }
        if (!Regex("[A-Za-z0-9_-]{43}").matches(paired.deviceToken) || paired.mcpUrl != url.newBuilder().encodedPath("/mcp").build().toString()) throw Failure()
        return RelayPairing(url.toString(), paired.deviceToken)
    }

    suspend fun unpair(deviceToken: String) {
        exchange(Request.Builder().url(url.newBuilder().encodedPath("/device").build())
            .header("Authorization", "Bearer $deviceToken").delete().build(), acceptRevoked = true)
    }

    private suspend fun exchange(request: Request, acceptRevoked: Boolean = false): String = try {
        http.newCall(request).awaitBody { read(it, acceptRevoked) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Failure) {
        throw e
    } catch (e: Exception) {
        throw Failure()
    }

    private fun read(response: Response, acceptRevoked: Boolean): String {
        if (acceptRevoked && response.code == 401) return ""
        if (!response.isSuccessful || (response.body?.contentLength() ?: 0) > 16_384) {
            val code = gatewayError(response)
            throw Failure(unauthorized = code == REJECTED_PAIRING_CODE, rateLimited = code == ACCESS_DENIED)
        }
        val source = response.body?.source()
        if (source?.request(16_385) == true) throw Failure()
        val body = source?.readUtf8().orEmpty()
        if (body.length > 16_384) throw Failure()
        return body
    }

    /**
     * When the gateway rejects pairing it returns 401/403 with a JSON body, `error` explains why: invalid pairing code `invalid_pairing_code`, pairing too frequent `access_denied`.
     * Pages intercepted by intermediary devices, empty bodies and other error codes are not the gateway's word on pairing; return null. The response body does not go into the exception.
     */
    private fun gatewayError(response: Response): String? {
        if (response.code !in listOf(401, 403)) return null
        val body = runCatching { response.peekBody(16_384L).string() }.getOrNull() ?: return null
        return runCatching { (Json.parseToJsonElement(body) as? JsonObject)?.str("error") }.getOrNull()
    }

    companion object {
        fun parse(raw: String, allowLoopbackHttp: Boolean = false): HttpUrl {
            val u = raw.trim().toHttpUrl()
            require(u.username.isEmpty() && u.password.isEmpty() && u.query == null && u.fragment == null && u.encodedPath == "/") { "Use an HTTPS gateway origin" }
            require(u.isHttps || allowLoopbackHttp && u.host in setOf("127.0.0.1", "::1") && u.scheme == "http") { "Use HTTPS" }
            return u
        }

        fun http(): OkHttpClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
            .callTimeout(java.time.Duration.ofSeconds(20)).build()

        private const val REJECTED_PAIRING_CODE = "invalid_pairing_code"
        private const val ACCESS_DENIED = "access_denied"
    }
}

/** Deliberately not a data class, to avoid generating a toString that contains credentials. The whole config is only kept via the phone's encrypted storage. */
class RelayPairing(val gateway: String, val deviceToken: String)

@Serializable private data class PairRequest(val code: String)
@Serializable private data class PairResponse(val deviceToken: String, val mcpUrl: String)
