package com.wangzan101.mika.capsule

import android.util.Log
import android.view.Gravity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.wangzan101.mika.cap.phone.a11y.OverlayPlacement
import com.wangzan101.mika.cap.phone.a11y.OverlayWindow
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.capsule.CapsuleController.Snapshot
import com.wangzan101.mika.capsule.CapsuleController.Companion.TAG

// Capsule: render windows by state, keep visibility in sync, and reset
internal fun CapsuleController.render(s: Snapshot) {
    last = s
    val service = s.service
    if (windowOn != null && windowOn !== service) {
        regionSession.end()
        talk.abort()
        window = null
        cardWindow = null
        panelWindow = null
        arcWindow = null
        arcOpen = false
        arcClosing = false
        arcFoot = null
        windowOn = null
    }
    val inputs = CapsuleInputs(
        s.runs, s.mode, s.mikaInForeground, screenInteractive = !s.locked,
        serviceAvailable = service != null && service !== failedOn, cardOpen = expanded, kept = s.kept, fullscreen = s.fullscreen,
        notices = s.notices, viewing = s.viewing,
    )
    val shown = model.update(inputs, System.currentTimeMillis()) as? CapsuleView.Shown
    schedule(model.nextChangeAt)
    if (shown == null || service == null) {
        val suppressed = s.mode == CapsuleMode.Off || service == null || service === failedOn ||
            s.fullscreen || s.mikaInForeground || s.locked
        hide(clearLastLook = s.mode == CapsuleMode.Off || !suppressed)
        return
    }
    // The app has been handed to you: the bar at the top replaces the card
    if (shown.kind == CapsuleKind.HandedOver) resetCard()
    view = shown
    // 扇形开着时变成急事(或 App 交到你手上):扇形直接收起(不放动效),胶囊马上照现在的样子出来
    if (CapsuleLauncher.closesOnChange(arcOpen, shown.kind)) closeArc(instant = true)
    // 变成急事:入口指定的那张让开,卡片照常挑出那件事(急事排在最前)
    if (shown.kind.needsYou) {
        pinned = null
        savedList = false
        savedFill = null
    }
    card = if (expanded) pinned ?: CapsuleCards.of(model.cardRuns(), follow, idle, s.kept) else null
    // 卡片里展开着哪个对话(不是被常用任务列表、填写框盖着),它办完的结果就算看过了,扇形里不再留「看结果」
    if (!savedList && savedFill == null) (card as? CardView.Chat)?.let(CapsuleCards::conversationOf)?.let(model::viewed)
    if (expanded && card == null) resetCard()
    updateThread(card as? CardView.Chat, s.runs)
    // Switched to content without an input row (e.g. it now needs your approval): collapse the input row and return focus to the app below
    if (inputUi.open && card?.let(CapsuleCards::input) == null) closeInput()
    val detail = card as? CardView.Detail
    val keptCard = card as? CardView.Kept
    if (keptCard != null) watchKept(keptCard.page.id)
    else watchPreview(detail?.takeIf { CapsuleCards.showsScreen(it.content) }?.run?.run?.key)
    val nowLook = CapsuleLook.of(shown)
    val previousLook = look
    val wakeOnShow = CapsuleEdge.shouldWake(
        hideAtEdge = s.hideAtEdge,
        visible = previousLook != null,
        previous = previousLook ?: lastLook,
        current = nowLook,
    )
    look = nowLook
    if (wakeOnShow) wake() else fade()
    val w = window ?: openWindows(service)
    if (w == null) {
        fadeJob?.cancel()
        look = null
        lastActive = 0L
        edgeHidden = false
        view = null
        card = null
        _showing.value = false
        return
    }
    lastLook = nowLook
    applyDrag()
    place()
    // 扇形开着:按新的样子重拼(进度变了、办完了),按钮数变了位置跟着重摆;正在收起时不动,让它缩完
    if (arcOpen && !arcClosing) layoutArc()
    _showing.value = true
}

/** 加上几个窗口(先一颗的,再卡片的,扇形在最上面);有一个加不上就都不要,退回通知。 */
internal fun CapsuleController.openWindows(service: ScreenAccessibility): OverlayWindow? {
    val overlays = service.overlays()
    // Open the panel first so it sits under the dot: the dimmed layer during hold-to-talk does not cover the capsule
    val panel = overlays.open(OverlayPlacement(Gravity.TOP or Gravity.LEFT), touchable = false) { VoicePanelOverlay() }
    // 正常显示的一颗:点在它外面收起贴边(半圆状态、卡片/扇形开着时由 [CapsuleEdge.shouldTuckOnOutside] 挡掉)
    val ball = overlays.open(OverlayPlacement(Gravity.TOP or Gravity.RIGHT), onOutside = ::outside, allowOffscreen = true) { CapsuleOverlay() }
    val cardW = ball?.let { overlays.open(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL), ::outside) { CardOverlay() } }
    // 扇形一块窗口:点在它外面收起扇形(没开时什么都不做)
    val arcW = cardW?.let { overlays.open(OverlayPlacement(Gravity.TOP or Gravity.LEFT), ::closeArc) { ArcOverlay() } }
    if (ball == null || cardW == null || arcW == null) {
        ball?.close()
        cardW?.close()
        panel?.close()
        failedOn = service
        Log.w(TAG, "capsule overlay unavailable, falling back to notifications")
        return null
    }
    window = ball
    cardWindow = cardW
    arcWindow = arcW
    panelWindow = panel
    windowOn = service
    syncWindowVisibility()
    // Hide the newly opened panel window first: when not talking it should leave nothing on the screen
    syncPanelWindow()
    for (it in listOf(ball, cardW)) it.onResize(::place)
    ball.onTouch {
        // Replacing the half-circle on ACTION_DOWN would turn the same touch into a full-ball click.
        if (!edgeHidden) wake()
    }
    cardW.onTouch { wake() }
    cardW.onBack(::back)
    watchIme(service)
    return ball
}

