package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.ModelErrors

/**
 *Main model chain switching decision (project 3): After the main model step fails, whether to change to the next one on the chain and which one to change. Pure function, convenient for single testing。
 *Principle: The error is with this model or account (Key, quota, model name, not activated, unsupported tools, package qualifications). There is no use in trying again. Change immediately.;
 *Temporary failures (current limiting, 5xx, network, stream interruption or bad content received in the stream, proxy failure) are first retried on the same model by [RetryPolicy],
 *[ModelCaller.complete] After giving up, go here and change to the next one. If the budget for this task is used up, it will be useless to anyone else, so I won’t replace it.;
 * The daily budget of the service provider only blocks that one: it is only useful to switch to a different service provider, and skip the service provider. The content is rejected, the entire reply cannot be parsed, and the intensity of thinking is rejected and cannot be changed.
 *(It’s mostly the same if you change the model; the context is too long and needs to be compressed), hand it over as it is, the failure statement is the same as when there is no backup.。
 */
internal object Failover {
    /**
     * [e] is the error from the model at index [fromIndex] on the chain; [providerIds] is parallel to the chain and may be an empty list.
     * The provider identity and the daily budget use the same ID. Returns the index to try next, or null for no switch.
     */
    fun nextIndex(e: ModelError, fromIndex: Int, providerIds: List<String?>, chainSize: Int): Int? = when (e) {
        is ModelError.TaskBudgetExceeded -> null
        is ModelError.DailyBudgetExceeded -> e.providerId?.let { exhausted ->
            (fromIndex + 1 until chainSize).firstOrNull { index ->
                val candidate = providerIds.getOrNull(index)
                candidate != null && candidate != exhausted
            }
        }
        is ModelError.QuotaExceeded, is ModelError.Auth, is ModelError.IllegalHeader, is ModelError.ModelNotFound, is ModelError.ModelNotAvailable,
        is ModelError.ToolsUnsupported, is ModelError.SignInExpired, is ModelError.AccountPlanNotAllowed,
        is ModelError.ChatGptLimitReached, is ModelError.ChatGptNotEligible,
        is ModelError.RateLimited, is ModelError.Network, is ModelError.StreamCut,
        // The group currently has nobody available / is exhausted: nothing left to switch to within the group, so let the chain move to the next entry
        is ModelError.GroupUnavailable, is ModelError.GroupExhausted,
        is ModelError.Server, is ModelError.Proxy ->
            (fromIndex + 1).takeIf { it < chainSize }
        //Unreadable content during streaming is of the same category as the stream disconnection (see ModelErrors.streamFault); the entire reply format does not match and will not be replaced.
        is ModelError.BadResponse -> if (ModelErrors.streamFault(e)) (fromIndex + 1).takeIf { it < chainSize } else null
        else -> null
    }
}
