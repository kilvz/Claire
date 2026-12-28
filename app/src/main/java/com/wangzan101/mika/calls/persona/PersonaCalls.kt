package com.wangzan101.mika.calls.persona

import android.content.Context
import android.util.Log
import com.wangzan101.mika.BuildConfig
import com.wangzan101.mika.calls.CallScenes
import com.wangzan101.mika.calls.CallTaskBrief
import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.decision.DecisionPolicy
import com.wangzan101.mika.frontdesk.deskModel
import com.wangzan101.mika.frontdesk.phoneEffortCap
import com.wangzan101.mika.settings.DecisionSettings
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Wires the persona call's prepared lines to this phone's model. */
internal object PersonaCalls {
    /**
     * Planner for standard outbound calls with a task: lines are written by the call's thinking model (same tier as calls), line selection uses the decision service.
     * Null when the decision service isn't configured or the thinking model can't be built; the call improvises as usual.
     */
    fun planner(context: Context, cfg: CallPersonaConfig, brief: CallTaskBrief): CallPlanner? {
        val app = context.applicationContext
        val decision = runCatching { DecisionSettings.get(app).createModel() }.getOrNull() ?: return null
        val model = runCatching { deskModel(app, effortCap = phoneEffortCap) }.getOrNull() ?: return null
        return CallPlanner(
            cfg = cfg,
            task = PersonaPrompt.task(brief),
            commonAsks = brief.sceneKind?.let(CallScenes::commonAsksZh),
            chat = { system, user ->
                model.complete(system, listOf(Message(Role.User, listOf(Part.Text(user)), Author.User)), emptyList())
                    .parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
            },
            decide = { state, intro, options ->
                val choice = decision.choose(buildJsonObject { state.forEach { (k, v) -> put(k, v) } }, intro, options, null)
                choice.choice to choice.probability
            },
            threshold = DecisionPolicy.MIN_PROBABILITY,
            log = { if (BuildConfig.DEBUG) Log.d("MikaPersona", it) },
        )
    }
}
