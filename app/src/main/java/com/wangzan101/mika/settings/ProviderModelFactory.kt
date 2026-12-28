package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.ProviderRequestHeaders
import com.wangzan101.mika.core.agent.GroupPool
import com.wangzan101.mika.core.agent.PoolMember
import com.wangzan101.mika.core.agent.RetryingChatModel
import com.wangzan101.mika.core.model.MemberKey
import com.wangzan101.mika.core.model.ModelGroup
import com.wangzan101.mika.core.model.AnthropicModel
import com.wangzan101.mika.core.model.BearerToken
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.model.ClientHeaders
import com.wangzan101.mika.core.model.GeminiModel
import com.wangzan101.mika.core.model.ModelEndpoint
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.ModelFacts
import com.wangzan101.mika.core.model.OutputLimit
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.ModelSession
import com.wangzan101.mika.core.model.OpenAiCompatModel
import com.wangzan101.mika.core.model.ResponsesModel
import com.wangzan101.mika.core.miniapp.PageValues
import com.wangzan101.mika.core.model.usage.UsagePurpose
import com.wangzan101.mika.core.model.usage.Tariffs
import com.wangzan101.mika.core.model.usage.UsageSource
import com.wangzan101.mika.core.model.usage.metered
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import com.wangzan101.mika.settings.ProviderStore.Companion.http
import com.wangzan101.mika.settings.ProviderStore.Companion.XAI_ACCOUNT
import com.wangzan101.mika.settings.ProviderStore.Companion.adapterFor
import com.wangzan101.mika.settings.ProviderStore.Companion.get

// Provider storage: builds callable models and fallback chains from roles, configs and model groups
/**
 * The config this role actually uses; null when nothing is selected or the role is unused. The image-seeing flag is derived on the spot rather than read from whatever the stored listing data says:
 * Always true when selected separately as the vision model; group members and other purposes follow [ModelOptions.seesImages] — whatever the user said about this model wins,
 * and when nothing was said but vision also uses this config (the same model is selected, or "use the main model"), it likewise counts as able to see, so a screenshot is attached directly instead of making a separate vision call.
 */
fun ProviderStore.configFor(role: ModelRole): ProviderConfig? = configFor(role, _roles.value)

/** Resolve the representative config from an effective role choice; conversation overrides are not written back to global roles. */
internal fun ProviderStore.configFor(role: ModelRole, choices: RoleChoices): ProviderConfig? {
    // A group gives the UI a representative via its "first enabled member"; real routing goes per member in primaryModelFor
    val id = choices.resolveConfig(role)
        ?: choices.resolveGroup(role)?.let(::group)?.enabledMembers?.firstOrNull()?.configId ?: return null
    val cfg = configById(id) ?: return null
    val visionConfigId = choices.resolveConfig(ModelRole.Vision)
    return cfg.withEffectiveVision(provider(cfg.providerId), visionConfigId,
        forceVision = role == ModelRole.Vision && visionConfigId != null)
}

/** Whether an override can still serve as the main model right now; an invalid override stays in the conversation-side file and only falls back to global during resolution. */
fun ProviderStore.usableMainChoice(choice: ModelChoice?): ModelChoice? = when (choice) {
    is ModelChoice.Model -> choice.takeIf { c ->
        _configs.value.any { it.id == c.configId && it.canUseForChat() && it.capabilities.toolCalls }
    }
    is ModelChoice.Group -> choice.takeIf { groupUsable(it.groupId, ModelRole.Main) }
    null -> null
}

/**
 *The only coverage parsing entry shared by main model, SameAsMain, fallback and prompt metadata。
 *[mainEffort] is the main model thinking gear selected by the dialogue, replacing the global main model gear (the purpose of "use main model" follows it); null follows the global。
 * [effortCap] then passes over each purpose's final gear once more (e.g. AI phone lowers the slower gears); purposes with no gear set pass null.
 */
internal fun ProviderStore.effectiveRoles(
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): RoleChoices {
    val current = _roles.value.let { r ->
        if (mainEffort == null) r else r.copy(reasoningEfforts = r.reasoningEfforts + (ModelRole.Main to mainEffort))
    }.let { r ->
        if (effortCap == null) r
        else r.copy(reasoningEfforts = ModelRole.entries.mapNotNull { role -> effortCap(r.reasoningEfforts[role])?.let { role to it } }.toMap())
    }
    return when (val usable = usableMainChoice(mainOverride)) {
        is ModelChoice.Model -> current.copy(main = usable.configId, mainGroup = null)
        is ModelChoice.Group -> current.copy(main = null, mainGroup = usable.groupId)
        null -> current
    }
}

