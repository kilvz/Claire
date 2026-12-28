package com.wangzan101.mika.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProviderKeySitesTest {

    @Test
    fun `known providers get the official key signup page by host name`() {
        assertEquals("https://platform.deepseek.com/api_keys", ProviderKeySites.forBaseUrl("https://api.deepseek.com"))
        assertEquals("https://platform.openai.com/api-keys", ProviderKeySites.forBaseUrl("https://api.openai.com/v1"))
        assertEquals("https://aistudio.google.com/app/apikey", ProviderKeySites.forBaseUrl("https://generativelanguage.googleapis.com"))
        assertEquals("https://console.anthropic.com/settings/keys", ProviderKeySites.forBaseUrl("https://api.anthropic.com"))
        assertEquals("https://console.groq.com/keys", ProviderKeySites.forBaseUrl("https://api.groq.com/openai/v1"))
        assertEquals("https://vercel.com/d?to=%2F%5Bteam%5D%2F%7E%2Fai-gateway%2Fapi-keys&title=AI+Gateway+API+Keys", ProviderKeySites.forBaseUrl("https://ai-gateway.vercel.sh/v1"))
        assertEquals("https://tokenharbor.ai/dashboard/api-keys", ProviderKeySites.forBaseUrl("https://tokenharbor.ai/v1"))
        assertEquals("https://opencode.ai/auth", ProviderKeySites.forBaseUrl("https://opencode.ai/inference/go/openai/v1"))
        assertEquals("https://cloud.cerebras.ai/?tab=api-keys", ProviderKeySites.forBaseUrl("https://api.cerebras.ai/v1"))
        assertEquals("https://api.together.ai/settings/api-keys", ProviderKeySites.forBaseUrl("https://api.together.xyz/v1"))
        assertEquals("https://build.nvidia.com/settings/api-keys", ProviderKeySites.forBaseUrl("https://integrate.api.nvidia.com/v1"))
        assertEquals("https://www.orcarouter.ai/console/token", ProviderKeySites.forBaseUrl("https://api.orcarouter.ai/v1"))
    }

    @Test
    fun `same host with a different path still matches`() {
        // An official URL typed into the custom form by hand, with a path that differs from the preset, is still recognized by host
        assertEquals("https://platform.deepseek.com/api_keys", ProviderKeySites.forBaseUrl("https://api.deepseek.com/v1"))
    }

    @Test
    fun `同一主机上 Key 不同的接入按地址给各自的申请页`() {
        // Volcengine Ark pay-as-you-go, Coding Plan, and Agent Plan share the same host; Agent Plan's dedicated Key is obtained from the plan page
        assertEquals("https://ark.volcengine.com/region:cn-beijing/openManagement?advancedActiveKey=model",
            ProviderKeySites.forBaseUrl("https://ark.cn-beijing.volces.com/api/v3"))
        assertEquals("https://ark.volcengine.com/region:cn-beijing/apikey",
            ProviderKeySites.forBaseUrl("https://ark.cn-beijing.volces.com/api/coding/v3/"))
        assertEquals("https://ark.volcengine.com/region:cn-beijing/subscription/agent-plan",
            ProviderKeySites.forBaseUrl("https://ark.cn-beijing.volces.com/api/plan/v3"))
    }

    @Test
    fun `unrecognized addresses get no link`() {
        assertNull(ProviderKeySites.forBaseUrl("https://llm.example.com/v1"))
        assertNull(ProviderKeySites.forBaseUrl("http://127.0.0.1:11434/v1"))
        assertNull(ProviderKeySites.forBaseUrl(""))
        assertNull(ProviderKeySites.forBaseUrl("not a url"))
    }

    @Test
    fun `every cloud provider preset resolves to a signup page`() {
        // Presets whose official key page is not confirmed yet: exempted explicitly; once confirmed, add the mapping and remove them from here
        val unmapped = emptySet<String>()
        // Self-hosted (local address) and custom (empty address) presets are not included; the mapping follows the preset list, so a missing entry fails
        val missing = ProviderPresets.all
            .filter { !it.selfHosted && it.baseUrl.isNotEmpty() }
            .filter { it.label !in unmapped }
            .filter { ProviderKeySites.forBaseUrl(it.baseUrl) == null }
            .map { it.label }
        assertEquals("these presets are missing an official key signup page mapping: $missing", emptyList<String>(), missing)
    }
}