internal fun CapsuleController.refresh() {
    last?.let(::render)
}

/**
 * Conversation [id] was deleted: its just-finished tasks are removed from the capsule and card immediately, and the card no longer continues it (if words had just been sent in the card;
 * if it was the one the idle card continues, it becomes the new-conversation card while expanded), and the expanded card is picked again per [CapsuleCards.of] (collapsing when nothing is left). Deleting a conversation first stops its tasks and
 * waits for them to wrap up (at most 15 seconds) before deleting the record, so at this point its tasks have usually finished already; for ones that fail to wrap up, or for words sent in the card after
 * wrapping up but before deleting the record (which starts a new task in this conversation), the turn saved afterwards recreates the conversation and the capsule shows it as usual.
 */
internal fun CapsuleController.forget(id: String) {
    model.forget(id)
    if (follow == id) follow = null
    if (idle?.conversationId == id) idle = if (expanded) CardView.Chat(null) else null
    if (pinned?.conversationId == id) pinned = CardView.Chat(null)
    refresh()
}

internal fun CapsuleController.hide(clearLastLook: Boolean = false) {
    // 框选的冻结帧不归胶囊的窗口管,胶囊下去时一起关掉,否则会盖在锁屏、来电上,capturing 也复不了位
    regionSession.end()
    snap?.cancel()
    fadeJob?.cancel()
    look = null
    if (clearLastLook) lastLook = null
    lastActive = 0L
    imeJob?.cancel()
    imeJob = null
    imeTop = null
    cardImeTop = null
    dragging = false
    tucking = false
    tuckJob?.cancel()
    tuckPending = false
    revealInstant = false
    edgeHidden = false
    talk.abort()
    talkIdle = null
    talkInto = null
    noteJob?.cancel()
    note = null
    window?.close()
    window = null
    cardWindow?.close()
    cardWindow = null
    panelWindow?.close()
    panelWindow = null
    arcWindow?.close()
    arcWindow = null
    launchJob?.cancel()
    launchJob = null
    arcOpen = false
    arcClosing = false
    arcFoot = null
    windowOn = null
    view = null
    resetCard()
    card = null
    _showing.value = false
}

internal fun CapsuleController.resetCard() {
    expanded = false
    closing = false
    cardOut = false
    launching = false
    syncWindowVisibility()
    follow = null
    pinned = null
    savedList = false
    savedFill = null
    zoomed = false
    quitConfirm = false
    cardHandle = null
    closeInput()
    inputUi = inputUi.collapsed()
    watchPreview(null)
    updateThread(null, emptyList())
}

/** 几个窗口交替时显式显隐;空内容只负责排版,不承担把系统窗口旧帧撤下屏幕的职责。扇形窗口在扇形开着、收起动效放完前显示。 */
internal fun CapsuleController.syncWindowVisibility() {
    val visible = capsuleWindowVisibility(expanded, cardOut, closing, arcOpen, arcClosing, launching)
    window?.setVisible(visible.capsule)
    cardWindow?.setVisible(visible.card)
    arcWindow?.setVisible(arcOpen)
}

/**
 * The voice panel window: it fills the whole screen (dimming what is behind) and only then becomes visible while talking; when it collapses it is explicitly made invisible first and then shrunk to no size.
 * Like the dot and the card, empty content and zero size must not be treated as already invisible: Compose may stop producing new frames once the content is cleared,
 * and the last 'converting…' frame would stay on the system canvas, making the panel look stuck on the screen.
 */
internal fun CapsuleController.syncPanelWindow() {
    val w = panelWindow ?: return
    // 扇形「说话」没有手指按着,面板上的「取消」要点得到:这时面板接触摸(压暗的那层也接住,不传给下面的 App);
    // 长按说话时手指那一串在一颗上,面板仍不接
    w.setTouchable(talkCancellable())
    if (talk.active) {
        w.setFullScreen(true)
        w.setVisible(true)
    } else {
        w.setVisible(false)
        w.setFullScreen(false)
    }
}
