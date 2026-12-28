package com.wangzan101.mika.skydive

import android.content.Context
import com.wangzan101.mika.R
import com.wangzan101.mika.cap.phone.skydive.SkydiveStage
import com.wangzan101.mika.cap.phone.skydive.SkydiveWebRtc
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveEnd
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveLive
import com.wangzan101.mika.core.cap.phone.skydive.SkydiveProtocol
import com.wangzan101.mika.core.cap.phone.skydive.signInForSkydive
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.SkydiveAccountStore
import com.wangzan101.mika.settings.ui.models.AndroidSignInBrowser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * What sits behind the live control page: sign in, open a virtual screen ([SkydiveStage]), connect Skydive ([SkydiveLive]), stop / your takeover / hand back.
 * One per process: when the user goes to the browser to sign in, the page is not in the foreground and sign-in still completes; on leaving the page ([leave]) the screen and connection are released together.
 */
internal object SkydiveController {
    private const val TAG = "SkydiveController"

    enum class Phase { SignIn, SigningIn, NoPlan, NoPhone, Unsupported, Connecting, Live, Paused, Ended }

    /** Why paused: user pressed it, idle for a while, Claire went to background (auto-resumes on return). */
    enum class PauseReason { Manual, Idle, Background }

    /** Connected but idle this long (you didn't speak, type or touch the screen, and it isn't working) auto-pauses: staying connected burns quota. */
    const val IDLE_PAUSE_MS = 120_000L
    /** Mic level above this counts as you speaking. */
    private const val SPEAKING_LEVEL = 0.12f
    /** Played-back audio above this counts as Skydive talking. */
    const val SKYDIVE_TALKING = 0.04f
    val speakLevel get() = SkydiveWebRtc.speakLevel

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _phase = MutableStateFlow(Phase.SignIn)
    val phase: StateFlow<Phase> = _phase.asStateFlow()
    /** One-line reason on end / sign-in failure. */
    private val _problem = MutableStateFlow<String?>(null)
    val problem: StateFlow<String?> = _problem.asStateFlow()
    private val _live = MutableStateFlow<SkydiveLive?>(null)
    val live: StateFlow<SkydiveLive?> = _live.asStateFlow()
    private val _stage = MutableStateFlow<SkydiveStage?>(null)
    val stage: StateFlow<SkydiveStage?> = _stage.asStateFlow()
    val fast = MutableStateFlow(false)
    val voice = MutableStateFlow(true)
    val mic = MutableStateFlow(false)
    private var connecting: Job? = null
    private var signingIn: Job? = null
    private val _pauseReason = MutableStateFlow<PauseReason?>(null)
    val pauseReason: StateFlow<PauseReason?> = _pauseReason.asStateFlow()
    @Volatile private var lastActivity = 0L

    /** Activity happened (speaking, typing, touching the screen, it is working): idle auto-pause restarts from now. */
    private fun touch() { lastActivity = System.currentTimeMillis() }

    private fun hasMicPermission(context: Context): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun resetMic() {
        mic.value = false
        SkydiveWebRtc.setMicOn(false)
    }

    /**
     * Pause: disconnect Skydive (no video pushed, no audio sent, no quota burned); the virtual screen and its apps stay, and resuming shows the same screen.
     */
    fun pause(reason: PauseReason) {
        if (_phase.value != Phase.Live && _phase.value != Phase.Connecting) return
        _pauseReason.value = reason
        _phase.value = Phase.Paused
        // Stop the wait-for-disconnect job first, then disconnect: otherwise it swaps the page to "disconnected" as soon as the connection ends
        val job = connecting
        connecting = null
        job?.cancel()
        _live.value?.close()
        _live.value = null
        resetMic()
        _stage.value?.context?.let { SkydiveWebRtc.routeToSpeaker(it, false) }
    }

    /** Resume: reconnect Skydive, same virtual screen as before. */
    fun resume(context: Context) {
        if (_phase.value != Phase.Paused) return
        _pauseReason.value = null
        connect(context)
    }

    /** Claire goes to background: pause if connected, auto-resume on return. */
    fun backgrounded() { if (_phase.value == Phase.Live || _phase.value == Phase.Connecting) pause(PauseReason.Background) }

    fun foregrounded(context: Context) { if (_phase.value == Phase.Paused && _pauseReason.value == PauseReason.Background) resume(context) }

    fun account(context: Context) = SkydiveAccountStore.get(context).account

    /** Enter page: sign in first if not signed in; if phone control was never set up ([phoneReady] false) say it isn't set up; otherwise open the screen and connect. */
    fun enter(context: Context, phoneReady: Boolean = true) {
        val app = context.applicationContext
        if (signingIn?.isActive == true) return
        if (SkydiveAccountStore.get(app).account.value == null) { _phase.value = Phase.SignIn; return }
        if (_live.value?.state?.value.let { it != null && it !is SkydiveLive.State.Ended }) return
        if (!phoneReady && _stage.value == null) { _phase.value = Phase.NoPhone; return }
        connect(app)
    }

