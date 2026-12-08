package com.wangzan101.mika.capsule

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.TransformOrigin
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.animationsOff
import kotlinx.coroutines.delay

// Capsule: the interface between card, voice panel and capsule body
/**In the card window: when it is expanded, it is a card. When it is collapsed, the window is first explicitly hidden and the content is then cleared. When the power button in the title bar is clicked, it is replaced by a confirmation of exit. When "Common Tasks" is clicked in the sector, it is the small list. When the item to be filled in first is clicked, it is filled in. box。
 * In non-standard files, the entire card is replaced by [Density.zoomed] density rendering: width, font, and spacing are scaled proportionally; the upper limit of height is still converted according to the real screen height (toDp in Provider).*/
@Composable
internal fun CapsuleController.CardOverlay() {
    val c = card ?: return
    MikaTheme(reduceMotion = animationsOff(context)) {
        val scale = last?.cardScale ?: CapsuleCardScale.DEFAULT
        CompositionLocalProvider(
            LocalDensity provides LocalDensity.current.zoomed(scale.factor),
            LocalCapsuleCardScale provides scale,
        ) {
            val height = if (cardHeight > 0) with(LocalDensity.current) { cardHeight.toDp() } else Dp.Unspecified
            OverlayMotion(open = !closing, origin = ::cardOrigin, onClosed = ::closed, onOpened = {
                cardOut = true
                // Coming from the fan-shaped entrance: the card comes out, and the capsule no longer needs to get out of the way (it already gets out of the way when the card is open)
                launching = false
                syncWindowVisibility()
            }) {
                val fill = savedFill
                if (quitConfirm) QuitCard(actions, height)
                else if (fill != null) {
                    FillCard(
                        fill, focusable = inputUi.open, onValue = { i, text -> savedFill = savedFill?.with(i, text) },
                        onFocus = ::openInput, onSend = ::sendFill, onClose = ::collapse, height = height,
                    )
                } else if (savedList) {
                    val tasks by (context.applicationContext as MikaApp).recommendedTasks.tasks.collectAsState()
                    SavedCard(
                        tasks, onPick = { task -> pinned?.let { pickSaved(task, it) } },
                        onManage = {
                            open(null)
                            collapse()
                        },
                        onClose = ::collapse, height = height,
                    )
                } else CapsuleCard(
                    c, preview, zoomed, actions, { elapsed(it) }, input = inputUi, thread = thread, height = height, onHandle = ::onHandle,
                    queuedCount = CapsuleCards.conversationOf(c)?.let { id ->
                        followUps.count { it.conversationId == id && !it.claimed && it.source == com.wangzan101.mika.task.QueuedSource.Explicit }
                    } ?: 0,
                    onQueued = { CapsuleCards.conversationOf(c)?.let(::open) },
                )
            }
        }
    }
}

/** Inside the panel window: the full-screen layer shown while holding to talk, anchored to the dot's current position; normally there is nothing. */
@Composable
internal fun CapsuleController.VoicePanelOverlay() {
    if (!talk.active) return
    val a = windowOn?.overlays()?.area()
    val top = placedY + room()
    val bottom = placedY + (window?.height ?: 0) - room()
    MikaTheme(reduceMotion = animationsOff(context)) {
        CapsuleVoicePanel(
            talk, top, bottom.coerceAtLeast(top), a?.insetTop ?: 0, a?.insetBottom ?: 0, tapSends = talkInto != null,
            onCancel = if (talkInto != null) ::cancelTalk else null,
        )
    }
}

/** In the window on the side: a pill, a capsule, or that strip; after the card comes out, it is empty when the fan is open (before it starts to be folded), and when the card is retracted, a pill pops out from the side at the same time. Display that sentence when the sentence is flashing on the capsule.*/
@Composable
internal fun CapsuleController.CapsuleOverlay() {
    val shown = view ?: return
    if (card != null && cardOut && !closing) return
    // The fan shape is open: one button is moved out of the way (the window is explicitly hidden at the same time), the fan shape pops out from the edge as soon as it starts to close, and the button retracts to it
    if (arcOpen && !arcClosing) return
    // Click on the fan to go to the entrance of the card. The card has not come out yet: then get out of the way (the window is explicitly hidden at the same time). If you don't come back first, you will be pushed away by the card.
    if (launching) return
    val n = note
    val v = if (n == null || shown.kind == CapsuleKind.HandedOver) shown
        else shown.copy(kind = n.kind, text = n.text, detail = null, count = 0, needCount = 0, pill = true, widthEpoch = -n.id)
    if (edgeHidden) {
        MikaTheme(reduceMotion = animationsOff(context)) {
            // The window is the size of the ball and moves off-screen while hidden, leaving only the 20dp half-circle against the actual edge:
            // keeping the window size fixed across states stops the system from running a window-scale transition (which pins the capsule to the edge for a moment before it tracks the finger)
            Box(
                Modifier.size(CapsuleController.BALL_DP.dp),
                contentAlignment = if (dock.side == DockSide.Right) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                CapsuleEdgeContent(dock.side, alpha) {
                    wake()
                    place()
                }
            }
        }
        return
    }
    val talking = talk.active && !talk.released
    MikaTheme(reduceMotion = animationsOff(context)) {
        // Play the tuck animation while collapsing and switch to the edge half-circle only when it ends ([finishTuck]); do not show the full ball again on the [tuckPending] frame either.
        // Pulling out of the half-circle jumps straight to the final state (instant)
        OverlayMotion(open = !tucking && !tuckPending, origin = { TransformOrigin(if (dock.side == DockSide.Right) 1f else 0f, 0.5f) },
            onClosed = { finishTuck() }, instant = revealInstant) {
            CapsuleContent(
                v,
                onTap = ::tapCapsule,
                onSendScreen = ::previewScreen,
                flash = flash,
                onStop = { v.runKey?.let { TaskService.cancel(context, it) } },
                onHandBack = { v.runKey?.let { TaskService.handBack(context, runKey = it) } },
                side = dock.side,
                tapLabel = CapsuleLauncher.tapLabel(v.kind, noteOpensMika = n?.opensMika == true),
                onSwapSide = if (v.kind == CapsuleKind.HandedOver) null else ::swapSide,
                alpha = alpha,
                holding = talking && talk.byTouch,
                onTalk = if (canTalk()) ::toggleTalk else null,
                talkLabel = tr(if (talking && !talk.byTouch) R.string.capsule_voice_send else R.string.capsule_voice_talk),
            )
        }
    }
}

/** Elapsed time, updated every second while shown; null when no elapsed time is displayed. */
@Composable
internal fun CapsuleController.elapsed(startedAt: Long?): String? {
    if (startedAt == null) return null
    val now by produceState(System.currentTimeMillis(), startedAt) {
        while (true) {
            value = System.currentTimeMillis()
            delay(1_000L - value % 1_000L)
        }
    }
    return ChatCopy.clock(now - startedAt)
}

internal fun CapsuleController.appLabel(pkg: String): String = appLabels.getOrPut(pkg) { ConfirmationNotifier.appLabel(context, pkg) }

internal fun CapsuleController.reasonLabel(reason: String): String? = when (reason) {
    "captcha" -> R.string.takeover_reason_captcha
    "login" -> R.string.takeover_reason_login
    "access_blocked" -> R.string.takeover_reason_access_blocked
    "payment" -> R.string.takeover_reason_payment
    // 'Needs your decision' would repeat after 'Needs you: ', so use the text written by the model
    else -> null
}?.let(context::getString)
