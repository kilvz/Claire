package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.chat.ConversationTitler
import com.wangzan101.mika.core.assembly.DeskToolIndex
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.DeskPrompt
import com.wangzan101.mika.core.frontdesk.DeskToolSet
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.frontdesk.LlmBrain
import com.wangzan101.mika.core.model.ModelSession
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.settings.ModelChoice
import kotlinx.coroutines.withContext

/**
 * Creates a text front desk for conversation [conversationId] using the model currently in settings (the chat page and external entry points share the same one); null when no model is configured.
 * A new one is created for every turn (reply, report), so switching the model in settings takes effect on the next sentence.
 * [via] is which other AI the user is currently speaking through (external entry point); null when speaking in Claire.
 */
fun textDeskBrain(app: MikaApp, conversationId: String, mainOverride: ModelChoice?, via: String? = null): DeskBrain? {
    val session = ModelSession.of(conversationId)
    val model = deskModel(app, session, mainOverride, app.conversations.runReasoningEffort(conversationId)) ?: return null
    return LlmBrain(
        model,
        DeskPrompt.user(spoken = false, persona = deskPersona(app), toolIndex = DeskToolIndex.text, via = via),
        DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec),
        background = app.desks.background(conversationId),
        log = { MikaLog.w("MikaDesk", it) },
        // The "agreed but never started" check uses the light model; falls back to the front desk's own when unset
        judge = app.tasks.modelSnapshot(app, session, mainOverride).oneShotLight ?: model,
    )
}

/** New conversations taken by the front desk aren't titled by the task side; title once from the first sentence; light model first, main model as fallback, usage recorded on this conversation. */
suspend fun titleDeskConversation(app: MikaApp, conversationId: String, first: String) {
    val conversations = app.conversations
    withContext(conversations.meter(conversationId)) {
        ConversationTitler.ensure(conversations, conversationId, first, {
            val models = app.tasks.modelSnapshot(session = ModelSession.of(conversationId), context = app,
                mainOverride = conversations.settings(conversationId).main)
            listOfNotNull(models.oneShotLight, models.oneShotMain)
        }, language = AppLanguage.resolved(app).tag)
    }
}
