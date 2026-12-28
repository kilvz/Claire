package com.wangzan101.mika.ui

import com.wangzan101.mika.diag.MikaLog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.MotionEvent
import android.widget.Toast
import com.wangzan101.mika.cap.phone.a11y.isSelfInput
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.lifecycleScope
import com.wangzan101.mika.BuildConfig
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.about.Diagnostics
import com.wangzan101.mika.about.DiagnosticsCollector
import com.wangzan101.mika.about.MikaLinks
import com.wangzan101.mika.about.QrImage
import com.wangzan101.mika.about.ReleaseInfo
import com.wangzan101.mika.about.StarPromptPolicy
import com.wangzan101.mika.about.StarPromptState
import com.wangzan101.mika.browser.UserBrowser
import com.wangzan101.mika.calls.CallStandbyRecoveryJob
import com.wangzan101.mika.calls.activeVoiceProfile
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.sandbox.AttachmentFailure
import com.wangzan101.mika.cap.phone.setup.DeveloperSettings
import com.wangzan101.mika.cap.phone.setup.PairingNotifier
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.CurrentChat
import com.wangzan101.mika.chat.SharedDraft
import com.wangzan101.mika.chat.SharedDraftImporter
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.core.learn.replay.restored
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.i18n.AppLanguage
import com.wangzan101.mika.memory.MemoryRuntime
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.SystemStatusMonitor
import com.wangzan101.mika.task.TaskService
import com.wangzan101.mika.ui.components.KeyboardDismissArea
import com.wangzan101.mika.ui.components.SubPage
import com.wangzan101.mika.ui.components.glassSource
import com.wangzan101.mika.ui.components.rememberGlassBackdrop
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.animationsOff
import com.wangzan101.mika.ui.theme.appearanceDark
import com.wangzan101.mika.ui.theme.systemBarsFor
import com.wangzan101.mika.voicecall.ui.VoiceCallDeps
import com.wangzan101.mika.task.screenConversations
import com.wangzan101.mika.voicecall.ui.VoiceCallBar
import com.wangzan101.mika.voicecall.ui.VoiceCallHost
import com.wangzan101.mika.voicecall.ui.VoiceCallScreen
import com.wangzan101.mika.voicecall.ui.liveCall
import com.wangzan101.mika.voicecall.ui.rememberVoiceCallController
import com.wangzan101.mika.voicecall.VoiceCallService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.mika.about.ui.AboutCopy
import com.wangzan101.mika.about.ui.AboutScreen
import com.wangzan101.mika.about.ui.LicensesScreen
import com.wangzan101.mika.about.ui.StarPromptDialog
import com.wangzan101.mika.about.ui.UpdateMirrorsScreen
import com.wangzan101.mika.about.ui.UpdateReadyCapsule
import com.wangzan101.mika.about.ui.UpdateSheet
import com.wangzan101.mika.backup.BackupRestoreGate
import com.wangzan101.mika.backup.ui.BackupRestoredDialog
import com.wangzan101.mika.browser.ui.BrowserScreen
import com.wangzan101.mika.calls.ui.CallModeScreen
import com.wangzan101.mika.calls.ui.CallSettingsScreen
import com.wangzan101.mika.chat.ui.AttachFiles
import com.wangzan101.mika.chat.ui.ChatScreen
import com.wangzan101.mika.chat.ui.ChatWithDrawer
import com.wangzan101.mika.chat.ui.ShareContent
import com.wangzan101.mika.chat.ui.SourceScreen
import com.wangzan101.mika.chat.ui.SourceViewModel
import com.wangzan101.mika.chat.ui.draft
import com.wangzan101.mika.chat.ui.isShareIntent
import com.wangzan101.mika.chat.ui.readShare
import com.wangzan101.mika.chat.ui.shareCanRead
import com.wangzan101.mika.files.ui.FileLibraryScreen
import com.wangzan101.mika.memory.ui.MemoryDataScreen
import com.wangzan101.mika.memory.ui.rememberMemoryViewModel
import com.wangzan101.mika.memory.ui.MemoryPart
import com.wangzan101.mika.settings.ui.Fix
import com.wangzan101.mika.settings.ui.PersonaScreen
import com.wangzan101.mika.settings.ui.PhoneSetupScreen
import com.wangzan101.mika.settings.ui.SettingsPage
import com.wangzan101.mika.settings.ui.SettingsModelRoute
import com.wangzan101.mika.settings.ui.SettingsScreen
import com.wangzan101.mika.settings.ui.UsageScreen
import com.wangzan101.mika.settings.ui.models.ImageModelScreen
import com.wangzan101.mika.settings.ui.models.VideoModelScreen
import com.wangzan101.mika.settings.ui.models.ModelSetupScreen
import com.wangzan101.mika.settings.ui.models.ModelsScreen
import com.wangzan101.mika.settings.ui.models.refresh
import com.wangzan101.mika.setup.ui.Onboarding
import com.wangzan101.mika.setup.ui.OnboardingState
import com.wangzan101.mika.setup.ui.OnboardingStep
import com.wangzan101.mika.setup.ui.WelcomeScreen
import com.wangzan101.mika.task.ui.PlansScreen
import com.wangzan101.mika.task.ui.RunTimelineScreen
import com.wangzan101.mika.task.ui.RunTimelineViewModel
import com.wangzan101.mika.task.ui.TaskPlaybackScreen
import com.wangzan101.mika.task.ui.TaskReportScreen
import com.wangzan101.mika.task.ui.TaskReportViewModel
import com.wangzan101.mika.teach.ui.TeachScreen
import com.wangzan101.mika.voice.ui.RealtimeVoiceScreen
import com.wangzan101.mika.voice.ui.SpeechModelScreen
import com.wangzan101.mika.voice.ui.VoiceCatalogScreen
import com.wangzan101.mika.voice.ui.VoiceModelScreen
import com.wangzan101.mika.voice.ui.VoiceServicesScreen

