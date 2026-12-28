package com.wangzan101.mika.capsule

import android.view.Gravity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.miniapp.MiniAppActivity
import com.wangzan101.mika.miniapp.MiniApps
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.cap.phone.a11y.OverlayPlacement
import com.wangzan101.mika.capsule.CapsuleController.Companion.BALL_DP
import com.wangzan101.mika.capsule.CapsuleController.Companion.EDGE_MARGIN_DP
import com.wangzan101.mika.capsule.CapsuleController.Companion.NOTE_SENT_MS
import com.wangzan101.mika.ui.theme.animationsOff
import kotlin.math.ceil
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Capsule: opening, closing and swinging windows of the fan-shaped entrance

/**
 *Where to place the buttons in the sector-shaped window (pixels): [spots] is the center of each button, x is the distance from the **outside** of the window (the side where the capsule stops; the right side of the stop is the right side of the window)away,
 *y is the distance from the top of the window; [from] is the center of the capsule (the same measurement method), from where the expansion animation grows. [reach] is the maximum number of windows width:
 *The label stretches toward the screen, and is cut off when it cannot be placed, so that it does not exit the screen. [cover] is the minimum width and height of the window (the same measurement method): the piece left after the capsule is removed is also in the window,
 *Then click on the capsule and the fan will catch it and put it away so that it will not be leaked to the app below. The window itself is placed according to [placement]: the outer side is fixed, and the window is as long as the width of the label is measured inward. width。
 */
internal data class ArcFrame(
    val side: DockSide,
    val spots: List<ArcSpot>,
    val from: ArcSpot,
    val reach: Int,
    val cover: ArcSpot,
    val placement: OverlayPlacement,
) {
    companion object {
        /**
   * Replace the screen coordinates [screen] given by [ArcLayout.spots] with those in the window: [keep] outside the window, the outermost part from the top, and the topmost button or capsule, leaving [pad] (shaded edge) for each)。
   * The center of the capsule is at ([cx], [cy]), [keep] is the space occupied by the window before it opens (screen coordinates); [half] is the button half diameter;
         * The label extends up to the abscissa coordinate of the screen [inner] (the line on the left when stopping on the right, the line on the right when stopping on the left); [screenWidth] is the width of the screen (the window moves according to the distance from the right when stopping on the right).
         */
        fun of(
            screen: List<ArcSpot>, side: DockSide, cx: Int, cy: Int, screenWidth: Int, inner: Int, half: Int, pad: Int, keep: IntRect,
        ): ArcFrame? {
            if (screen.isEmpty()) return null
            val top = minOf(screen.minOf { it.y } - half, keep.top) - pad
            val bottom = keep.bottom - top
            return if (side == DockSide.Right) {
                val outer = maxOf(screen.maxOf { it.x } + half, keep.right) + pad
                ArcFrame(
                    side, screen.map { ArcSpot(outer - it.x, it.y - top) }, ArcSpot(outer - cx, cy - top),
                    reach = outer - inner, cover = ArcSpot(outer - keep.left, bottom),
                    placement = OverlayPlacement(Gravity.TOP or Gravity.RIGHT, screenWidth - outer, top),
                )
            } else {
                val outer = minOf(screen.minOf { it.x } - half, keep.left) - pad
                ArcFrame(
                    side, screen.map { ArcSpot(it.x - outer, it.y - top) }, ArcSpot(cx - outer, cy - top),
                    reach = inner - outer, cover = ArcSpot(keep.right - outer, bottom),
                    placement = OverlayPlacement(Gravity.TOP or Gravity.LEFT, outer, top),
                )
            }
        }
    }
}

/**
 *Click the capsule to expand the fan shape: press the button as the capsule looks at the moment (use the title of the thing the capsule is talking about at the moment for the status entry), arrange the window along the side where the capsule stops, and then display it.;
 *The capsule gets out of the way at the same time, the area it occupies is recorded ([arcFoot]), and the fan-shaped window covers it. When you can't place it (it hasn't been typed out yet, and the service has just been disconnected), you can still unfold the card and it won't fall down.empty。
 *Expand the closing animation before it is finished ([arcClosing]): no need to re-assemble, the button will grow back from the current size。
 *The fan and the card are not open at the same time: the card is not expanded when it is open (the actual touch point is not here, and the reading of the screen does not count); when the card is retracting, click the capsule, the card is directly retracted and then the fan is expanded.。
 */
