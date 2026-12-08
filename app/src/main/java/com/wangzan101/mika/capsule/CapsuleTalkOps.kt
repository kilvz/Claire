package com.wangzan101.mika.capsule

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.voice.ui.VoiceCopy
import com.wangzan101.mika.voice.HoldToTalk
import com.wangzan101.mika.voice.SpeechChoice
import com.wangzan101.mika.voice.SpeechFailure
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.wangzan101.mika.capsule.CapsuleController.Companion.NOTE_SENT_MS
import com.wangzan101.mika.capsule.CapsuleController.Companion.NOTE_SHORT_MS
import com.wangzan101.mika.capsule.CapsuleController.Companion.NOTE_LONG_MS

// Capsule: hold-to-talk, the speech result, and the note strip
/** Whether talking on the capsule is possible right now: there is a panel window, it is not the 'you handle it' bar, and voice input is not set to off. */
internal fun CapsuleController.canTalk(): Boolean = panelWindow != null && !isBar() && !edgeHidden &&
    (context.applicationContext as MikaApp).speech.choice.value != SpeechChoice.Off

/** The fan-shaped "talk" is listening: there is no finger pressing, and there is a "cancel" ([cancelTalk]) that can be clicked on the panel.*/
internal fun CapsuleController.talkCancellable(): Boolean = talk.active && !talk.byTouch && !talk.released && talkInto != null

/** Click "Cancel" on the fan-shaped "Speak" panel: this paragraph is discarded, not sent, and the card is not expanded (same as long-pressing to speak and dragging until Cancel is released).*/
internal fun CapsuleController.cancelTalk() {
    if (!talkCancellable()) return
    talk.finish(CapsuleVoice.Drop.Cancel)
    talkIdle?.cancel()
    talkIdle = null
    talkInto = null
}

/** "Speaking" in screen reading: start when you are not speaking (no fingers, you can only speak), and speak when you are speaking.*/
internal fun CapsuleController.toggleTalk() {
    if (talk.active && !talk.byTouch && !talk.released) talk.finish(CapsuleVoice.Drop.Send)
    else beginTalk(byTouch = false)
}

/**
 * Start talking. Talk about the card that will be expanded by pressing [expand] (on the idle icon, first read the most recent conversation, then read the sentence at the top of the panel and then change);
 *When the fan "talks" to [into], it is the chat card (it is a new conversation when there is a task in progress), record it in [talkInto], and send it to it。
 * There is no recording permission (the capsule cannot pop up the permission box), and voice input will not be recorded when it is not available. Say something on the capsule and click to open Mik.a。
 */
internal fun CapsuleController.beginTalk(byTouch: Boolean, into: CardView.Chat? = null) {
    val v = view ?: return
    // Pressing again is allowed while the previous segment is still transcribing after release: talk.begin discards the old one
    if (capturing || (talk.active && !talk.released) || !canTalk()) return
    wake()
    clearNote()
    val loading = if (into == null && (v.kind == CapsuleKind.Idle || v.kind == CapsuleKind.Notice)) scope.async { loadIdle() } else null
    when (val b = talk.begin(CapsuleVoice.title(into ?: CapsuleCards.of(model.cardRuns(), follow, idle)), byTouch)) {
        CapsuleTalk.Begin.Started -> {
            // Remember each paragraph again: press and hold to speak, and the "speaking" of screen reading does not contain [into], and will not continue the fan-shaped "speaking" goal of the previous paragraph.
            talkInto = into
            talkIdle?.cancel()
            talkIdle = loading
            loading?.let {
                scope.launch {
                    val chat = it.await()
                    if (talk.active && talkIdle === it) talk.title = CapsuleVoice.title(CapsuleCards.of(model.cardRuns(), follow, chat))
                }
            }
        }
        CapsuleTalk.Begin.NoPermission -> {
            loading?.cancel()
            showNote(tr(R.string.capsule_voice_need_mic), CapsuleKind.Failed, opensMika = true, NOTE_LONG_MS)
        }
        is CapsuleTalk.Begin.Unavailable -> {
            loading?.cancel()
            showNote(tr(R.string.capsule_voice_not_ready), CapsuleKind.Failed, opensMika = true, NOTE_LONG_MS)
        }
    }
}

