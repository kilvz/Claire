package com.wangzan101.mika.core.model

import com.wangzan101.mika.core.net.ProxyFailure

sealed class ModelError(message: String, cause: Throwable? = null) : Exception(message, cause) {
    class Auth : ModelError("The API Key is invalid or has no permission")
    /**
     * A request header value contains characters OkHttp rejects (newlines, other control characters, non-ASCII). Thrown before calling `header()`,
     * so that constructing the Request does not kill the process with [IllegalArgumentException]. The message carries no header text, so a key never lands in the logs.
     * [header] is only the header name.
     */
    class IllegalHeader(val header: String) : ModelError("The request header contains characters that cannot be used")
    class QuotaExceeded : ModelError("Quota exhausted")
    /** Reported usage for this task reached the budget; no more cleanup or retry requests are made. */
    class TaskBudgetExceeded(val limit: Long, val used: Long) : ModelError("The Token budget for this task is exhausted")
    /** Reported usage for this provider today, locally, reached the budget; [providerName] is only used to tell the user which provider it is. */
    class DailyBudgetExceeded(
        val providerName: String, val limit: Long, val used: Long, val providerId: String? = null,
    ) : ModelError("The provider's Token budget for today is exhausted")
    /**
     * Reported usage of the proactive capabilities today (local calendar day, summed across providers) reached their own budget; no request is sent.
     * When [byCalls] is true the limit reached is the request count and [limit], [used] are counts; otherwise they are tokens.
     * Only occurs in background calls of proactive capabilities; callers should stop quietly instead of reporting it as a failure of the user's task. See [com.wangzan101.mika.core.model.usage.ProactiveBudget].
     */
    class ProactiveBudgetExceeded(val limit: Long, val used: Long, val byCalls: Boolean = false) : ModelError("The proactive capability budget for today is exhausted")
    class RateLimited(val retryAfterMs: Long?) : ModelError("Too many requests, please try again later")
    class ContextTooLong : ModelError("The conversation exceeds the model's context length")
    /**
     * The provider has no such model (or the URL is wrong and the requested API does not exist); [model] is the requested model name, empty when unknown.
     * [detail] is the wording from the provider's JSON error (clipped), empty when absent: gateways and relay services also use 404 for other cases (e.g. their upstream models are all unavailable right now),
     * only the wording tells which one it is.
     */
    class ModelNotFound(val model: String = "", val detail: String = "") :
        ModelError(if (model.isEmpty()) "Model not found" else "Model \"$model\" not found")
    /**
     * 服务商有这个模型,这个账号却用不了(没开通、没权限、没买);[detail] 是服务端的原话(截短),没有为空。
     * 换一个模型或到服务商后台开通才行,重试没用。见 [ModelAccessErrors]。
     * [status] 是上游回的 HTTP 状态(不知道为 0):429 是这个账号在该模型上额度为零,403 是这个账号没开通或没权限。
     * 这两种都按账号算,换同一服务商的另一把 Key(可能是另一个账号)也许就行,见 [keyRejectionOf]。
     */
    class ModelNotAvailable(val model: String = "", val detail: String = "", val status: Int = 0) :
        ModelError(if (model.isEmpty()) "这个账号用不了该模型(没开通或没权限)" else "这个账号用不了模型「$model」(没开通或没权限)")
    /** 服务端明说这个模型不支持调用工具(带工具的请求被拒)。Mika 干活靠工具,它当不了主模型。 */
    class ToolsUnsupported(val model: String = "") :
        ModelError(if (model.isEmpty()) "This model does not support tool calling" else "Model \"$model\" does not support tool calling")
    class Network(cause: Throwable? = null) : ModelError("Network connection failed", cause)
    /**
     * An error in the proxy hop when going through a network proxy (cannot connect to the proxy, or the proxy rejected the credentials), not a provider problem. See [com.wangzan101.mika.core.net.NetProxy].
     */
    class Proxy(val failure: ProxyFailure, cause: Throwable? = null) : ModelError(
        when (failure) {
            ProxyFailure.Unreachable -> "Cannot connect to the network proxy"
            ProxyFailure.AuthFailed -> "The network proxy rejected the account or password"
        },
        cause,
    )
    /**
     * The connection closed before the streaming reply finished (no end marker and no finish reason): most likely a gateway or proxy idle timeout along the way, or a network switch cutting the connection.
     * The reply is incomplete and unusable; resending the same request usually fixes it, and it is unrelated to the API configuration.
     */
    class StreamCut : ModelError("The connection was closed before the reply finished")
    /** [detail] preserves the provider's original error wording: the classification is Server so failover proceeds, and the wording is for diagnostic scenarios such as connection probes (MK-1 batch 2). */
    class Server(val status: Int, val detail: String? = null) : ModelError(
        "Model service error (HTTP $status)" + (detail?.takeIf { it.isNotBlank() }?.let { ":" + it.take(200) } ?: ""),
    )
    class ContentRefused : ModelError("The model refused to process this content")
    /** The server explicitly rejected the reasoning effort parameter: keep the server's wording and steer the user to change the level, never misreport it as a URL or API error. */
    class ReasoningEffortRejected(val detail: String) : ModelError("The model does not accept the selected reasoning effort")
    class ServiceTierRejected(val detail: String) : ModelError("OpenAI does not accept the selected response speed")
    /** The ChatGPT plan quota for use by other apps has hit its cap: do not retry; wait for the quota to reset or switch models. */
    class ChatGptLimitReached : ModelError("The ChatGPT quota is exhausted")
    /** This ChatGPT account cannot use plan quota in other apps (plan mismatch, region or account policy does not allow it): do not retry. */
    class ChatGptNotEligible(val detail: String = "") :
        ModelError(if (detail.isEmpty()) "This account cannot use ChatGPT quota in other apps" else "This account cannot use ChatGPT quota in other apps: $detail")
    /** The sign-in is no longer valid (the token refresh was rejected, or the user disconnected this app from the account); signing in again is required. [account] is which sign-in it is (the name shown in the UI). */
    class SignInExpired(val account: String = "ChatGPT") : ModelError("Sign-in has expired, please sign in again")
    /**
     * An API that signs in with an account (e.g. xAI) returned HTTP 403: the sign-in succeeded, but this subscription tier cannot call this API. Do not retry;
     * this provider's API Key must be used instead. [account] is which provider, [detail] is the provider's wording (clipped), empty when absent.
     */
    class AccountPlanNotAllowed(val account: String, val detail: String = "") :
        ModelError("你的${account}订阅档位不能用这个接口")
    /**
     * 回复读不懂。[inStream] 为真的是流式回复途中坏了(帧不是合法 JSON、成功响应却没有内容、工具调用流缺名称或编号):
     * 中转或服务商偶发的坏帧、空流,和 [StreamCut] 一样是一时的,重发同一个请求通常就好,同一条路重试、重试耗尽再换备援
     * (见 [ModelErrors.streamFault])。整份回复的格式不符(非流式、或根本不是事件流)是确定性的,不重试。
     */
    class BadResponse(val detail: String = "", cause: Throwable? = null, val inStream: Boolean = false) :
        ModelError(if (detail.isEmpty()) "模型返回了无法解析的内容" else "模型返回了无法解析的内容: $detail", cause) {
        /** 同一个错误,记为流式途中出的。 */
        fun inStream(): BadResponse = if (inStream) this else BadResponse(detail, cause, inStream = true)
    }
    /**
     * The whole main-model chain was tried and all failed (MK-1 batch 2): [primary] is the main model's original error, and the failure message is based on it;
     * [entries] records each model in attempt order (name, the error it produced), with the main model itself first. Task/daily budget errors are not wrapped in this layer, they are passed through as-is.
     */
    class ChainFailed(val primary: ModelError, val entries: List<Pair<String, ModelError>>) :
        ModelError(primary.message.orEmpty())

