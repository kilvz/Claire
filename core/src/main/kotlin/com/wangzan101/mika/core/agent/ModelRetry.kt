package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.net.RateLimitGovernor
import kotlinx.coroutines.delay

/**
 *When a temporary failure occurs on the same model in a call, should we try again and how long should we wait? The main task loop ([ModelCaller]) and the front desk ([RetryingChatModel]) share this,
 *Don't write each one。
 *
 *- The current limit (429) is recorded in the process-level cooling ([RateLimitGovernor]), and other tasks, front desks, and subagents wait together; [beforeSend] waits until the next time it is sent, and does not sleep at the same time.。
 *   后面还有成员或备援可换([hasNext])时只给一次机会,Retry-After 超过 [RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS] 就直接交出去换;
 *   下一次调用开头这个模型还要冷却这么久、后面有不用等这么久的,也先换([skipCooling])。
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
         * [model] 的冷却还要等超过 [RATE_LIMIT_FAILOVER_WAIT_BUDGET_MS],而它后面的 [later] 里有冷却不超过这段的:先不等它,问后面的。
         * 后面的冷却都更久时不跳过,免得改去等更久的那个。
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