internal fun CapsuleController.openArc() {
    if (view == null) return
    if (expanded) {
        if (!closing) return
        resetCard()
        refresh()
        if (view == null) return
    }
    if (arcOpen && arcClosing) {
        arcClosing = false
        syncWindowVisibility()
        wake()
        return
    }
    arcFoot = window?.let { IntSize(it.width, it.height) }?.takeIf { it.width > 0 && it.height > 0 }
    if (!layoutArc()) {
        expand()
        return
    }
    arcOpen = true
    arcClosing = false
    wake()
    syncWindowVisibility()
    // The pinned small application may have been renamed or deleted: re-read it in the background. After reading the sector and it is still open, press New to re-spell it.
    refreshMiniApps()
}

/**
 *Collapse the fan shape (click outside, click on a blank space, then click on the capsule, and select an entrance): the capsule will come back immediately, the button will retract into the capsule, and the window will be explicitly hidden and the inside will be cleared after placing it ([arcClosed]).。
 *[instant] Or put it away directly when the animation is turned off: used when it becomes an emergency (the capsule must come out immediately as an emergency) or when the screen is rotated (the original position is no longer correct). Nothing when not on。
 */
internal fun CapsuleController.closeArc(instant: Boolean = false) {
    if (!arcOpen) return
    if (instant || animationsOff(context)) {
        arcClosing = true
        arcClosed()
        return
    }
    if (arcClosing) return
    arcClosing = true
    syncWindowVisibility()
    wake()
}

/** The fan-shaped retracting animation is finished (or retracted directly): the window is hidden, the inside is emptied, and the capsule comes back. Do nothing when it is not folded (half-way unfolded).*/
internal fun CapsuleController.arcClosed() {
    if (!arcOpen || !arcClosing) return
    arcOpen = false
    arcClosing = false
    arcFoot = null
    syncWindowVisibility()
    wake()
}

/**
 * Press the button of the current capsule to reassemble the sector, and reset the window (when it is open, the state changes when it is open, see [render]): the center of the capsule is calculated according to the position where it stops (the same set as [place] to place one),
 *Press the capsule sides up or down to move the visible of the range (getting out of the way of the status bar, bottom gesture bar, and input method). The piece occupied by the capsule before it is opened ([arcFoot], if you don’t remember it, it will be counted as one) is also covered in the window.。
 * Returns false if it cannot be placede。
 */
internal fun CapsuleController.layoutArc(): Boolean {
    val v = view ?: return false
    val w = arcWindow ?: return false
    val screen = windowOn?.overlays()?.area() ?: return false
    val a = area() ?: return false
    val items = CapsuleLauncher.items(
        v, statusTitle(v), flags.capsuleSlots(), savedTasks(), canTalk = canTalk(), miniApps = miniAppNames, unseen = model.unseen(),
    )
    val room = room()
    val density = context.resources.displayMetrics.density
    val side = dock.side
    // The window of a capsule is even with the shadow edge [BALL_DP]. It is square, and the visible capsule is in the center; when expanded into a capsule, the icon is still attached to the docked edge, and the center remains unchanged.
    val ball = dp(BALL_DP) / 2
    val cx = if (side == DockSide.Right) a.right - ball else a.left + ball
    val cy = placedY + ball
    // There is a.right on the outside of the capsule window (a.left when parked on the left), and placedY on the top
    val foot = arcFoot ?: IntSize(dp(BALL_DP), dp(BALL_DP))
    val keep = if (side == DockSide.Right) IntRect(a.right - foot.width, placedY, a.right, placedY + foot.height)
        else IntRect(a.left, placedY, a.left + foot.width, placedY + foot.height)
    // The system gesture area should also be opened at the bottom: the hidden button at the bottom should not be placed in the area where it slides back to the desktop (clicking it will easily return to the desktop)
    val bottom = minOf(a.bottom - room, screen.height - screen.gestureBottom)
    val spots = ArcLayout.spots(items.size, side, cx, cy, top = a.top + room, bottom = bottom, density = density)
    val margin = dp(EDGE_MARGIN_DP)
    val inner = if (side == DockSide.Right) screen.insetLeft + margin else screen.width - screen.insetRight - margin
    val half = ceil(ArcLayout.BUTTON_DP * density / 2).toInt()
    val frame = ArcFrame.of(spots, side, cx, cy, screen.width, inner, half, room, keep) ?: return false
    arcItems = items
    arcFrame = frame
    w.place(frame.placement)
    return true
}

