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
 * 这一次发给哪一家的哪个模型:读取通知开着时就是模型页里选好的那个(不另外问)。请求发出时记下,回来时对一下,
 * 中途换了模型或关了开关,这次的结果不用。
 */
data class TriageConsent(val providerId: String, val model: String) {
    /** 有模型可用就算数;没有模型时不算。 */
    fun covers(target: TriageTarget?): Boolean = target != null

    /** 记下的是不是正好这一家的这个模型(连不上时记下是谁连不上,换了就马上再试)。 */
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
    /** 开着,但还没同意过(没配模型时打开的,配好之后在页面上确认)。 */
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
