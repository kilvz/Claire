package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.net.ProxyFailure

/**
 *The reason why the program-generated task failed and stopped: structured code plus parameters, the interface gets the localized copy (`localizeTaskFailure` of the app) according to the code。
 *core does not select the language for the interface; [FailureTexts] is the translation installed in the interface. When it is not installed (command line evaluation, single test), use the Chinese of [fallback]。
 *The original words of the server, model name, and service provider name in the parameters are left as they are without translation.。
 */
sealed interface FailureCode {
    data class StepLimit(val maxSteps: Int) : FailureCode
    /**At the end of the day, the progress was completed, but the model did not give results.*/
    data object CloseoutNoResult : FailureCode
    data class NoNewData(val limit: Int) : FailureCode
    data object NoAnswer : FailureCode
    data object ToolCallAsText : FailureCode
    /**The model call exception is not [ModelError]; [detail] is the original text of the exception.*/
    data class ModelException(val detail: String) : FailureCode
    /**The guard calls to stop; [code] is the guard's code (displayed as it is), and [why] is the explanation.*/
    data class GuardStop(val code: String, val why: GuardWhy) : FailureCode

    data object ModelAuth : FailureCode
    data object IllegalHeader : FailureCode
    data object QuotaExceeded : FailureCode
    data class TaskBudget(val limit: Long) : FailureCode
    data class DailyBudget(val provider: String, val limit: Long) : FailureCode
    data object ProactiveBudget : FailureCode
    /**[detail] is the original words of the server (the period at the end has been removed), if not empty; [model] is not known to be empty.*/
    data class ModelNotFound(val model: String, val detail: String) : FailureCode
    data class ModelNotAvailable(val model: String) : FailureCode
    data class ToolsUnsupported(val model: String) : FailureCode
    data object ContextTooLong : FailureCode
    data object ContentRefused : FailureCode
    data class ReasoningEffortRejected(val detail: String) : FailureCode
    data class ServiceTierRejected(val detail: String) : FailureCode
    data object ModelRateLimited : FailureCode
    data object Network : FailureCode
    data object ProxyUnreachable : FailureCode
    data object ProxyAuthFailed : FailureCode
    /**[detail] has been desensitized and the web page has been removed; if there is no original text to display, it is null.*/
    data class Server(val status: Int, val detail: String?) : FailureCode
    data object StreamCut : FailureCode
    /**[detail] is the original description of the parsing failure, and is not empty.*/
    data class BadResponse(val detail: String, val inStream: Boolean) : FailureCode
    data object ChatGptLimitReached : FailureCode
    data class ChatGptNotEligible(val detail: String) : FailureCode
    data class SignInExpired(val account: String) : FailureCode
    data class AccountPlanNotAllowed(val account: String, val detail: String) : FailureCode
    /**The entire backup chain fails: [primary] is the failure of the main model, [trail] records each model in the order of attempts.*/
    data class ChainFailed(val primary: FailureCode, val trail: List<ChainLink>) : FailureCode
    data class GroupUnavailable(val group: String, val detail: String) : FailureCode
    data class GroupExhausted(val group: String, val detail: String) : FailureCode

    /**End instructions for cancellation and abnormal interruption in the running record.*/
    data object Cancelled : FailureCode
    data object Aborted : FailureCode

