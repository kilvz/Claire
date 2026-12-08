package com.wangzan101.mika.core.model

import kotlinx.coroutines.CancellationException

/**
 *Upstream rejected this key: HTTP status (429 Throttling; 401/403 Invalid or Blocked) and its recommended cooldown。
 *When [record] is false, it will only be replaced with an untried one in this request, and will not be recorded in the pool (no cooling, no depletion mark): this one may be useful for other models.。
 */
data class KeyRejection(val status: Int, val retryAfterMs: Long?, val record: Boolean = true)

/**
 *A logical request is rotated according to the key pool: When the result of [send] is judged as "this key is rejected" by [rejectionOf], the accounting ([KeyRejection.record]) must be handed in first [rejected]
 *(The wiring area records the status code 429 Cooling or 401/403 Exhausted), then ask [nextKey] for the next key and resend it; each key can be tried once at most,
 *If there are no other keys available in the pool, the last result will be returned unchanged. Budgets, cancellations and network errors are not handled here。
 */
suspend fun <T> withKeyRotation(
    nextKey: suspend () -> String?,
    rejected: ((key: String, retryAfterMs: Long?, status: Int) -> Unit)?,
    rejectionOf: (T) -> KeyRejection?,
    send: suspend (String?) -> T,
): T {
    var key = nextKey()
    val attempted = mutableSetOf(key)
    while (true) {
        val result = send(key)
        val rejection = rejectionOf(result) ?: return result
        if (key == null || rejected == null) return result
        if (rejection.record) rejected(key, rejection.retryAfterMs, rejection.status)
        val next = nextKey()
        if (next.isNullOrBlank() || !attempted.add(next)) return result
        key = next
    }
}

/**
 *The conversation adapter path: first map the HTTP error to [ModelError]([mapError]) according to the adapter's own statement, and then submit [keyRejectionOf] to determine whether the key is rejected.。
 *If it is rejected and is not cooled down (429), the upstream status code will be recorded as it is.。
 */
internal suspend fun requestWithKeyRotation(
    nextKey: suspend () -> String?,
    rejected: ((String, Long?, Int) -> Unit)?,
    mapError: (status: Int, retryAfter: String?, body: String) -> ModelError,
    send: suspend (String?) -> RawResponse,
): RawResponse = withKeyRotation(nextKey, rejected, { response ->
    if (response.status in 200..299) null
    else keyRejectionOf(mapError(response.status, response.retryAfter, response.body))
        ?.let { if (it.status == 429) it else it.copy(status = response.status) }
}, send)

/**
 *The only judgment of "this key is rejected and should be replaced with the next one", all rotation entrances (dialogue adapter, picture/reading/video/decision/transcription, search grounding) go through here。
 *Find [ModelError] along the cause chain: the speech layer will wrap it up and then throw it away。
 * - Authentication failed [ModelError.Auth] (including 400 + API_KEY_INVALID returned by Gemini for the invalid key) → 401, the pool is exhausted;
 * - Current limit [ModelError.RateLimited], quota/balance used up [ModelError.QuotaExceeded], this account's quota on this model is zero
 *(429 of [ModelError.ModelNotAvailable]) → 429, pool cooling: current limit and quota are calculated according to the account, it may be better to change it, and it may be restored after a while;
 *- This account has not been opened or does not have permission to use this model (403 of [ModelError.ModelNotAvailable]) → This time I request to change to another one that I have not tried (may be another account),
 *There is no accounting in the pool: this one can still be used on other models;
 *- Each mapping company cannot recognize the 401/403/429 ([ModelError.Server]) status record as it is.。
 *The model does not exist (404), the request parameters are incorrect (400), and network and server failures are not the problem with this key. Do not change it.。
 */
fun keyRejectionOf(error: Throwable): KeyRejection? = generateSequence(error) { it.cause }
    .take(MAX_CAUSE_DEPTH)
    .firstNotNullOfOrNull { cause ->
        when (cause) {
            is ModelError.Auth -> KeyRejection(401, null)
            is ModelError.RateLimited -> KeyRejection(429, cause.retryAfterMs)
            is ModelError.QuotaExceeded -> KeyRejection(429, null)
            is ModelError.ModelNotAvailable -> when (cause.status) {
                429 -> KeyRejection(429, null)
                403 -> KeyRejection(403, null, record = false)
                else -> null
            }
            is ModelError.Server -> cause.status.takeIf { it in REJECTED_KEY_STATUSES }?.let { KeyRejection(it, null) }
            else -> null
        }
    }

private val REJECTED_KEY_STATUSES = setOf(401, 403, 429)
private const val MAX_CAUSE_DEPTH = 8

/**
 *Without [RawResponse], calls that directly throw out failures (pictures, readings, decisions, videos, etc.) are rotated according to the key pool:
 *When the exception thrown by [send] is judged as "this key is rejected" by [keyRejectionOf], first submit [rejected] for accounting, and then ask [nextKey] for the next key to be reissued.;
 *Each key is tried at most once. If there is no other available key in the pool, the last exception will be thrown back unchanged. Other exceptions (budget, cancellation, network, parameters) are thrown as usual。
 *When [mayRetry] is false (for example, the voice has been handed over during streaming reading), the key will not be changed and resent, and the exception will be thrown as is.。
 */
suspend fun <T> withKeyRotationOnFailure(
    nextKey: () -> String?,
    rejected: ((key: String, retryAfterMs: Long?, status: Int) -> Unit)?,
    mayRetry: () -> Boolean = { true },
    send: suspend (String?) -> T,
): T {
    var key = nextKey()
    val attempted = mutableSetOf(key)
    while (true) {
        val failure = try {
            return send(key)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            e
        }
        val rejection = keyRejectionOf(failure)
        if (rejection == null || key == null || rejected == null || !mayRetry()) throw failure
        if (rejection.record) rejected(key, rejection.retryAfterMs, rejection.status)
        val next = nextKey()
        if (next.isNullOrBlank() || !attempted.add(next)) throw failure
        key = next
    }
}
