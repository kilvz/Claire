package com.wangzan101.mika.capsule

import android.animation.ValueAnimator
import android.content.ComponentCallbacks
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.util.TypedValue
import android.view.Gravity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import androidx.compose.runtime.snapshotFlow
import android.graphics.Rect
import com.wangzan101.mika.record.RunStore
import com.wangzan101.mika.cap.web.KeptPage
import com.wangzan101.mika.core.cap.web.KeptPageClose
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.CurrentChat
import kotlinx.coroutines.withContext
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.cap.phone.a11y.OverlayDrag
import com.wangzan101.mika.cap.phone.a11y.OverlayHold
import com.wangzan101.mika.cap.phone.a11y.OverlayPlacement
import com.wangzan101.mika.cap.phone.a11y.OverlayWindow
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.assembly.knownTools
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.task.DeviceStateWatcher
import com.wangzan101.mika.task.TaskCenterState
import com.wangzan101.mika.task.TaskRun
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.task.TaskService.Companion.isActive
import com.wangzan101.mika.takeover.TakeoverQueue
import com.wangzan101.mika.chat.ui.FollowUpMode
import com.wangzan101.mika.chat.ui.ChatViewModel
import com.wangzan101.mika.chat.ui.Exchange
import com.wangzan101.mika.chat.ui.ExchangeStatus
import com.wangzan101.mika.ui.ToolLabels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

/**
 *The wiring of the suspended capsule: the status of each task ([TaskCenterState.runs] and the status of each [TaskRun], takeover phase, activity), start off、
 * Whether the Mika interface is in the foreground ([AppForeground]), whether the screen is on ([DeviceStateWatcher]), and whether the accessibility service is present is handed over to [CapsuleModel],
 * Click its results to add, move or remove the overlay window via [com.wangzan101.mika.cap.phone.a11y.OverlayHost].
 *Click one or the capsule will immediately expand a fan-shaped entrance along the edge where it stops (see [openArc], [ArcOverlay]: a floating layer window, covering only the fan-shaped piece; click the capsule again, click outside the button in the fan-shaped area or close it outside,
 *When the fan is open, keep one out of the way); when it is urgent and the App has been handed over to you, expand the card directly ([CapsuleLauncher.opensArc]); when the fan is open, close it when it becomes an emergency.。
 *The status entrance in the sector expands the card ([CapsuleCards] has a certain content and only says one thing), click outside the card, close the button or return to collect it into one (the ones you have seen will not be expanded, the model will remember); the buttons on the cards and capsules are converted into existing animations of the task service.。
 *The star and the card are each in a window, each in its own position (see [window]): when expanded, the window of the star is explicitly hidden, and the card zooms and fades from the direction of the star in its own window.,
 * When folded, it retracts and one pops out on the edge ([OverlayMotion]: only moves the layer, does not move the window, and does not change the window size frame by frame.)。
 *When reading the screen, the "send screen" operation ([previewScreen]) on the capsule captures the user's current screen into the input box preview of that card.,
 *It is not sent directly; the user takes the same path as sending a sentence in the card after viewing the preview and pressing send. The screenshot button on the left side of the card input box is also hung above the input box. You can add a sentence.。
 *When cutting, the floating layer is hidden first, and then comes out after cutting, one will flash up。
 *The floating layer can receive the keyboard only when the input box at the bottom of the card is clicked open. It can be sent, folded, clicked outside, and returned immediately when pressing return; when the input method pops up, the capsule and card are moved to it.。
 *Press and hold a capsule or a capsule to speak (see [CapsuleTalk], [CapsuleVoicePanel]): when pressed, the entire screen will be darkened, a panel will pop up next to the capsule, and two buttons for "Cancel" and "Change" will pop up.,
 *Release the card that will be expanded directly by [expand] (the same set as the send screen to find the target), drag it to "Change" to open the card, put the words in the input box, drag it to "Cancel" and discard;
 *When the message is issued, not heard clearly, or cannot be used, the capsule will flash a sentence ([note]). The panel is in another window below that window and does not touch。
 * Only when the card is expanded will the scene of that event be collected (at most [PREVIEW_FPS] pictures per second, no change will be pushed). Usually it is an icon, but when you have something to say, it expands into a capsule (the model is determined by);
 *You can drag it, let go and stick it to the nearest left or right side; the stopped position is recorded in [FeatureFlags] according to the ratio of side and height, and it will be reset according to the ratio after the screen is turned.。
 * When the automatic hiding of the caps ([CapsuleEdge]) is turned on, it shrinks into a semicircle: the window is always as big as a star, but the whole block is moved outside the screen, leaving only [SLIVER_DP],
 * When changing states, only the window is moved and the window size is not changed (the system will not perform window zoom transition). Capture and then release the animation effect ([CapsuleOverlays]), click the semicircle as usual
 *Expand, only **drag it out from the semicircle** and it will be in place directly from the first frame. Hand。
 *Center the card left and right (conversation cards have a fixed height, task cards are as high as the content, or at most the same height), drag up and down according to the title bar, and record the ratio of the upper part. When changing cards, the upper part will not change. move;
 * Conversation cards are read from [ConversationStore] (the same as the conversation page)),
 *The operated App is read from that round of running records ([RunStore])。
 *When the floating layer cannot be drawn (the service has just been disconnected and the system refuses to allow it), the service instance will not be retried, the capsule will not appear, and the notification will remain the same. All in the main line。
 */
