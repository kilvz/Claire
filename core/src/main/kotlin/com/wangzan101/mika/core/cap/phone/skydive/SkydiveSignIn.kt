package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.model.HttpSupport
import com.wangzan101.mika.core.model.oauth.LoopbackCallback
import com.wangzan101.mika.core.model.oauth.Pkce
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.Base64

/**
 * ChatGPT sign-in for Skydive. Skydive has no third-party API, so this uses the Codex CLI's public OAuth client
 * (same as it: PKCE, callback fixed at `http://localhost:1455/auth/callback`); what you get is the user's own ChatGPT account token.
 * Separate from "Sign in with ChatGPT" (the official third-party channel, used for model calls); the two do not affect each other.
 */
@Serializable
data class SkydiveAccount(
    val accessToken: String,
    val refreshToken: String = "",
    val idToken: String = "",
    val accountId: String,
    val email: String = "",
    val plan: String = "",
    val expiresAtMs: Long = 0,
) {
    fun toJson(): String = JSON.encodeToString(serializer(), this)

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true }
        fun fromJson(text: String?): SkydiveAccount? =
            text?.takeIf { it.isNotBlank() }?.let { runCatching { JSON.decodeFromString(serializer(), it) }.getOrNull() }
    }
}

class SkydiveAuth(
    private val http: OkHttpClient,
    private val issuer: String = ISSUER,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun authorizeUrl(redirectUri: String, challenge: String, state: String): String = "$issuer/oauth/authorize".toHttpUrl().newBuilder()
        .addQueryParameter("response_type", "code")
        .addQueryParameter("client_id", CLIENT_ID)
        .addQueryParameter("redirect_uri", redirectUri)
        .addQueryParameter("scope", SCOPE)
        .addQueryParameter("code_challenge", challenge)
        .addQueryParameter("code_challenge_method", "S256")
        .addQueryParameter("id_token_add_issuer", "true")
        .addQueryParameter("state", state)
        .build().toString()

    suspend fun exchange(code: String, redirectUri: String, verifier: String): SkydiveAccount =
        token(FormBody.Builder().add("grant_type", "authorization_code").add("client_id", CLIENT_ID)
            .add("code", code).add("redirect_uri", redirectUri).add("code_verifier", verifier).build(), previous = null)

    suspend fun refresh(account: SkydiveAccount): SkydiveAccount {
        if (account.refreshToken.isEmpty()) throw SkydiveSignInNeeded("no refresh token")
        return token(FormBody.Builder().add("grant_type", "refresh_token").add("client_id", CLIENT_ID)
            .add("refresh_token", account.refreshToken).build(), previous = account)
    }

    private suspend fun token(form: FormBody, previous: SkydiveAccount?): SkydiveAccount {
        val raw = HttpSupport.execute(http, Request.Builder().url("$issuer/oauth/token").post(form).build())
        if (raw.status == 400 || raw.status == 401) throw SkydiveSignInNeeded("token http_${raw.status}")
        if (raw.status != 200) throw IllegalStateException("token http_${raw.status}")
        val root = json.parseToJsonElement(raw.body) as JsonObject
        val access = root.str("access_token") ?: throw IllegalStateException("no access_token")
        val id = root.str("id_token")
        val claims = listOfNotNull(jwtClaims(access), id?.let(::jwtClaims))
        fun claim(k: String) = claims.firstNotNullOfOrNull { (it["https://api.openai.com/auth"] as? JsonObject)?.str(k) }
        val accountId = claim("chatgpt_account_id") ?: previous?.accountId ?: throw IllegalStateException("no chatgpt_account_id")
        val expiresIn = (root["expires_in"] as? JsonPrimitive)?.longOrNull
        val exp = claims.firstNotNullOfOrNull { (it["exp"] as? JsonPrimitive)?.longOrNull }
        return SkydiveAccount(
            accessToken = access,
            refreshToken = root.str("refresh_token") ?: previous?.refreshToken.orEmpty(),
            idToken = id ?: previous?.idToken.orEmpty(),
            accountId = accountId,
            email = claims.firstNotNullOfOrNull { it.str("email") } ?: previous?.email.orEmpty(),
            plan = claim("chatgpt_plan_type") ?: previous?.plan.orEmpty(),
            expiresAtMs = when {
                expiresIn != null -> now() + expiresIn * 1000
                exp != null -> exp * 1000
                else -> now() + 3_600_000
            },
        )
    }

    private fun jwtClaims(token: String): JsonObject? = runCatching {
        val payload = token.split('.')[1]
        json.parseToJsonElement(String(Base64.getUrlDecoder().decode(payload.trimEnd('=')))) as JsonObject
    }.getOrNull()

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull?.takeIf { it.isNotEmpty() }

    companion object {
        const val ISSUER = "https://auth.openai.com"
        /** Public client of the Codex CLI. */
        const val CLIENT_ID = "app_EMoamEEZ73f0CkXaXp7hrann"
        const val SCOPE = "openid profile email offline_access"
        /** This client only accepts this callback port. */
        const val CALLBACK_PORT = 1455
    }
}

/**
 * Run through sign-in: open local callback on 1455 → [openBrowser] opens the authorization page → wait for callback → exchange for token. [page] is the result page returned to the browser (null means success).
 * Timeout, user denial and token exchange failure all throw; cancellation propagates as usual.
 */
suspend fun signInForSkydive(
    auth: SkydiveAuth,
    openBrowser: (String) -> Unit,
    page: (Throwable?) -> String,
    timeoutMs: Long = 5 * 60_000L,
): SkydiveAccount {
    var outcome: Result<SkydiveAccount>? = null
    LoopbackCallback.open(SkydiveAuth.CALLBACK_PORT).use { cb ->
        val redirect = cb.redirectUri("localhost")
        val verifier = Pkce.verifier()
        val state = Pkce.state()
        openBrowser(auth.authorizeUrl(redirect, Pkce.challenge(verifier), state))
        cb.await(timeoutMs, { it["state"] == state || !it["error"].isNullOrEmpty() }) { params ->
            val r = try {
                val code = params["code"]?.takeIf { it.isNotEmpty() } ?: throw IllegalStateException(params["error"] ?: "no_code")
                Result.success(auth.exchange(code, redirect, verifier))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
            outcome = r
            page(r.exceptionOrNull())
        } ?: throw IllegalStateException("timed_out")
    }
    return outcome!!.getOrThrow()
}

/** Token used on calls: refresh first if about to expire; if refresh fails and re-sign-in is needed, clear it and throw [SkydiveSignInNeeded]. Only one refresh at a time. */
class SkydiveTokens(
    private val auth: SkydiveAuth,
    private val load: () -> SkydiveAccount?,
    private val save: (SkydiveAccount?) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()

    suspend fun get(fresh: Boolean): SkydiveCredentials = lock.withLock {
        val a = load() ?: throw SkydiveSignInNeeded()
        if (!fresh && now() < a.expiresAtMs - 5 * 60_000L) return@withLock SkydiveCredentials(a.accessToken, a.accountId)
        val next = try {
            auth.refresh(a)
        } catch (e: SkydiveSignInNeeded) {
            save(null)
            throw e
        }
        save(next)
        SkydiveCredentials(next.accessToken, next.accountId)
    }
}
