package com.wangzan101.mika.assistant

import com.wangzan101.mika.core.workspace.runSuspendCatching
import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.assistant.ui.AssistantPanel
import com.wangzan101.mika.cap.phone.a11y.OverlayOwners
import com.wangzan101.mika.cap.phone.a11y.applyShareChoice
import com.wangzan101.mika.capsule.CapsuleTalk
import com.wangzan101.mika.capsule.CapsuleVoice
import com.wangzan101.mika.capsule.handIn
import com.wangzan101.mika.chat.ui.screenThumbnail
import com.wangzan101.mika.core.screen.user.CapturedScreen
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.voice.HoldToTalk
import com.wangzan101.mika.voice.SpeechFailure
import com.wangzan101.mika.voice.ui.VoiceCopy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the panel looks like at the moment (Compose state, only changed in the main thread).*/
internal class AssistantUi {
    /** This screen has been captured and organized; if it is not captured (the front desk is Claire and the App cannot be recognized), it is null.*/
    class Screen(val shot: CapturedScreen, val thumb: ImageBitmap?)

    var draft by mutableStateOf("")
    /** Still waiting for the system to send the interface structure and screenshots, or sorting them out.*/
    var collecting by mutableStateOf(false)
    var screen by mutableStateOf<Screen?>(null)
    /** The user clicked "Don't attach this screen".*/
    var attach by mutableStateOf(true)
    /** The apps on this screen are in the banned list: package name and name, waiting for the user to release them on the panel.*/
    var shareBlocked by mutableStateOf<Pair<String, String>?>(null)
    /** There is a prompt on the panel (I didn’t hear it clearly, the voice can’t be used...); [noteOpensMika] Click it to open Claire.*/
    var note by mutableStateOf<String?>(null)
    var noteOpensMika by mutableStateOf(false)

    fun reset(collecting: Boolean) {
        draft = ""
        this.collecting = collecting
        screen = null
        attach = true
        shareBlocked = null
        note = null
        noteOpensMika = false
    }
}

/**
 * When Claire is the default digital assistant, the user long presses the power button/home button and swipes from the bottom corner of the screen to call: Draw a small panel in the window provided by the system to the assistant
 * (Do not "display on top of other applications" or rely on floating capsules). Accept the front-end interface structure and screenshots handed over by the system and organize them into "this screen" ([AssistScreen]),
 * The user says a sentence (press and hold to speak, click dictation, the same set as the capsule [CapsuleTalk]) or type, and send it to Claire: it goes the same way as double-clicking the capsule to send the screen ([handIn])。
 *After sending, the panel is retracted, and the answers are in capsule cards and conversations. See。
 */
class AssistantSession(context: Context) : VoiceInteractionSession(context) {
    private val app get() = context.applicationContext as MikaApp
    private val owners = OverlayOwners()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val ui = AssistantUi()
    internal val talk by lazy { CapsuleTalk(context, { app.voice }, scope, ::spoken) }
    /** This time, you click to start dictation (after speaking, the word enters the input box); press and release the key to send directly.*/
    private var tapMode = false

    /** What the system handed over when called this time; [round] adds one each time it is called, and the last result that was late does not count.*/
    private var round = 0
    private val states = ArrayList<AssistState>()
    private var expected = -1
    private var screenshot: Bitmap? = null
    private var screenshotArrived = false
    private var wantsAssist = false
    private var wantsScreenshot = false
    private var waiting: Job? = null
    private var building: Deferred<Unit>? = null

    override fun onCreate() {
        super.onCreate()
        owners.start()
        // The content itself gives way according to the system bar and input method (see imePadding in the panel)
        window?.window?.let {
            WindowCompat.setDecorFitsSystemWindows(it, false)
            it.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
    }

    override fun onCreateContentView(): View = ComposeView(AppLanguage.wrap(context)).apply {
        setViewTreeLifecycleOwner(owners)
        setViewTreeSavedStateRegistryOwner(owners)
        setViewTreeViewModelStoreOwner(owners)
        setContent {
            MikaTheme {
                AssistantPanel(
                    ui, talk,
                    onSend = { send(null) },
                    onDismiss = ::hide,
                    onMicTap = ::micTap,
                    onHoldStart = { begin(byTouch = true) },
                    onHoldEnd = { talk.finish(CapsuleVoice.Drop.Send) },
                    onShareChoice = ::allowShare,
                    onOpenMika = ::openMika,
                )
            }
        }
    }

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        round++
        states.clear()
        expected = -1
        screenshot = null
        screenshotArrived = false
        building = null
        wantsAssist = showFlags and SHOW_WITH_ASSIST != 0
        wantsScreenshot = showFlags and SHOW_WITH_SCREENSHOT != 0
        ui.reset(collecting = wantsAssist || wantsScreenshot)
        waiting?.cancel()
        // The system did not hand over everything (the user turned off "use text on the screen" in the system, etc.) and did not keep waiting.
        if (ui.collecting) waiting = scope.launch {
            delay(WAIT_MS)
            build()
        }
    }