    companion object {
        /**Failure code corresponding to model error.*/
        fun of(e: ModelError): FailureCode = when (e) {
            is ModelError.Auth -> ModelAuth
            is ModelError.IllegalHeader -> IllegalHeader
            is ModelError.QuotaExceeded -> QuotaExceeded
            is ModelError.TaskBudgetExceeded -> TaskBudget(e.limit)
            is ModelError.DailyBudgetExceeded -> DailyBudget(e.providerName, e.limit)
            is ModelError.ProactiveBudgetExceeded -> ProactiveBudget
            is ModelError.ModelNotFound -> ModelNotFound(e.model, if (e.detail.isEmpty()) "" else quoted(e.detail))
            is ModelError.ModelNotAvailable -> ModelNotAvailable(e.model)
            is ModelError.ToolsUnsupported -> ToolsUnsupported(e.model)
            is ModelError.ContextTooLong -> ContextTooLong
            is ModelError.ContentRefused -> ContentRefused
            is ModelError.ReasoningEffortRejected -> ReasoningEffortRejected(quoted(e.detail))
            is ModelError.ServiceTierRejected -> ServiceTierRejected(if (e.detail.isBlank()) "" else quoted(e.detail))
            is ModelError.RateLimited -> ModelRateLimited
            is ModelError.Network -> Network
            is ModelError.Proxy -> when (e.failure) {
                ProxyFailure.Unreachable -> ProxyUnreachable
                ProxyFailure.AuthFailed -> ProxyAuthFailed
            }
            is ModelError.Server -> Server(e.status, safeServerDetail(e.detail))
            is ModelError.StreamCut -> StreamCut
            is ModelError.BadResponse -> BadResponse(e.detail, e.inStream)
            is ModelError.ChatGptLimitReached -> ChatGptLimitReached
            is ModelError.ChatGptNotEligible -> ChatGptNotEligible(if (e.detail.isEmpty()) "" else quoted(e.detail))
            is ModelError.SignInExpired -> SignInExpired(e.account)
            is ModelError.AccountPlanNotAllowed -> AccountPlanNotAllowed(e.account, if (e.detail.isEmpty()) "" else quoted(e.detail))
            is ModelError.ChainFailed -> ChainFailed(of(e.primary), e.entries.map { (name, err) ->
                ChainLink(name, chainErrorTag(err), err.message.orEmpty().lineSequence().firstOrNull().orEmpty().take(80))
            })
            is ModelError.GroupUnavailable -> GroupUnavailable(e.group, e.detail)
            is ModelError.GroupExhausted -> GroupExhausted(e.group, e.detail)
        }
    }
}

/**A link in the backup chain: [tag] is the status code or fault name (such as "HTTP 429" "network"), [summary] is the original line of the error (for diagnosis).*/
data class ChainLink(val name: String, val tag: String, val summary: String)

/**Instructions for the guard to stop.*/
enum class GuardWhy { RepeatingAction, NoProgressUnresponsive, NoProgress, ReadLoop, TooManyFailures, SandboxLoop, Other }

/** Failure code → text. [localized] (get resources according to interface language) is installed when the interface is started; Chinese [fallback] is used when it is not installed. */
object FailureTexts {
    @Volatile var localized: ((FailureCode) -> String)? = null

    fun text(code: FailureCode): String = localized?.invoke(code) ?: fallback(code)

    /**Coded failure ending, instructions are given in the current language.*/
    fun failed(code: FailureCode, kind: FailKind): TaskState.Failed = TaskState.Failed(text(code), kind, code)