class MainActivity : ComponentActivity() {
    private lateinit var monitor: SystemStatusMonitor
        private set
    private var requestedConversation by mutableStateOf<String?>(null)
    private var requestedCalls by mutableStateOf(false)
    private var requestedCallHistoryId by mutableStateOf<String?>(null)
    private var voiceCallSignal by mutableIntStateOf(0)
    private var requestedCallStandby by mutableStateOf(false)
    private var openTeach by mutableStateOf(false)
    private var requestedSharedDraft by mutableStateOf<SharedDraftRequest?>(null)
    private var shareJob: Job? = null
    private var shareSerial = 0L
    private var shareInCurrent = false
    private var shareHandled = false
    private var verifiedShareUris: List<String> = emptyList()

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // When the user has chosen "don't ask again" the system stops showing the prompt, so the only way is to enable it in settings
        if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) openNotificationSettings()
        monitor.refresh()
    }

    // Android 12 and earlier: apply the language chosen in the app; from 13 on the system applies it itself
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLanguage.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            (application as MikaApp).chat.cancelPendingSharedDraft()
        }
        requestedConversation = intent.getStringExtra(EXTRA_OPEN_CONVERSATION)
        requestedCalls = intent.getBooleanExtra(EXTRA_OPEN_CALLS, false)
        requestedCallHistoryId = intent.getStringExtra(EXTRA_CALL_HISTORY_ID)
        takeVoiceCall(intent)
        takeCallStandby(intent)
        takeTeach(intent)
        shareInCurrent = savedInstanceState?.getBoolean(STATE_SHARE_IN_CURRENT, false) ?: false
        shareHandled = savedInstanceState?.getBoolean(STATE_SHARE_HANDLED, false) ?: false
        verifiedShareUris = savedInstanceState?.getStringArrayList(STATE_VERIFIED_SHARE_URIS).orEmpty()
        // An already handled share is not triggered again on rotation/recreation; a genuine cold-start share or an unfinished background share is still accepted.
        if (!shareHandled && (savedInstanceState == null || isShareIntent(intent))) {
            receiveShare(intent, inCurrentConversation = shareInCurrent)
        }
        if (!shareHandled) takeDraftText(intent)
        monitor = SystemStatusMonitor(this, PhoneServices.of(this).shellControl)
        val store = ProviderStore.get(this)
        setContent {
            // Appearance follows settings and switches immediately; the tint of the system bar icons follows the interface
            val dark = appearanceDark()
            LaunchedEffect(dark) { systemBarsFor(dark) }
            MikaTheme(dark = dark, reduceMotion = animationsOff(this)) {
                // A tap or drag outside the input field dismisses the keyboard, uniformly across the whole app
                KeyboardDismissArea(Modifier.fillMaxSize()) {
                    MikaRoot(
                        store, monitor, ::perform, requestedConversation, { requestedConversation = null },
                        requestedCalls, requestedCallHistoryId, { requestedCalls = false; requestedCallHistoryId = null },
                        voiceCallSignal,
                        requestedSharedDraft,
                        onSharedDraftOpened = { accepted, draft ->
                            requestedSharedDraft = null
                            shareHandled = true
                            // After handling, swap the intent out so a later rotation doesn't treat this share as a new one or show the failure toast twice.
                            setIntent(Intent(this@MainActivity, MainActivity::class.java))
                            if (!accepted) {
                                (application as MikaApp).sharedDrafts.discard(draft.attachments)
                                Toast.makeText(this@MainActivity, R.string.share_draft_failed, Toast.LENGTH_SHORT).show()
                            }
                        },
                        openTeach = openTeach,
                        onTeachOpened = { openTeach = false },
                        requestedCallStandby = requestedCallStandby,
                        onCallStandbyOpened = { requestedCallStandby = false },
                    )
                }
            }
        }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean = ev.isSelfInput() || super.dispatchTouchEvent(ev)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (Build.VERSION.SDK_INT >= 35) {
            setIntent(intent, runCatching { currentCaller }.getOrNull())
        } else {
            setIntent(intent)
        }
        val app = application as MikaApp
        shareJob?.cancel()
        requestedConversation = intent.getStringExtra(EXTRA_OPEN_CONVERSATION)
        requestedCalls = intent.getBooleanExtra(EXTRA_OPEN_CALLS, false)
        requestedCallHistoryId = intent.getStringExtra(EXTRA_CALL_HISTORY_ID)
        if (requestedConversation != null || intent.getBooleanExtra(EXTRA_OPEN_TEACH, false)) {
            app.chat.cancelPendingSharedDraft()
        }
        takeVoiceCall(intent)
        takeCallStandby(intent)
        takeTeach(intent)
        requestedSharedDraft?.let { app.sharedDrafts.discard(it.draft.attachments) }
        requestedSharedDraft = null
        // Share received while the UI is already alive in the background: put it into the currently open conversation instead of starting a new one.
        shareInCurrent = true
        shareHandled = false
        verifiedShareUris = emptyList()
        receiveShare(intent, inCurrentConversation = true)
        takeDraftText(intent)
    }

    /**Elsewhere ("Ask Claire" in the mini application), you need to open a new conversation and prefill the input box: follow the same path as the shared text, and replace the intent after processing.*/
    private fun takeDraftText(intent: Intent) {
        val text = intent.getStringExtra(EXTRA_DRAFT_TEXT)?.takeIf { it.isNotBlank() } ?: return
        requestedSharedDraft = SharedDraftRequest(SharedDraft("", text), ++shareSerial, inCurrentConversation = false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_SHARE_IN_CURRENT, shareInCurrent)
        outState.putBoolean(STATE_SHARE_HANDLED, shareHandled)
        if (!shareHandled && verifiedShareUris.isNotEmpty()) {
            outState.putStringArrayList(STATE_VERIFIED_SHARE_URIS, ArrayList(verifiedShareUris))
        }
    }

    private fun rejectShare() {
        shareHandled = true
        setIntent(Intent(this, MainActivity::class.java))
        Toast.makeText(this, R.string.share_draft_failed, Toast.LENGTH_SHORT).show()
    }

    private fun receiveShare(intent: Intent, inCurrentConversation: Boolean) {
        val content = readShare(intent) ?: return
        shareJob?.cancel()
        when (content) {
            ShareContent.Rejected -> rejectShare()
            is ShareContent.Text -> requestedSharedDraft = SharedDraftRequest(SharedDraft("", content.text), ++shareSerial, inCurrentConversation)
            is ShareContent.Files -> {
                val uriStrings = content.uris.map { it.toString() }
                if (verifiedShareUris != uriStrings && content.uris.any { !shareCanRead(intent, it, content.clipUris) }) {
                    return rejectShare()
                }
                verifiedShareUris = uriStrings
                shareJob = lifecycleScope.launch {
                    //What is shared is a skill (SKILL.md, .skill, or zip with SKILL.md): directly open the "Import Skills" preview without entering the dialogue
                    if (content.uris.size == 1) {
                        val skill = withContext(Dispatchers.IO) {
                            runCatching { com.wangzan101.mika.skills.SkillImportFlow.readUri(this@MainActivity, content.uris[0]) }.getOrNull()
                                ?.takeIf { (name, bytes) -> com.wangzan101.mika.skills.SkillImportFlow.looksLikeSkill(name, bytes) }
                        }
                        if (skill != null) {
                            shareHandled = true
                            setIntent(Intent(this@MainActivity, MainActivity::class.java))
                            com.wangzan101.mika.memory.MemoryRuntime.of(this@MainActivity).requestOpen(com.wangzan101.mika.memory.MemoryOpen(
                                import = com.wangzan101.mika.skills.ui.SkillImportRequest(fileName = skill.first, bytes = skill.second)))
                            return@launch
                        }
                    }
                    val prepared = SharedDraftImporter(this@MainActivity, (application as MikaApp).sharedDrafts)
                        .attachments(content.text, content.uris, content.type)
                    if (prepared == null) rejectShare()
                    else requestedSharedDraft = SharedDraftRequest(
                        prepared.draft, ++shareSerial, inCurrentConversation,
                        rejected = prepared.failures, overLimit = content.overLimit,
                    )
                }
            }
        }
    }

    private var updateWatch: Job? = null

    override fun onStart() {
        super.onStart()
        // The owner opened Claire by hand: clear the "actively stopped in the system" record and re-schedule the periodic call-standby check under the existing grant
        CallStandbyRecoveryJob.onOwnerOpenedApp(application as MikaApp)
        monitor.start()
        // Silently check for a new version on every launch (only once if opened repeatedly within two minutes), and stay quiet on failure
        val app = application as MikaApp
        val check = app.updates.autoCheckInBackground()
        updateWatch = lifecycleScope.launch {
            check.join()
            app.automaticUpdates.watch(app.updates.state)
        }
        // The desktop connection is on but the service is gone (stopped by the system, or failed to come back from the background): bring it back while the UI is in the foreground
        (application as MikaApp).mcp.ensureRunning()
        //The same is true for the keep-alive service of remote channels: Android 12+ cannot pull up the backend, so go back to the frontend and make up for it.
        (application as MikaApp).channels.ensureRunning()
        //Due to the active ability of jumping over the crash at startup, the user manually opened it and added it.
        (application as MikaApp).resumeSkippedAutoStart()
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        monitor.refresh()
    }

    override fun onStop() {
        updateWatch?.cancel()
        monitor.stop()
        foreground = false
        super.onStop()
    }

    override fun onDestroy() {
        shareJob?.cancel()
        // Private copies not yet bound to a conversation are cleared when this receive ends; accepted drafts are restored by CurrentChat and are not deleted here.
        requestedSharedDraft?.let { (application as MikaApp).sharedDrafts.discard(it.draft.attachments) }
        requestedSharedDraft = null
        if (isFinishing) {
            (application as MikaApp).chat.cancelPendingSharedDraft()
        }
        super.onDestroy()
    }

    private val phone get() = PhoneServices.of(this)

    private fun perform(fix: Fix) {
        when (fix) {
            Fix.OpenAccessibility -> open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            Fix.OpenAppInfo -> open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
            Fix.AllowNotifications -> {
                val needsGrant = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                if (needsGrant) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) else openNotificationSettings()
            }
            Fix.OpenAttentionChannel -> openChannelSettings(TaskService.CHANNEL_ATTENTION)
            Fix.OpenResultChannel -> openChannelSettings(TaskService.CHANNEL_RESULT)
            Fix.OpenPairingChannel -> openChannelSettings(PairingNotifier.ensureChannel(this).id)
            Fix.AddModel -> Unit // the settings page handles it itself
            // Page changes are handled by MikaRoot
            Fix.OpenPhoneSetup, Fix.OpenPhoneHelper, Fix.RepairPhoneHelper -> Unit
            Fix.RetryPhoneHelper -> phone.pairing.scope.launch {
                phone.sharedShell.reconnect()
                phone.shellControl.retry()
            }
            Fix.OpenAboutPhone -> openFirst(DeveloperSettings.aboutPhone())
            Fix.OpenDeveloperOptions -> openFirst(DeveloperSettings.developerOptionsPage())
            Fix.OpenUsbDebugging -> openFirst(DeveloperSettings.usbDebuggingPage())
            Fix.OpenWirelessDebugging -> openFirst(DeveloperSettings.wirelessDebuggingPage())
            Fix.OpenWifi -> openFirst(DeveloperSettings.wifiPage())
        }
    }

    private fun appNotificationSettings() =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)

    private fun openNotificationSettings() = open(appNotificationSettings())

    /** Opens the settings page of a specific notification channel directly; falls back to the app's general notification page when the system has no such page. */
    private fun openChannelSettings(channelId: String) {
        val channelPage = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
        firstThatStarts(listOf(channelPage, appNotificationSettings())) { intent ->
            if (intent.resolveActivity(packageManager) == null) false
            else try { startActivity(intent); true } catch (e: ActivityNotFoundException) { false }
        }
    }

    /** Try them in order and use the first one that opens: not every device's settings pages accept the same entry point. */
    private fun openFirst(intents: List<Intent>) {
        val hit = intents.firstOrNull { it.resolveActivity(packageManager) != null } ?: intents.last()
        open(hit)
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            MikaLog.w(TAG, "no activity for ${intent.action}", e)
        }
    }

    private fun takeTeach(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_TEACH, false)) return
        openTeach = true
        (application as MikaApp).teach.prefill(intent.getStringExtra(EXTRA_TEACH_GOAL))
        intent.removeExtra(EXTRA_OPEN_TEACH)
    }

    /** Direct open from the capsule menu's "voice chat": signal +1 handed to the UI layer; removed after a single read so rotation doesn't trigger it again. */
    private fun takeVoiceCall(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_VOICE_CALL, false)) return
        voiceCallSignal++
        intent.removeExtra(EXTRA_OPEN_VOICE_CALL)
    }

    /** Standby notification "handle it" opens the phone page's standby check directly: a one-shot request, cleared after the phone page opens the check page; read once and removed, so rotation does not trigger it again. */
    private fun takeCallStandby(intent: Intent) {
        if (!intent.getBooleanExtra(EXTRA_OPEN_CALL_STANDBY, false)) return
        requestedCallStandby = true
        intent.removeExtra(EXTRA_OPEN_CALL_STANDBY)
    }

    companion object {
        const val EXTRA_OPEN_CONVERSATION = "open_conversation"
        /**Open a new conversation and prefill this text in the input box (do not send it).*/
        const val EXTRA_DRAFT_TEXT = "draft_text"
        const val EXTRA_OPEN_CALLS = "open_calls"
        const val EXTRA_CALL_HISTORY_ID = "call_history_id"
        const val EXTRA_OPEN_CALL_STANDBY = "open_call_standby"
        const val EXTRA_OPEN_TEACH = "open_teach"
        const val EXTRA_TEACH_GOAL = "teach_goal"
        const val EXTRA_OPEN_VOICE_CALL = "open_voice_call"
        private const val STATE_SHARE_IN_CURRENT = "share_in_current"
        private const val STATE_SHARE_HANDLED = "share_handled"
        private const val STATE_VERIFIED_SHARE_URIS = "verified_share_uris"
        private const val TAG = "MikaMain"

        /** Whether the main screen (chat) is currently visible in the foreground. Used to decide whether to post a completion notification when a task finishes (#731). */
        @Volatile var foreground: Boolean = false
    }
}

