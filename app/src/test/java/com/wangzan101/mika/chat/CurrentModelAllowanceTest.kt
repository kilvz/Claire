package com.wangzan101.mika.chat

import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.GroupMember
import com.wangzan101.mika.core.model.ListedModel
import com.wangzan101.mika.core.model.ModelGroup
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.settings.AesGcmKeyCipher
import com.wangzan101.mika.settings.ModelChoice
import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.RoleChoices
import com.wangzan101.mika.settings.connect
import com.wangzan101.mika.settings.ensureConfig
import com.wangzan101.mika.settings.saveGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import javax.crypto.KeyGenerator

/** Resolution of the "Current model" section in the usage panel: which path a concrete model, a model group, and no selected main model each take; when this conversation specifies its own main model, follow the conversation. */
class CurrentModelAllowanceTest {
    @get:Rule val tmp = TemporaryFolder()
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun caps(tools: Boolean = true) = Capabilities(toolCalls = tools, vision = false, contextTokens = 64_000, reasoning = false)
    private fun provider(id: String, name: String = id) = Provider(id = id, name = name, kind = ProviderConfig.Kind.OpenAiCompat, baseUrl = "https://$id.example.com")
    private fun config(id: String, providerId: String, name: String = "", model: String = "$id-model") =
        ProviderConfig(id = id, kind = ProviderConfig.Kind.OpenAiCompat, baseUrl = "https://$providerId.example.com", model = model, capabilities = caps(), name = name, providerId = providerId)

    private val providers = listOf(provider("p1", "DeepSeek"), provider("p2", "Kimi"), provider("p3", "智谱"))

    @Test fun concreteModelShowsItsModelIdAndOnlyItsProvider() {
        // Display convention matches the model rows in settings: use the model id; ignore name (configs built by use() have name equal to the provider name)
        val info = currentModelAllowance(
            RoleChoices(main = "c1"), listOf(config("c1", "p1", name = "服务商起的名字")), emptyList(), providers,
        )
        assertEquals(CurrentModelAllowance("c1-model", listOf(providers[0])), info)
    }

    @Test fun groupShowsItsNameAndDistinctProvidersOfEnabledMembers() {
        val group = ModelGroup(
            id = "g1", name = "备份组", strategy = com.wangzan101.mika.core.model.GroupStrategy.Failover,
            members = listOf(
                GroupMember("c1", enabled = true),
                GroupMember("c2", enabled = true),
                GroupMember("c3", enabled = true),
                GroupMember("c4", enabled = false),
                GroupMember("missing", enabled = true),
            ),
        )
        // c1 and c2 both belong to p1, deduplicated into one; c3 is p2; disabled c4 (p3) and members with no config found are excluded
        val info = currentModelAllowance(
            RoleChoices(mainGroup = "g1"),
            listOf(config("c1", "p1"), config("c2", "p1"), config("c3", "p2"), config("c4", "p3")),
            listOf(group), providers,
        )
        assertEquals(CurrentModelAllowance("备份组", listOf(providers[0], providers[1])), info)
    }

    @Test fun noMainModelHidesTheSection() {
        assertNull(currentModelAllowance(RoleChoices(), emptyList(), emptyList(), providers))
        assertNull(currentModelAllowance(RoleChoices(), listOf(config("c1", "p1")), emptyList(), providers))
    }

    @Test fun staleReferencesFallBackToNothing() {
        // Configs that were deleted (not in configs) or providers that no longer exist (pruned) are not shown, so stale balances don't mislead
        assertNull(currentModelAllowance(RoleChoices(main = "gone"), emptyList(), emptyList(), providers))
        val info = currentModelAllowance(
            RoleChoices(main = "c1"), listOf(config("c1", "gone-provider")), emptyList(), providers,
        )
        assertNull(info)
        assertNull(currentModelAllowance(RoleChoices(mainGroup = "gone"), emptyList(), emptyList(), providers))
    }

    // ---- Main model selection for this conversation (the main model entry above the input box) ----

