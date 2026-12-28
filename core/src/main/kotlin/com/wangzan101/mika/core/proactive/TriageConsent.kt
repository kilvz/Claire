package com.wangzan101.mika.core.proactive

import com.wangzan101.mika.core.model.ChatModel

/** The provider and model triage will actually use (a lightweight model, not the main one); [providerName] is only for the UI to say which provider it is. */
data class TriageTarget(val providerId: String, val providerName: String, val model: String)

/**
 * Which kind of background model request this is. Reply lengths vary widely: triage and topic learning return a few short markers, while segmented, daily, weekly and monthly digests return
 * a dozen or so sentences of a hundred-plus characters each ([long]). This decides the reply length limit when building the model; one limit cannot serve them all.
 */
enum class ProactiveCall(val long: Boolean) {
    Triage(false), Learn(false), Notes(true), Day(true), Span(true),
}

/** A built model together with the provider and model it uses: both come from the same config read, and consent is checked against this [target] before a request is sent. */
class TargetedModel(val target: TriageTarget, val model: ChatModel)

/**
 * Which provider's which model this time: when notification reading is on, it's the one chosen on the model page (no extra asking). Recorded when the request is sent, checked when it returns,
 * if the model is switched or the toggle turned off midway, this result is discarded.
 */
data class TriageConsent(val providerId: String, val model: String) {
    /** Counts as valid if a model is available; not valid when there is no model. */
    fun covers(target: TriageTarget?): Boolean = target != null

    /** Whether what was recorded is exactly this provider's this model (when connection fails, record who failed; if changed, retry right away). */
    fun isFor(target: TriageTarget?): Boolean = target != null && target.providerId == providerId && target.model == model

    companion object {
        fun of(target: TriageTarget) = TriageConsent(target.providerId, target.model)
    }
}

/** Whether background model requests (triage and learning) can be sent right now. */
enum class TriageGate {
    Off,
    /** On, but no model configured. */
    NoModel,
    /** On, but not yet consented (turned on with no model configured; confirm on the page after configuring). */
    NeedsConsent,
    Ready;

    companion object {
        fun of(on: Boolean, consent: TriageConsent?, target: TriageTarget?): TriageGate = when {
            !on -> Off
            target == null -> NoModel
            consent?.covers(target) != true -> NeedsConsent
            else -> Ready
        }
    }
}
