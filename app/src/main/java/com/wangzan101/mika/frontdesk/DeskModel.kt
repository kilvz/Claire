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
    /** 把每个用途最后的思考档位过一遍(AI 电话用 [phoneEffortCap]);自定模型、主模型、轻模型都生效。 */
    effortCap: ((String?) -> String?)? = null,
): ChatModel? {
    val selections = VoiceModelEnvironment.get(context).catalog.state.value.selections
    val store = ProviderStore.get(context)
    return resolveDeskModel(store, selections, session, mainOverride, mainEffort, effortCap)
}

/**
 * AI 电话的思考档位:对方在线上等着,一句回复想好几秒就冷场了。比 low 慢的档位(含没设档位、走服务商默认的)
 * 都按 low 请求,已经是 none / minimal / low 的不动;模型不认 low 时照旧不带档位。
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
    // 自定模型照旧按全局主模型的档位建(不跟对话自己选的档位);有档位上限时按上限压
    val ownEffort = store.effectiveRoles(effortCap = effortCap).reasoningEffort(ModelRole.Main)
    return when (selections.think) {
        ThinkModel.Own -> {
            // 旧目录的主选可能已经被删,和失效备援一样跳过。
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