/** The title of the status entry: the target of the thing that the capsule is talking about at the moment (press [CapsuleView.Shown.runKey]), pressed into a line; if there is no such thing, it is null.*/
internal fun CapsuleController.statusTitle(v: CapsuleView.Shown): String? {
    val goal = statusRun(v)?.run?.goal ?: return null
    return CapsuleLauncher.oneLineTitle(goal)
}

/** The thing that the status entry says: the thing that the capsule says at the moment (press [CapsuleView.Shown.runKey] to match); if not, it is null.*/
private fun CapsuleController.statusRun(v: CapsuleView.Shown): CardRun? {
    val key = v.runKey ?: return null
    return model.cardRuns().firstOrNull { it.run.key == key }
}

/**
 *Common tasks (same as the dialog page): read it once before reading it. If the file is not yet available, use the built-in example to initialize it like the dialog page. The process has just been pulled up and Claire has not been opened yet.,
 *You can also get the list of frequently used tasks by switching into the fixed four-frame bar. Return directly after reading return。
 */
internal fun CapsuleController.savedTasks(): List<RecommendedTask> {
    val app = context.applicationContext as MikaApp
    val store = app.recommendedTasks
    store.ensureLoaded(seed = { ChatCopy.recommendationSeeds() }, retired = { ChatCopy.retiredRecommendationSeeds(app) })
    return store.tasks.value
}

/**
 *Fixed four spaces to send to which dialogue ([CapsuleLauncher.target]): When there is a task in progress, it is a new dialogue, you don’t have to wait for the disk to be loaded, click it immediately;
 * Otherwise, the idle card is reread first according to which conversation the user is in at the moment. When reading the disk, the capsule was gone and it became an emergency ([CapsuleLauncher.keepsLaunch]): This time it is not counted and it is null。
 */
internal suspend fun CapsuleController.launchTarget(): CardView.Chat? {
    CapsuleLauncher.busyTarget(model.cardRuns())?.let { return it }
    val chat = loadIdle()
    idle = chat
    if (!CapsuleLauncher.keepsLaunch(view?.kind)) return null
    return CapsuleLauncher.target(model.cardRuns(), chat)
}

/**
 *Click on an entrance in the fan shape: first collapse the fan shape (the clicks will not count when the animation effect is closed), and then go to the place where the entrance should go. Fixed four spaces are sent to the pair selected by [launchTarget] words:
 *Open a new conversation when a task is in progress. Do not interrupt or interrupt that matter. That matter will only be entered from the status.。
 *If you go to the card (status entry, question screen, typing, new conversation, frequently used tasks, the one that needs to be filled in first), just close it without releasing the animation: close the 180ms fan-shaped window and still press it on the card.,
 * The click on the overlap will be swallowed; the fan shape must be no longer on the screen before taking a screenshot. From the moment you click on these items until the card comes out, the capsule keeps getting out of the way ([launchCard])。
 *Those that go elsewhere (talking, direct messages, voice calls, teaching Claire, opening Claire, hiding) can be opened and closed as usual. Effect。
 */
