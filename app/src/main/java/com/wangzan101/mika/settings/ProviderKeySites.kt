package com.wangzan101.mika.settings

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Each vendor's official page for requesting an API key, recognized by the host of baseUrl: whether a preset was chosen or the official address was typed in under custom, a direct link can be provided.
 * Only addresses stated in official docs/consoles are included, following the [ProviderPresets] list; unrecognized ones give null and no link is shown in the UI.
 */
object ProviderKeySites {
    private val byHost: Map<String, String> = mapOf(
        "api.deepseek.com" to "https://platform.deepseek.com/api_keys",
        "dashscope.aliyuncs.com" to "https://bailian.console.aliyun.com/#/api-key",
        "token-plan.cn-beijing.maas.aliyuncs.com" to "https://bailian.console.aliyun.com/cn-beijing/subscription/token-plan/personal",
        "api.moonshot.cn" to "https://platform.moonshot.cn/console/api-keys",
        "open.bigmodel.cn" to "https://bigmodel.cn/usercenter/proj-mgmt/apikeys",
        "api.siliconflow.cn" to "https://cloud.siliconflow.cn/account/ak",
        "ark.cn-beijing.volces.com" to "https://ark.volcengine.com/region:cn-beijing/openManagement?advancedActiveKey=model",
        "api.minimax.cn" to "https://platform.minimaxi.com/user-center/basic-information/interface-key",
        "api.stepfun.com" to "https://platform.stepfun.com/interface-key",
        "tokenhub.tencentmaas.com" to "https://console.cloud.tencent.com/hunyuan/api-key",
        "qianfan.baidubce.com" to "https://console.bce.baidu.com/qianfan/ais/console/apiKey",
        "openrouter.ai" to "https://openrouter.ai/settings/keys",
        "api.perplexity.ai" to "https://www.perplexity.ai/account/api/keys",
        "api.xiaomimimo.com" to "https://platform.xiaomimimo.com/",
        "spark-api-open.xf-yun.com" to "https://console.xfyun.cn/",
        "api.orcarouter.ai" to "https://www.orcarouter.ai/console/token",
        "ai-gateway.vercel.sh" to "https://vercel.com/d?to=%2F%5Bteam%5D%2F%7E%2Fai-gateway%2Fapi-keys&title=AI+Gateway+API+Keys",
        "tokenharbor.ai" to "https://tokenharbor.ai/dashboard/api-keys",
        "opencode.ai" to "https://opencode.ai/auth",
        "api.cerebras.ai" to "https://cloud.cerebras.ai/?tab=api-keys",
        "api.together.xyz" to "https://api.together.ai/settings/api-keys",
        "api.fireworks.ai" to "https://fireworks.ai/account/api-keys",
        "api.deepinfra.com" to "https://deepinfra.com/dash/api_keys",
        "api.tokenfactory.nebius.com" to "https://tokenfactory.nebius.com/project/api-keys",
        "api.sambanova.ai" to "https://cloud.sambanova.ai/apis",
        "api.cohere.ai" to "https://dashboard.cohere.com/api-keys",
        "api.hyperbolic.xyz" to "https://app.hyperbolic.xyz/settings",
        "llm.chutes.ai" to "https://chutes.ai/account/access/",
        "router.requesty.ai" to "https://app.requesty.ai/api-keys",
        "integrate.api.nvidia.com" to "https://build.nvidia.com/settings/api-keys",
        "api.z.ai" to "https://z.ai/manage-apikey/apikey-list",
        "api.moonshot.ai" to "https://platform.moonshot.ai/console/api-keys",
        "api.minimax.io" to "https://platform.minimax.io/user-center/basic-information/interface-key",
        "inference.baseten.co" to "https://app.baseten.co/settings/api_keys",
        "api.anthropic.com" to "https://console.anthropic.com/settings/keys",
        "generativelanguage.googleapis.com" to "https://aistudio.google.com/app/apikey",
        "api.openai.com" to "https://platform.openai.com/api-keys",
        "api.x.ai" to "https://console.x.ai/",
        "api.mistral.ai" to "https://console.mistral.ai/api-keys",
        "api.groq.com" to "https://console.groq.com/keys",
        "api.cloudflare.com" to "https://dash.cloudflare.com/profile/api-tokens",
    )

    /**
     * Several integrations on the same host that each use a different key (Volcano Ark pay-as-you-go and its two subscription plans): matched by preset URL, before hostname.
     * Coding Plan uses the Ark API Key; the Agent Plan dedicated key is obtained on the plan page.
     */
    private val byPreset: Map<String, String> = mapOf(
        "https://ark.cn-beijing.volces.com/api/coding/v3" to "https://ark.volcengine.com/region:cn-beijing/apikey",
        "https://ark.cn-beijing.volces.com/api/plan/v3" to "https://ark.volcengine.com/region:cn-beijing/subscription/agent-plan",
    )

    /** Official key application page matching [baseUrl]: by preset URL first, then by hostname; null if unrecognized (including invalid URL). */
    fun forBaseUrl(baseUrl: String): String? =
        ProviderPresets.forBaseUrl(baseUrl)?.let { byPreset[it.baseUrl] } ?: byHost[baseUrl.trim().toHttpUrlOrNull()?.host]
}
