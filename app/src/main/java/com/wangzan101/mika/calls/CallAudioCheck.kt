package com.wangzan101.mika.calls

import com.wangzan101.mika.core.workspace.runCatchingLogged

/**
 * Whether both sides' audio is fine is no longer something the user must test and tick first: ask once after the first AI-handled call ends (only once per install,
 * recorded in [CallSettings.claimAudioCheck]); answering "not working" turns off auto-answer and adds a "phone call audio" step to the checklist.
 */
internal fun CallRuntime.askAudioCheckOnce(callId: String) {
    if (settings.claimAudioCheck()) notifications.audioCheck(callId)
}

/** The answer from the notification: "not working" turns off auto-answer (background standby stops along with the setting), "working" just dismisses the notification. */
fun CallRuntime.answerAudioCheck(ok: Boolean) {
    if (!ok) runCatchingLogged("call settings write") { synchronized(settings) { settings.save(settings.state.value.copy(autoAnswer = false, audioCheckFailed = true)) } }
    notifications.audioCheckAnswered(turnedOff = !ok)
}