/** Returns the provider of the main model when that provider has not passed testing yet; uses the same override resolution as this run. */
fun ProviderStore.untestedMainProvider(mainOverride: ModelChoice? = null): Provider? {
    val choices = effectiveRoles(mainOverride)
    val cfg = configFor(ModelRole.Main, choices) ?: return null
    val candidates = choices.resolveGroup(ModelRole.Main)?.let(::group)?.enabledMembers
        ?.mapNotNull { m -> _configs.value.firstOrNull { it.id == m.configId } } ?: listOf(cfg)
    return candidates.firstNotNullOfOrNull { c -> provider(c.providerId)?.takeIf { it.untested(c.model) } }
}

/**
 * The model used by this purpose, with this purpose's fallback chain and retries built in: the only entry point in the app for building callable models (proactive capabilities go through [proactiveTargeted]).
 * One-off calls (call summary, mini app, teach Claire, app classification...) use it directly: transient failures (rate limit, 5xx, network) are first retried on the same model,
 * and after giving up it moves to the next in the fallback chain, same rules as the task main loop ([RetryingChatModel]). Null when nothing is selected or the role is unused.
 * Places that manage their own fallback chain and retries (task main loop, front desk) use [primaryModelFor], to avoid retries nested two layers deep.
 */
fun ProviderStore.modelFor(
    role: ModelRole,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
): ChatModel? {
    val primary = primaryModelFor(role, session, mainOverride, mainEffort) ?: return null
    return RetryingChatModel(listOf(primary) + fallbackChain(role, session, mainOverride, mainEffort))
}

/**
 * The single model selected for this purpose itself, with metering applied, without fallback or retries; null when nothing is selected or the role is unused. Usage is recorded under [role]: "use main model" vision and lightweight calls
 * are recorded as vision, lightweight, with the provider and model from the main model's config. Only for places that build their own fallback chain and retry themselves (task snapshot, front desk); elsewhere use [modelFor].
 * When a model group is selected it returns a [GroupPool]: each member meters its own usage, and the group itself only handles selection and transfer.
 * [session] is the conversation this call belongs to (models built within one conversation all get the same one); for providers that declare a session header, every request carries it.
 */
fun ProviderStore.primaryModelFor(
    role: ModelRole,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): ChatModel? {
    val choices = effectiveRoles(mainOverride, mainEffort, effortCap)
    //Whether the group comes from a conversation overlay or a global setting, it must serve this purpose (e.g. Vision at least one member can see the picture).
    choices.resolveGroup(role)?.let(::group)?.let { group ->
        if (!groupUsable(group, role)) return null
        return groupModelFor(role, group, session, choices)
    }
    val cfg = configFor(role, choices) ?: return null
    val effort = choices.reasoningEffort(role)?.takeIf { ReasoningOptions.of(cfg, listedOf(cfg))?.levels?.contains(it) == true }
    return meteredWith(cfg, role, session, UsagePurpose.of(role), {},
        effortOverride = effort, useRoleEffort = false)
}

/**
 * How long (ms) a single request on the model built by [primaryModelFor] for this purpose may wait at most: if the config sets its own read timeout use that (slow local inference can raise it, #295),
 * otherwise the global default; when a model group is selected, take the longest among enabled members (so waiting works whichever member it transfers to). Resolution is the same as [primaryModelFor]; null when no model can be built.
 */
fun ProviderStore.readTimeoutMsFor(role: ModelRole): Long? {
    val choices = effectiveRoles()
    val configs = choices.resolveGroup(role)?.let(::group)?.let { g ->
        if (!groupUsable(g, role)) return null
        g.members.filter { it.enabled }.mapNotNull { m -> _configs.value.firstOrNull { it.id == m.configId }?.takeIf { provider(it.providerId) != null } }
    } ?: listOfNotNull(configFor(role, choices))
    return configs.maxOfOrNull { cfg ->
        val seconds = provider(cfg.providerId)?.contextSettings?.get(cfg.model)?.readTimeoutSeconds?.takeIf { it in MODEL_READ_TIMEOUT_SECONDS }
        (seconds ?: DEFAULT_MODEL_READ_TIMEOUT_SECONDS) * 1_000L
    }
}