    /** No usable member in the model group: all disabled, capabilities do not match, cooling down or rate limited. [detail] says which kind, without content. */
    class GroupUnavailable(val group: String = "", val detail: String = "") :
        ModelError(if (detail.isEmpty()) "Model group \"$group\" has no available models" else "Model group \"$group\" has no available models: $detail")

    /** All members of the model group reached their limits. */
    class GroupExhausted(val group: String = "", val detail: String = "") :
        ModelError(if (detail.isEmpty()) "All models in group \"$group\" have reached their limits" else "All models in group \"$group\" have reached their limits: $detail")
}

/** Shared error classification: which errors are transient, where sending the same request again later may succeed. */
object ModelErrors {
    fun transient(e: Throwable): Boolean = when (e) {
        is ModelError.RateLimited, is ModelError.Network -> true
        is ModelError.StreamCut, is ModelError.BadResponse -> streamFault(e)
        is ModelError.Server -> e.status in 500..599
        is ModelError.Proxy -> e.failure == ProxyFailure.Unreachable
        else -> false
    }

    /**
     * 这一次流式回复本身坏了:途中断开([ModelError.StreamCut]),或途中收到读不懂的内容([ModelError.BadResponse.inStream])。
     * 重试、换备援、熔断都把这两种当同一类。
     */
    fun streamFault(e: Throwable): Boolean = e is ModelError.StreamCut || (e is ModelError.BadResponse && e.inStream)
}