    fun signIn(context: Context) {
        val app = context.applicationContext
        if (signingIn?.isActive == true) return
        val store = SkydiveAccountStore.get(app)
        val browser = AndroidSignInBrowser(app)
        _problem.value = null
        _phase.value = Phase.SigningIn
        signingIn = scope.launch {
            val ok = try {
                val account = withContext(Dispatchers.IO) {
                    signInForSkydive(store.auth, browser::open, { e -> browser.page(e?.let { tr(R.string.skydive_signin_failed) }) })
                }
                store.save(account)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MikaLog.w(TAG, "sign-in failed: ${e.javaClass.simpleName}: ${e.message?.takeWhole(80)}")
                _problem.value = tr(R.string.skydive_signin_failed)
                false
            }
            browser.returnToApp()
            if (ok) connect(app) else _phase.value = Phase.SignIn
        }
    }

    /** "Cancel" on the sign-in page: stop waiting on the browser; the local callback is closed with the coroutine. */
    fun cancelSignIn() {
        signingIn?.cancel()
        signingIn = null
        _problem.value = null
        _phase.value = Phase.SignIn
    }

    fun signOut(context: Context) {
        closeSession()
        SkydiveAccountStore.get(context).save(null)
        _phase.value = Phase.SignIn
    }

    /** Open the splash screen (if not yet) and connect to Skydive; if it can't connect, switch to the page matching the reason. */
    fun connect(context: Context) {
        val app = context.applicationContext
        connecting?.cancel()
        _live.value?.close()
        _live.value = null
        resetMic()
        _problem.value = null
        _phase.value = Phase.Connecting
        connecting = scope.launch {
            if (!withContext(Dispatchers.Default) { SkydiveWebRtc.supported(app) }) { _phase.value = Phase.Unsupported; return@launch }
            val stage = _stage.value ?: SkydiveStage.open(app, SkydiveHomeActivity::class.java.name)?.also { _stage.value = it }
            if (stage == null) { _phase.value = Phase.NoPhone; return@launch }
            val store = SkydiveAccountStore.get(app)
            val port = stage.port(
                ProviderStore.shortHttp,
                { fresh -> store.tokens.get(fresh) },
                mic = skydiveMicForConnect(hasMicPermission(app)),
            )
            val live = SkydiveLive(port, stage.screen, scope, model = { if (fast.value) SkydiveProtocol.FAST_MODEL else SkydiveProtocol.DEFAULT_MODEL })
            _live.value = live
            val ok = withContext(Dispatchers.IO) { live.start() }
            if (ok) {
                SkydiveWebRtc.setSpeakerOn(voice.value)
                SkydiveWebRtc.routeToSpeaker(app, true)
                // Voice is the star: if mic permission is granted, start listening right away; otherwise keep it off and don't start underlying recording
                val micOn = skydiveMicForConnect(hasMicPermission(app))
                mic.value = micOn
                SkydiveWebRtc.setMicOn(micOn)
                _phase.value = Phase.Live
                touch()
                // Auto-pause: speaking and it working both count as activity; when it's waiting for you to speak and there's no activity for a while, disconnect
                launch { SkydiveWebRtc.micLevel.collect { if (it > SPEAKING_LEVEL) touch() } }
                // Its speaking also counts as activity; record the first time we hear it (to see whether it actually speaks in this mode)
                launch {
                    var heard = false
                    SkydiveWebRtc.speakLevel.collect {
                        if (it > SKYDIVE_TALKING) {
                            touch()
                            if (!heard) { heard = true; android.util.Log.i(TAG, "heard skydive voice level=$it") }
                        }
                    }
                }
                launch { live.state.collect { if (it !is SkydiveLive.State.Idle) touch() } }
                launch {
                    while (true) {
                        kotlinx.coroutines.delay(5_000)
                        if (live.state.value is SkydiveLive.State.Idle && System.currentTimeMillis() - lastActivity > IDLE_PAUSE_MS) {
                            pause(PauseReason.Idle)
                            return@launch
                        }
                    }
                }
                // Connection dropped mid-way or the server closed: switch the page to "Disconnected" and offer reconnect
                ended(live.state.first { it is SkydiveLive.State.Ended } as SkydiveLive.State.Ended, store)
            } else {
                resetMic()
                ended(live.state.value as? SkydiveLive.State.Ended, store)
            }
        }
    }

    private fun ended(s: SkydiveLive.State.Ended?, store: SkydiveAccountStore) {
        // Pause is our own disconnect, not an error
        if (_phase.value == Phase.Paused) return
        resetMic()
        MikaLog.w(TAG, "skydive ended: ${s?.end} ${s?.detail?.takeWhole(120)}")
        _phase.value = when (s?.end) {
            SkydiveEnd.NotEligible -> Phase.NoPlan
            SkydiveEnd.SignInNeeded -> { store.save(null); Phase.SignIn }
            else -> { _problem.value = s?.detail ?: s?.end?.name; Phase.Ended }
        }
    }