    override fun onHandleAssist(state: AssistState) {
        states += state
        expected = state.count
        collected()
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        this.screenshot = screenshot
        screenshotArrived = true
        collected()
    }

    private fun collected() {
        val assistDone = !wantsAssist || (expected >= 0 && states.size >= expected)
        val shotDone = !wantsScreenshot || screenshotArrived
        if (assistDone && shotDone) build()
    }

    /** The things handed in are organized into this screen (in the background) and put into the panel. Only sort it out once.*/
    private fun build() {
        if (building != null || !ui.collecting) return
        waiting?.cancel()
        val r = round
        val st = states.toList()
        val bmp = screenshot
        building = scope.async {
            val shot = runSuspendCatching { AssistScreen.build(context, st, bmp) }
                .onFailure { MikaLog.w(TAG, "could not read the screen", it) }.getOrNull()
            if (r != round) return@async
            ui.collecting = false
            shot ?: return@async
            val thumb = withContext(Dispatchers.Default) { shot.jpeg?.let(::screenThumbnail) }
            ui.screen = AssistantUi.Screen(shot, thumb)
            val access = app.appAccess.current()
            shot.sourcePackages.firstOrNull { !access.canShare(it) }?.let { pkg ->
                ui.shareBlocked = pkg to (shot.screen.appLabel ?: pkg)
            }
        }
    }

    /** "Only allow screen sharing" and "Remove from banned list" on the panel: the same set of options as the question that pops up when taking a screenshot of the capsule.*/
    private fun allowShare(choice: Int) {
        val (pkg, _) = ui.shareBlocked ?: return
        if (runCatching { applyShareChoice(choice, pkg, app.appAccess) }.getOrDefault(false)) ui.shareBlocked = null
    }

    /**
     * Send: Wait for this screen to be sorted out (use the one that has arrived first while waiting for the system), and then attach it after it is released; no words or screen will be sent.
     * During teaching the panel stays (the hint is given by [handIn]).
     */
    private fun send(spoken: String?) {
        val words = (spoken ?: ui.draft).trim()
        scope.launch {
            if (ui.collecting) build()
            building?.await()
            val shot = ui.screen?.shot?.takeIf { ui.attach && ui.shareBlocked == null }
            if (words.isEmpty() && shot == null) return@launch
            val label = words.ifEmpty { tr(R.string.assistant_this_screen) }
            val ok = app.capsule.handIn(shot, words) { kind ->
                Toast.makeText(context, CapsuleVoice.sent(kind, label), Toast.LENGTH_SHORT).show()
            }
            if (ok) {
                ui.draft = ""
                hide()
            }
        }
    }

    private fun micTap() {
        if (talk.active && !talk.released) {
            talk.finish(CapsuleVoice.Drop.Edit)
            return
        }
        begin(byTouch = false)
        tapMode = true
    }

    private fun begin(byTouch: Boolean) {
        tapMode = false
        ui.note = null
        when (talk.begin("", byTouch)) {
            CapsuleTalk.Begin.Started -> Unit
            CapsuleTalk.Begin.NoPermission -> note(tr(R.string.capsule_voice_need_mic), opensMika = true)
            is CapsuleTalk.Begin.Unavailable -> note(tr(R.string.capsule_voice_not_ready), opensMika = true)
        }
    }

    /** When you have finished speaking: click on the dictated word to enter the input box, press and hold to speak directly; if you do not hear clearly or make an error, a sentence will be said on the panel (the saying is the same as the capsule).*/
    private fun spoken(drop: CapsuleVoice.Drop, state: HoldToTalk.State) {
        val tapped = tapMode
        tapMode = false
        when (state) {
            is HoldToTalk.State.Done -> {
                val text = HoldToTalk.join(ui.draft.trim(), state.text)
                if (tapped || drop == CapsuleVoice.Drop.Edit) ui.draft = text else send(text)
            }
            is HoldToTalk.State.Problem -> when (val why = state.why) {
                null -> note(VoiceCopy.NO_MATCH, opensMika = false)
                SpeechFailure.NoPermission -> note(tr(R.string.capsule_voice_need_mic), opensMika = true)
                is SpeechFailure.ServiceNoPermission -> note(tr(R.string.capsule_voice_service_need_mic), opensMika = true)
                is SpeechFailure.Unavailable -> note(tr(R.string.capsule_voice_not_ready), opensMika = true)
                else -> note(VoiceCopy.failure(why), opensMika = false)
            }
            else -> Unit
        }
    }

    private fun note(text: String, opensMika: Boolean) {
        ui.note = text
        ui.noteOpensMika = opensMika
    }

    /** Open Claire (recording permissions and voice settings are handled there), and the panel is closed.*/
    private fun openMika() {
        context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        hide()
    }

    override fun onHide() {
        talk.abort()
        waiting?.cancel()
        super.onHide()
    }

    override fun onDestroy() {
        talk.abort()
        scope.cancel()
        owners.destroy()
        super.onDestroy()
    }

    private companion object {
        const val TAG = "MikaAssistant"
        /** It can take up to this long to wait for the system to hand over the interface structure and screenshots.*/
        const val WAIT_MS = 2_500L
    }
}
