package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.net.RateLimitGovernor
import kotlinx.coroutines.delay

/**
 *When a temporary failure occurs on the same model in a call, should we try again and how long should we wait? The main task loop ([ModelCaller]) and the front desk ([RetryingChatModel]) share this,
 *Don't write each one。
 *
 *- The current limit (429) is recorded in the process-level cooling ([RateLimitGovernor]), and other tasks, front desks, and subagents wait together; [beforeSend] waits until the next time it is sent, and does not sleep at the same time.。
 *   When there are still members or fallbacks to switch to ([hasNext]), give it only one chance; if Retry-After exceeds [RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS], hand it over to switch right away;
 *   If at the start of the next call this model still needs to cool down that long and a later one doesn't need to wait as long, switch first ([skipCooling]).
 *- For other temporary failures (5xx, network, stream interruption, bad frames in the stream, proxy failure), press [RetryPolicy.delayFor] to retreat, followed by [pause], etc.。
 *- All controlled by [RetryPolicy.taskWaitBudgetMs]: the caller passes in how long it has waited for this round。
 */
internal class ModelRetry(
    private val policy: RetryPolicy,
    private val maxRetries: Int = policy.maxRetries,
    private val hasNext: Boolean = false,
) {
    /**This call has been retried several times on this model.*/
    var retries = 0
        private set

    /**The milliseconds to wait before trying again after [e] is issued; no more attempts (not a temporary failure, the number of times or the waiting limit has been reached) is null. [waited] is the time this round has waited for retries.*/
    fun waitAfter(e: ModelError, model: String, waited: Long): Long? {
        val wait = if (e is ModelError.RateLimited) {
            val wait = RateLimitGovernor.reportRateLimited(model, e.retryAfterMs)
            val withinRetryLimit = retries < maxRetries && (!hasNext || retries < RATE_LIMIT_FAILOVER_RETRIES)
            val withinWaitLimit = !hasNext || wait <= RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS
            if (!withinRetryLimit || !withinWaitLimit || waited + wait > policy.taskWaitBudgetMs) return null
            wait
        } else {
            policy.delayFor(e, retries, waited, maxRetries) ?: return null
        }
        retries += 1
        return wait
    }

    /**Wait for the time given by [waitAfter]: the cooling of the current limit is done by [beforeSend] before the next send. Here we only wait for the rest to back off. The cancellation coroutine ends here.*/
    suspend fun pause(e: ModelError, wait: Long) {
        if (e !is ModelError.RateLimited) delay(wait)
    }

    companion object {
        /**When there are group members or backups that can be replaced later, only one 429 retry opportunity is given to the current model to avoid exhausting the waiting budget during single-model cooldown.*/
        private const val RATE_LIMIT_FAILOVER_RETRIES = 1
        /**When there are group members or backups that can be replaced later, the Retry-After section will be switched directly.*/
        private const val RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS = 5_000L

        /**
         * [model]'s cooldown still needs to wait longer than [RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS], and among the [later] ones there is one whose cooldown does not exceed that: don't wait for it first, ask the later ones.
         * When all later cooldowns are longer, don't skip, so as not to end up waiting for a longer one.
         */
        fun skipCooling(model: String, later: List<String>): Boolean =
            RateLimitGovernor.remainingMs(model) > RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS &&
                later.any { RateLimitGovernor.remainingMs(it) <= RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS }

        /**Before sending a request: If this model hits 429, wait for the global cooling window to pass (return immediately if not cooled down).*/
        suspend fun beforeSend(model: String) = RateLimitGovernor.awaitClear(model)

        /**Request successful: Clear the cooldown of this model.*/
        fun succeeded(model: String) = RateLimitGovernor.reportSuccess(model)
    }
}