    /**The Chinese version of the interface translation is not installed (press it for command line evaluation and single test).*/
    fun fallback(code: FailureCode): String = when (code) {
        is FailureCode.StepLimit -> "The upper limit of ${code.maxSteps} steps has been reached and the task has not been completed."
        FailureCode.CloseoutNoResult -> "The task progress has been completed, but the model does not give results."
        is FailureCode.NoNewData -> "No new data has been read for ${code.limit} times in a row, and the task has been stopped."
        FailureCode.NoAnswer -> "The model stopped operating and gave no answer."
        FailureCode.ToolCallAsText -> "The tool call of the model was not recognized by the server and was returned as text, failing to execute."
        is FailureCode.ModelException -> "Model call exception: ${code.detail}"
        is FailureCode.GuardStop -> "Safely stopped (${code.code}): ${guardWhy(code.why)}."
        FailureCode.ModelAuth -> "The request was rejected by the model service: The API Key is invalid or does not have permission. Please check in the settings whether the API Key is filled in correctly and whether you have the right to use the model."
        FailureCode.IllegalHeader -> "API Key contains unusable characters. Please paste only the key itself in Settings › Model without any description text, line breaks or emoticons."
        FailureCode.QuotaExceeded -> "The model account quota has been used up. Please check the balance or package of the service provider account."
        is FailureCode.TaskBudget -> "The budget limit of ${code.limit} Token for this task has been reached, and the task has not been completed."
        is FailureCode.DailyBudget ->
            "The service provider \"${code.provider}\" has reached the budget limit of today's ${code.limit} Token, and the task has not been completed. It will be automatically restored after the local date is changed."
        FailureCode.ProactiveBudget -> "Active capabilities have reached today's budget limits. It will be automatically restored after the local date is changed."
        is FailureCode.ModelNotFound -> {
            //404 does not necessarily mean that the model name is wrong (the address is wrong, or the gateway or transfer service says otherwise): if there are original words, follow the original words, and it is not determined that the model does not exist.
            val check = if (code.model.isEmpty()) "Please go to Settings › Models to check if the model name and Base URL are correct."
                else "Go to Settings › Models, check the model name (please fill in the complete model ID, for example, Gemini's model name is similar to gemini-flash-latest) or use the corresponding preset instead."
            when {
                code.detail.isNotEmpty() ->
                    (if (code.model.isEmpty()) "" else "When calling model \"${code.model}\"") +
                        "Server reply: ${code.detail}. Maybe the model name is wrong, or the service is temporarily unavailable. $check"
                code.model.isEmpty() -> "The model cannot be found,$check"
                else -> "The model \"${code.model}\" does not exist in this service provider. $check"
            }
        }
        is FailureCode.ModelNotAvailable ->
            "Model \"${code.model.ifEmpty {"current model"}}\" This account has not been opened or has no permission to use it. Go to Settings › Model to change a model, or go to the service provider's backend to activate it."
        is FailureCode.ToolsUnsupported ->
            "Model \"${code.model.ifEmpty {"current model"}}\" does not support calling tools. Mika relies on tools to work. Go to Settings › Model and change to a model that will call the tool."
        FailureCode.ContextTooLong -> "The conversation content exceeds the context length of the model. Please switch to a model with a longer context, or split the task into smaller ones."
        FailureCode.ContentRefused -> "The model refuses to process this content. Please adjust the task description or change a model."
        is FailureCode.ReasoningEffortRejected ->
            "The model does not accept the selected reflection intensity. Server reply: ${code.detail}. Please go to Settings › Model and change the thinking intensity to the default or the level supported by the server."
        is FailureCode.ServiceTierRejected ->
            "OpenAI does not accept the selected response speed." +
                (if (code.detail.isEmpty()) "" else "Server reply: ${code.detail}.") +
                "Please go to Settings › Model › Service Provider, open the model, and change the response speed to the default or other available levels."
        FailureCode.ModelRateLimited -> "The model service is currently limited, and requests are still too frequent after retrying. Please try again later, or check the account's call frequency limit."
        FailureCode.Network -> "Failed to connect to the model service and still failed after trying again. Please check the network and Base URL."
        FailureCode.ProxyUnreachable ->
            "The network proxy could not be connected, or the proxy did not forward the request, and the request still failed after retrying. Please check whether the proxy is turned on and whether the address and port in Settings › Network Proxy are correct; clear it when the proxy is not needed."
        FailureCode.ProxyAuthFailed -> "The network proxy rejected the account or password (HTTP 407). Please check the username and password in the proxy address in Settings › Network Proxy."
        is FailureCode.Server ->
            if (code.detail != null) "An error occurred in the model service (HTTP ${code.status}: ${code.detail}), please try again later."
            else "Model service error (HTTP ${code.status}), please try again later."
        FailureCode.StreamCut ->
            "Before the model's reply was completely transmitted, the connection was disconnected from the upstream, and this was still the case after retrying. Common reasons are that the network is unstable, or the idle timeout of the transit service or gateway is too short (it is easy to encounter this when the model is thinking for a long time). Please try again later."
        is FailureCode.BadResponse -> {
            val head = if (code.detail.isEmpty()) "The model returned unresolved content" else "The model returned unresolved content: ${code.detail}"
            if (code.inStream) "$head. This is an error during the model's streaming reply. It still remains the same after retrying. It is probably a temporary error in the transfer service or service provider. Please try again later or change the model."
            else "$head. Please check if the Base URL and interface type match."
        }
        FailureCode.ChatGptLimitReached ->
            "The ChatGPT quota has been used up, please try again later. Usage can be viewed in ChatGPT Settings › Usage (chatgpt.com/settings/usage); the Plus quota per 5 hours is shared with other apps logged in with ChatGPT. You can also change the model first."
        is FailureCode.ChatGptNotEligible ->
            "This account cannot use ChatGPT quota in other apps (requires Plus or Pro, and the region and account settings allow it). ${if (code.detail.isEmpty())"" else "Server description:${code.detail}。"}You can change a model."
        is FailureCode.SignInExpired -> "${code.account} login has expired, please log in again with ${code.account} in Settings › Model."
        is FailureCode.AccountPlanNotAllowed ->
            "Your ${code.account} subscription level cannot use this interface (HTTP 403). ${if (code.detail.isEmpty())"" else "Server description:${code.detail}。"}You can use the API Key of ${code.account} instead, or change a model in Settings › Model."
        is FailureCode.ChainFailed -> {
            //The main message is the initial error of the main model, followed by the status code and one-line summary of each model in the entire chain (MK-1 Batch 2)
            val trail = code.trail.joinToString("；") { "「${it.name}」${it.tag}：${it.summary}" }
            fallback(code.primary) + "In this task, the entire backup chain was tried, and all failed: $trail."
        }
        is FailureCode.GroupUnavailable ->
            "Model group \"${code.group}\" has no available model ${if (code.detail.isEmpty())"" else "(${code.detail})"}. Please go to Settings › Check whether model checking team members are enabled and capabilities are met, or try again later."
        is FailureCode.GroupExhausted ->
            "The models of model group \"${code.group}\" have reached the limit ${if (code.detail.isEmpty())"" else "(${code.detail})"}. Please try again later or adjust group settings."
        FailureCode.Cancelled -> "Canceled"
        FailureCode.Aborted -> "Task abnormally interrupted"
    }