    private fun store() = ProviderStore(tmp.root, AesGcmKeyCipher { key })

    /** Connects a provider and lists its models, without selecting any purpose. */
    private fun connected(s: ProviderStore, name: String, host: String, vararg models: String): Provider =
        s.connect(name, ProviderConfig.Kind.OpenAiCompat, "https://$host.test/v1", "key", models.map { ListedModel(it) })

    /** A provider with a single model, also creating its model config; returns (provider, config id). */
    private fun ownModel(s: ProviderStore, name: String, host: String, model: String, tools: Boolean = true): Pair<Provider, String> {
        val p = connected(s, name, host, model)
        return p to s.ensureConfig(p.id, model, caps(tools))!!
    }

    @Test fun conversationOverrideReplacesTheGlobalMainModel() {
        val s = store()
        val global = connected(s, "全局服务商", "global", "m-a")
        assertTrue(s.use(ModelRole.Main, global.id, "m-a", caps()))
        val (own, ownConfig) = ownModel(s, "本对话服务商", "own", "m-b")

        // Follow global: still shows the global main model and its provider
        assertEquals(CurrentModelAllowance("m-a", listOf(global)), currentModelAllowance(s))
        assertEquals(CurrentModelAllowance("m-a", listOf(global)), currentModelAllowance(s, null))
        // This conversation specifies a different model: show it and its provider; the global one does not appear
        assertEquals(CurrentModelAllowance("m-b", listOf(own)), currentModelAllowance(s, ModelChoice.Model(ownConfig)))
    }

    @Test fun conversationGroupOverrideShowsTheGroupAndItsProviders() {
        val s = store()
        val global = connected(s, "全局服务商", "global", "m-a")
        assertTrue(s.use(ModelRole.Main, global.id, "m-a", caps()))
        val kimi = connected(s, "Kimi", "kimi", "k1", "k2")
        val deepseek = connected(s, "DeepSeek", "deepseek", "d1")
        val k1 = s.ensureConfig(kimi.id, "k1", caps())!!
        val k2 = s.ensureConfig(kimi.id, "k2", caps())!!
        val d1 = s.ensureConfig(deepseek.id, "d1", caps())!!
        assertTrue(s.saveGroup(ModelGroup("g", "本对话的组", members = listOf(GroupMember(k1), GroupMember(k2), GroupMember(d1)))))

        // Group name + deduplicated providers of enabled members: Kimi's two members count as one
        assertEquals(CurrentModelAllowance("本对话的组", listOf(kimi, deepseek)), currentModelAllowance(s, ModelChoice.Group("g")))
    }

    @Test fun invalidConversationOverrideFallsBackToTheGlobalMainModel() {
        val s = store()
        val global = connected(s, "全局服务商", "global", "m-a")
        assertTrue(s.use(ModelRole.Main, global.id, "m-a", caps()))
        val (_, noTools) = ownModel(s, "不支持工具的", "notools", "m-c", tools = false)

        // The referenced config is gone (Key deleted, config cleared), the group no longer exists, or that model can't serve as the main model:
        // This conversation's next task will actually use the global main model, so the panel must show that too
        val expected = CurrentModelAllowance("m-a", listOf(global))
        assertEquals(expected, currentModelAllowance(s, ModelChoice.Model("gone")))
        assertEquals(expected, currentModelAllowance(s, ModelChoice.Group("gone")))
        assertEquals(expected, currentModelAllowance(s, ModelChoice.Model(noTools)))
    }

    @Test fun conversationOverrideCountsEvenWithoutAGlobalMainModel() {
        val s = store()
        val (own, ownConfig) = ownModel(s, "本对话服务商", "own", "m-b")

        // When no global main model is selected this section isn't shown; this conversation picked a usable one, so that's the model it will use
        assertNull(currentModelAllowance(s))
        assertEquals(CurrentModelAllowance("m-b", listOf(own)), currentModelAllowance(s, ModelChoice.Model(ownConfig)))
    }
}