/**
 * Opening web links (GitHub, X, documentation and so on): Claire has its own browser, and web pages always open in a new tab there;
 * only non-web links (or when the built-in browser is not ready yet) are handed to the system.
 */
internal fun openInBrowser(context: Context, url: String) {
    val web = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
    if (web && InAppLinks.open?.invoke(url) == true) return
    openInSystemBrowser(context, url)
}

/** Entry point for opening a web page in the built-in browser, attached by the main UI when it is shown. */
internal object InAppLinks {
    @Volatile var open: ((String) -> Boolean)? = null
}

/** Always open with the system browser: sign-in authorization pages need to return to Claire, so they must use the system browser. */
internal fun openInSystemBrowser(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, AboutCopy.NO_BROWSER, Toast.LENGTH_SHORT).show()
    }
}

/** Package name of the GitHub Android app. */
private const val GITHUB_APP_PACKAGE = "com.github.android"

/** Open a GitHub link: if the GitHub app is installed, jump to the app (easier to tap Star); only fall back to the built-in browser if it's not installed or can't open it. */
internal fun openGitHub(context: Context, url: String) {
    if (context.packageManager.getLaunchIntentForPackage(GITHUB_APP_PACKAGE) != null) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            setPackage(GITHUB_APP_PACKAGE)
            addCategory(Intent.CATEGORY_BROWSABLE)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            // Installed, but this version can't handle the link; fall back to the built-in browser
        }
    }
    openInBrowser(context, url)
}