/**Each member is created in the order of group members; the member's context settings, thinking gears, and request headers are all configured according to their respective configurations.*/
internal fun ProviderStore.groupModelFor(
    role: ModelRole,
    group: ModelGroup,
    session: ModelSession,
    choices: RoleChoices = _roles.value,
): ChatModel? {
    val visionConfigId = choices.resolveConfig(ModelRole.Vision)
    val members = group.members.filter { it.enabled }.mapNotNull { m ->
        val raw = configById(m.configId) ?: return@mapNotNull null
        val p = provider(raw.providerId) ?: return@mapNotNull null
        val cfg = raw.withEffectiveVision(p, visionConfigId)
        val effort = memberReasoningEffort(cfg, p, m.reasoningEffort ?: choices.reasoningEffort(role))
        val model = meteredWith(cfg, role, session, UsagePurpose.of(role), {},
            effortOverride = effort, useRoleEffort = false)
        PoolMember(
            key = MemberKey(p.id, cfg.model), model = model, priority = m.priority,
            weight = m.weight.takeIf { it > 0 } ?: 1, costRank = m.costRank, providerName = p.name,
        )
    }
    if (members.isEmpty()) return null
    return GroupPool(
        group, members, health, sticky,
        stickyKey = "${group.id}/${session.id}",
        weightedWeights = weights.forGroup(group.id),
    )
}

/** Passes null when the member does not support the level selected for the role, so a value the provider does not recognize is never sent out. */
internal fun ProviderStore.memberReasoningEffort(cfg: ProviderConfig, p: Provider, effort: String?): String? {
    if (effort == null) return null
    val levels = ReasoningOptions.of(cfg, listedOf(cfg))?.levels ?: return null
    return effort.takeIf { it in levels }
}

/** The config [configId] itself (without deriving the image-seeing flag for a role); null when it does not exist. */
fun ProviderStore.configById(configId: String): ProviderConfig? = _configs.value.firstOrNull { it.id == configId }

/** Only a single model directly handling vision requests forces vision. When selecting a group, members are still judged one by one so routing can skip models that cannot see images. */
internal fun ProviderConfig.withEffectiveVision(
    provider: Provider?, visionConfigId: String? = null, forceVision: Boolean = false,
): ProviderConfig {
    val sees = forceVision || ModelOptions.seesImages(capabilities.vision,
        provider?.visionOverrides?.get(model), usedForVision = visionConfigId == id)
    return if (sees == capabilities.vision) this else copy(capabilities = capabilities.copy(vision = sees))
}

/**
 * Builds a model for the given role from a config id (for fallback chains): metering and the daily budget check follow the same path as that role.
 * Null when the config does not exist.
 */
fun ProviderStore.modelForRoleConfig(
    role: ModelRole,
    configId: String,
    session: ModelSession = ModelSession.fresh(),
    roleEffort: String? = _roles.value.reasoningEffort(role),
): ChatModel? {
    val raw = configById(configId) ?: return null
    if (!raw.canUseForChat() && configId !in _roles.value.referenced) return null
    val p = provider(raw.providerId)
    val listed = listedOf(raw)
    val source = UsageSource(raw.providerId, p?.name ?: raw.name, raw.model, UsagePurpose.of(role),
        tariff = Tariffs.forEndpoint(adapterFor(raw, listed?.endpoint).second))
    val settings = p?.contextSettings?.get(raw.model)
    val adjusted = raw.withEffectiveVision(p, _roles.value.resolveConfig(ModelRole.Vision), forceVision = role == ModelRole.Vision)
    val configured = if (settings == null) adjusted.copy(capabilities = adjusted.capabilities.copy(
        compactionEveryRounds = COMPACTION_EVERY_ROUNDS,
    )) else adjusted.copy(capabilities = adjusted.capabilities.copy(
        contextTokens = settings.windowTokens ?: adjusted.capabilities.contextTokens,
        compactionTriggerTokens = settings.triggerTokens,
        compactionEveryRounds = COMPACTION_EVERY_ROUNDS,
    ))
    val effort = roleEffort?.takeIf { ReasoningOptions.of(configured, listed)?.levels?.contains(it) == true }
    val key = apiKey(raw.id)
    return modelFactory(configured, key, listed?.endpoint, ClientSetup(
        headers(p?.sessionHeader, session, p?.id), reasoningEffort = effort, thinkingTypes = listed?.thinkingTypes,
        readTimeoutSeconds = settings?.readTimeoutSeconds,
        serviceTier = p?.requestedServiceTier(raw.model, listed?.endpoint),
        promptCacheKey = session.id,
    )).metered(source, usage)
}