    private fun guardWhy(why: GuardWhy): String = when (why) {
        GuardWhy.RepeatingAction -> "Repeated execution of the same operation still has no effect"
        GuardWhy.NoProgressUnresponsive -> "The controls on this interface cannot be read, and there is no response when clicking and sliding the screen. The application may not respond to Mika's automated operations."
        GuardWhy.NoProgress -> "The screen remains unchanged after multiple operations."
        GuardWhy.ReadLoop -> "The page has not changed, and I cannot read the content I am looking for even if I read it over and over again."
        GuardWhy.TooManyFailures -> "Operations failed continuously"
        GuardWhy.SandboxLoop -> "Repeating the same command still fails"
        GuardWhy.Other -> "Action protection triggered"
    }
}

/**A short label for each error in the chain failure record: write the HTTP status code if you recognize it, and write the fault name for the rest.*/
private fun chainErrorTag(e: ModelError): String = when (e) {
    is ModelError.Server -> " HTTP ${e.status}"
    is ModelError.RateLimited -> " HTTP 429"
    else -> " ${RetryPolicy.label(e)}"
}

private fun safeServerDetail(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    if (trimmed.startsWith("<!", ignoreCase = true) ||
        trimmed.startsWith("<html", ignoreCase = true) ||
        trimmed.startsWith("<head", ignoreCase = true) ||
        trimmed.startsWith("<body", ignoreCase = true)
    ) return null
    val normalized = trimmed.replace(Regex("""\s+"""), " ")
    val masked = com.wangzan101.mika.core.run.record.Redactor.text(normalized).trim()
    return masked.takeIf { it.isNotEmpty() }?.let(::quoted)
}

/**When quoting the original words of the server in a sentence: remove the period at the end (which comes with the original words), and add its own period from the sentence that quoted it; the ellipses (truncated "...", "...") remain unchanged.*/
private fun quoted(detail: String): String =
    when {
        detail.endsWith("..") -> detail
        detail.endsWith(".") || detail.endsWith("。") -> detail.dropLast(1)
        else -> detail
    }
