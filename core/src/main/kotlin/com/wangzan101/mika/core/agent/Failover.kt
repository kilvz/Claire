package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.ModelErrors

/**
 *Main model chain switching decision (project 3): After the main model step fails, whether to change to the next one on the chain and which one to change. Pure function, convenient for single testing。
 *Principle: The error is with this model or account (Key, quota, model name, not activated, unsupported tools, package qualifications). There is no use in trying again. Change immediately.;
 *Temporary failures (current limiting, 5xx, network, stream interruption or bad content received in the stream, proxy failure) are first retried on the same model by [RetryPolicy],
 * [ModelCaller.complete] 放弃之后到这里,同样换下一个。内容被拒、整份回复解析不了、思考强度被拒不换
 *(It’s mostly the same if you change the model; the context is too long and needs to be compressed), hand it over as it is, the failure statement is the same as when there is no backup.。
 */
internal object Failover {
    /**
     * [e] 是链上第 [fromIndex] 个模型失败的错误。返回下一个要试的下标，不换为 null。
     */
    fun nextIndex(e: ModelError, fromIndex: Int, chainSize: Int): Int? = when (e) {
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
