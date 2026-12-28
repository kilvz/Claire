package com.wangzan101.mika.settings

import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.ui.models.AddForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ProviderPresetsTest {
    @get:Rule val texts = ChineseTexts()

    private fun preset(label: String) = ProviderPresets.all.single { it.label == label }

    /** Addresses and names are unique (presets are identified by address); all cloud presets use https, and plain http is only for services running on your own machine. */
    @Test fun urlsAreUniqueAndOnlySelfHostedUsePlainHttp() {
        val withUrl = ProviderPresets.all.filter { it.baseUrl.isNotEmpty() }
        assertEquals(withUrl.size, withUrl.map { it.baseUrl }.distinct().size)
        assertEquals(ProviderPresets.all.size, ProviderPresets.all.map { it.label }.distinct().size)
        withUrl.forEach { p ->
            if (p.selfHosted) assertTrue(p.label, p.baseUrl.startsWith("http://127.0.0.1:"))
            else assertTrue(p.label, p.baseUrl.startsWith("https://"))
            assertEquals(p, ProviderPresets.forBaseUrl(p.baseUrl))
        }
    }

    /** Self-hosted services: the address is editable and the key is optional, but the name still comes from the preset; cloud presets have a fixed address and require a key. */
    @Test fun selfHostedPresetsHaveEditableUrlAndOptionalKey() {
        val ollama = AddForm.of(preset("Ollama")).copy(baseUrl = "http://192.168.1.20:11434/v1")
        assertTrue(ollama.urlEditable)
        assertFalse(ollama.keyRequired)
        assertTrue("testable without a Key", ollama.canTest)
        assertEquals("Ollama", ollama.providerName)
        val openAi = AddForm.of(preset("OpenAI"))
        assertFalse(openAi.urlEditable)
        assertTrue(openAi.keyRequired)
        assertFalse(openAi.canTest)
        assertTrue(openAi.copy(apiKey = "sk").canTest)
    }

    /** A matching host name is enough to recognize the provider (the path does not matter); self-hosted services and unrecognized addresses are not matched. */
    @Test fun presetByHost() {
        assertEquals("Gemini", ProviderPresets.forHost("https://generativelanguage.googleapis.com")?.label)
        assertEquals("Gemini", ProviderPresets.forHost(" https://generativelanguage.googleapis.com/v1beta/openai/ ")?.label)
        assertEquals("Anthropic", ProviderPresets.forHost("https://api.anthropic.com/v1")?.label)
        assertEquals("OpenAI", ProviderPresets.forHost("https://api.openai.com")?.label)
        assertEquals("DeepSeek", ProviderPresets.forHost("https://api.deepseek.com/v1")?.label)
        assertEquals("Zhipu", ProviderPresets.forHost("https://open.bigmodel.cn/api/paas/v4")?.label)
        assertEquals("Zhipu Coding Plan", ProviderPresets.forHost("https://open.bigmodel.cn/api/coding/paas/v4")?.label)
        assertNull(ProviderPresets.forHost("https://models.example.com/v1"))
        assertNull(ProviderPresets.forHost("http://127.0.0.1:11434/v1"))
        assertNull(ProviderPresets.forHost("not a url"))
        // Every preset that has an address and is not self-hosted recognizes itself
        ProviderPresets.all.filter { it.baseUrl.isNotEmpty() && !it.selfHosted }.forEach {
            assertEquals(it.label, ProviderPresets.forHost(it.baseUrl)?.label)
        }
    }

    /** Both DeepSeek V4 models have a 1M context: with the old 64k default window, compaction rewrites the prefix so often that the prefix cache is invalidated for the whole segment. */
    @Test fun deepSeekPresetUsesTheFullWindow() {
        val deepseek = preset("DeepSeek")
        assertEquals(1_000_000, deepseek.capabilities.contextTokens)
        assertFalse(deepseek.capabilities.vision)
    }

    /** Curated reasoning levels come only from official documentation: DeepSeek's reasoning_effort values are none/low/high/max (none turns thinking off), and aliases are not preset. */
    @Test fun reasoningLevelsAreCuratedAndOfficialOnly() {
        assertEquals(listOf("none", "low", "high", "max"), preset("DeepSeek").reasoningLevels)
        // Providers that have not been verified are never preset, and the UI keeps showing no levels (see ReasoningOptions)
        ProviderPresets.all.filter { it.label != "DeepSeek" }.forEach { p ->
            assertEquals(p.label, emptyList<String>(), p.reasoningLevels)
        }
    }

    /** Coding Plan keys are not interchangeable with the standard API; the address must point to the official separate OpenAI-compatible endpoint. */
    @Test fun codingPlanUsesItsOwnDocumentedEndpoint() {
        val standard = preset("Zhipu")
        val coding = preset("Zhipu Coding Plan")
        assertEquals("https://open.bigmodel.cn/api/coding/paas/v4", coding.baseUrl)
        assertEquals(ProviderConfig.Kind.OpenAiCompat, coding.kind)
        assertNotEquals(standard.baseUrl, coding.baseUrl)
    }

    /** Bailian Token Plan's sk-sp- keys only work with their own address: using the pay-as-you-go address routes to the wrong channel, so the preset must point to the Token Plan compatible endpoint. */
    @Test fun bailianTokenPlanUsesItsOwnDocumentedEndpoint() {
        val payg = preset("Qwen")
        val plan = preset("Alibaba Cloud Bailian Token Plan")
        assertEquals("https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1", plan.baseUrl)
        assertEquals(ProviderConfig.Kind.OpenAiCompat, plan.kind)
        assertNotEquals(payg.baseUrl, plan.baseUrl)
        assertEquals(plan, ProviderPresets.forHost("https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1/models"))
        assertEquals(payg, ProviderPresets.forHost("https://dashscope.aliyuncs.com/compatible-mode/v1"))
    }

    /**
     * Volcengine Ark's two subscription plans (#1180) each have their own official OpenAI-compatible address, separate from the pay-as-you-go /api/v3 (a wrong address does not draw from the plan quota);
     * Whichever address is manually entered in the custom field, the corresponding preset is suggested.
     */
    @Test fun arkPlansUseTheirOwnDocumentedEndpoints() {
        val payg = preset("Volcengine Ark")
        val coding = preset("Volcengine Ark Coding Plan")
        val agent = preset("Volcengine Ark Agent Plan")
        assertEquals("https://ark.cn-beijing.volces.com/api/coding/v3", coding.baseUrl)
        assertEquals("https://ark.cn-beijing.volces.com/api/plan/v3", agent.baseUrl)
        assertEquals(ProviderConfig.Kind.OpenAiCompat, coding.kind)
        assertEquals(ProviderConfig.Kind.OpenAiCompat, agent.kind)
        assertEquals(coding, ProviderPresets.forHost("https://ark.cn-beijing.volces.com/api/coding/v3/"))
        assertEquals(agent, ProviderPresets.forHost("https://ark.cn-beijing.volces.com/api/plan/v3/chat/completions"))
        assertEquals(payg, ProviderPresets.forHost("https://ark.cn-beijing.volces.com/api/v3"))
        assertEquals(agent, ProviderPresets.forBaseUrl("https://ark.cn-beijing.volces.com/api/plan/v3/"))
    }

    /** The Cloudflare Workers AI preset requires the user to replace {account_id}; the URL is editable and can match actual endpoints via the template. */
    @Test fun cloudflarePresetRequiresAccountIdAndHasEditableUrl() {
        val cf = preset("Cloudflare Workers AI")
        assertEquals(ProviderConfig.Kind.OpenAiCompat, cf.kind)
        assertTrue(cf.capabilities.vision)
        assertTrue(cf.familyTokens.contains("llama-3.3"))
        assertTrue(cf.urlEditable)

        val form = AddForm.of(cf)
        assertTrue(cf.urlEditable)
        assertTrue(form.isCloudflare)
        assertFalse("Cloudflare shows a separate Account ID field and hides the raw URL field", form.urlEditable)
        assertTrue(form.keyRequired)
        assertEquals(tr(com.wangzan101.mika.R.string.model_url_account_id), form.urlProblem)
        assertFalse(form.canTest)

        val filledForm = form.copy(
            baseUrl = "https://api.cloudflare.com/client/v4/accounts/test_account_id_123/ai/v1",
            apiKey = "test_key",
        )
        assertNull(filledForm.urlProblem)
        assertTrue(filledForm.canTest)

        assertEquals(cf, ProviderPresets.forBaseUrl("https://api.cloudflare.com/client/v4/accounts/test_account_id_123/ai/v1"))
        assertEquals(cf, ProviderPresets.forHost("https://api.cloudflare.com/client/v4/accounts/test_account_id_123/ai/v1"))
    }

    @Test fun forBaseUrlNormalizesHostCaseAndDefaultPortAndRejectsQueryOrFragment() {
        val go = preset("OpenCode Go")
        assertEquals(go, ProviderPresets.forBaseUrl("HTTPS://OPENCODE.AI:443/inference/go/openai/v1/"))
        assertNull(ProviderPresets.forBaseUrl("https://api.deepseek.com?x=1"))
        assertNull(ProviderPresets.forBaseUrl("https://api.deepseek.com#x"))
    }

    /** The international gateways and open-model hosts keep their documented OpenAI-compatible endpoints and need the user's own key. */
    @Test fun gatewayAndOpenModelPresetsUseTheirDocumentedEndpoints() {
        val expected = mapOf(
            "OrcaRouter" to "https://api.orcarouter.ai/v1",
            "Vercel AI Gateway" to "https://ai-gateway.vercel.sh/v1",
            "Token Harbor" to "https://tokenharbor.ai/v1",
            "OpenCode Go" to "https://opencode.ai/inference/go/openai/v1",
            "OpenCode Zen" to "https://opencode.ai/inference/openai/v1",
            "Groq" to "https://api.groq.com/openai/v1",
            "Cerebras" to "https://api.cerebras.ai/v1",
            "Together AI" to "https://api.together.xyz/v1",
            "Fireworks AI" to "https://api.fireworks.ai/inference/v1",
            "DeepInfra" to "https://api.deepinfra.com/v1/openai",
            "Nebius Token Factory" to "https://api.tokenfactory.nebius.com/v1",
            "SambaNova" to "https://api.sambanova.ai/v1",
            "Cohere" to "https://api.cohere.ai/compatibility/v1",
            "Hyperbolic" to "https://api.hyperbolic.xyz/v1",
            "Chutes" to "https://llm.chutes.ai/v1",
            "Requesty" to "https://router.requesty.ai/v1",
            "NVIDIA NIM" to "https://integrate.api.nvidia.com/v1",
            "Z.ai" to "https://api.z.ai/api/paas/v4",
            "Moonshot AI" to "https://api.moonshot.ai/v1",
            "MiniMax International" to "https://api.minimax.io/v1",
            "Baseten" to "https://inference.baseten.co/v1",
        )
        for ((label, url) in expected) {
            val p = preset(label)
            assertEquals(label, ProviderConfig.Kind.OpenAiCompat, p.kind)
            assertEquals(label, url, p.baseUrl)
            assertEquals(label, p, ProviderPresets.forHost(url))
            val form = AddForm.of(p)
            assertTrue(label, form.keyRequired)
            assertFalse(label, form.canTest)
            assertTrue(label, form.copy(apiKey = "test-key").canTest)
        }
        // The two OpenCode presets send the conversation session id in the header their gateway requires
        assertEquals("x-opencode-session", preset("OpenCode Go").sessionHeader)
        assertEquals("x-opencode-session", preset("OpenCode Zen").sessionHeader)
    }

    @Test fun orcarouterPresetUsesTheCompatibleEndpointAndRequiresTheUsersKey() {
        val orca = preset("OrcaRouter")
        assertEquals(ProviderConfig.Kind.OpenAiCompat, orca.kind)
        assertEquals("https://api.orcarouter.ai/v1", orca.baseUrl)
        assertTrue(orca.familyTokens.isEmpty())
        assertEquals(orca, ProviderPresets.forHost("https://api.orcarouter.ai/v1/models"))
        val form = AddForm.of(orca)
        assertTrue(form.keyRequired)
        assertFalse(form.canTest)
        assertTrue(form.copy(apiKey = "test-key").canTest)
    }
}