internal fun CapsuleController.onArcItem(item: ArcItem) {
    if (!arcOpen || arcClosing) return
    val slot = (item as? ArcItem.Slot)?.slot
    // Switch to the frequently used task with fixed four grids; if you delete the task after pressing the button, you can only close it after clicking it.
    val saved = slot?.takeIf { it.entry == LaunchEntry.Saved }?.let { s -> savedTasks().firstOrNull { it.id == s.taskId } }
    val toCard = when (slot?.entry) {
        null -> item is ArcItem.Status || item is ArcItem.Result
        LaunchEntry.AskScreen, LaunchEntry.Type, LaunchEntry.NewChat, LaunchEntry.Favorites -> true
        LaunchEntry.Saved -> saved != null && CapsuleLauncher.savedAction(saved) == SavedAction.Fill
        LaunchEntry.Talk, LaunchEntry.VoiceCall, LaunchEntry.Teach, LaunchEntry.OpenMika, LaunchEntry.MiniApp -> false
    }
    // Stand up first and launch: As soon as the fan-shaped capsule is put away, it will come back. This time it has to get out of the way.
    if (toCard) launching = true
    closeArc(instant = toCard)
    when (item) {
        // Status entrance: It is the card that will be expanded when clicking the capsule (progress, results, background web page, reminder), and it is opened in the conversation where the thing mentioned in the label is:
        // When another item is sent in the fan (the card is subsequently changed to a new conversation), the item on the label is still the one you are looking at.
        is ArcItem.Status -> launchCard {
            view?.let(::statusRun)?.run?.conversationId?.let { follow = it }
            expand()?.join()
        }
        // Results that haven’t been seen yet: The capsule no longer talks about it, but directly opens the card of the dialogue where the matter is located (the answer is already recorded in the dialogue)
        is ArcItem.Result -> launchCard { showResult(item.conversationId) }
        ArcItem.Hide -> actions.hideCapsule()
        is ArcItem.Slot -> when (item.slot.entry) {
            // Take a screenshot and put it into the card preview, waiting for you to say what you want to ask (the overlay is still hidden before taking the screenshot)
            LaunchEntry.AskScreen -> launchCard { launchTarget()?.let { previewScreen(into = it) } }
            // Click to start listening, and it will be automatically sent after you finish speaking.
            LaunchEntry.Talk -> scope.launch { launchTarget()?.let { beginTalk(byTouch = false, into = it) } }
            LaunchEntry.Type -> launchCard { launchTarget()?.let(::typeInto) }
            LaunchEntry.NewChat -> launchCard { typeInto(CardView.Chat(null, fresh = true)) }
            LaunchEntry.Favorites -> launchCard { launchTarget()?.let(::showSaved) }
            LaunchEntry.Saved -> saved?.let { task ->
                if (toCard) launchCard { launchTarget()?.let { pickSaved(task, it) } }
                else scope.launch { launchTarget()?.let { pickSaved(task, it) } }
            }
            LaunchEntry.VoiceCall -> actions.voiceChat()
            LaunchEntry.Teach -> openTeach()
            LaunchEntry.OpenMika -> open(null)
            LaunchEntry.MiniApp -> openMiniApp(item.slot.taskId)
        }
    }
}

/**
 *Long press the fan shape to "ask this screen": first immediately close the fan shape and let the capsule move out of the way, then move to the same frame as the camera and long press。
 *Only open the [launchTarget] card after completion and put it in the selection. It will not be automatically issued. Cancel will not open the card or reopen the fan.。
 *Set up [capturing] first to avoid [launchCard] putting the capsule back before the frame selection starts.。
 */
internal fun CapsuleController.onArcItemLong(item: ArcItem) {
    if (!item.isAskScreen()) return
    startAskScreenRegionCapture()
}

internal fun CapsuleController.startAskScreenRegionCapture() {
    if (!arcOpen || arcClosing || capturing) return
    // First let go and then close the fan shape: synchronizing the visibility of the window will not put the capsule back when it is closed; then capture, and the click of the capsule during frame selection does not count.
    launching = true
    closeArc(instant = true)
    capturing = true
    launchCard {
        try {
            val target = launchTarget() ?: return@launchCard
            runRegionCapture(inputUi, into = target)
        } finally {
            // When launchTarget fails or is canceled midway, do not leave capturing in true and the capsule cannot be clicked.
            if (capturing) {
                capturing = false
                syncWindowVisibility()
                syncPanelWindow()
            }
        }
    }
}

/**
 * Small application pinned in four grids: open its interface (start another task, separate from the Claire main interface)。
 *When the mini application has been deleted, the interface will prompt "no longer there" and close it.。
 */
private fun CapsuleController.openMiniApp(id: String?) {
    if (id == null) return
    MiniAppActivity.open(context, id)
}

/**
 *The background rereads the names of the mini-applications pinned to the four grids ([CapsuleController.miniAppNames]); it does not read when there are no mini-applications in the four grids.disk。
 *What you read is different from the original one, and when the fan shape is still open (not closed), press New to re-spell. If it cannot be read, keep it as it is.。
 */
internal fun CapsuleController.refreshMiniApps() {
    if (flags.capsuleSlots().none { it.entry == LaunchEntry.MiniApp }) return
    scope.launch {
        val names = withContext(Dispatchers.IO) {
            runCatching { MiniApps.get(context).store.list().associate { it.id to it.name } }.getOrNull()
        } ?: return@launch
        if (names == miniAppNames) return@launch
        miniAppNames = names
        if (arcOpen && !arcClosing) layoutArc()
    }
}

