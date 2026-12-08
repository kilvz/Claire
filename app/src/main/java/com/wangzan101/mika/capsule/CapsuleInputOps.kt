package com.wangzan101.mika.capsule

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.UserScreenSend
import java.util.UUID
import kotlinx.coroutines.withContext
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.cap.phone.a11y.MainScreenCapture
import com.wangzan101.mika.cap.phone.a11y.awaitOverlaysGone
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.core.screen.user.CapturedScreen
import com.wangzan101.mika.core.screen.user.UserScreenMessage
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.chat.ui.FollowUpMode
import com.wangzan101.mika.chat.ui.ScreenCopy
import com.wangzan101.mika.chat.ui.screenThumbnail
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.wangzan101.mika.capsule.CapsuleController.Companion.IME_GONE_MS
import com.wangzan101.mika.capsule.CapsuleController.Companion.IME_POLL_MS

// Capsule: input row, sending, and screen capture attachments
/** Input row tapped: only now does the overlay accept the keyboard, and the IME pops up pointing at it. */
internal fun CapsuleController.openInput() {
    if (inputUi.open) return
    cardWindow?.setFocusable(true)
    inputUi = inputUi.copy(open = true)
}

/** Collapse the input row and immediately return focus to the app below. */
internal fun CapsuleController.closeInput() {
    if (!inputUi.open) return
    inputUi = inputUi.copy(open = false)
    cardWindow?.setFocusable(false)
}

/** Return key: first close the input box, then close the enlarged screen, and finally close the card. When filling in the space for frequently used tasks ([FillCard]), directly close the card, just like clicking outside.*/
internal fun CapsuleController.back() {
    when {
        savedFill != null && expanded -> collapse()
        inputUi.open -> closeInput()
        zoomed -> zoom(false)
        expanded -> collapse()
    }
}

/** Zoom in on or dismiss the image; while zoomed the card cannot be dragged (there is no title bar). */
internal fun CapsuleController.zoom(on: Boolean) {
    zoomed = on
    applyDrag()
}

/**
 * Send what is in the input row, following the same path as sending from the conversation screen (both are recorded in that conversation):
 * interject into a task that is running or waiting on a condition, answer when Claire asks you something, and continue in the same conversation once it is done;
 * when idle, continue the most recent conversation or start a new one; after the latter two, the card follows that conversation's task to show the answer.
 */
internal fun CapsuleController.send() {
    // Paused Mika: The words in the input box will remain as they are without being deleted or sent. You can continue to send them after resuming.
    if (sendBlocked()) return
    val text = inputUi.draft.trim()
    val shot = inputUi.screen?.shot
    val c = card ?: return
    val kind = CapsuleCards.input(c)?.kind ?: return
    if (text.isEmpty() && shot == null) return
    val mode = inputUi.followUpMode
    inputUi = CardInputUi()
    cardWindow?.setFocusable(false)
    if (shot != null) deliver(c, kind, shot, text, mode) else submit(c, kind, text, CapsuleCards.conversationOf(c), mode)
    refresh()
}

/** Mika is paused or not sent when teaching Mika: prompt and return true.*/
internal fun CapsuleController.sendBlocked(): Boolean {
    val app = context.applicationContext as? com.wangzan101.mika.MikaApp
    if (com.wangzan101.mika.settings.MikaPause.get(context).paused()) {
        android.widget.Toast.makeText(context, com.wangzan101.mika.i18n.tr(com.wangzan101.mika.R.string.pause_blocked_task), android.widget.Toast.LENGTH_LONG).show()
        return true
    }
    if (app != null && app.teachReady && app.teach.blocksTasks()) {
        android.widget.Toast.makeText(context, com.wangzan101.mika.i18n.tr(com.wangzan101.mika.R.string.teach_blocked_task), android.widget.Toast.LENGTH_LONG).show()
        return true
    }
    return false
}