class CapsuleController(
    internal val context: Context,
    internal val tasks: TaskCenterState,
    internal val foreground: AppForeground,
    /** The takeover queue shared by several tasks: the card and that bar read the ordering from it. */
    internal val takeoverQueue: TakeoverQueue,
) {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val model = CapsuleModel(::reasonLabel)
    internal val flags = FeatureFlags.get(context)
    /** The page left running in the background after the task ended (with no task, the capsule talks about it and the card can show its screen and close it). */
    internal val keeper get() = (context.applicationContext as MikaApp).pageKeeper
    internal val toolLabels by lazy { ToolLabels(knownTools()) }
    internal val appLabels = HashMap<String, String>()
    /** How each task's current exchange looks right now, derived the same way as on the chat page (steps, what it needs from you, result). */
    internal val exchanges = HashMap<String, Exchange>()

    internal var view by mutableStateOf<CapsuleView.Shown?>(null)
    internal var card by mutableStateOf<CardView?>(null)
    /** The in-process queue; the card counts the items explicitly queued for its own conversation. */
    internal var followUps by mutableStateOf<List<com.wangzan101.mika.task.QueuedFollowUp>>(emptyList())
    internal var preview by mutableStateOf<Bitmap?>(null)
    internal var zoomed by mutableStateOf(false)
    internal var dock by mutableStateOf(flags.capsuleDock())
    internal var edgeHidden by mutableStateOf(false)
    internal var inputUi by mutableStateOf(CardInputUi())
    /** Incremented when a screen is captured: the ball flashes once. */
    internal var flash by mutableIntStateOf(0)
    /** The sector after clicking on the capsule (see [openArc]): open or not, the buttons at the moment (from top to bottom), and their positions in the sector window.*/
    internal var arcOpen by mutableStateOf(false)
    internal var arcItems by mutableStateOf<List<ArcItem>>(emptyList())
    internal var arcFrame by mutableStateOf<ArcFrame?>(null)
    /** The fan-shaped window is being folded: the button is retracted into the capsule, the capsule has returned, and the fan-shaped window is hidden after being released ([arcClosed]); at this time, clicking the button in the fan-shaped window does not count.*/
    internal var arcClosing by mutableStateOf(false)
    /** How big is the window of the capsule before unfolding the fan-shaped window: the fan-shaped window also covers this area (see [ArcFrame.cover]).*/
    internal var arcFoot: IntSize? = null
    /** I clicked in the fan to go to the entrance of the card, but the card has not come out yet (see [launchCard]): the capsule keeps getting out of the way, and clicking it does not count. [launchJob] is what I'm still waiting for (reading disk).*/
    internal var launching by mutableStateOf(false)
    internal var launchJob: Job? = null

    /** A capture is in progress (the overlay is hidden): taps and further captures are ignored during it. */
    internal var capturing = false
    /** Ongoing frame selection: When the capsule is folded or removed, it is turned off with [hide] (see [RegionSession]).*/
    internal val regionSession = com.wangzan101.mika.capsule.region.RegionSession()
    /** The conversation that was spoken in the card: follow its task when it is expanded so that you can see the answer.*/
    internal var follow: String? = null
    /** The most recent conversation the idle card continues (read once when the idle icon is opened). */
    internal var idle: CardView.Chat? = null
    /**
   * The chat card specified by the sector entrance (see [launchTarget]: it is a new conversation when there is a task in progress): the card is it when it is expanded, regardless of [CapsuleCards.of]pick。
   * Put it away ([resetCard]), start talking inside ([startIn], then the card will follow [follow] to see the answer), clear when the capsule becomes urgent。
     */
    internal var pinned: CardView.Chat? = null
    /** The card now contains a small list of frequently used tasks ("Common Tasks" is clicked in the sector, see [SavedCard]); the same as [quitConfirm] replaces the card content.*/
    /** Pin the mini applications (number → name) in the four grids, read in the background ([refreshMiniApps]); if it has not been read yet, it is null, leave that grid as it is, and use "mini Apps" to find out.*/
    internal var miniAppNames: Map<String, String>? = null
    internal var savedList by mutableStateOf(false)
    /** The card is currently filling in the space for a common task (see [FillCard]). Fill it out and send it to [pinned]; just like [savedList], replace the card content and clear it together.*/
    internal var savedFill by mutableStateOf<SavedFill?>(null)
    /** The power button in the card title bar was clicked: the card was replaced with a confirmation of "Complete Exit", and the card was not logged out immediately.*/
    internal var quitConfirm by mutableStateOf(false)

    /** Hold-to-talk; [talkIdle] is the most recent conversation read when talking starts from the idle icon (what is said is sent to it). */
    internal val talk = CapsuleTalk(context, { (context.applicationContext as MikaApp).voice }, scope, ::spoken)
    internal var talkIdle: Deferred<CardView.Chat>? = null
    /** Where to send the paragraph starting from the fan-shaped "Talk" (see [beginTalk]); long press to talk or read the screen "Talk" is null, still press the card to select.*/
    internal var talkInto by mutableStateOf<CardView.Chat?>(null)
    /** A temporary flashing message on the capsule (sent, not heard, unavailable) will disappear by itself.*/
    internal var note by mutableStateOf<CapsuleNote?>(null)
    internal var noteJob: Job? = null
    internal var noteCount = 0

    /**
     * The conversation card's thread: all turns recorded for the conversation [threadOf] ([past], read from [ConversationStore] in the background, the same copy as the chat page; null while not yet read),
     * taking the last [shownTurns] turns and appending the tasks not yet recorded; [thread] is what is handed to the UI right now. [threadMark] is which tasks this conversation had and whether they had finished at the previous read,
     * so it re-reads when that changes (a task finishes or is removed, and only then is that turn recorded into the conversation). [placesOf] remembers, by run record ID, the apps and sites that turn operated.
     */
    internal var thread by mutableStateOf<ChatThread?>(null)
    internal var threadOf: String? = null
    internal var past: List<PastTurn>? = null
    /** The title already generated for this conversation (when absent, the card uses the first message). */
    internal var pastTitle: String? = null
    internal var shownTurns = CapsuleThreads.PAGE
    internal var threadMark: Any? = null
    internal var threadJob: Job? = null
    internal val placesOf = HashMap<String, List<String>>()
    internal val runStore by lazy { RunStore(context) }

    /** The card's maximum visible height (pixels, derived from the screen and the IME); 0 means it has not been placed yet. [cardFraction] is the card's top ratio, recorded in [FeatureFlags]. */
    internal var cardHeight by mutableIntStateOf(0)
    internal var cardFraction = flags.capsuleCardFraction()
    /** The card title bar's position within the window: only holding it drags the card. */
    internal var cardHandle: Rect? = null
    /** The top edge of the IME on the user's screen; null when it is not shown. Both the capsule and the card move out of its way. */
    internal var imeTop: Int? = null
    /**
     * The top edge used to place the card during this IME session: when the keyboard grows taller, follow at once; when it shrinks, ignore a one-row difference such as a candidate row or the toolbar
     * (see [CapsuleDocking.tallestImeTop]). When a Chinese IME gains or loses a row while typing pinyin, the card does not keep changing height and shifting up and down.
     * Cleared when the IME is hidden, and recorded afresh on the next pop-up.
     */
    internal var cardImeTop: Int? = null
    internal var imeJob: Job? = null

    /** The capsule's current opacity (it fades out a few seconds after the last touch); [lastActive] is when it was last touched or its state changed. */
    internal var alpha by mutableStateOf(1f)
    internal var lastActive = 0L
    internal var look: CapsuleLook? = null
    internal var lastLook: CapsuleLook? = null
    internal var fadeJob: Job? = null

    /** The card is expanded; [closing] means it is shrinking back toward the capsule (it only really collapses once the animation finishes). */
    internal var expanded = false
    internal var closing by mutableStateOf(false)
    /** The card has really started to come out: only then does the ball give way (before the card is laid out and appears, the ball stays put so nothing looks empty); the ball comes back as soon as the card starts shrinking back. */
    internal var cardOut by mutableStateOf(false)
    /** The center of that ball before expansion (screen y) and the top edge of the card window: the card grows out of and shrinks back toward the ball's direction. */
    internal var anchorY = 0
    internal var cardTop by mutableIntStateOf(0)
    internal var previewKey: String? = null
    internal var previewJob: Job? = null

    /** The height ratio of the "You handle it" bar (remembered only for this run). */
    internal var barFraction = 0f
    internal var dragging = false
    /** This one was dragged out of the edge half-circle: the ball goes straight into place (see [CapsuleOverlay]) with no expand animation and follows the finger from the first frame. */
    internal var revealInstant by mutableStateOf(false)
    /** The collapse animation is playing: the ball is shrinking and fading toward the edge, and only after it finishes ([finishTuck]) does it become the edge half-circle. */
    internal var tucking by mutableStateOf(false)
    /** The collapse animation has finished and the window is already off-screen; wait one frame before switching to the half-circle (nothing is drawn on that frame, so nothing flashes). */
    internal var tuckPending by mutableStateOf(false)
    internal var tuckJob: Job? = null
    internal var dragStartX = 0
    internal var dragStartY = 0
    internal var placedY = 0
    /** The top edge of the card window. */
    internal var cardY = 0
    internal var snap: ValueAnimator? = null

    /**
     * Two overlay windows, each staying in its own position, neither moving on expansion or collapse: [window] holds the ball, the capsule and that bar, parked at the edge; [cardWindow] holds the card,
     * centered horizontally (explicitly made invisible on collapse, after which it empties out and does not block the app below). If one window moved back and forth between the ball's and the card's positions, the system would turn the move into a sliding animation
     * (Android's stock window move animation), making it look like the ball sliding back from the middle to the edge and the card sliding from the edge to the middle.
     */
    internal var window: OverlayWindow? = null
    internal var cardWindow: OverlayWindow? = null
    /** The fan-shaped window is above the card window; it is usually set to invisible and empty inside, and does not block the apps below.*/
    internal var arcWindow: OverlayWindow? = null
    /** Press and hold the panel when talking, which is under the window of the capsule (dark it without covering the capsule); it is usually empty and has no size. You can't press and hold to speak when you can't add it.*/
    internal var panelWindow: OverlayWindow? = null
    /** Which service instance the windows were added on; if the service changed, the old windows were already torn down with the old instance. */
    internal var windowOn: ScreenAccessibility? = null
    /** Adding windows has failed on this service instance: stop retrying and wait for the service to reconnect. */
    internal var failedOn: ScreenAccessibility? = null
    internal var tick: Job? = null
    internal val ticks = MutableStateFlow(0)
    internal var last: Snapshot? = null

    internal val _showing = MutableStateFlow(false)
    /** The capsule is really showing on a lit screen right now; the task service uses this to make "needs you" notifications quieter. */
    val showing: StateFlow<Boolean> = _showing.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start() {
        val screen = DeviceStateWatcher(context) { -1 }
        // The user tapped "quit completely": treat it as the switch being off until the user opens Claire again (nothing reappears until [resume] clears the flag)
        val mode = combine(flags.capsuleModeChanges(), flags.quitChanges()) { m, quit -> if (quit) CapsuleMode.Off else m }
        val fullscreen = combine(flags.capsuleHideFullscreenChanges(), ScreenAccessibility.instance, mode) { enabled, service, m ->
            service.takeIf { enabled && m != CapsuleMode.Off }
        }.flatMapLatest { service -> service?.overlays()?.fullscreenChanges() ?: flowOf(false) }
        scope.launch {
            combine(
                combine(
                    runs(),
                    combine(
                        mode,
                        flags.capsuleIdleOpacityChanges(),
                        flags.capsuleHideAtEdgeChanges(),
                        flags.capsuleCardScaleChanges(),
                    ) { m, opacity, hideAtEdge, cardScale -> RenderSettings(m, opacity, hideAtEdge, cardScale) },
                    foreground.visible, screen.locked, ScreenAccessibility.instance,
                ) { r, settings, f, l, a ->
                    Snapshot(r, settings.mode, f, l, a,
                        opacity = settings.opacity, hideAtEdge = settings.hideAtEdge, cardScale = settings.cardScale)
                }.combine(fullscreen) { s, full -> s.copy(fullscreen = full) },
                ticks,
                keeper.page,
                // The number of items the proactive capability judged worth a notice and that are unseen (only the count is needed)
                com.wangzan101.mika.proactive.NoticeHintList.unseenCount(context),
            ) { s, _, kept, notices -> s.copy(kept = kept, notices = notices) }
                // Which conversation does the user have open in Mika: If the conversation that the user has completed is open, the result will be seen.
                .combine(ConversationStore.shared(context).current) { s, current -> s.copy(viewing = (current as? CurrentChat.Open)?.id) }
                .collect(::render)
        }
        // The switch of "Long press the capsule to speak directly" has been changed: press and hold the capsule to immediately press the new one (see [applyDrag])
        scope.launch { flags.capsuleHoldToTalkChanges().collect { applyDrag() } }
        // The fixed four grids have been changed and arranged in the setting: when the fan shape is open, press the new four grids and re-assemble (do not move when it is folded to let it shrink completely)
        scope.launch { flags.capsuleSlotsChanges().collect { refreshMiniApps(); if (arcOpen && !arcClosing) layoutArc() } }
        // A new version of the mini application was saved (maybe the name was changed) and rolled back: the nailed box was renamed accordingly.
        scope.launch { com.wangzan101.mika.miniapp.MiniApps.get(context).changes.collect { refreshMiniApps() } }
        // When the talk panel comes out, it fills the entire screen (dark the back), and when it is closed, it is explicitly closed (see [syncPanelWindow])
        scope.launch { snapshotFlow { talk.active to talkCancellable() }.collect { syncPanelWindow() } }
        // Queue bar: The card shows how many items are left according to its own conversation.
        scope.launch { (context.applicationContext as MikaApp).followUpQueue.changes.collect { followUps = it } }
        // Once the post-stop summary has been written (or has failed to be), that turn has been merged into the conversation: re-read the recorded turns
        scope.launch { tasks.summarizing.collect { threadOf?.let(::loadPast) } }
        // A conversation was deleted: see [forget]
        scope.launch { ConversationStore.shared(context).deletions.collect(::forget) }
        // The title of this conversation on the card changed (the user renamed it in the sidebar, or the title finished generating in the background): the "Continue ‘…’" line at the top of the card follows
        scope.launch {
            val store = ConversationStore.shared(context)
            store.changes.collect { id ->
                if (id != threadOf) return@collect
                val title = withContext(Dispatchers.IO) { store.title(id) }
                if (id == threadOf && title != pastTitle) {
                    pastTitle = title
                    rebuildThread()
                }
            }
        }
        // Rotation: re-place by the recorded edge and ratio; the system may hand over the new size a little late, so place once more after a moment
        context.registerComponentCallbacks(object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                // The fan shape is placed at the position before the screen is rotated: directly collapse it (without the animation effect), and then click to expand it in the new position.
                closeArc(instant = true)
                // When the screen size is changed, the input method position recorded in the previous round will no longer count; wait for the next change of the input method window to record it again.
                cardImeTop = null
                place()
                scope.launch {
                    delay(ROTATE_SETTLE_MS)
                    place()
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        })
    }

    /** The user tapped "quit completely": tear down the overlay right away. The process may be restarted by the accessibility service, in which case the quit flag keeps it from drawing (see [start]). */
    fun stopNow() {
        quitConfirm = false
        hide(clearLastLook = true)
    }

    /** The user opened Claire again: the quit flag has been cleared, so draw again from the current state (used when the process was not killed and comes back to the foreground). */
    fun resume() {
        quitConfirm = false
        refresh()
    }

    internal data class RenderSettings(
        val mode: CapsuleMode,
        val opacity: CapsuleIdleOpacity,
        val hideAtEdge: Boolean,
        val cardScale: CapsuleCardScale,
    )

    internal data class Snapshot(
        val runs: List<CapsuleRun>, val mode: CapsuleMode, val mikaInForeground: Boolean, val locked: Boolean,
        val service: ScreenAccessibility?,
        /** The page left running in the background after the task ended. */
        val kept: KeptPage? = null,
        val opacity: CapsuleIdleOpacity = CapsuleIdleOpacity.DEFAULT,
        val notices: Int = 0,
        /** The scale level of the expanded card; changes take effect immediately (see [CardOverlay]). */
        val cardScale: CapsuleCardScale = CapsuleCardScale.DEFAULT,
        val hideAtEdge: Boolean = false,
        val fullscreen: Boolean = false,
        /** The user's currently open conversation in Mika (see [CapsuleInputs.viewing]).*/
        val viewing: String? = null,
    )

    /**
     * How each task looks right now. After wrapping up, a task is removed from [TaskCenterState.runs]; by then its state is already terminal,
     * and it is still carried here (until the task list changes again) so the model can register "done" and pause for a while; once it has paused, listing it again does not count.
     * Ones removed before reaching a terminal state (the service was destroyed) simply do not count.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun runs(): Flow<List<CapsuleRun>> {
        var previous = emptyList<TaskRun>()
        return tasks.runs.flatMapLatest { current ->
            val gone = previous.filter { r -> current.none { it === r } && !r.state.value.isActive() }
            previous = current
            val all = current + gone
            exchanges.keys.retainAll(all.map { it.key }.toSet())
            if (all.isEmpty()) flowOf(emptyList())
            else combine(all.map { r ->
                // At this moment, you are on the operation screen: you have your own virtual screen, or you are using the built-in browser (the card selects a task card or a dialogue card accordingly).
                // What is written on the card is the sentence for people to see ([TaskRun.shownGoal]): the data source and condition check goal are written for the model.
                combine(r.state, r.takeoverStage, r.activities, r.displayId, r.webOpen) { s, st, acts, display, web ->
                    CapsuleRun(
                        r.key, r.conversationId, s, st, r.shownGoal, exchange(r, s, acts),
                        runId = r.runId.value, onScreen = display >= 0 || web,
                    )
                }.combine(r.steers) { c, steers -> c.copy(steers = steers) }
            }) { it.toList() }.combine(takeoverQueue.changes) { list, _ ->
                // Ordering within the takeover queue: re-read when the queue changes (the item ahead handed back), so the next one becomes "needs you" immediately
                list.map { c ->
                    val owner = all.firstOrNull { it.key == c.key }?.takeover ?: return@map c
                    val ahead = takeoverQueue.ahead(owner)
                    if (ahead < 0) c else c.copy(queueAhead = ahead, queueBehind = takeoverQueue.behind(owner))
                }
            }
        }
    }

    internal fun exchange(r: TaskRun, s: TaskState, acts: List<RunEvent.Activity>): Exchange {
        val before = exchanges[r.key] ?: Exchange(r.shownGoal, emptyList(), ExchangeStatus.Working, live = true)
        return ChatViewModel.reduce(before.copy(activities = acts), s, ::appLabel, toolLabels::label).also { exchanges[r.key] = it }
    }

    /** Collapse the card once a demonstration starts, so it does not cover the spot the user needs to point at. */
    fun yieldToTeaching() {
        if (expanded) collapse()
    }

    /** Drag the card up and down by its title bar (horizontally centered and unmoved); on release the top ratio is recorded, and later expansions, card switches and rotations place it by that. */
    internal val cardDrag = object : OverlayDrag {
        override fun start() {
            dragging = true
            dragStartY = cardY
        }

        override fun move(dx: Float, dy: Float) {
            val w = cardWindow ?: return
            val a = cardArea() ?: return
            if (!dragging) return
            val base = area(ime = false) ?: a
            w.place(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, CardDocking.dragY(dragStartY, dy, base, a, cardFull(base), w.height)))
        }

        override fun end(dx: Float, dy: Float) {
            val w = cardWindow
            val a = cardArea()
            val was = dragging
            dragging = false
            if (!was || w == null || a == null) return
            val base = area(ime = false) ?: a
            val full = cardFull(base)
            cardFraction = CardDocking.release(CardDocking.dragY(dragStartY, dy, base, a, full, w.height), base, full)
            flags.setCapsuleCardFraction(cardFraction)
            place()
        }
    }

    /** Drag the capsule (horizontally and vertically) or the "You handle it" bar (vertically only); for the card see [cardDrag]. */
    internal val drag = object : OverlayDrag {
        override fun start() {
            val w = window ?: return
            val a = area() ?: return
            snap?.cancel()
            val wasHidden = edgeHidden || tuckPending
            // Caught just after collapsing, one frame before the half-circle switch: treat it as already hidden
            tuckPending = false
            // Set dragging first: the immediate wake() fades, and seeing a drag there it stops placing, so the window does not jump back to the docked position first.
            // Dragging out of the half-circle goes straight into place (the drag must follow the finger); tapping open and auto-hide still animate as usual
            dragging = true
            revealInstant = wasHidden
            wake()
            // The window always stays as large as the draggable ball (also when hidden, see [CapsuleEdge.tuckedOffset]):
            // dragging out only moves it without resizing, so the system runs no scale transition and it follows the finger from the first frame
            dragStartX = if (wasHidden) CapsuleDocking.tuckedX(dock.side, a, w.width)
                else CapsuleDocking.dockedX(dock.side, a, w.width)
            dragStartY = placedY
        }

        override fun move(dx: Float, dy: Float) {
            val w = window ?: return
            val a = area() ?: return
            if (!dragging) return
            val y = CapsuleDocking.fitY(dragStartY + dy.toInt(), a, w.height)
            if (isBar()) w.place(OverlayPlacement(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, y))
            else w.place(OverlayPlacement(Gravity.TOP or Gravity.LEFT, CapsuleDocking.dragX(dragStartX + dx.toInt(), a, w.width), y))
        }

        override fun end(dx: Float, dy: Float) {
            val w = window
            val a = area()
            if (!dragging || w == null || a == null) {
                dragging = false
                revealInstant = false
                return
            }
            dragging = false
            revealInstant = false
            val y = CapsuleDocking.fitY(dragStartY + dy.toInt(), a, w.height)
            if (isBar()) {
                barFraction = CapsuleDocking.fraction(y, a, dp(BAR_DP))
                place()
                return
            }
            val x = CapsuleDocking.dragX(dragStartX + dx.toInt(), a, w.width)
            val base = area(ime = false) ?: a
            dock = CapsuleDocking.release(x, y, w.width, w.height, a, base)
            flags.setCapsuleDock(dock)
            wake()
            snapTo(x, y, CapsuleDocking.dockedX(dock.side, a, w.width))
        }
    }

    /** A long press delivered by the ball's window: start talking, finger movement picks the target, and release finishes according to the target. */
    internal val talkHold = object : OverlayHold {
        override fun start(rawX: Float, rawY: Float) = beginTalk(byTouch = true)

        override fun move(rawX: Float, rawY: Float) {
            if (talk.byTouch) talk.move(rawX, rawY, dp(TARGET_SLOP_DP))
        }

        override fun end(rawX: Float, rawY: Float) {
            if (!talk.byTouch) return
            talk.finish(CapsuleVoice.drop(rawX, rawY, talk.cancelAt, talk.editAt, dp(TARGET_SLOP_DP)))
        }

        override fun cancel() {
            if (talk.byTouch) talk.abort()
        }
    }

    /** When "Long press the capsule to speak directly" is turned off, the long press will do nothing. It will not vibrate or speak, and it will not be regarded as a click.*/
    internal val ignoreHold = object : OverlayHold {
        override fun start(rawX: Float, rawY: Float) = Unit
        override fun move(rawX: Float, rawY: Float) = Unit
        override fun end(rawX: Float, rawY: Float) = Unit
        override fun cancel() = Unit
        override val haptic = false
    }

    internal val actions = object : CardActions {
        override fun collapse() = this@CapsuleController.collapse()
        override fun stop(runKey: String) = TaskService.cancel(context, runKey)
        override fun takeOver(runKey: String) {
            // Carries the ID of this wait just like "I'll handle it" on the notification: a tap on a wait that has already been replaced does not count
            TaskService.takeOver(context, waitKey = runFor(runKey)?.takeover?.waitKey, runKey = runKey)
            collapse()
        }
        override fun resume(runKey: String) = TaskService.resume(context, runKey)
        override fun answer(runKey: String, text: String) = TaskService.answer(context, text, runKey)
        override fun approve(runKey: String, requestKey: Int) = TaskService.approve(context, requestKey, runKey)
        override fun decline(runKey: String, requestKey: Int) = TaskService.decline(context, requestKey, runKey)
        override fun openMika(conversationId: String) {
            open(conversationId)
            collapse()
        }
        override fun zoom(on: Boolean) = this@CapsuleController.zoom(on)
        override fun openInput() = this@CapsuleController.openInput()
        override fun draft(text: String) {
            inputUi = inputUi.copy(draft = text)
        }
        override fun send() = this@CapsuleController.send()
        override fun freshChat(fresh: Boolean) = this@CapsuleController.freshChat(fresh)
        override fun loadEarlier() = this@CapsuleController.loadEarlier()
        override fun captureScreen() = captureForCard()
        override fun captureRegion() = startRegionCapture()
        override fun dropScreen() {
            inputUi = inputUi.copy(screen = null)
        }
        override fun setFollowUpMode(mode: FollowUpMode) {
            inputUi = inputUi.copy(followUpMode = mode)
        }
        override fun askQuit() {
            closeInput()
            // The confirmation card has no title bar of its own to drag, so do not use the previous card's position as the handle
            cardHandle = null
            applyDrag()
            quitConfirm = true
        }
        override fun cancelQuit() {
            quitConfirm = false
        }
        override fun quit() {
            com.wangzan101.mika.MikaQuit.quit(context)
        }
        override fun closeKeptPage() {
            keeper.close(KeptPageClose.User)
            collapse()
        }
        override fun teach() {
            openTeach(inputUi.draft.trim().takeIf { it.isNotEmpty() })
            collapse()
        }
        override fun voiceChat() {
            val intent = com.wangzan101.mika.task.TaskService.openAppIntent(context)
                .putExtra(com.wangzan101.mika.ui.MainActivity.EXTRA_OPEN_VOICE_CALL, true)
            runCatching { context.startActivity(intent) }
            collapse()
        }
        override fun hideCapsule() {
            // Same place as choosing "off" in Settings › Floating capsule: when the switch changes, render tears down the capsule and the card according to CapsuleModel (hide), while tasks and notifications are unaffected
            flags.setCapsuleMode(CapsuleMode.Off)
            android.widget.Toast.makeText(context, CardCopy.hiddenHint(tile = CapsuleTileService.isAvailable(context)), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    internal fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    internal companion object {
        const val TAG = "MikaCapsule"
        /** Distance of the visible capsule from the screen's left/right edges and from the status bar and the bottom. */
        const val EDGE_MARGIN_DP = 12
        const val TOP_GAP_DP = 8
        /** Window height of the capsule and of that bar including the shadow margin (used when placing the height by ratio). */
        const val PILL_DP = 40 + 16
        /**
         * Window size of the ball (round icon) including its shadow margin: the capsule window normally has this size and **does not shrink when hidden**,
         * it is merely moved off-screen leaving only [SLIVER_DP]; when it comes out the window size is unchanged, so the system runs no scale transition and dragging follows the finger from the first frame.
         */
        const val BALL_DP = 40 + 16
        /** Width of the half-circle left visible at the screen edge when hidden. */
        const val SLIVER_DP = 20
        const val BAR_DP = 48 + 16
        const val SNAP_MS = 220L
        /** After the collapse animation, wait one frame before switching to the half-circle; if no frame arrives within this time (overlay frames stopped), switch anyway. */
        const val TUCK_COMMIT_MS = 50L

        const val ROTATE_SETTLE_MS = 300L
        /**
         * The IME must shrink by this much (dp) at once to count as a different panel (emoji, handwriting and the like), letting the card restore itself; a pinyin candidate row or the toolbar
         * gaining or losing one row is nowhere near this height and is ignored, so the card does not keep resizing while typing (see [CapsuleDocking.tallestImeTop]).
         */
        const val IME_SHRINK_JUMP_DP = 120
        /** How far each of the two talk targets extends, so that a drag reaching it counts. */
        const val TARGET_SLOP_DP = 14
        /** How long the line flashed on the capsule stays: sent, not heard clearly, an error, or unavailable. */
        const val NOTE_SENT_MS = 1_500L
        const val NOTE_SHORT_MS = 2_000L
        const val NOTE_LONG_MS = 3_500L
        /** Before capturing, dismiss the IME from the card and wait at most this long for it to go down. */
        const val IME_GONE_MS = 700L
        const val IME_POLL_MS = 30L
    }
}

/**
 *Should the two windows of One and Card be displayed at this moment? After the card is finished, no matter which frame the animation stops, it cannot be displayed again. Move out of the way when the fan shape is open, and return as soon as the fan shape starts to close ([arcClosing])。
 * [launching]: I clicked on the fan to go to the entrance of the card, but the card has not come out yet (while reading the disk and typesetting): one keeps getting out of the way, and if it does not come back first, it will be pushed away by the card, and it looks like it is not clicked.
 */
internal data class CapsuleWindowVisibility(val capsule: Boolean, val card: Boolean)

internal fun capsuleWindowVisibility(
    expanded: Boolean, cardOut: Boolean, closing: Boolean, arcOpen: Boolean, arcClosing: Boolean = false, launching: Boolean = false,
): CapsuleWindowVisibility =
    CapsuleWindowVisibility(capsule = !launching && (!arcOpen || arcClosing) && (!expanded || !cardOut || closing), card = expanded)

/** A line briefly flashed on the capsule: [kind] decides the leading marker (a check when done, an exclamation when failed); tapping it opens Claire when [opensMika]; [id] differs per line (the capsule re-measures its width by it). */
internal data class CapsuleNote(val text: String, val kind: CapsuleKind, val opensMika: Boolean, val id: Int)