/**
 * Returns fallback models in the fallback chain order of the specified role.
 * Slots whose config is gone or that cannot be built are skipped; a shorter chain still works.
 */
fun ProviderStore.fallbackChain(
    role: ModelRole,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): List<ChatModel> {
    val models = ArrayList<ChatModel>()
    val choices = effectiveRoles(mainOverride, mainEffort, effortCap)
    val rolePrimaryId = choices.resolve(role)
    for (id in choices.fallbacks(role)) {
        if (id == rolePrimaryId) continue
        val m = modelForRoleConfig(role, id, session, choices.reasoningEffort(role)) ?: continue
        models += m
    }
    return models
}

/** Returns fallback models in the order of [RoleChoices.mainFallbacks]. */
fun ProviderStore.mainFallbackChain(
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
): List<ChatModel> = fallbackChain(ModelRole.Main, session, mainOverride, mainEffort)

/** Vision model fallback chain; SameAsMain excludes the main config itself based on this run's effective main model. */
fun ProviderStore.visionFallbackChain(
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
): List<ChatModel> = fallbackChain(ModelRole.Vision, session, mainOverride, mainEffort)

/** Light model fallback chain; SameAsMain excludes the main config itself based on this run's effective main model. */
fun ProviderStore.lightFallbackChain(
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
): List<ChatModel> = fallbackChain(ModelRole.Light, session, mainOverride, mainEffort)

fun ProviderStore.mainProviderId(mainOverride: ModelChoice? = null): String? =
    configFor(ModelRole.Main, effectiveRoles(mainOverride))?.providerId

internal fun ProviderStore.headers(
    sessionHeader: String?, session: ModelSession, providerId: String? = null,
): Map<String, String> {
    val defaults = ClientHeaders.of(userAgent, sessionHeader, session)
    val provider = providerId?.let(::provider) ?: return defaults
    val custom = ProviderHttpHeaders.templates(
        providerHeaders(provider.id), allowApiKey = provider.kind in ProviderConfig.Kind.withApiKey,
    )
    return if (custom.isEmpty()) defaults else ProviderRequestHeaders(provider.baseUrl, defaults, custom)
}

/** Keep templates intact until the request has selected one key from the pool. */
fun ProviderStore.clientHeaders(p: Provider): Map<String, String> = headers(p.sessionHeader, ModelSession.fresh(), p.id)

/** When the model specifies an endpoint of its own, pick the adapter by its protocol and use its address; otherwise use the config's API kind and address. In both cases the key is the provider's. */
/**
 *The first four protocols are requested to be the same. The upper limit of replies ([ClientSetup.maxOutputTokens], used for short replies for connection tests and active capabilities) is only for Messages (which is required in the first place))
 *and generateContent; are not given according to the adapter's own method ([OutputLimit]): the upper limit of the model's response is determined from the built-in model data ([ModelFacts.outputTokens],
 *(Check by service provider address) In the supplementary capabilities, four adapters and context reservations use it.。
 *The read timeout ([ClientSetup.readTimeoutSeconds]) is configured to derive the client (shared connection pool and proxy) according to it, and the slow local inference can be adjusted (#295);
 *If not configured, use the global default (120 seconds). Derivation only occurs once when building a model and does not affect other models.。
 *Each adapter is covered with [PageValues.rendering]: the value filled in the target on the applet page is stored as the original word with an invisible mark, and is packaged into untrusted data here before being sent to the service provider.。
 */
internal fun ProviderStore.buildModel(cfg: ProviderConfig, apiKey: String?, endpoint: ModelEndpoint?, setup: ClientSetup): ChatModel =
    PageValues.rendering(adapter(cfg, apiKey, endpoint, setup))

