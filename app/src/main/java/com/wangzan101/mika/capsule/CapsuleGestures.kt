package com.wangzan101.mika.capsule

import com.wangzan101.mika.diag.MikaLog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import com.wangzan101.mika.task.TaskRun
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.ui.theme.animationsOff
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.wangzan101.mika.capsule.CapsuleController.Companion.TAG

// Capsule: click, expand, collapse and card actions
/**
 * Click on a pill or capsule (real touch is the same as screen reading, not double-click): when a sentence is flashing, only process that sentence (it says you want to open Claire, open it, otherwise close it));
 *Start "speaking" from the fan shape and speak immediately while still listening; close the fan shape when it is open; expand the fan shape immediately when you can make a fan shape; if there is an emergency and the app has been handed over to you, just expand the card as usual。
 */
internal fun CapsuleController.tapCapsule() {
    val n = note
    clearNote()
    if (n != null) {
        if (n.opensMika) open(null)
        return
    }
    // Taking a screenshot; I clicked on the fan to go to the entrance of the card, but the card has not come out yet (the capsule is left open, and I can only click on it to read the screen): this does not count.
    if (capturing || launching) return
    val v = view ?: return
    // There is no kind of talking without finger pressing (fan-shaped "talking", screen-reading "talking"): clicking the capsule means "sending", and does not wait for it to finish listening.
    if (talk.active && !talk.byTouch && !talk.released) {
        toggleTalk()
        return
    }
    when {
        // Defensive: When the fan-shaped window is open, the window of the frame is hidden, and the fan-shaped window covers its area (see [ArcFrame.cover]), and the real touch point cannot be here;
        // The other way (reading the screen) will still close it when you reach this point. When it is being folded, one has returned. Click it to re-expand it.
        arcOpen && !arcClosing -> closeArc()
        CapsuleLauncher.opensArc(v.kind) -> openArc()
        else -> expand()
    }
}

/**
 *Expand the card (the idle icon is an idle card). Each time it is expanded, the idle card is reread according to which conversation the user is in at the moment, without taking the last one.。
 * If the disk needs to be read first before being expanded (reminder, idle), the [Job] will be returned. When the job is completed, the card will have been expanded; if it is expanded immediately, nul will be returned.l。
 */
internal fun CapsuleController.expand(): Job? {
    val v = view ?: return null
    // What is expanded is the one that should be seen at the moment (progress, results, urgent matters), not the one designated last time at the fan-shaped entrance.
    pinned = null
    savedList = false
    savedFill = null
    // It is worth reminding: when you click on it, write the selected notifications into today's reminder conversation (a message from Claire, do not adjust the model), and that conversation becomes the current conversation;
    // Expand the card again just like when you are free, and the next card will be it. Even if it is not written (an error occurred), it will be unfolded as usual. Send screen, press and hold to talk the same as when idle
    if (v.kind == CapsuleKind.Notice) {
        return scope.launch {
            com.wangzan101.mika.proactive.NoticeHintList.openTalk(context)
            idle = loadIdle()
            open()
            refresh()
        }
    }
    if (v.kind == CapsuleKind.Idle) return openIdle()
    open()
    refresh()
    scope.launch {
        val fresh = loadIdle()
        if (fresh != idle) {
            idle = fresh
            refresh()
        }
    }
    return null
}

/**
 *Expand the card: first note the position of the one at the moment, and the card will grow from there. The fan shape and the card are not open at the same time: close the fan shape directly when it is still there (including being folded).,
 *Without closing the activation effect, the 180ms fan-shaped window presses on the card and swallows the point at the overlap.。
 */
internal fun CapsuleController.open() {
    if (arcOpen) closeArc(instant = true)
    if (!expanded) anchorY = placedY + (window?.height ?: 0) / 2
    expanded = true
    closing = false
    syncWindowVisibility()
}

/** Return to the conversation in Claire (the same entry point as tapping a notification). */
internal fun CapsuleController.open(conversationId: String?) {
    runCatching { context.startActivity(TaskService.openAppIntent(context, conversationId)) }
        .onFailure { MikaLog.w(TAG, "could not open Claire from capsule", it) }
}

/** Open Claire's "Teach Claire"; [hint] is to bring the past target (the word that is not issued in the card input box), and it will not be brought when there is no.*/
internal fun CapsuleController.openTeach(hint: String? = null) {
    val intent = TaskService.openAppIntent(context).putExtra(com.wangzan101.mika.ui.MainActivity.EXTRA_OPEN_TEACH, true)
    if (hint != null) intent.putExtra(com.wangzan101.mika.ui.MainActivity.EXTRA_TEACH_GOAL, hint)
    runCatching { context.startActivity(intent) }.onFailure { MikaLog.w(TAG, "could not open teaching from capsule", it) }
}

/** Click outside the window: first close the enlarged screen, and then close the card; the normally displayed one closes the border (the same path as when it is idle).*/
internal fun CapsuleController.outside() {
    val v = view
    when {
        zoomed -> zoom(false)
        expanded -> collapse()
        v != null && CapsuleEdge.shouldTuckOnOutside(
            hideAtEdge = last?.hideAtEdge == true,
            edgeHidden = edgeHidden,
            kind = v.kind,
            pill = v.pill,
            needs = v.needCount,
            expanded = expanded,
            arcOpen = arcOpen,
            dragging = dragging,
            talking = talk.active,
            note = note != null,
        ) -> tuckAtEdge()
    }
}

/**
 *Fold the normally displayed welt: take the same path as when idle, first clear the last active time and then [fade] start.,
 *After playing, use [finishTuck] to move the window and [commitTuck] to change the semicircle; no other changes will be made.draw。
 */
internal fun CapsuleController.tuckAtEdge() {
    lastActive = 0L
    fade()
}

internal fun CapsuleController.freshChat(fresh: Boolean) {
    idle = idle?.copy(fresh = fresh)
    // The one designated by the fan-shaped entrance (which continues the user's conversation at the moment) can also be changed to a new conversation and then back again.
    pinned = pinned?.copy(fresh = fresh)
    refresh()
}

/** Collapse the card: the input row collapses immediately (focus goes back to the app below), and the card actually collapses only once it has shrunk back to the dot's position ([closed]); with animations off, collapse immediately. */
internal fun CapsuleController.collapse() {
    if (capturing || !expanded) return
    closeInput()
    if (closing) return
    if (animationsOff(context) || card == null) {
        resetCard()
        refresh()
        return
    }
    closing = true
    syncWindowVisibility()
}

internal fun CapsuleController.closed() {
    if (!closing) return
    resetCard()
    refresh()
}

/** Origin of the card's scale animation: the side the dot is docked to, at the height where the dot's center sits on the card (clamped to the top or bottom edge when outside the card). */
internal fun CapsuleController.cardOrigin(size: Size): TransformOrigin {
    val y = if (size.height > 0f) ((anchorY - cardTop) / size.height).coerceIn(0f, 1f) else 0f
    return TransformOrigin(if (dock.side == DockSide.Right) 1f else 0f, y)
}

internal fun CapsuleController.runFor(key: String): TaskRun? = tasks.runs.value.firstOrNull { it.key == key }