/** Tries [candidates] in order and stops at the first one that [start] succeeds for; returns false if none work. Not every device has every system settings page, so this is how we fall back to a generic page. */
internal fun <T> firstThatStarts(candidates: List<T>, start: (T) -> Boolean): Boolean = candidates.any(start)

private data class SharedDraftRequest(
    val draft: SharedDraft,
    val serial: Long,
    val inCurrentConversation: Boolean = false,
    val rejected: List<AttachmentFailure> = emptyList(),
    val overLimit: Int = 0,
)

/**
 * Page switching: the chat page is the root, and entry points such as the drawer and settings push pages onto [NavStack]; both the back key and the on-page back button go through [NavStack.back].
 * Pages come and go only through callbacks and know nothing about each other.
 */
@Composable
private fun MikaRoot(
    store: ProviderStore,
    monitor: SystemStatusMonitor,
    activityFix: (Fix) -> Unit,
    requestedConversation: String?,
    onConversationOpened: () -> Unit,
    requestedCalls: Boolean,
    requestedCallHistoryId: String?,
    onCallsOpened: () -> Unit,
    voiceCallSignal: Int,
    sharedDraft: SharedDraftRequest?,
    onSharedDraftOpened: (Boolean, SharedDraft) -> Unit,
    openTeach: Boolean,
    onTeachOpened: () -> Unit,
    requestedCallStandby: Boolean = false,
    onCallStandbyOpened: () -> Unit = {},
) {
    val context = LocalContext.current
    var focusedCallHistoryId by remember { mutableStateOf<String?>(null) }
    val nav = rememberNavStack(Route.Chat)
    var filesFromDrawer by rememberSaveable { mutableStateOf(false) }
    var filesConversation by rememberSaveable { mutableStateOf<String?>(null) }
    // When entered from "re-pair" on the settings page, go back to the pairing step first
    var setupRepair by rememberSaveable { mutableStateOf(false) }
    // Which onboarding step is in progress; null when not in the onboarding flow. The model setup page returns to wherever it came from
    var onboarding by rememberSaveable { mutableStateOf<OnboardingStep?>(null) }
    // Show the "Star us" prompt on first launch after an upgrade; don't show it again once Star has been tapped or it's been seen
    var starPrompt by remember { mutableStateOf(false) }
    // After tapping "Go to GitHub", dismiss the dialog first and show it one last time when the user returns to the conversation page
    var starAwaitingReturn by remember { mutableStateOf(false) }
    // Built-in browser path: re-show once when returning from the browser to the conversation page (nav goes back to Chat)
    LaunchedEffect(nav.current) {
        if (starAwaitingReturn && nav.current == Route.Chat) {
            starPrompt = true
            starAwaitingReturn = false
        }
    }
    // External GitHub app path: re-show once when switching back to Claire and already on the conversation page
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (starAwaitingReturn && nav.current == Route.Chat) {
            starPrompt = true
            starAwaitingReturn = false
        }
    }
    // Settings subpage to open directly from elsewhere (phone ops, sidebar's frequent tasks); cleared once the settings page takes over
    var settingsOpen by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    // The row to highlight on open (SettingsFocusKey); handed to the settings page along with settingsOpen
    var settingsFocus by rememberSaveable { mutableStateOf<String?>(null) }
    val onFix: (Fix) -> Unit = { fix ->
        when (fix) {
            Fix.AddModel -> nav.push(Route.Models)
            Fix.OpenPhoneSetup, Fix.RepairPhoneHelper -> {
                setupRepair = fix == Fix.RepairPhoneHelper
                nav.push(Route.PhoneSetup)
            }
            // Shizuku not installed or not authorized: go to the phone ops page; the Shizuku row is under connection method
            Fix.OpenPhoneHelper -> {
                settingsOpen = SettingsPage.PhoneOps
                nav.push(Route.Settings)
            }
            else -> activityFix(fix)
        }
    }
    var runId by rememberSaveable { mutableStateOf<String?>(null) }
    // "Run details" was opened from the call page: on back, call this to bring the call page back; null when opened from elsewhere
    var reportRunId by rememberSaveable { mutableStateOf<String?>(null) }
    var playbackScreenshotId by rememberSaveable { mutableStateOf<Int?>(null) }
    var sourceRunId by rememberSaveable { mutableStateOf<String?>(null) }
    var sourceLegacyText by rememberSaveable { mutableStateOf<String?>(null) }
    val status by monitor.status.collectAsState()
    val roles by store.roles.collectAsState()
    val hasMain = roles.hasMain
    val check = Prerequisites.check(status, hasMain)
    val app = context.applicationContext as MikaApp
    // Call entry point: a handset button sits permanently in the input bar; as soon as the signal rises the call page appears (via the direct-open extra or the button)
    var localVoiceCall by remember { mutableIntStateOf(0) }
    val voiceCallScope = rememberCoroutineScope()
    val voiceCallResumed = remember { MutableStateFlow(true) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { voiceCallResumed.value = true }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { voiceCallResumed.value = false }
    val voiceCallDeps = remember(app) {
        VoiceCallDeps(
            context = context,
            scope = voiceCallScope,
            appScope = app.appScope,
            foregroundResumed = voiceCallResumed,
            desks = app.desks,
            conversationId = { app.chat.ui.value.conversationId },
            newConversation = { app.chat.claimConversation() },
            deskParent = { ConversationStore.shared(context).availableDeskParent(it) },
            turns = { ConversationStore.shared(context).turns(it) },
            // Save as you go during the call, invoked from the app-level scope: file IO is dispatched to IO
            appendTurn = { id, turn -> withContext(Dispatchers.IO) { ConversationStore.shared(context).append(id, turn) } },
            recordCall = { id, call -> withContext(Dispatchers.IO) { ConversationStore.shared(context).recordCall(id, call) } },
            attachService = { VoiceCallService.attach(context, it) },
            persona = { com.wangzan101.mika.frontdesk.deskPersona(app) },
            openConversation = { id ->
                app.chat.openConversation(id)
                nav.reset()
            },
            // Run details sits on top of the call page, so back returns to the call page
            openRun = { id ->
                runId = id
                nav.push(Route.Run)
            },
            calls = { ConversationStore.shared(context).observeCalls(it) },
            // Tap an entry in call history: jump to the start of that call in chat (the call keeps going, with the "In call" bar at the top)
            openCallRecord = { id, callId ->
                app.chat.openConversationAt(id, com.wangzan101.mika.chat.ui.ChatTarget.Call(callId))
                nav.reset()
            },
            liveRun = { id -> app.taskState.run(id)?.runId?.value },
            screens = app.taskState.screenConversations(app.appScope),
            frames = { id -> app.taskState.run(id)?.frames },
            meter = { ConversationStore.shared(context).meter(it) },
        )
    }
    val voiceCall = rememberVoiceCallController(voiceCallDeps)
    // A newer version was found: the sidebar, the settings home, and the about page all show a dot based on it
    val updateState by app.updates.state.collectAsState()
    val autoUpdate by app.automaticUpdates.enabled.collectAsState()
    val readyUpdate by app.automaticUpdates.ready.collectAsState()
    val mirrorEnabled by app.updateMirrors.enabled.collectAsState()
    val mirrors by app.updateMirrors.mirrors.collectAsState()
    LaunchedEffect(requestedConversation) {
        if (requestedConversation != null) {
            app.chat.openConversation(requestedConversation)
            nav.reset()
            onConversationOpened()
        }
    }
    LaunchedEffect(requestedCalls, requestedCallHistoryId) {
        if (requestedCalls) {
            focusedCallHistoryId = requestedCallHistoryId
            nav.push(Route.Calls)
            onCallsOpened()
        }
    }
    // Only brings the phone page to the top; the request is cleared only when the phone page actually opens the check page (onCallStandbyOpened)
    LaunchedEffect(requestedCallStandby) {
        if (requestedCallStandby) {
            focusedCallHistoryId = null
            nav.bringToTop(Route.Calls)
        }
    }
    // Star prompt: only show on upgrade (version code increases); not on first fresh install, just record the current version
    LaunchedEffect(Unit) {
        val state = StarPromptState(context)
        val current = BuildConfig.VERSION_CODE
        val existing = store.roles.value.hasMain
        if (StarPromptPolicy.shouldShow(state.starred(), state.lastVersion(), current, existing)) {
            state.markShown(current)
            starPrompt = true
        } else if (!state.starred() && state.lastVersion() == 0) {
            state.markShown(current)
        }
    }
    LaunchedEffect(sharedDraft) {
        val draft = sharedDraft?.draft
        if (draft != null) {
            val accepted = app.chat.openSharedDraft(
                draft,
                inCurrentConversation = sharedDraft.inCurrentConversation,
                rejected = sharedDraft.rejected,
                overLimit = sharedDraft.overLimit,
            )
            if (accepted) nav.reset()
            onSharedDraftOpened(accepted, draft)
        }
    }
    // Consume self-operation requests submitted from tasks or internal notification entry points.
    suspend fun openSelfFile(file: com.wangzan101.mika.self.SelfFileRequest) {
        if (!AttachFiles.openSent(context, file.conversationId, file.path)) {
            Toast.makeText(context, R.string.self_file_failed, Toast.LENGTH_SHORT).show()
        }
    }
    fun openSelfUrl(url: String, newTab: Boolean = false, show: Boolean = true) {
        nav.push(Route.Browser)
        val browser = UserBrowser.of(context)
        val error = if (newTab) browser.openInNewTab(url, select = show) else browser.open(url)
        error?.let { Toast.makeText(context, R.string.self_browser_failed, Toast.LENGTH_SHORT).show() }
    }
    fun openSelfLogin(host: String) {
        nav.push(Route.Browser)
        UserBrowser.of(context).openFavorite(com.wangzan101.mika.browser.FavoriteSite(host, loggedIn = false))
            ?.let { Toast.makeText(context, R.string.self_browser_failed, Toast.LENGTH_SHORT).show() }
    }
    // Web links in settings, about and the guide all open in the built-in browser; pages opened this way return to the previous page when you go back past the start
    var browserReturn by remember { mutableStateOf(false) }
    DisposableEffect(Unit) {
        val open: (String) -> Boolean = { url -> browserReturn = true; openSelfUrl(url, newTab = true); true }
        InAppLinks.open = open
        onDispose { if (InAppLinks.open === open) InAppLinks.open = null }
    }
    val selfRequest by app.selfUi.request.collectAsState()
    LaunchedEffect(selfRequest?.id) {
        val r = selfRequest ?: return@LaunchedEffect
        when {
            r.url != null -> openSelfUrl(r.url, r.newTab, r.show)
            r.loginHost != null -> openSelfLogin(r.loginHost)
            r.file != null -> openSelfFile(r.file)
            r.screen != null -> nav.push(r.screen.route())
        }
        app.selfUi.consumed(r.id)
    }
    val release = remember { Build.VERSION.RELEASE }
    // Tapped "View" on a result card, or a skill file shared from the system: open the skills page
    val memoryRuntime = remember { MemoryRuntime.of(context) }
    val phoneSetup = remember { PhoneServices.of(context).setupPrompt }
    val openMemory by memoryRuntime.openRequest.collectAsState()
    LaunchedEffect(openMemory) { if (openMemory != null) nav.push(Route.Skills) }
    LaunchedEffect(openTeach) {
        if (openTeach) {
            nav.push(Route.Teach)
            onTeachOpened()
        }
    }
    // First launch: welcome → model setup → phone operations; skip the first two steps when a model is already configured, and skip the last step when phone operations are ready or the guide has been seen
    val onboardingState = remember { OnboardingState(context) }
    fun onboardingInputs() = Onboarding.Inputs(
        hasMainModel = store.roles.value.hasMain,
        modelSetupDone = onboardingState.modelSetupDone(),
        phoneNeeded = status.builtinShell != BuiltinShellStatus.Running && status.sdkInt >= Prerequisites.MIN_SDK,
        phoneGuideSeen = phoneSetup.guideSeen(),
    )
    fun goOnboarding(step: OnboardingStep?) {
        onboarding = step
        when (step) {
            // Each onboarding step sits directly one layer above the chat page; when done it returns to the chat page
            OnboardingStep.Welcome -> nav.show(Route.Welcome)
            OnboardingStep.Model -> nav.show(Route.ModelSetup)
            OnboardingStep.Phone -> { setupRepair = false; nav.show(Route.PhoneSetup) }
            null -> nav.reset()
        }
    }
    LaunchedEffect(Unit) {
        if (onboarding == null && requestedConversation == null) {
            Onboarding.start(onboardingInputs())?.let(::goOnboarding)
        }
    }
    val phoneSetupNeed by phoneSetup.needed.collectAsState()
    // When a page has its own back handling (sub-pages inside settings, the drawer), it gets the event first; here we only go back one page
    BackHandler(enabled = nav.canGoBack) { nav.back() }
    val back: () -> Unit = { nav.back() }
    // Pages keep their list position and input content when leaving the composition tree: pages still in the back stack restore as they were, popped pages discard it and start over next time;
    // The chat page is the root page and is always kept
    val screenStates = rememberPageStates(keep = { it == Route.Chat.name })
    val sidebarPage = nav.current in setOf(Route.Chat, Route.Plans, Route.Browser)
    // When the call page is not on top, an "In call · Back to call" bar at the top; the page underneath starts below it
    val liveCall = voiceCall.liveCall()
    val callBar = liveCall?.takeIf { nav.current != Route.VoiceCall }
    Column(Modifier.fillMaxSize()) {
    callBar?.let { VoiceCallBar(it) { nav.bringToTop(Route.VoiceCall) } }
    Box(Modifier.weight(1f).fillMaxWidth().then(if (callBar != null) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier)) {
    AdaptiveWindow(navigation = sidebarPage) {
        //Only read when clicked, put in a normal container: changing it in the combination will not trigger reorganization
        val openDrawerAction = remember { arrayOf<() -> Unit>({}) }
        val movablePage = remember { movableContentOf<@Composable () -> Unit> { body -> body() } }
        val page: @Composable () -> Unit = {
            val openDrawer: () -> Unit = { openDrawerAction[0]() }
    //Global page change sets sliding push transition; all pages use route instead of nav.current: the old page is still rendering during the transition animation, and the face will change instantly when reading the real-time status
    NavSlide(nav.stack, depth = { it.size }, states = screenStates, pageKey = { it.last().name }) { stack ->
    val route = stack.last()
    // Page styling is applied uniformly via Route.style; each branch only draws the page itself
    RouteStyle(route.style) {
    when (route) {
        Route.PhoneSetup -> PhoneSetupScreen(status, setupRepair, onFix, onboarding = onboarding == OnboardingStep.Phone) {
            phoneSetup.markGuideSeen()
            if (onboarding == OnboardingStep.Phone) goOnboarding(null) else nav.back()
        }
        Route.Welcome -> WelcomeScreen { goOnboarding(OnboardingStep.Model) }
        Route.ModelSetup -> {
            val inOnboarding = onboarding == OnboardingStep.Model
            ModelSetupScreen(
                store, onboarding = inOnboarding,
                onBack = { if (inOnboarding) goOnboarding(OnboardingStep.Welcome) else nav.back() },
                onDone = {
                    if (inOnboarding) {
                        onboardingState.markModelSetupDone()
                        goOnboarding(Onboarding.next(OnboardingStep.Model, onboardingInputs()))
                    } else nav.back()
                },
            )
        }
        Route.Chat -> {
            // The conversation page is visible again (returned to foreground, came back from another page): add turns stored elsewhere and attach tasks started elsewhere
            LifecycleStartEffect(Unit) {
                app.chat.refresh()
                onStopOrDispose {}
            }
            // While the chat page is visible, front desk reports are spoken in the conversation; on leaving or going to the background they go back to the fallback (notifications)
            LifecycleStartEffect(route) {
                app.chat.pageShown(route == Route.Chat)
                onStopOrDispose { app.chat.pageShown(false) }
            }
            Box(Modifier.fillMaxSize()) {
                    val readyRelease = readyUpdate?.takeIf { autoUpdate && it.apkUrl == updateState.update?.apkUrl }
                    val updateBackdrop = if (readyRelease != null) rememberGlassBackdrop() else null
                    Box(Modifier.fillMaxSize().glassSource(updateBackdrop)) {
                        ChatScreen(
                            vm = app.chat,
                            check = check,
                            frames = app.taskState.frames,
                            webOpen = app.tasks.webScreenOpen,
                            pipInput = app.taskState.pipInput,
                            screens = remember(app) { app.taskState.screenConversations(app.appScope) },
                            pipSoundOn = app.taskState.pipSoundOn,
                            reduceMotion = MikaTheme.reduceMotion,
                            onOpenDrawer = openDrawer,
                            openSettings = { nav.push(Route.Settings) },
                            openUsage = { nav.push(Route.Usage) },
                            onOpenBrowser = { nav.push(Route.Browser) },
                            openRun = { runId = it; nav.push(Route.Run) },
                            phoneSetupNeed = (if (status.builtinShell != BuiltinShellStatus.Running) phoneSetupNeed else null),
                            openPhoneSetup = { onFix(Fix.OpenPhoneSetup) },
                            voice = app.voice,
                            openSpeechModel = { nav.push(Route.SpeechModel) },
                            openVoicePacks = { nav.push(Route.VoicePacks) },
                            onOpenTeach = { hint ->
                                app.teach.prefill(hint)
                                nav.push(Route.Teach)
                            },
                            // The entry point is permanent: when credentials aren't configured or the protocol is incompatible it opens the gated page (explanation + go configure) instead of silently disappearing
                            onVoiceCall = { localVoiceCall++ },
                            onSkydive = { nav.push(Route.Skydive) },
                            openDeskRun = { id, phase ->
                                voiceCallScope.launch {
                                    val live = app.taskState.run(id)?.runId?.value
                                    val run = withContext(Dispatchers.IO) {
                                        com.wangzan101.mika.voicecall.VoiceCallTaskLink.runFor(phase, live) { ConversationStore.shared(context).turns(id) }
                                    }
                                    if (run == null) app.chat.openConversation(id) else { runId = run; nav.push(Route.Run) }
                                }
                            },
                            openCallSettings = { nav.push(Route.CallMode) },
                        )
                    }
                    var installUpdate by remember { mutableStateOf<ReleaseInfo?>(null) }
                    readyRelease?.let { release ->
                        UpdateReadyCapsule(
                            release,
                            onInstall = {
                                installUpdate = release
                                app.automaticUpdates.dismiss(release)
                            },
                            onTimeout = { app.automaticUpdates.dismiss(release) },
                            onDisable = { app.automaticUpdates.setEnabled(false) },
                            backdrop = updateBackdrop,
                            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 54.dp),
                        )
                    }
                    installUpdate?.let { release ->
                        UpdateSheet(release, BuildConfig.VERSION_NAME, BuildConfig.BETA,
                            onOpenUrl = { openInBrowser(context, it) }, onDismiss = { installUpdate = null })
                    }
                }
        }
        Route.Settings -> {
            // Settings uses a plain list: light grey page, pure white groups, icons without a backing block
            SettingsScreen(store, status, release, onFix, onBack = back, onOpenMemory = { nav.push(Route.Memory) }, onOpenSkills = { nav.push(Route.Skills) },
                onUseSavedTask = { prompt -> if (app.chat.openSharedDraft(SharedDraft("", prompt), inCurrentConversation = false)) nav.reset() },
                onOpenConversation = { app.chat.openConversation(it); nav.reset() },
                onOpenModels = { nav.push(Route.Models) },
                onOpenFiles = { filesFromDrawer = false; filesConversation = app.chat.ui.value.conversationId; nav.push(Route.Files) },
                onOpenPlans = { nav.push(Route.Plans) },
                onOpenMiniApps = { nav.push(Route.MiniApps) },
                onOpenPersonas = { nav.push(Route.Persona) },
                updateVersion = updateState.update?.version, onOpenAbout = { nav.push(Route.About) },
                mcpServers = app.mcpServers,
                openPage = settingsOpen, openFocus = settingsFocus, onPageOpened = { settingsOpen = null; settingsFocus = null },
                onOpenModelRoute = { route ->
                    nav.push(when (route) {
                        SettingsModelRoute.Usage -> Route.Usage
                        SettingsModelRoute.Speech -> Route.SpeechModel
                        SettingsModelRoute.Voice -> Route.VoiceModel
                        SettingsModelRoute.CallMode -> Route.CallMode
                        SettingsModelRoute.VoiceServices -> Route.VoiceServices
                        SettingsModelRoute.Image -> Route.ImageModel
                        SettingsModelRoute.Video -> Route.VideoModel
                    })
                })
        }
        // Standalone pages entered from settings also use the simple list style
        Route.Models -> ModelsScreen(store, onBack = back, onOpenSpeech = { nav.push(Route.SpeechModel) }, onOpenVoice = { nav.push(Route.VoiceModel) }, onOpenImage = { nav.push(Route.ImageModel) }, onOpenVideo = { nav.push(Route.VideoModel) }, onOpenUsage = { nav.push(Route.Usage) }, onOpenVoiceCatalog = { nav.push(Route.VoiceServices) }, onOpenCallMode = { nav.push(Route.CallMode) },
            // Web search page lives in settings: open that page directly, back returns to the models page
            onOpenWebSearch = { settingsOpen = SettingsPage.WebSearch; nav.push(Route.Settings) })
        Route.VoiceModel -> VoiceModelScreen(store, onBack = back, onAsk = { ask ->
            com.wangzan101.mika.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(Route.Models)
        })
        Route.VoiceCall -> VoiceCallScreen(voiceCall, onGone = { nav.leave(Route.VoiceCall) })
        Route.CallMode -> CallModeScreen(onBack = back, onOpenStt = { nav.push(Route.SpeechModel) }, onOpenThink = { nav.push(Route.CallThink) }, onOpenTts = { nav.push(Route.VoiceModel) }, onOpenRealtime = { nav.push(Route.RealtimeVoice) })
        Route.CallThink -> com.wangzan101.mika.calls.ui.CallThinkScreen(store, onBack = back, onOpenModels = { nav.push(Route.Models) })
        Route.RealtimeVoice -> RealtimeVoiceScreen(store, onBack = back, onOpenCalls = { nav.push(Route.Calls) }, onOpenServices = { nav.push(Route.VoiceServices) })
        Route.VoiceServices -> VoiceServicesScreen(store, onBack = back, onOpenCustom = { nav.push(Route.VoiceCatalog) })
        Route.VoiceCatalog -> VoiceCatalogScreen(com.wangzan101.mika.voice.model.VoiceModelEnvironment.get(context), onBack = back)
        Route.ImageModel -> ImageModelScreen(store, onBack = back, onAsk = { ask ->
            com.wangzan101.mika.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(Route.Models)
        })
        Route.VideoModel -> VideoModelScreen(store, onBack = back, onAsk = { ask ->
            com.wangzan101.mika.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(Route.Models)
        })
        Route.Persona -> PersonaScreen(app.personas, onBack = back)
        Route.Usage -> UsageScreen(app.usage, store, onBack = back)
        Route.SpeechModel -> SpeechModelScreen(store, onBack = back, onOpenVoicePacks = { nav.push(Route.VoicePacks) }, onAsk = { ask ->
            com.wangzan101.mika.settings.ui.models.VendorDirectoryRequest.pending.value = ask
            nav.push(Route.Models)
        })
        Route.VoicePacks -> com.wangzan101.mika.voice.ui.VoicePacksScreen(onBack = back)
        Route.Skydive -> com.wangzan101.mika.skydive.ui.SkydiveScreen(
            onBack = { nav.leave(Route.Skydive) },
            phoneHelper = status.builtinShell,
            // Same as the conversation page, pick by the assistant's current state: reconnect, grant Shizuku, open wireless debugging, or go through the settings guide
            onPhoneSetup = {
                onFix(com.wangzan101.mika.settings.ui.StatusCopy.directFix(com.wangzan101.mika.settings.Problem.PhoneHelper(status.builtinShell)) ?: Fix.OpenPhoneSetup)
            },
        )
        Route.MiniApps -> {
            val draft = androidx.compose.ui.res.stringResource(R.string.miniapp_new_draft)
            //"New": Open a new dialog, prefill the input box with "Help me make a small application:", and follow the same path as prefilling text elsewhere.
            //Add "Import" and "Directory" to the list page (Task 25)
            com.wangzan101.mika.miniapp.ui.MiniAppsPage(onBack = back, onNew = {
                if (app.chat.openSharedDraft(SharedDraft("", draft), inCurrentConversation = false)) nav.reset()
            })
        }
        Route.About -> AboutScreen(
            versionName = BuildConfig.VERSION_NAME, build = BuildConfig.GIT_HASH, beta = BuildConfig.BETA,
            update = updateState,
            issueUrl = remember {
                val d = com.wangzan101.mika.device.DeviceProfiles.identity
                MikaLinks.issueUrl(
                    MikaLinks.Device(d.manufacturer, d.model, d.androidRelease, d.sdk, BuildConfig.VERSION_NAME, BuildConfig.GIT_HASH),
                )
            },
            onCheck = app.updates::checkInBackground,
            autoUpdate = autoUpdate,
            onAutoUpdate = app.automaticUpdates::setEnabled,
            mirrorEnabled = mirrorEnabled,
            mirrorCount = mirrors.size,
            onOpenMirrors = { nav.push(Route.UpdateMirrors) },
            onOpenUrl = { openInBrowser(context, it) },
            onOpenRepo = { openGitHub(context, MikaLinks.REPO) },
            onSaveQr = { QrImage.saveToPictures(context) },
            onOpenLicense = { nav.push(Route.License) },
            onBack = back,
            diagnostics = {
                Diagnostics.render(DiagnosticsCollector.collect(context, status))
            },
        )
        Route.UpdateMirrors -> UpdateMirrorsScreen(app.updateMirrors, onBack = back)
        Route.License -> LicensesScreen(onBack = back)
        Route.Browser -> BrowserScreen(remember { UserBrowser.of(context) }, onBack = { browserReturn = false; back() }, returnOnClose = browserReturn)
        Route.Files -> FileLibraryScreen(app.chat, filesConversation, filesFromDrawer, onBack = back, onAdded = { id ->
            app.chat.openConversation(id)
            val opened = app.chat.ui.value.conversationId == id
            if (opened) nav.reset()
            opened
        }, onOpenSource = { id, target ->
            app.chat.openConversationAt(id, target)
            val opened = app.chat.ui.value.conversationId == id
            if (opened) nav.reset()
            opened
        })
        Route.Memory, Route.Skills -> {
            val part = if (nav.current == Route.Skills) MemoryPart.Skills else MemoryPart.Memory
            val vm by rememberMemoryViewModel(memoryRuntime)
            val closeMemory: () -> Unit = { memoryRuntime.requestOpen(null); nav.back() }
            vm?.let { m ->
                MemoryDataScreen(
                    m, part = part,
                    onBack = closeMemory,
                    importRequest = openMemory?.import.takeIf { part == MemoryPart.Skills },
                    onTeach = { app.teach.prefill(""); nav.push(Route.Teach) },
                )
            } ?: run {
                // Draw the page skeleton even before data finishes loading, so it slides in with the page transition animation.
                BackHandler(onBack = closeMemory)
                val title = when {
                    part == MemoryPart.Memory -> R.string.memory_memory
                    openMemory?.import == null -> R.string.memory_skills
                    else -> R.string.skills_import
                }
                SubPage(stringResource(title), closeMemory) {}
            }
       }
        Route.Run -> {
            val id = runId
            val vm = remember(id) { id?.let { RunTimelineViewModel(
                    app.runRecords, it, resolveMemory = app.chat::usedMemoryTexts,
                    alive = { run -> app.taskState.runs.value.any { r -> r.runId.value == run } },
                ) } }
            if (vm != null) RunTimelineScreen(vm, back) else LaunchedEffect(Unit) { nav.back() }
        }
        Route.Report, Route.Playback -> {
            val id = reportRunId
            val vm = remember(id) { id?.let { TaskReportViewModel(app.runRecords, it) } }
            if (vm == null) LaunchedEffect(Unit) { nav.back() }
            else if (route == Route.Report) TaskReportScreen(vm, back,
                onReplay = { playbackScreenshotId = it; nav.push(Route.Playback) },
                onTimeline = { runId = id; nav.push(Route.Run) })
            else TaskPlaybackScreen(vm, playbackScreenshotId, back)
        }
        Route.Source -> {
            val vm = remember(sourceRunId, sourceLegacyText) {
                SourceViewModel(app.runRecords, sourceRunId, sourceLegacyText) { ConfirmationNotifier.appLabel(context, it) }
            }
            SourceScreen(vm, back)
        }
        Route.Plans -> PlansScreen(context, onBack = back, onOpenConversation = {
            app.chat.openConversation(it)
            nav.reset()
        }, onOpenScreenOff = {
            settingsOpen = SettingsPage.PhoneOps
            settingsFocus = com.wangzan101.mika.settings.ui.SettingsFocusKey.LOCK_SCREEN_TASKS
            nav.push(Route.Settings)
        })
        Route.Teach -> TeachScreen(
            app.teach,
            onBack = { nav.back() },
        )
        Route.Calls -> CallSettingsScreen(app.calls, onBack = back, initialHistoryCallId = focusedCallHistoryId,
            openStandbyChecklist = requestedCallStandby, onStandbyChecklistOpened = onCallStandbyOpened,
            onOpenVoiceCatalog = { nav.push(Route.VoiceServices) },
            onOpenPermission = { settingsOpen = SettingsPage.Permissions; settingsFocus = it; nav.push(Route.Settings) })
    }
    }
    }
        }
        val permanent = LocalAdaptiveLayout.current.hasNavigation
        // The "What's New" sheet opened by the sidebar's "Update" button: shown above the sidebar, closing it returns to the sidebar
        var updateSheet by remember { mutableStateOf(false) }
        if (nav.current == Route.Chat || (permanent && sidebarPage)) {
            fun openFromSidebar(route: Route) {
                if (permanent && nav.current != Route.Chat) nav.reset()
                nav.pushFromDrawer(route)
            }
            ChatWithDrawer(
                vm = app.chat,
                check = check,
                reduceMotion = MikaTheme.reduceMotion,
                conversations = { ConversationStore.shared(context).list(includeArchived = true) },
                conversationChanges = ConversationStore.shared(context).changes,
                conversationTitle = { ConversationStore.shared(context).title(it) },
                search = ConversationStore.shared(context).search,
                onSettings = { openFromSidebar(Route.Settings) },
                onAbout = { openFromSidebar(Route.About) },
                onUpdate = updateState.update?.let { { updateSheet = true } },
                reopen = nav.reopenDrawer,
                onReopened = nav::drawerReopened,
                onRegularChat = nav::reset,
                resetKey = nav.resetSerial,
                // Only show the entry in the sidebar when the personal assistant is on (toggle in Settings > Preferences)
                onPlans = { openFromSidebar(Route.Plans) },
                onMiniApps = { openFromSidebar(Route.MiniApps) },
                onFiles = { filesFromDrawer = true; filesConversation = app.chat.ui.value.conversationId; openFromSidebar(Route.Files) },
                onSavedTasks = { settingsOpen = SettingsPage.Recommendations; openFromSidebar(Route.Settings) },
                onBrowser = { openFromSidebar(Route.Browser) },
                onTeach = { app.teach.prefill(""); openFromSidebar(Route.Teach) },
                onCalls = { openFromSidebar(Route.Calls) },
                // Opens the same page as those two rows in Settings; going back from it returns to the sidebar
                onConnectAi = { settingsOpen = SettingsPage.ComputerAccess; openFromSidebar(Route.Settings) },
                onChannels = { settingsOpen = SettingsPage.MessagingChannels; openFromSidebar(Route.Settings) },
                frames = if (nav.current == Route.Chat) app.taskState.frames else null,
                operationRun = app.taskState::run,
                chatActive = nav.current == Route.Chat,
                content = { openDrawer ->
                    openDrawerAction[0] = openDrawer
                    movablePage(page)
                },
            )
        } else {
            openDrawerAction[0] = {}
            movablePage(page)
        }
        if (updateSheet) updateState.update?.let { release ->
            UpdateSheet(release, BuildConfig.VERSION_NAME, BuildConfig.BETA,
                onOpenUrl = { openInBrowser(context, it) }, onDismiss = { updateSheet = false })
        }
    }
    }
    }

    // The call host lives outside navigation: the call page is one page in the page stack, and leaving it lets the call keep going (the service keeps it alive), ready to return to anytime
    VoiceCallHost(voiceCall, voiceCallSignal + localVoiceCall, showPage = { nav.bringToTop(Route.VoiceCall) }, hidePage = { nav.leave(Route.VoiceCall) }, onGoConfigure = { gate ->
        // A standard call is missing its listen and speak models, so go to "Call mode"; a realtime call is missing credentials, so go to the voice settings on the calls page
        nav.push(if (gate == com.wangzan101.mika.voicecall.ui.VoiceCallGateStage.NeedListenSpeak) Route.CallMode else Route.Calls)
    })

    //The backup and restoration are complete: the service provider, conversations and projects before importing are still in the process, and the restored data is already on the disk.
    //Cover it at the top and leave only "Close Claire": no page can be reached without clicking it, and any further writing will not fall on the newly recovered file.
    val restored by BackupRestoreGate.restored.collectAsState()
    restored?.let { manifest ->
        BackupRestoredDialog(manifest, onCloseApp = { com.wangzan101.mika.MikaRestart.closeForRestore(context) })
    }
    if (starPrompt) StarPromptDialog(
        onGoGitHub = {
            starPrompt = false
            starAwaitingReturn = true
            openGitHub(context, MikaLinks.REPO)
        },
        onStarred = { StarPromptState(context).markStarred(); starPrompt = false },
        onDismiss = { starPrompt = false },
    )
}

/** Claire top-level pages a self tool can open; only these pages are exposed, not the permission/root/developer sub-pages. */
private fun com.wangzan101.mika.core.self.SelfScreen.route(): Route = when (this) {
    com.wangzan101.mika.core.self.SelfScreen.Chat -> Route.Chat
    com.wangzan101.mika.core.self.SelfScreen.Settings -> Route.Settings
    com.wangzan101.mika.core.self.SelfScreen.Memory -> Route.Memory
    com.wangzan101.mika.core.self.SelfScreen.Plans -> Route.Plans
    com.wangzan101.mika.core.self.SelfScreen.Browser -> Route.Browser
    com.wangzan101.mika.core.self.SelfScreen.Models -> Route.Models
    com.wangzan101.mika.core.self.SelfScreen.Usage -> Route.Usage
    com.wangzan101.mika.core.self.SelfScreen.About -> Route.About
}