/** Press the input box to whomever you want ([kind]) to send out [text]; start to say [conversationId] (open a new one if it is null). */
internal fun CapsuleController.submit(c: CardView, kind: CardInputKind, text: String, conversationId: String?, mode: FollowUpMode = FollowUpMode.Steer) {
    val run = when (c) {
        is CardView.Detail -> c.run.run
        is CardView.Chat -> c.run?.run
        is CardView.Kept -> null
    }
    when (kind) {
        CardInputKind.Steer -> run?.let {
            if (mode == FollowUpMode.Queue) {
                TaskService.enqueueFollowUp(context, it.conversationId, UUID.randomUUID().toString(), text)
            } else {
                TaskService.start(context, text, it.conversationId, messageId = UUID.randomUUID().toString())
            }
        }
        CardInputKind.Answer -> run?.let { TaskService.answer(context, text, it.key) }
        CardInputKind.Continue -> run?.let { startIn(it.conversationId, text) }
        CardInputKind.Start -> {
            startIn(conversationId ?: ConversationStore.shared(context).newConversation(), text)
            // The designated card at the fan-shaped entrance has been used up: the card is followed [follow] to see the answer
            pinned = null
        }
    }
}

/**
 * Send the captured screen together with the accompanying words [words]: first save it into the conversation this utterance is headed for (a new conversation gets its id here),
 * then compose it into a message with the screen ([UserScreenMessage]) and send it as usual; if it cannot be saved, do not send.
 */
internal fun CapsuleController.deliver(c: CardView, kind: CardInputKind, shot: CapturedScreen, words: String, mode: FollowUpMode = FollowUpMode.Steer) =
    UserScreenSend.send(
        context, scope, shot, words,
        conversationId = { CapsuleCards.conversationOf(c) ?: ConversationStore.shared(context).newConversation() },
        onExpired = { inputUi = inputUi.copy(screen = null) },
    ) { text, conversationId ->
        submit(c, kind, text, conversationId, mode)
        refresh()
    }

/**
 *The "Send Screen" operation of screen reading: Expand the card that will be opened by [expand], and hang the current screen into the preview of the existing input box。
 * Here we only take a screenshot and fill in [PendingScreen], but do not save it into the conversation or submit it. After the user checks the preview and presses the existing send key, [send] calls [deliver]]。
 *When the card does not have an input box (requiring you to take over and agree), there is no place to preview it, just like [expand], it only displays。
 *The fan-shaped "Ask this screen" is given to [into]: it is the chat card (it is a new conversation when there is a task in progress, see [launchTarget]), no longer press [CapsuleCards.of]。
 */
internal fun CapsuleController.previewScreen(into: CardView.Chat? = null) {
    val v = view ?: return
    if (capturing) return
    scope.launch {
        if (into == null && (v.kind == CapsuleKind.Idle || v.kind == CapsuleKind.Notice)) idle = loadIdle()
        val target = into ?: CapsuleCards.of(model.cardRuns(), follow, idle)
        val kind = target?.let(CapsuleCards::input)?.kind
        if (target == null || kind == null) {
            expand()
            return@launch
        }
        if (into != null) pinned = into else CapsuleCards.conversationOf(target)?.let { follow = it }
        open()
        refresh()
        val shot = captureScreen() ?: return@launch
        val thumb = withContext(Dispatchers.Default) { shot.jpeg?.let(::screenThumbnail) }
        if (expanded) inputUi = inputUi.copy(screen = PendingScreen(shot, thumb))
    }
}

/** The capture button inside the card: attach the capture above the input row; adding a line is optional. */
internal fun CapsuleController.captureForCard() {
    if (capturing) return
    scope.launch {
        val shot = captureScreen() ?: return@launch
        val thumb = withContext(Dispatchers.Default) { shot.jpeg?.let(::screenThumbnail) }
        if (expanded) inputUi = inputUi.copy(screen = PendingScreen(shot, thumb))
    }
}

/**
 *Hide all of Mika's own overlays and take a screenshot of the home screen. After taking a normal screenshot, put the floating layer back;
 *For area screenshots, you need to use this frame to select the frame. When [keepHidden] is used, the returned [FreshShot.conceal] is responsible for restoring.。
 *The front desk is Mika himself, there is no authorization, and it is null when the deadline is not reached. The floating layer has been restored.。
 */