    /** The last sentence the user said (typed); the big subtitle at the bottom of the stage shows it. */
    private val _lastSaid = MutableStateFlow("")
    val lastSaid: StateFlow<String> = _lastSaid.asStateFlow()
    val micLevel get() = SkydiveWebRtc.micLevel

    /** Apps installed on the phone (package name → name), used to find "which app was mentioned"; read once on first use. */
    @Volatile private var labels: List<Pair<String, String>>? = null

    /**
     * Say a sentence. When the sentence mentions an app installed on the phone, attach its exact name; whether to open it and which one is decided by Skydive by meaning,
     * it searches the name with Cmd+Space and presses Enter to open.
     */
    fun say(text: String) {
        touch()
        _lastSaid.value = text
        val live = _live.value ?: return
        val context = _stage.value?.context
        if (context == null) { live.say(text); return }
        scope.launch {
            val said = withContext(Dispatchers.IO) {
                withAppHint(text, mentionedApps(text, labels ?: appLabels(context).also { labels = it }))
            }
            live.say(said)
        }
    }

    private fun appLabels(context: Context): List<Pair<String, String>> {
        val pm = context.packageManager
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        val en = android.content.res.Configuration(context.resources.configuration).apply { setLocale(java.util.Locale.ENGLISH) }
        // One entry each for the Chinese name and the English name: both the Chinese word for WeChat and "WeChat" in the sentence are recognized
        return pm.queryIntentActivities(intent, 0).filter { it.activityInfo.packageName != context.packageName }
            .distinctBy { it.activityInfo.packageName }
            .flatMap { ri ->
                val label = ri.loadLabel(pm).toString()
                listOfNotNull(ri.activityInfo.packageName to label,
                    com.wangzan101.mika.skydive.ui.englishLabel(pm, ri, en, label)?.let { ri.activityInfo.packageName to it })
            }
    }
    fun stop() { _live.value?.stop() }

    /** The user touched the screen: Skydive pauses, and taps or swipes still land on the screen. */
    fun userTap(nx: Float, ny: Float) {
        touch()
        val stage = _stage.value ?: return
        _live.value?.takeIf { it.state.value is SkydiveLive.State.Working }?.pause()
        scope.launch { stage.userTap(nx, ny) }
    }

    fun userStroke(points: List<Triple<Float, Float, Long>>) {
        touch()
        val stage = _stage.value ?: return
        _live.value?.takeIf { it.state.value is SkydiveLive.State.Working }?.pause()
        scope.launch { stage.userStroke(points) }
    }

    fun giveBack() { _lastSaid.value = ""; _live.value?.resume(tr(R.string.skydive_resume_note)) }

    /** Speaker just tapped: true = turned on, false = muted; cleared after two seconds (the line under the screen briefly shows a note). */
    private val _soundNote = MutableStateFlow<Boolean?>(null)
    val soundNote: StateFlow<Boolean?> = _soundNote.asStateFlow()
    private var soundNoteJob: Job? = null

    fun setVoice(on: Boolean, note: Boolean = false) {
        voice.value = on
        SkydiveWebRtc.setSpeakerOn(on)
        if (note) {
            _soundNote.value = on
            soundNoteJob?.cancel()
            soundNoteJob = scope.launch { kotlinx.coroutines.delay(2000); _soundNote.value = null }
        }
    }
    fun setMic(context: Context, on: Boolean) {
        val next = skydiveMicAfterToggle(on, _phase.value, hasMicPermission(context)) ?: return
        if (next) touch()
        mic.value = next
        SkydiveWebRtc.setMicOn(next)
    }

    fun setFast(context: Context, on: Boolean) {
        if (fast.value == on) return
        fast.value = on
        if (_phase.value == Phase.Live) connect(context)
    }

    /** Leave the page: disconnect and release the screen. Keep it if sign-in is still running (the user is in the browser). */
    fun leave() {
        closeSession()
        if (signingIn?.isActive != true) _phase.value = Phase.SignIn
    }

    private fun closeSession() {
        _pauseReason.value = null
        _stage.value?.context?.let { SkydiveWebRtc.routeToSpeaker(it, false) }
        connecting?.cancel()
        _live.value?.close()
        _live.value = null
        _stage.value?.close()
        _stage.value = null
        resetMic()
        _lastSaid.value = ""
    }
}

/** Whether low-level audio recording capture may be enabled when the live control connection is established: only when RECORD_AUDIO permission is granted. */
internal fun skydiveMicForConnect(recordAudioGranted: Boolean): Boolean = recordAudioGranted

/**
 * Target state after toggling the microphone in live control (returning null means ignore this toggle):
 * Muting takes effect at any time; unmuting requires currently being in [SkydiveController.Phase.Live] and having been granted RECORD_AUDIO permission.
 */
internal fun skydiveMicAfterToggle(
    requested: Boolean,
    phase: SkydiveController.Phase,
    recordAudioGranted: Boolean,
): Boolean? = when {
    !requested -> false
    phase == SkydiveController.Phase.Live && recordAudioGranted -> true
    else -> null
}