/** Finished talking: send or open the card according to where the finger was released; when nothing was heard or an error occurred, show a note on the capsule (same wording as the input bar). */
internal fun CapsuleController.spoken(drop: CapsuleVoice.Drop, state: HoldToTalk.State) {
    val idleJob = talkIdle
    talkIdle = null
    val into = talkInto
    talkInto = null
    when (state) {
        is HoldToTalk.State.Done -> scope.launch {
            idleJob?.let { idle = it.await() }
            if (drop == CapsuleVoice.Drop.Edit) editSpoken(state.text, into) else sendSpoken(state.text, into)
        }
        is HoldToTalk.State.Problem -> {
            idleJob?.cancel()
            when (val why = state.why) {
                null -> showNote(VoiceCopy.NO_MATCH, CapsuleKind.Failed, opensMika = false, NOTE_SHORT_MS)
                SpeechFailure.NoPermission -> showNote(tr(R.string.capsule_voice_need_mic), CapsuleKind.Failed, opensMika = true, NOTE_LONG_MS)
                // The missing permission is on the recognition service: that cannot be explained on the capsule, so bring it into Claire (where hold-to-talk explains it and offers a button to its settings page)
                is SpeechFailure.ServiceNoPermission ->
                    showNote(tr(R.string.capsule_voice_service_need_mic), CapsuleKind.Failed, opensMika = true, NOTE_LONG_MS)
                is SpeechFailure.Unavailable -> showNote(tr(R.string.capsule_voice_not_ready), CapsuleKind.Failed, opensMika = true, NOTE_LONG_MS)
                else -> showNote(VoiceCopy.failure(why), CapsuleKind.Failed, opensMika = false, NOTE_LONG_MS)
            }
        }
        else -> idleJob?.cancel()
    }
}

/**
 * Release and send directly: send [expand] to the dialogue in the card that will be expanded (the same set as the send screen), and the capsule will flash "Interrupted/Answered/Sent:...」。
 * If the card does not have an input box (requiring your acceptance and approval), do not send it. Expand the card and put the words into the input box first. Send it to [into] (fan-shaped "speaking") when given, no more picking.
 */
internal fun CapsuleController.sendSpoken(text: String, into: CardView.Chat? = null) {
    val target = into ?: CapsuleCards.of(model.cardRuns(), follow, idle)
    val kind = target?.let(CapsuleCards::input)?.kind
    if (target == null || kind == null) {
        open()
        inputUi = inputUi.withSpoken(text)
        refresh()
        return
    }
    submit(target, kind, text, CapsuleCards.conversationOf(target), inputUi.followUpMode)
    showNote(CapsuleVoice.sent(kind, text), CapsuleKind.Done, opensMika = false, NOTE_SENT_MS)
    refresh()
}

/** Drag to "Change" and release: Expand the card (the card [into] was given when given), the words will appear in the input box, the keyboard will pop up, and you will send it after you have made the changes.*/
internal fun CapsuleController.editSpoken(text: String, into: CardView.Chat? = null) {
    if (into != null) pinned = into
    open()
    inputUi = inputUi.withSpoken(text)
    refresh()
    if (card?.let(CapsuleCards::input) != null) openInput()
}

internal fun CapsuleController.showNote(text: String, kind: CapsuleKind, opensMika: Boolean, ms: Long) {
    note = CapsuleNote(text, kind, opensMika, ++noteCount)
    wake()
    noteJob?.cancel()
    noteJob = scope.launch {
        delay(ms)
        note = null
        fade()
    }
}

internal fun CapsuleController.clearNote() {
    noteJob?.cancel()
    note = null
}