internal suspend fun CapsuleController.takeFreshShot(keepHidden: Boolean): FreshShot? {
    val service = windowOn ?: return null
    if (window == null || cardWindow == null) return null
    if (inputUi.open) {
        closeInput()
        withTimeoutOrNull(IME_GONE_MS) { while (imeTop != null) delay(IME_POLL_MS) }
    }
    val store = (context.applicationContext as MikaApp).appAccess
    val sources = MainScreenCapture.sourcePackages(service) ?: return null
    if (context.packageName in sources || !store.current().available) return null
    for (pkg in sources) {
        if (!store.current().canShare(pkg) && !com.wangzan101.mika.cap.phone.a11y.requestScreenShare(service, store, pkg, appLabel(pkg))) return null
    }
    val conceal = service.overlays().conceal()
    var keep = false
    try {
        // The fan shape may still be on the screen when it is first closed; concceal hides the windows that are still displayed and waits for them to go down before taking screenshots.
        awaitOverlaysGone(listOf(arcWindow, window, cardWindow, panelWindow))
        service.overlays().awaitFrames()
        if (MainScreenCapture.sourcePackages(service) != sources || sources.any { !store.current().canShare(it) }) return null
        val (shot, read) = MainScreenCapture.shoot(service)
        if (MainScreenCapture.sourcePackages(service) != sources || sources.any { !store.current().canShare(it) }) {
            (shot as? ScreenAccessibility.MainShot.Ok)?.bitmap?.recycle()
            return null
        }
        val result = FreshShot(sources, service.overlays().area(), shot, read, if (keepHidden) conceal else null)
        keep = keepHidden
        return result
    } finally {
        if (!keep) conceal.restore()
    }
}

/**
 *Take a screenshot of the user's current screen: the input box is open and closed first (waiting for the input method to be removed), the floating layer is hidden, and it is really removed from the screen before taking a screenshot. It will come out immediately after the cut-off, and the icon will flash up. Next;
 * Then organize the words on the screen in the background. The front desk is Mika herself, nul when the deadline cannot be reachedl。
 */
internal suspend fun CapsuleController.captureScreen(): CapturedScreen? {
    val service = windowOn ?: return null
    capturing = true
    try {
        val fresh = takeFreshShot(keepHidden = false) ?: return null
        flash++
        wake()
        val area = fresh.area
        val r = MainScreenCapture.build(service, fresh.shot, fresh.read, area.insetTop, area.insetBottom) { ConfirmationNotifier.appLabel(context, it) }
        val store = (context.applicationContext as MikaApp).appAccess
        if (fresh.sources.any { !store.current().canShare(it) } || MainScreenCapture.sourcePackages(service) != fresh.sources) return null
        val captured = (r as? MainScreenCapture.Result.Captured)?.shot ?: return null
        return CapturedScreen(captured.jpeg, captured.screen, fresh.sources)
    } finally {
        capturing = false
        syncWindowVisibility()
        syncPanelWindow()
    }
}

/** A silent screenshot. [conceal] The floating layer is still hidden when it is not empty, and must be restored after use.*/
internal class FreshShot(
    val sources: Set<String>,
    val area: com.wangzan101.mika.cap.phone.a11y.OverlayArea,
    val shot: ScreenAccessibility.MainShot,
    val read: com.wangzan101.mika.cap.phone.a11y.ScreenRead?,
    val conceal: com.wangzan101.mika.cap.phone.a11y.OverlayConceal?,
)

/**
 *Start saying [text] in the conversation [conversationId]; other tasks will be queued during the run and will not be lost. The card then matches this words;
 *The idle card is also changed to continue this conversation (the title of the newly opened conversation is this sentence), and it is recorded as the current conversation. The next time you expand and reread the idle card, it will still be it。
 */
internal fun CapsuleController.startIn(conversationId: String, text: String) {
    TaskService.start(context, text, conversationId)
    follow = conversationId
    CapsuleIdle.started(ConversationStore.shared(context), conversationId)
    idle = idle?.let { CardView.Chat(conversationId, title = if (it.target == conversationId) it.title else ScreenCopy.plain(text)) }
}
