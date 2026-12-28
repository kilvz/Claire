package com.wangzan101.mika.frontdesk

import android.content.Context
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.agent.RetryingChatModel
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.ModelSession
import com.wangzan101.mika.settings.ModelChoice
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.effectiveRoles
import com.wangzan101.mika.settings.fallbackChain
import com.wangzan101.mika.settings.primaryModelFor
import com.wangzan101.mika.settings.modelForRoleConfig
import com.wangzan101.mika.voice.model.ThinkModel
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import com.wangzan101.mika.voice.model.VoiceSelections

/**
 *Thinking model used in front-end (chat and call): Press the custom/light/main model selected in "Call mode" and its backup chain structure。
 * If the light model is selected but not matched, return to the main model (and press the switch to bring up the main model backup chain). Returns nul when the main model is not configured or the custom model is not configured.l。
 *Always include one layer [RetryingChatModel]: If a temporary failure occurs, try again on the same model first, and then switch to backup. The same set of rules as the main task cycle; only one model will be retried.。
 */
fun deskModel(
    context: Context,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    /** Runs each role's final reasoning effort through a cap (AI phone uses [phoneEffortCap]); applies to custom models, main model and light model. */
    effortCap: ((String?) -> String?)? = null,
): ChatModel? {
    val selections = VoiceModelEnvironment.get(context).catalog.state.value.selections
    val store = ProviderStore.get(context)
    return resolveDeskModel(store, selections, session, mainOverride, mainEffort, effortCap)
}

/**
 * Reasoning effort for AI phone calls: the other party is waiting on the line, and a reply that takes several seconds goes cold. Efforts slower than low (including unset, provider default)
 * are all requested as low; none / minimal / low are left alone; if the model doesn't accept low, no effort is sent as before.
 */
val phoneEffortCap: (String?) -> String? = { effort -> if (effort in FAST_EFFORTS) effort else "low" }

private val FAST_EFFORTS = setOf("none", "minimal", "low")

internal fun resolveDeskModel(
    store: ProviderStore,
    selections: VoiceSelections,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): ChatModel? {
    val models = resolveDeskModelList(store, selections, session, mainOverride, mainEffort, effortCap)
    return if (models.isEmpty()) null else RetryingChatModel(models)
}

internal fun resolveDeskModelList(
    store: ProviderStore,
    selections: VoiceSelections,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
    effortCap: ((String?) -> String?)? = null,
): List<ChatModel> {
    val useChain = selections.thinkUseFallbackChain
    // Custom models are still built with the global main model's effort (not the conversation's own choice); capped when an effort cap is set
    val ownEffort = store.effectiveRoles(effortCap = effortCap).reasoningEffort(ModelRole.Main)
    return when (selections.think) {
        ThinkModel.Own -> {
            // The old catalog's primary may have been deleted; skip it like invalid fallbacks.
            val backups = if (useChain) selections.thinkOwnFallbacks else emptyList()
            val ids = listOfNotNull(selections.thinkOwnConfigId) + backups
            ids.distinct().mapNotNull { store.modelForRoleConfig(ModelRole.Main, it, session, ownEffort) }
        }
        ThinkModel.Main -> {
            val primary = store.primaryModelFor(ModelRole.Main, session, mainOverride, mainEffort, effortCap) ?: return emptyList()
            if (!useChain) return listOf(primary)
            listOf(primary) + store.fallbackChain(ModelRole.Main, session, mainOverride, mainEffort, effortCap)
        }
        ThinkModel.Light -> {
            val light = store.primaryModelFor(ModelRole.Light, session, mainOverride, mainEffort, effortCap)
            if (light != null) {
                if (!useChain) return listOf(light)
                listOf(light) + store.fallbackChain(ModelRole.Light, session, mainOverride, mainEffort, effortCap)
            } else {
                val main = store.primaryModelFor(ModelRole.Main, session, mainOverride, mainEffort, effortCap) ?: return emptyList()
                if (!useChain) return listOf(main)
                listOf(main) + store.fallbackChain(ModelRole.Main, session, mainOverride, mainEffort, effortCap)
            }
        }
    }
}