private fun ProviderStore.adapter(cfg: ProviderConfig, apiKey: String?, endpoint: ModelEndpoint?, setup: ClientSetup): ChatModel {
    val (kind, adapterBase) = adapterFor(cfg, endpoint)
    // For subscription sign-in use the provider's current address (it may have changed at sign-in); the config stores the one from when it was added.
    // OpenCode Go is the exception: each listed model names the base URL of its own protocol, which the listing already resolved.
    val baseUrl = if (cfg.kind == ProviderConfig.Kind.Xai) {
        provider(cfg.providerId)?.baseUrl?.takeIf { it.isNotBlank() } ?: adapterBase
    } else adapterBase
    // OpenCode Go spends an account sign-in: its token goes into whichever header the listed protocol uses, and a 401 asks for a refresh once.
    val account = if (cfg.kind == ProviderConfig.Kind.OpenCodeGo) accountTokensFor(cfg.providerId) else null
    val freshOnce = AtomicBoolean(false)
    val keySupplier: (suspend () -> String?)? = account?.let { tokens -> { tokens.get(freshOnce.getAndSet(false)) } }
    val onKeyRejected: ((String, Long?, Int) -> Unit)? = account?.let { { _, _, status -> if (status == 401) freshOnce.set(true) } }
    val requestKey = if (account != null) null else apiKey
    val defaultHttp = http
    val http = setup.readTimeoutSeconds
        ?.takeIf { it in MODEL_READ_TIMEOUT_SECONDS }
        ?.let { seconds -> defaultHttp.newBuilder().readTimeout(seconds.toLong(), TimeUnit.SECONDS).build() }
        ?: defaultHttp
    val pool = keyRotation(cfg.providerId)
    val caps = cfg.capabilities.let { c ->
        if (c.maxOutputTokens != null) c
        else c.copy(maxOutputTokens = provider(cfg.providerId)?.baseUrl?.let { ModelFacts.outputTokens(it, cfg.model) })
    }
    return when (kind) {
        ProviderConfig.Kind.OpenAiCompat ->
            OpenAiCompatModel(
                baseUrl, apiKey, cfg.model, caps, http, endpoint?.reasoningField, setup.headers,
                reasoningEffort = setup.reasoningEffort,
                keySupplier = pool?.nextKey,
                keyLedger = pool?.keyLedger,
                promptCacheKey = setup.promptCacheKey,
            )
        ProviderConfig.Kind.Anthropic -> AnthropicModel(
            baseUrl, apiKey.orEmpty(), cfg.model, caps, http,
            maxTokens = setup.maxOutputTokens,
            headers = setup.headers, reasoningEffort = setup.reasoningEffort, thinkingTypes = setup.thinkingTypes,
            keySupplier = pool?.nextKey,
            keyLedger = pool?.keyLedger,
        )
        ProviderConfig.Kind.Gemini ->
            GeminiModel(
                baseUrl, apiKey.orEmpty(), cfg.model, caps, http, setup.headers, setup.maxOutputTokens,
                reasoningEffort = setup.reasoningEffort,
                keySupplier = pool?.nextKey,
                keyLedger = pool?.keyLedger,
            )
        ProviderConfig.Kind.OpenAiResponses ->
            ResponsesModel(baseUrl, BearerToken.fixed(apiKey), cfg.model, caps, http, headers = setup.headers,
                reasoningEffort = setup.reasoningEffort, serviceTier = setup.serviceTier,
                keySupplier = pool?.nextKey,
                keyLedger = pool?.keyLedger, promptCacheKey = setup.promptCacheKey)
        ProviderConfig.Kind.ChatGpt ->
            ResponsesModel(baseUrl, tokensFor(cfg.providerId), cfg.model, caps, http, chatGptPlan = true, headers = setup.headers,
                reasoningEffort = setup.reasoningEffort, serviceTier = setup.serviceTier, promptCacheKey = setup.promptCacheKey)
        ProviderConfig.Kind.Xai ->
            ResponsesModel(baseUrl, accountTokensFor(cfg.providerId), cfg.model, caps, http, headers = setup.headers,
                reasoningEffort = setup.reasoningEffort, accountLogin = XAI_ACCOUNT, promptCacheKey = setup.promptCacheKey)
        // adapterFor already resolved OpenCode Go to one of the protocols above
        ProviderConfig.Kind.OpenCodeGo -> throw IllegalStateException("OpenCode Go must resolve to a protocol adapter")
    }
}