/**
 * Access to the card: From the moment you click to the card coming out (cardOut in [CardOverlay]), the capsule keeps getting out of the way ([launching], see [capsuleWindowVisibility]),
 * If you don't come back and play it again first to show the animation effect, and then be pushed away by the card; clicking the capsule at this time does not count ([tapCapsule]). [block] is finished (wait for those who want to read the disk) and the card has not been expanded yet.
 *(This time it was thrown away and there was no place to open it.) The time capsule will come back soon. When clicking on another entrance, don’t click on the previous one.。
 */
private fun CapsuleController.launchCard(block: suspend () -> Unit) {
    launchJob?.cancel()
    launching = true
    syncWindowVisibility()
    val job = scope.launch(start = CoroutineStart.LAZY) {
        try {
            block()
        } finally {
            // Being pushed up by the next one does not move. Launching is finished by the next one.
            if (launchJob === coroutineContext[Job]) {
                launchJob = null
                if (!expanded) endLaunch()
            }
        }
    }
    launchJob = job
    job.start()
}

/** The process of removing the card is over (the card comes out, is thrown away, and the card is put away): the capsule is displayed as usual.*/
internal fun CapsuleController.endLaunch() {
    if (!launching) return
    launching = false
    syncWindowVisibility()
}

/** "Typing" "New Conversation": Expand the [chat] chat card (not the one on the background web page), and the input box will be directly focused.*/
internal fun CapsuleController.typeInto(chat: CardView.Chat) {
    if (view == null) return
    pinned = chat
    open()
    refresh()
    // This time it became an urgent matter, and the card was replaced by that matter (no input box): not grabbing the keyboard of the following app
    if (card?.let(CapsuleCards::input) != null) openInput()
}

/** Unseen results in the sector: Expand the [conversationId] card of the conversation to see if it has been completed; expand it to count as seen (see [render]).*/
internal fun CapsuleController.showResult(conversationId: String) {
    if (view == null) return
    pinned = CardView.Chat(conversationId)
    open()
    refresh()
}

/** "Commonly used tasks": Expand the card, which is a small list of frequently used tasks ([SavedCard]); click on a row to send it to [chat] or fill it in the [chat] card first.*/
internal fun CapsuleController.showSaved(chat: CardView.Chat) {
    if (view == null) return
    savedTasks()
    pinned = chat
    savedList = true
    open()
    refresh()
}

/**
 *Click on a common task (a row in the list, or the one that is changed into a fixed four-box): If there is nothing to be filled in, send it directly to [chat], the capsule will flash "Sent:...", and the list will be closed when it is open.;
 * The cards to be filled in are replaced with [FillCard]: each item to be filled in has an input box, the first one gets the focus and the keyboard pops up. Only after each item is filled in can it be sent ([sendFill])。
 *Claire is paused and does not send when teaching Claire. Tip 1 sentence。
 */
internal fun CapsuleController.pickSaved(task: RecommendedTask, chat: CardView.Chat) {
    if (view == null) return
    when (CapsuleLauncher.savedAction(task)) {
        SavedAction.Send -> sendSaved(chat, task.prompt, task.title)
        SavedAction.Fill -> {
            savedList = false
            pinned = chat
            savedFill = SavedFill(task)
            open()
            refresh()
            // The card window can be focused, and characters can only be typed in the input box (the same as when the card input box is open); this time it becomes an emergency, and when the filling box is moved away, the keyboard of the app below is not occupied.
            if (expanded && savedFill != null) openInput()
        }
    }
}

/** [FillCard] send key: It will be sent after each item is filled in ([SavedFill.text] is not null), and the filled-in prompt word will be sent.*/
internal fun CapsuleController.sendFill() {
    val fill = savedFill ?: return
    val chat = pinned ?: return
    val text = fill.text ?: return
    sendSaved(chat, text, fill.task.title)
}

/** Send a common task ([text] is the prompt word to be sent) into [chat] as a new one; close the card when it is open. When it is closed, it will still be a list or fill-in box, and will not be replaced by the one just sent.*/
private fun CapsuleController.sendSaved(chat: CardView.Chat, text: String, title: String) {
    if (sendBlocked()) return
    collapse()
    submit(chat, CardInputKind.Start, text, chat.target)
    showNote(CapsuleVoice.sent(CardInputKind.Start, title), CapsuleKind.Done, opensMika = false, NOTE_SENT_MS)
    refresh()
}
