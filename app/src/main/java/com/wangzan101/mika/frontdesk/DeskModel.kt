package com.wangzan101.mika.frontdesk

import android.content.Context
import com.wangzan101.mika.core.model.ChatModel
import com.wangzan101.mika.core.agent.RetryingChatModel
import com.wangzan101.mika.core.model.ModelRole
import com.wangzan101.mika.core.model.ModelSession
import com.wangzan101.mika.settings.ModelChoice
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.fallbackChain
import com.wangzan101.mika.settings.modelFor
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
): ChatModel? {
    val selections = VoiceModelEnvironment.get(context).catalog.state.value.selections
    val store = ProviderStore.get(context)
    return resolveDeskModel(store, selections, session, mainOverride, mainEffort)
}

internal fun resolveDeskModel(
    store: ProviderStore,
    selections: VoiceSelections,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
): ChatModel? {
    val models = resolveDeskModelList(store, selections, session, mainOverride, mainEffort)
    return if (models.isEmpty()) null else RetryingChatModel(models)
}

internal fun resolveDeskModelList(
    store: ProviderStore,
    selections: VoiceSelections,
    session: ModelSession = ModelSession.fresh(),
    mainOverride: ModelChoice? = null,
    mainEffort: String? = null,
): List<ChatModel> {
    val useChain = selections.thinkUseFallbackChain
    return when (selections.think) {
        ThinkModel.Own -> {
            val primaryId = selections.thinkOwnConfigId ?: return emptyList()
            val primary = store.modelForRoleConfig(ModelRole.Main, primaryId, session) ?: return emptyList()
            if (!useChain) return listOf(primary)
            val backups = selections.thinkOwnFallbacks
                .asSequence()
                .filter { it != primaryId }
                .distinct()
                .mapNotNull { store.modelForRoleConfig(ModelRole.Main, it, session) }
                .toList()
            listOf(primary) + backups
        }
        ThinkModel.Main -> {
            val primary = store.modelFor(ModelRole.Main, session, mainOverride, mainEffort) ?: return emptyList()
            if (!useChain) return listOf(primary)
            listOf(primary) + store.fallbackChain(ModelRole.Main, session, mainOverride, mainEffort).first
        }
        ThinkModel.Light -> {
            val light = store.modelFor(ModelRole.Light, session, mainOverride, mainEffort)
            if (light != null) {
                if (!useChain) return listOf(light)
                listOf(light) + store.fallbackChain(ModelRole.Light, session, mainOverride, mainEffort).first
            } else {
                val main = store.modelFor(ModelRole.Main, session, mainOverride, mainEffort) ?: return emptyList()
                if (!useChain) return listOf(main)
                listOf(main) + store.fallbackChain(ModelRole.Main, session, mainOverride, mainEffort).first
            }
        }
    }
}
