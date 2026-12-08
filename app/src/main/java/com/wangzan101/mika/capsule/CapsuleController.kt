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
 * 悬浮胶囊的接线:把各任务的状态([TaskCenterState.runs] 和每个 [TaskRun] 的状态、接管阶段、活动)、开关、
 * Mika 界面在不在前台([AppForeground])、屏幕亮没亮([DeviceStateWatcher])、无障碍服务在不在交给 [CapsuleModel],
 * 按它的结果经 [com.wangzan101.mika.cap.phone.a11y.OverlayHost] 加上、挪动或拆掉浮层窗口。
 * 点一颗或胶囊马上沿它停的那条边展开一圈扇形入口(见 [openArc]、[ArcOverlay]:一块浮层窗口,只盖扇形那片;再点胶囊、点扇形里按钮以外的地方或外面收起,
 * 扇形开着时一颗让开);有急事、App 已交到你手上时照旧直接展开卡片([CapsuleLauncher.opensArc]),扇形开着时变成急事就收起。
 * 扇形里的状态入口展开卡片([CapsuleCards] 定内容,只说一件事),点卡片外面、收起按钮或返回收回成一颗(看过的不再展开,模型记着);卡片和胶囊上的按钮都转成任务服务现有的动作。
 * 一颗和卡片各在一个窗口里、各待各的位置(见 [window]):展开时一颗那个窗口显式隐藏,卡片在自己的窗口里从那一颗的方位缩放、淡入,
 * 收起时缩回去,一颗再在边上冒出来([OverlayMotion]:只动图层,不挪窗口,也不逐帧改窗口大小)。
 * 读屏时胶囊上的「发送屏幕」操作([previewScreen])把用户此刻的屏幕截进那张卡片的输入框预览,
 * 不直接发出;用户看过预览、按发送后才和在卡片里发一句话走同一条路。卡片输入框左边的截屏按钮也挂在输入框上面,可以补一句再发。
 * 截的时候浮层先藏起来,截完再出来,一颗上闪一下。
 * 卡片底部的输入框点开时浮层才能接收键盘,发出、收起、点外面、按返回时马上还回去;输入法弹出时胶囊和卡片挪到它上面。
 * 长按一颗或胶囊说话(见 [CapsuleTalk]、[CapsuleVoicePanel]):按着时整屏压暗、胶囊旁边浮出面板和「取消」「改一改」两个落点,
 * 松开直接发给 [expand] 会展开的那张卡片(和发送屏幕同一套找目标),拖到「改一改」打开卡片、字在输入框里,拖到「取消」丢掉;
 * 发出、没听清、用不了时胶囊上闪一句([note])。面板在一颗那个窗口下面的另一个窗口里,不接触摸。
 * 卡片展开时才收那件事的画面(每秒至多 [PREVIEW_FPS] 张,没变不推)。平时是一颗图标,有事要说时展开成胶囊(模型定);
 * 可以拖,松手贴到最近的左边或右边;停的位置按边和高度比例记在 [FeatureFlags],转屏后按比例重新摆。
 * 开了贴边自动隐藏([CapsuleEdge])时缩成贴边半圆:窗口**一直是一颗那么大**,只是整块挪到屏幕外只留 [SLIVER_DP],
 * 换状态时只挪窗口、不改窗口尺寸(系统不会跑窗口缩放过渡)。收起先放收起动效([CapsuleOverlays]),点一下半圆照常
 * 展开,只有**从半圆拖出来**这一下直接到位、从第一帧就跟手。
 * 卡片左右居中(对话卡片固定高,任务卡片按内容高、最多一样高),按着标题栏上下拖,上边的比例另记一份,换卡片时上边不动;
 * 对话卡片的来回从 [ConversationStore] 读(和对话页同一份),
 * 操作过的 App 从那一轮的运行记录([RunStore])里读。
 * 浮层画不出来(服务刚断开、系统不让)时这个服务实例上不再重试,胶囊不出现,通知照旧。全部在主线程。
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
    /** 点开胶囊后的扇形(见 [openArc]):开着没有,此刻的按钮(从上到下),它们在扇形窗口里的位置。 */
    internal var arcOpen by mutableStateOf(false)
    internal var arcItems by mutableStateOf<List<ArcItem>>(emptyList())
    internal var arcFrame by mutableStateOf<ArcFrame?>(null)
    /** 扇形正在收起:按钮缩回胶囊里,胶囊已经回来,放完([arcClosed])才把扇形窗口藏起来;这时扇形里的按钮点了不算。 */
    internal var arcClosing by mutableStateOf(false)
    /** 展开扇形前胶囊那个窗口多大:扇形窗口把这块也盖住(见 [ArcFrame.cover])。 */
    internal var arcFoot: IntSize? = null
    /** 点了扇形里去卡片的入口、卡片还没出来(见 [launchCard]):胶囊一直让开,点它不算。[launchJob] 是那一下还在等的(读盘)。 */
    internal var launching by mutableStateOf(false)
    internal var launchJob: Job? = null

    /** A capture is in progress (the overlay is hidden): taps and further captures are ignored during it. */
    internal var capturing = false
    /** 正在进行的框选:胶囊收起、拆掉时随 [hide] 一起关掉(见 [RegionSession])。 */
    internal val regionSession = com.wangzan101.mika.capsule.region.RegionSession()
    /** 在卡片里发了话的那个对话:展开时跟着它的任务,好看到回答。 */
    internal var follow: String? = null
    /** The most recent conversation the idle card continues (read once when the idle icon is opened). */
    internal var idle: CardView.Chat? = null
    /**
     * 扇形入口指定的聊天卡片(见 [launchTarget]:有任务在进行时是新对话):展开着时卡片就是它,不经 [CapsuleCards.of] 挑。
     * 收起([resetCard])、在里面开始说了([startIn] 之后卡片跟着 [follow] 看回答)、胶囊变成急事时清掉。
     */
    internal var pinned: CardView.Chat? = null
    /** 卡片里此刻是常用任务的小列表(扇形里点了「常用任务」,见 [SavedCard]);和 [quitConfirm] 一样替掉卡片内容。 */
    /** 钉在四格里的小应用(编号 → 名字),后台读([refreshMiniApps]);还没读到为 null,那格照留、用「小应用」兜底。 */
    internal var miniAppNames: Map<String, String>? = null
    internal var savedList by mutableStateOf(false)
    /** 卡片里此刻在填一条常用任务的空(见 [FillCard]),填好发进 [pinned];和 [savedList] 一样替掉卡片内容、一起清掉。 */
    internal var savedFill by mutableStateOf<SavedFill?>(null)
    /** 卡片标题栏的电源按钮点过:卡片里换成「完全退出」的确认,不马上退。 */
    internal var quitConfirm by mutableStateOf(false)

    /** Hold-to-talk; [talkIdle] is the most recent conversation read when talking starts from the idle icon (what is said is sent to it). */
    internal val talk = CapsuleTalk(context, { (context.applicationContext as MikaApp).voice }, scope, ::spoken)
    internal var talkIdle: Deferred<CardView.Chat>? = null
    /** 从扇形「说话」开始的这一段说完发去哪(见 [beginTalk]);长按说话、读屏的「说话」时为 null,照旧按卡片挑。 */
    internal var talkInto by mutableStateOf<CardView.Chat?>(null)
    /** 胶囊上临时闪的一句(已发出、没听清、用不了);到时自己消失。 */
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
    /** 扇形那一块窗口,在卡片窗口上面;平时显式设为不可见、里面是空的,不挡下面的 App。 */
    internal var arcWindow: OverlayWindow? = null
    /** 长按说话时的面板,在一颗那个窗口下面(压暗不盖住胶囊);平时空着没有大小。加不上时不能长按说话。 */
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
                // 用户在 Mika 里开着哪个对话:开着办完那件的对话就算看过结果
                .combine(ConversationStore.shared(context).current) { s, current -> s.copy(viewing = (current as? CurrentChat.Open)?.id) }
                .collect(::render)
        }
        // 「长按胶囊直接说话」开关变了:长按马上按新的来(见 [applyDrag])
        scope.launch { flags.capsuleHoldToTalkChanges().collect { applyDrag() } }
        // 设置里换了、排了固定四格:扇形开着时按新的四格重拼(正在收起时不动,让它缩完)
        scope.launch { flags.capsuleSlotsChanges().collect { refreshMiniApps(); if (arcOpen && !arcClosing) layoutArc() } }
        // 小应用存了新版本(可能改了名)、回退了:钉着的那格跟着换名字
        scope.launch { com.wangzan101.mika.miniapp.MiniApps.get(context).changes.collect { refreshMiniApps() } }
        // 说话面板出来时铺满整屏(压暗背后),收起时显式收掉(见 [syncPanelWindow])
        scope.launch { snapshotFlow { talk.active to talkCancellable() }.collect { syncPanelWindow() } }
        // 排队条:卡片按自己的对话显示还有几件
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
                // 扇形按转屏前的位置摆的:直接收起(不放动效),再点一下按新的位置展开
                closeArc(instant = true)
                // 屏幕尺寸换了,上一轮记的输入法位置不再作数;等输入法窗口的下一次变化重新记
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
        /** 用户在 Mika 里此刻开着的对话(见 [CapsuleInputs.viewing])。 */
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
                // 此刻在操作画面:有自己的虚拟屏,或正在用内置浏览器(卡片据此选任务卡片还是对话卡片)。
                // 卡片上写的是给人看的那句([TaskRun.shownGoal]):数据来源、条件检查的 goal 是写给模型的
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

    /** 关了「长按胶囊直接说话」时的长按:截下来什么都不做,不震、不说话,也不当成点了一下。 */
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
 * 一颗和卡片两个窗口此刻该不该显示;卡片收尾完成后无论动画停在哪一帧都不能再显示。扇形开着时一颗让开,扇形一开始收起([arcClosing])就回来。
 * [launching]:点了扇形里去卡片的入口,卡片还没出来(在读盘、在排版):一颗一直让开,不先回来再被卡片顶走、看着像没点上。
 */
internal data class CapsuleWindowVisibility(val capsule: Boolean, val card: Boolean)

internal fun capsuleWindowVisibility(
    expanded: Boolean, cardOut: Boolean, closing: Boolean, arcOpen: Boolean, arcClosing: Boolean = false, launching: Boolean = false,
): CapsuleWindowVisibility =
    CapsuleWindowVisibility(capsule = !launching && (!arcOpen || arcClosing) && (!expanded || !cardOut || closing), card = expanded)

/** A line briefly flashed on the capsule: [kind] decides the leading marker (a check when done, an exclamation when failed); tapping it opens Claire when [opensMika]; [id] differs per line (the capsule re-measures its width by it). */
internal data class CapsuleNote(val text: String, val kind: CapsuleKind, val opensMika: Boolean, val id: Int)
