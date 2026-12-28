package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.cap.phone.setup.PhoneSetupCopy
import com.wangzan101.mika.R
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.ui.components.keepsKeyboard
import com.wangzan101.mika.about.Diagnostics
import com.wangzan101.mika.about.DiagnosticsCollector
import com.wangzan101.mika.about.setupInputs
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import com.wangzan101.mika.ui.components.MikaTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.wangzan101.mika.core.device.shell.BuiltinShellFailure
import com.wangzan101.mika.core.device.shell.BuiltinShellFix
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.core.device.shell.HelperRestart
import com.wangzan101.mika.core.device.shell.PairingCode
import com.wangzan101.mika.core.device.shell.PairingNotifyIssue
import com.wangzan101.mika.core.device.shell.PhoneSetupFlow
import com.wangzan101.mika.core.device.shell.SetupPhase
import com.wangzan101.mika.core.device.shell.SetupStep
import com.wangzan101.mika.core.device.shell.SetupView
import com.wangzan101.mika.core.device.shell.StepMark
import com.wangzan101.mika.settings.AccessibilityState
import com.wangzan101.mika.settings.SystemStatus
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.cap.phone.setup.DeveloperOptionsProfile
import com.wangzan101.mika.cap.phone.setup.DeveloperOptionsProfiles
import com.wangzan101.mika.cap.phone.setup.AssistOutcome
import com.wangzan101.mika.cap.phone.setup.runAssistedDeveloperSetup
import com.wangzan101.mika.ui.components.PageBackground
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.TopBar
import com.wangzan101.mika.ui.components.PlainListTheme
import com.wangzan101.mika.ui.components.Hairline
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.ActionSheet
import com.wangzan101.mika.ui.components.SheetAction
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.cardSurface
import com.wangzan101.mika.ui.components.ProgressDots
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.ui.theme.MikaShapes
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.wangzan101.mika.settings.ui.models.refresh
import com.wangzan101.mika.setup.ui.Onboarding
import com.wangzan101.mika.setup.ui.OnboardingStep
import com.wangzan101.mika.ui.DiagnosticsSheet

/** The steps the user has confirmed as done; they survive rotation and going to the background. */
private val StepSetSaver = Saver<Set<SetupStep>, String>(
    save = { set -> set.joinToString(",") { it.name } },
    restore = { s -> s.split(',').mapNotNull { n -> SetupStep.entries.firstOrNull { it.name == n } }.toSet() },
)

/**
 *"Set up mobile phone operations" guide page: Connect to real-time status. Pressing the system switch at each step will automatically check the box. If it cannot be read or cannot be read on time, the user clicks "I have already opened it, next step";
 *Click on a previous step in the list to go back and redo it. Start looking for the pairing window when you stop at the pairing step: if accessibility is turned on, Claire will read the pairing code by herself, otherwise a notification with an input box will be sent.。
 *For Android 11 or above, when Claire recognizes the settings page of this phone, there is an additional layer of automatic assistance: move to the first step without any obstacles. After opening, Claire will click on the developer options for the user.、
 *USB debugging and pairing window. The manual button is always there; if the automatic operation fails halfway, just return to the original manual step and say something. [repair] comes in from the "repairing" of the settings page。
 */
@Composable
fun PhoneSetupScreen(status: SystemStatus, repair: Boolean, onFix: (Fix) -> Unit, onboarding: Boolean = false, onClose: () -> Unit) {
    val context = LocalContext.current
    val phone = remember { PhoneServices.of(context) }
    val pairing = phone.pairing
    val discovery by phone.shellControl.pairingDiscovery.collectAsState()
    val scanning by phone.shellManager.scanningPorts.collectAsState()
    val shell = status.builtinShell
    var repairStarted by rememberSaveable { mutableStateOf(false) }
    if (repair && !repairStarted) { repairStarted = true; pairing.startRepair() }
    val repairing by pairing.repairing.collectAsState()
    var confirmed by rememberSaveable(stateSaver = StepSetSaver) { mutableStateOf(emptySet<SetupStep>()) }
    var revisit by rememberSaveable { mutableStateOf<SetupStep?>(null) }
    var askedNotifications by rememberSaveable { mutableStateOf(false) }
    var accessibilitySkipped by rememberSaveable { mutableStateOf(false) }
    var accessibilityConfirmationPending by rememberSaveable {
        mutableStateOf(status.accessibility != AccessibilityState.On)
    }
    //When automatic assistance is available, go to the first step without any hassle; once you have decided, you will not change it back to avoid changing the order of the list midway.
    var accessibilityFirst by rememberSaveable { mutableStateOf(false) }
    //The automatic operation failed: this time the rest of the boot is done manually.
    var assistFailed by rememberSaveable { mutableStateOf(false) }
    // The user chose manual setup themselves (in "⋯", or by tapping "Stop" during auto setup)
    var manualChosen by rememberSaveable { mutableStateOf(false) }
    // Claire is tapping through system settings on the user's behalf
    var assisting by remember { mutableStateOf(false) }

    var diagnosticsOpen by rememberSaveable { mutableStateOf(false) }
    var usbAsked by rememberSaveable { mutableStateOf(false) }
    var stalledMs by remember { mutableLongStateOf(0L) }

    val inputs = status.setupInputs(discovery, repairing, accessibilitySkipped, confirmed, revisit, stalledMs, usbAsked)
        .copy(accessibilityFirst = accessibilityFirst, accessibilityConfirmationPending = accessibilityFirst && accessibilityConfirmationPending)
    val confirmationPending = inputs.accessibilityConfirmationPending
    val view = PhoneSetupFlow.view(inputs)
    val navigationScope = rememberCoroutineScope()
    var navigation by remember { mutableStateOf<Job?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val activityState by lifecycle.currentStateFlow.collectAsState()
    val profileLookup = remember { CompletableDeferred<DeveloperOptionsProfile?>() }
    var developerProfile by remember { mutableStateOf<DeveloperOptionsProfile?>(null) }
    LaunchedEffect(Unit) {
        developerProfile = DeveloperOptionsProfiles.forDevice()
        profileLookup.complete(developerProfile)
        if (developerProfile != null && status.sdkInt >= Build.VERSION_CODES.R) accessibilityFirst = true
    }
    val assistAvailable = accessibilityFirst && developerProfile != null && !assistFailed && !manualChosen
    val assistDeveloperOptions = assistAvailable && inputs.accessibility && !view.revisiting
    val assistPairing = assistDeveloperOptions &&
        (view.current == SetupStep.PairingCode || (view.current == SetupStep.WirelessDebugging &&
            PhoneSetupFlow.effectiveStatus(shell, repairing) == BuiltinShellStatus.NotPaired))

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { navigation?.cancel() }

    fun openAccessibility() {
        if (!accessibilityFirst) {
            onFix(Fix.OpenAccessibility)
            return
        }
        navigation?.cancel()
        accessibilityConfirmationPending = true
        pairing.end(keepRepairing = true)
        onFix(Fix.OpenAccessibility)
    }

    fun startAssistedSetup(service: ScreenAccessibility) {
        navigation?.cancel()
        navigation = navigationScope.launch {
            val profile = profileLookup.await() ?: return@launch
            if (lifecycle.currentState != Lifecycle.State.RESUMED) return@launch
            assisting = true
            try {
                if (runAssistedDeveloperSetup(phone, context, service, profile) == AssistOutcome.Failed) assistFailed = true
            } finally {
                assisting = false
            }
        }
    }

    fun confirmAccessibility() {
        if (!confirmationPending || lifecycle.currentState != Lifecycle.State.RESUMED) return
        val service = ScreenAccessibility.instance.value ?: return
        accessibilityConfirmationPending = false
        revisit = null
        if (!view.revisiting && assistAvailable) startAssistedSetup(service)
    }

    /** "Start auto setup" / "Try auto setup again": if accessibility is on, tap through from the start, skipping steps already done. */
    fun startAssist() {
        val service = ScreenAccessibility.instance.value ?: return
        assistFailed = false
        manualChosen = false
        accessibilityConfirmationPending = false
        revisit = null
        startAssistedSetup(service)
    }

    /** Switch to manual setup: stop the running auto operation; if still on the accessibility step, continue like the original "Skip". */
    fun chooseManual() {
        navigation?.cancel()
        manualChosen = true
        if (view.current == SetupStep.Accessibility) {
            accessibilityConfirmationPending = false
            accessibilitySkipped = true
            revisit = null
        }
    }

    fun openDeveloperSetting(manual: Fix) {
        val service = ScreenAccessibility.instance.value
        if (!assistDeveloperOptions || service == null) {
            onFix(manual)
            return
        }
        startAssistedSetup(service)
    }

    fun openPairing(assist: Boolean) {
        navigation?.cancel()
        val service = ScreenAccessibility.instance.value
        if (assist && service != null) {
            startAssistedSetup(service)
            return
        }
        pairing.begin()
        onFix(Fix.OpenWirelessDebugging)
    }
    //If you stop at the same place and there is no progress, count the time. If you change the place, count from the beginning; when the time limit is reached, there is no need to count again.
    val stallPoint = PhoneSetupFlow.stallPoint(view)
    LaunchedEffect(stallPoint) {
        stalledMs = 0L
        if (stallPoint == null) return@LaunchedEffect
        val start = SystemClock.elapsedRealtime()
        while (stalledMs < PhoneSetupFlow.STALL_MS) {
            delay(1_000L)
            stalledMs = SystemClock.elapsedRealtime() - start
        }
    }
    // Once "Start from a computer instead" has appeared it stays, and is not withdrawn just because connecting has started again
    LaunchedEffect(view.usbFallback) { if (view.usbFallback) usbAsked = true }
    //You can return to the original step after other switches are detected to be turned on; accessibility will wait for user confirmation.
    val revisitDetected = revisit?.let { PhoneSetupFlow.detected(it, inputs) }
    var revisitSawOff by rememberSaveable(revisit) { mutableStateOf(false) }
    LaunchedEffect(revisit, revisitDetected) {
        if (revisitDetected == false) revisitSawOff = true
        else if (revisitDetected == true && revisitSawOff && !confirmationPending) revisit = null
    }
    // Connecting has started or already succeeded: trust the helper's state and stop staying on the revisited step
    LaunchedEffect(view.phase) { if (view.phase == SetupPhase.Working || view.phase == SetupPhase.Success) revisit = null }
    // Reached the pairing step: start looking for the pairing window; if notifications were not allowed, ask right here (the pairing code has to go into a notification).
    // If the "Pairing" notification channel is turned off it must be enabled in system settings, so do not jump there automatically; offer a button on the page instead
    LaunchedEffect(view.current) {
        if (!confirmationPending && view.current == SetupStep.PairingCode) pairing.begin()
    }
    // Leaving the onboarding page while parked on the pairing step usually means switching to system settings to open the pairing window (not necessarily by tapping "Go to Wireless debugging"): from then on watch for another 10 minutes,
    // so that code reading and the enter-code notification do not stop while the onboarding page sits in the background
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (!confirmationPending && view.current == SetupStep.PairingCode) pairing.begin()
    }
    // Accessibility gets cut off by the system after reaching the pairing step: do not fall back to the accessibility step,
    // stay on the pairing step like the skipped case and switch to saying to enter the code in the notification; if it reconnects, read it ourselves as before
    LaunchedEffect(view.current) {
        if (view.current == SetupStep.PairingCode) accessibilitySkipped = true
    }
    val notificationsOff = view.notifyIssue == PairingNotifyIssue.NotificationsOff
    LaunchedEffect(notificationsOff, activityState) {
        if (!confirmationPending && notificationsOff && !askedNotifications &&
            activityState == Lifecycle.State.RESUMED && navigation?.isActive != true
        ) {
            askedNotifications = true
            onFix(Fix.AllowNotifications)
        }
    }
    LaunchedEffect(view.phase) { if (view.phase == SetupPhase.Success) phone.setupPrompt.clear() }
    // Prepare the "start from a computer" script as the onboarding page opens (carrying a fresh token while the helper is away)
    LaunchedEffect(Unit) { phone.shellManager.usbScript.refresh() }
    val usbCommand = remember { phone.shellManager.usbScript.command() }

    val copyUsbCommand = {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(PhoneSetupCopy.USB_TITLE, usbCommand))
        Toast.makeText(context, PhoneSetupCopy.USB_COPIED, Toast.LENGTH_SHORT).show()
    }
    // Closing without finishing means not setting it up: withdraw the pairing notification and stop looking for the pairing window (the enter-code notification is put in the shade as soon as the pairing step is reached, so it would linger if not withdrawn; end also finishes re-pairing).
    // While pairing or connecting, let it finish; once paired, keep "Paired"
    val close = {
        navigation?.cancel()
        if (view.phase == SetupPhase.Guide || view.phase == SetupPhase.Failed) pairing.end() else pairing.cancelRepair()
        onClose()
    }
    BackHandler(onBack = close)
    val auto = assistAvailable && !view.revisiting
    val canRetryAssist = accessibilityFirst && developerProfile != null && inputs.accessibility && (assistFailed || manualChosen)
    PhoneSetupContent(
        view = view,
        screen = SetupScreens.pick(view, inputs.wirelessMissing, auto, assisting),
        progress = AutoProgress(
            developerOptions = inputs.developerOptions, usbDebugging = inputs.usbDebugging,
            wirelessDebugging = inputs.wirelessDebugging == true, computer = inputs.wirelessMissing,
        ),
        onStartAssist = ::startAssist,
        onManual = if (accessibilityFirst && !manualChosen) ::chooseManual else null,
        onRetryAssist = if (canRetryAssist) ::startAssist else null,
        onStepAction = { step ->
            when (step) {
                SetupStep.DeveloperOptions -> openDeveloperSetting(Fix.OpenAboutPhone)
                SetupStep.UsbDebugging -> openDeveloperSetting(Fix.OpenUsbDebugging)
                SetupStep.Accessibility -> openAccessibility()
                SetupStep.WirelessDebugging -> if (assistPairing) openPairing(true) else onFix(Fix.OpenDeveloperOptions)
                SetupStep.PairingCode -> openPairing(assistPairing)
                SetupStep.Connect -> Unit
            }
        },
        onFailureFix = { fix ->
            when (fix) {
                BuiltinShellFix.Retry -> onFix(Fix.RetryPhoneHelper)
                BuiltinShellFix.RePair -> openPairing(assistPairing)
                BuiltinShellFix.OpenWifi -> onFix(Fix.OpenWifi)
                BuiltinShellFix.OpenWirelessDebugging -> onFix(Fix.OpenWirelessDebugging)
                BuiltinShellFix.RunUsbCommand -> copyUsbCommand()
            }
        },
        onAllowNotifications = { onFix(Fix.AllowNotifications) },
        onOpenPairingChannel = { onFix(Fix.OpenPairingChannel) },
        headsUpLowered = status.notificationsAllowed && (status.attentionLowered || status.resultLowered),
        onOpenHeadsUp = { onFix(if (status.attentionLowered) Fix.OpenAttentionChannel else Fix.OpenResultChannel) },
        onConfirmStep = { step ->
            if (step == SetupStep.Accessibility) confirmAccessibility()
            else { confirmed = confirmed + step; revisit = null }
        },
        onSubmit = { code, port -> pairing.submit(code, port) },
        onClose = close,
        onAppInfo = { onFix(Fix.OpenAppInfo) },
        onSkipAccessibility = { accessibilityConfirmationPending = false; accessibilitySkipped = true; revisit = null },
        onRevisit = { step -> revisit = step },
        onboarding = onboarding,
        onDiagnostics = { diagnosticsOpen = true },
        scanning = scanning,
        onConnectPort = { port ->
            phone.pairing.scope.launch {
                phone.sharedShell.reconnect()
                phone.shellManager.connectWithPort(port)
            }
        },
        usbCommand = usbCommand,
        onAskUsb = { usbAsked = true },
        onCopyUsbCommand = copyUsbCommand,
        assistPairing = assistPairing,
        assistAccessibility = accessibilityFirst && !view.revisiting,
        assistDeveloperOptions = assistDeveloperOptions,
        onManualDeveloperOptions = { onFix(Fix.OpenAboutPhone) },
        assistFailed = assistFailed,
    )
    // Diagnostics can be sent to the author from whichever step you are stuck on: it uses the onboarding page's inputs at this moment, and the steps the user confirmed are included
    if (diagnosticsOpen) {
        DiagnosticsSheet(load = { Diagnostics.render(DiagnosticsCollector.collect(context, status, inputs)) }, onDismiss = { diagnosticsOpen = false })
    }
}

/** Which screen the onboarding page draws right now, see [SetupScreens.pick]. Success and "can't set up" are in [SetupPhase], not here. */
enum class SetupScreen {
    /** Start: one sentence, one "Turn on accessibility". */
    Start,
    /** Accessibility is on, waiting for the user to tap "Start auto setup" (just came back from enabling accessibility, or auto setup returned to Claire midway). */
    Ready,
    /** Claire is tapping in system settings on the user's behalf, or is connecting. */
    Running,
    /** No wireless debugging in the system, developer options and USB debugging are already on: run the start command once from a computer. */
    Computer,
    /** Manual setup: step checklist. */
    Checklist,
}

/** Progress of the auto setup screen: the switches that were read; [computer] true means no wireless debugging, and the last item is "Start from computer". */
data class AutoProgress(
    val developerOptions: Boolean = false,
    val usbDebugging: Boolean = false,
    val wirelessDebugging: Boolean = false,
    val computer: Boolean = false,
)

internal object SetupScreens {
    /** While still on these steps, a phone without wireless debugging finishes them first, then gets the computer command. */
    private val BEFORE_COMPUTER = setOf(SetupStep.Accessibility, SetupStep.DeveloperOptions, SetupStep.UsbDebugging)

    /**
     * The user does only one thing (turn on accessibility), the rest is done automatically by Claire; the result is one of three: success, not succeeded (go to manual checklist), no wireless debugging (go to computer command).
     * [auto] means this phone can be set up automatically and the user didn't choose manual; [assisting] means Claire is tapping in system settings right now.
     * When there is no wireless debugging ([wirelessMissing]), whether auto or manual, once the first steps are done it switches to the computer command screen.
     */
    fun pick(view: SetupView, wirelessMissing: Boolean, auto: Boolean, assisting: Boolean): SetupScreen = when {
        assisting && auto -> SetupScreen.Running
        wirelessMissing && view.current !in BEFORE_COMPUTER -> SetupScreen.Computer
        !auto -> SetupScreen.Checklist
        view.phase == SetupPhase.Working -> SetupScreen.Running
        view.phase == SetupPhase.Failed -> SetupScreen.Checklist
        view.current == SetupStep.Accessibility && !view.canConfirmAccessibility -> SetupScreen.Start
        else -> SetupScreen.Ready
    }
}

/**
 * Stateless onboarding page, easy to test. [screen] decides which screen to draw (see [SetupScreen]): start, confirm, auto setup in progress, computer command are centered one-thing-per-screen,
 * one primary button at the bottom; [SetupScreen.Checklist] is the manual setup step checklist: done ones are checked and say "Turned on", the current step is expanded, later ones are greyed out,
 * the current step has one primary button, the rest are light-grey secondary buttons; rare cases are tucked into "Having trouble?".
 * Several steps of reading the switch are all [onConfirmStep]; the completed steps have arrows that can be clicked, [onRevisit] to go back and redo, and passing null means returning to the original step.
 *When [onboarding] is true, it is the last step of getting started for the first time, and there will be an extra row of pagination points at the bottom. [onSubmit] The received code has been verified to be a 6-digit number。
 *When the pairing step notification cannot be sent ([SetupView.needsNotifications]), the first notification is the main button: [onAllowNotifications] or [onOpenPairingChannel]。
 * The top bar "…" holds "Manual setup" ([onManual], only during auto setup) and "Copy diagnostics" ([onDiagnostics]); on failure the failing step also has diagnostics.
 * Except for success, every phase can be left ("Later" or back): don't trap the user on this page.
 *When [scanning] is true, the connection step indicates that the machine is looking for a port; when it cannot be connected, [onConnectPort] receives the wireless debugging port filled in by the user (verified 1–65535)。
 * "Start from computer instead" only exists when [usbCommand] is non-null: in the checklist only the wireless debugging step has a "Can't find wireless debugging?" ([onAskUsb]);
 * When [SetupView.usbFallback] is true, the current step shows the command and a copy button ([onCopyUsbCommand]).
 * When [onRetryAssist] is non-null, the bottom of the checklist has "Try auto setup again".
 *[SetupPhase.Unavailable] When this environment is set up, the mobile phone operation cannot be set up: there is only an instruction card and "Got it", and no steps are listed.。
 */
@Composable
fun PhoneSetupContent(
    view: SetupView,
    onStepAction: (SetupStep) -> Unit,
    onFailureFix: (BuiltinShellFix) -> Unit,
    onAllowNotifications: () -> Unit,
    onConfirmStep: (SetupStep) -> Unit,
    onSubmit: (code: String, port: Int?) -> Unit,
    onClose: () -> Unit,
    screen: SetupScreen = SetupScreen.Checklist,
    progress: AutoProgress = AutoProgress(),
    onStartAssist: () -> Unit = {},
    onManual: (() -> Unit)? = null,
    onRetryAssist: (() -> Unit)? = null,
    headsUpLowered: Boolean = false,
    onOpenHeadsUp: () -> Unit = {},
    onAppInfo: () -> Unit = {},
    onSkipAccessibility: () -> Unit = {},
    onRevisit: (SetupStep?) -> Unit = {},
    onboarding: Boolean = false,
    onOpenPairingChannel: () -> Unit = {},
    onDiagnostics: (() -> Unit)? = null,
    scanning: Boolean = false,
    onConnectPort: ((Int) -> Unit)? = null,
    usbCommand: String? = null,
    onAskUsb: () -> Unit = {},
    onCopyUsbCommand: () -> Unit = {},
    assistPairing: Boolean = false,
    assistAccessibility: Boolean = false,
    assistDeveloperOptions: Boolean = false,
    onManualDeveloperOptions: () -> Unit = {},
    assistFailed: Boolean = false,
) {
    val canRevisit = view.phase == SetupPhase.Guide || view.phase == SetupPhase.Failed
    fun revisitable(step: SetupStep) = canRevisit && step != view.current && step in PhoneSetupFlow.REVISITABLE &&
        view.marks.getValue(step) in setOf(StepMark.Done, StepMark.Skipped, StepMark.Failed)
    var moreOpen by remember { mutableStateOf(false) }
    // No screen split on success or unavailable; the computer command screen can only be drawn when there is a command
    val shown = when {
        view.phase == SetupPhase.Success || view.phase == SetupPhase.Unavailable -> null
        screen == SetupScreen.Computer && usbCommand == null -> SetupScreen.Checklist
        else -> screen
    }
    val checklist = shown == SetupScreen.Checklist
    val manualEntry = onManual.takeIf { shown != null && !checklist }
    PlainListTheme {
        val c = MikaTheme.colors
        PageBackground {
            Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.navigationBars)) {
                val moreLabel = stringResource(R.string.more)
                val title = when {
                    !checklist -> ""
                    onRetryAssist != null || assistFailed -> stringResource(R.string.phone_manual)
                    else -> PhoneSetupCopy.BAR_TITLE
                }
                TopBar(
                    title, MikaIcons.Back, onClose, stringResource(R.string.back),
                    right = if (onDiagnostics != null || manualEntry != null) {
                        { Box(Modifier.testTag("setup-more")) { BarIconButton(MikaIcons.More, moreLabel, { moreOpen = true }) } }
                    } else null,
                )
                when {
                    view.phase == SetupPhase.Unavailable -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)) {
                        //There is no way to become an assistant in this environment: only explanations, not steps that lead to failure.
                        GroupCard {
                            Column(Modifier.padding(16.dp).testTag("setup-unavailable")) {
                                Text(PhoneSetupCopy.UNAVAILABLE, style = MikaType.BodyStrong, color = c.ink)
                                Text(PhoneSetupCopy.UNAVAILABLE_REASON, Modifier.padding(top = 6.dp), style = MikaType.Caption, color = c.ink2)
                            }
                        }
                    }
                    view.phase == SetupPhase.Success -> Centered(Modifier.weight(1f)) {
                        Hero({ ArtTile(MikaIcons.Check, dark = true) }, PhoneSetupCopy.SUCCESS_LINE, PhoneSetupCopy.SUCCESS_SUB, Modifier.testTag("setup-success"))
                        Text(
                            PhoneSetupCopy.successNote(view.restart), Modifier.padding(top = 20.dp, start = 24.dp, end = 24.dp),
                            style = MikaType.Hint, color = c.ink3, textAlign = TextAlign.Center,
                        )
                    }
                    shown == SetupScreen.Start -> Centered(Modifier.weight(1f)) {
                        Hero({ ArtTile(MikaIcons.Phone, dark = false) }, stringResource(R.string.phone_hero_title), stringResource(R.string.phone_hero_lead), Modifier.testTag("setup-start"))
                    }
                    shown == SetupScreen.Ready -> Centered(Modifier.weight(1f)) {
                        Hero(
                            { ArtTile(MikaIcons.Check, dark = true) },
                            stringResource(if (view.canConfirmAccessibility) R.string.phone_ready_title else R.string.phone_hero_title),
                            stringResource(R.string.phone_ready_lead), Modifier.testTag("setup-ready"),
                        )
                    }
                    shown == SetupScreen.Running -> Centered(Modifier.weight(1f)) {
                        Hero({ Ring() }, stringResource(R.string.phone_running_title), null, Modifier.testTag("setup-running"))
                        RunList(progress, view.phase == SetupPhase.Working)
                    }
                    shown == SetupScreen.Computer -> ComputerStart(view, usbCommand!!, onCopyUsbCommand, Modifier.weight(1f))
                    else -> Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)) {
                        val working = view.phase == SetupPhase.Working
                        if (assistFailed) {
                            Text(
                                stringResource(R.string.phone_assist_failed), Modifier.padding(start = 6.dp, end = 6.dp, bottom = 12.dp).testTag("setup-assist-failed"),
                                style = MikaType.Caption, color = c.ink2,
                            )
                        }
                        GroupCard {
                            view.order.forEachIndexed { index, step ->
                                val mark = view.marks.getValue(step)
                                val connecting = working && step == SetupStep.Connect
                                val value = when (mark) {
                                    StepMark.Done -> PhoneSetupCopy.step(step).done
                                    StepMark.Skipped -> PhoneSetupCopy.ACCESSIBILITY_SKIPPED
                                    else -> null
                                }
                                StepRow(
                                    step, index + 1, mark, expanded = step == view.current || connecting, first = index == 0, value = value,
                                    onClick = if (revisitable(step)) ({ onRevisit(step) }) else null,
                                ) {
                                    if (step == view.current) CurrentStepBody(
                                        step, view, onStepAction, onFailureFix, onAllowNotifications, onOpenPairingChannel, headsUpLowered, onOpenHeadsUp,
                                        onConfirmStep, onSubmit, onAppInfo, onSkipAccessibility, onRevisit, onDiagnostics, onConnectPort,
                                        assistPairing, assistAccessibility, assistDeveloperOptions, onManualDeveloperOptions,
                                        onAskUsb = if (usbCommand != null && !view.usbFallback) onAskUsb else null,
                                    )
                                    if (connecting) WorkingLine(scanning)
                                    if (usbCommand != null && view.usbFallback && (step == view.current || connecting)) {
                                        UsbStartCard(view.restart, usbCommand, onCopyUsbCommand)
                                    }
                                }
                            }
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp)) {
                    if (onboarding) ProgressDots(Onboarding.DOTS, Onboarding.dot(OnboardingStep.Phone), Modifier.padding(bottom = 14.dp))
                    val later = @Composable {
                        MikaButton(PhoneSetupCopy.LATER, onClose, Modifier.fillMaxWidth().testTag("setup-later"), kind = ButtonKind.Text, size = ButtonSize.Medium)
                    }
                    when {
                        view.phase == SetupPhase.Success -> MikaButton(
                            if (onboarding) PhoneSetupCopy.START_USING else PhoneSetupCopy.SUCCESS_DONE, onClose,
                            Modifier.fillMaxWidth().testTag("setup-done"),
                        )
                        view.phase == SetupPhase.Unavailable -> MikaButton(stringResource(R.string.ok_got_it), onClose, Modifier.fillMaxWidth().testTag("setup-got-it"))
                        shown == SetupScreen.Start -> {
                            MikaButton(stringResource(R.string.phone_hero_action), { onStepAction(SetupStep.Accessibility) }, Modifier.fillMaxWidth().testTag("setup-action"))
                            // Apps not installed from an app store may be blocked from enabling accessibility: first allow restricted settings in app info
                            if (view.showAppInfo) MikaButton(
                                PhoneSetupCopy.APP_INFO, onAppInfo, Modifier.padding(top = 10.dp).fillMaxWidth().testTag("setup-app-info"), kind = ButtonKind.Tonal,
                            )
                            later()
                        }
                        shown == SetupScreen.Ready -> {
                            MikaButton(stringResource(R.string.phone_ready_action), onStartAssist, Modifier.fillMaxWidth().testTag("setup-start-assist"))
                            later()
                        }
                        shown == SetupScreen.Running -> MikaButton(
                            stringResource(R.string.phone_running_stop), { onManual?.invoke() }, Modifier.fillMaxWidth().testTag("setup-stop-assist"),
                            kind = ButtonKind.Text, size = ButtonSize.Medium,
                        )
                        shown == SetupScreen.Computer -> {
                            WaitLine(if (view.phase == SetupPhase.Working) PhoneSetupCopy.WORKING else stringResource(R.string.phone_computer_waiting))
                            later()
                        }
                        else -> {
                            onRetryAssist?.let {
                                MikaButton(stringResource(R.string.phone_retry_assist), it, Modifier.fillMaxWidth().testTag("setup-retry-assist"), kind = ButtonKind.Tonal)
                            }
                            later()
                        }
                    }
                }
            }
        }
        if (moreOpen) {
            val actions = listOfNotNull(
                manualEntry?.let { SheetAction(stringResource(R.string.phone_manual), MikaIcons.Lines, onClick = it) },
                onDiagnostics?.let { SheetAction(PhoneSetupCopy.DIAGNOSTICS, MikaIcons.Copy, onClick = it) },
            )
            ActionSheet(null, actions, onDismiss = { moreOpen = false })
        }
    }
}

/** One thing per screen: content is centered; scrolls when it doesn't fit. */
@Composable
private fun Centered(modifier: Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

/** Big art, big title and one gray line in the center. */
@Composable
private fun Hero(art: @Composable () -> Unit, title: String, lead: String?, modifier: Modifier = Modifier) {
    val c = MikaTheme.colors
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        art()
        Text(title, Modifier.padding(top = 24.dp), style = HeroTitle, color = c.ink, textAlign = TextAlign.Center)
        lead?.let { Text(it, Modifier.padding(top = 8.dp), style = MikaType.Body, color = c.ink2, textAlign = TextAlign.Center) }
    }
}

private val HeroTitle = MikaType.LargeTitle.copy(fontSize = 23.sp, lineHeight = 30.sp)
private val ArtShape = RoundedCornerShape(32.dp)

/** An icon in a rounded square: [dark] is a dark background with a light icon (done), otherwise white background. */
@Composable
private fun ArtTile(icon: ImageVector, dark: Boolean) {
    val c = MikaTheme.colors
    Box(Modifier.size(104.dp).background(if (dark) c.ink else c.surface, ArtShape), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(44.dp), tint = if (dark) c.surface else c.ink)
    }
}

/** Spinning ring during auto setup, with a phone in the middle. */
@Composable
private fun Ring() {
    val c = MikaTheme.colors
    Box(Modifier.size(104.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.fillMaxSize(), color = c.ink, trackColor = c.hair, strokeWidth = 3.dp)
        Icon(MikaIcons.Phone, null, Modifier.size(36.dp), tint = c.ink)
    }
}

/** Auto setup items: done ones get a check, the current one spins, later ones are gray. When [connecting], only the last item remains. */
@Composable
private fun RunList(p: AutoProgress, connecting: Boolean) {
    val c = MikaTheme.colors
    val items = buildList {
        add(stringResource(R.string.phone_run_dev) to p.developerOptions)
        add(stringResource(R.string.phone_run_usb) to p.usbDebugging)
        if (p.computer) add(stringResource(R.string.phone_run_computer) to false)
        else {
            add(stringResource(R.string.phone_run_wireless) to (p.wirelessDebugging || connecting))
            add(stringResource(R.string.phone_run_connect) to false)
        }
    }
    val current = items.indexOfFirst { !it.second }
    Column(Modifier.padding(top = 26.dp).width(220.dp).testTag("setup-run-list"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.forEachIndexed { i, (label, done) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(20.dp), contentAlignment = Alignment.Center) {
                    when {
                        done -> DoneDot(20.dp)
                        i == current -> CircularProgressIndicator(Modifier.size(16.dp), color = c.ink, strokeWidth = 2.dp)
                        else -> Box(Modifier.size(18.dp).border(1.5.dp, c.ink3.copy(alpha = 0.6f), CircleShape))
                    }
                }
                Spacer(Modifier.width(12.dp))
                Text(label, style = MikaType.Body, color = if (done || i == current) c.ink else c.ink3)
            }
        }
    }
}

/** Done: a check inside a dark dot. */
@Composable
private fun DoneDot(size: Dp) {
    val c = MikaTheme.colors
    Box(Modifier.size(size).background(c.ink, CircleShape), contentAlignment = Alignment.Center) {
        Icon(MikaIcons.Check, null, Modifier.size(size * 0.6f), tint = c.surface)
    }
}

/** Bottom row: a small ring plus a line saying what it's waiting for. */
@Composable
private fun WaitLine(text: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 40.dp).testTag("setup-waiting"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        CircularProgressIndicator(Modifier.size(13.dp), color = MikaTheme.colors.ink2, strokeWidth = 2.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, style = MikaType.Caption, color = MikaTheme.colors.ink2)
    }
}

/**
 * Phones without wireless debugging: developer options and USB debugging are already on; all that's left is to connect to a computer with a cable and run the start command once.
 * When the assistant was started this way and has now stopped ([HelperRestart.UsbCommand]), the title says "Run again" and the reason it stopped is shown above.
 */
@Composable
private fun ComputerStart(view: SetupView, command: String, onCopy: () -> Unit, modifier: Modifier) {
    val c = MikaTheme.colors
    Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 16.dp).testTag("setup-computer")) {
        Hero(
            { ArtTile(MikaIcons.Desktop, dark = false) },
            stringResource(if (view.restart == HelperRestart.UsbCommand) R.string.phone_usb_again_title else R.string.phone_computer_title),
            stringResource(R.string.phone_computer_lead),
        )
        view.failure?.let { f ->
            val fc = PhoneSetupCopy.failure(f.reason)
            Column(Modifier.padding(top = 20.dp).fillMaxWidth().background(c.surface, MikaShapes.Chip).padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(fc.title, style = MikaType.BodyStrong, color = c.ink)
                Text(fc.body, Modifier.padding(top = 2.dp), style = MikaType.Caption, color = c.ink2)
            }
        }
        Row(Modifier.padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            DoneDot(24.dp)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.phone_computer_done), Modifier.weight(1f), style = MikaType.Body, color = c.ink2)
            Text(PhoneSetupCopy.step(SetupStep.UsbDebugging).done, style = MikaType.Caption, color = c.ink3)
        }
        Row(Modifier.padding(top = 18.dp)) {
            Box(Modifier.size(24.dp).background(c.ink, CircleShape), contentAlignment = Alignment.Center) {
                Text("2", style = MikaType.Label.copy(fontWeight = FontWeight.Bold), color = c.surface)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.phone_computer_run), style = MikaType.BodyStrong, color = c.ink)
                Text(stringResource(R.string.phone_computer_hint), Modifier.padding(top = 3.dp), style = MikaType.Caption, color = c.ink2)
                CommandBlock(command, onCopy, Modifier.padding(top = 12.dp))
            }
        }
    }
}

/** Command on a dark background, with "Copy" at the bottom right. */
@Composable
private fun CommandBlock(command: String, onCopy: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().background(CommandBg, MikaShapes.Chip).padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp)) {
        Text(command, Modifier.testTag("setup-usb-command"), fontFamily = FontFamily.Monospace, style = MikaType.Hint, color = CommandInk)
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            Row(
                Modifier.background(CommandButton, MikaShapes.Tile).clickable(onClick = onCopy).padding(horizontal = 12.dp, vertical = 6.dp).testTag("setup-usb-copy"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(MikaIcons.Copy, null, Modifier.size(14.dp), tint = Color.White)
                Spacer(Modifier.width(6.dp))
                Text(PhoneSetupCopy.USB_COPY, style = MikaType.Label, color = Color.White)
            }
        }
    }
}

private val CommandBg = Color(0xFF141416)
private val CommandInk = Color(0xFFD9D9DE)
private val CommandButton = Color(0xFF2C2C30)

/**
 * The other path in the checklist: start the assistant from a computer over a USB cable. Shown in the current step: title, one line of explanation, the command and a copy button.
 *When the assistant is started like this ([HelperRestart.UsbCommand]), the title says "Run again"。
 */
@Composable
internal fun UsbStartCard(restart: HelperRestart, command: String, onCopy: () -> Unit) {
    val c = MikaTheme.colors
    val (title, body) = PhoneSetupCopy.usbCard(restart)
    Column(Modifier.padding(top = 12.dp).fillMaxWidth().background(c.bg, MikaShapes.Chip).padding(12.dp).testTag("setup-usb")) {
        Text(title, style = MikaType.BodyStrong, color = c.ink)
        Text(body, Modifier.padding(top = 2.dp), style = MikaType.Caption, color = c.ink2)
        CommandBlock(command, onCopy, Modifier.padding(top = 10.dp))
    }
}

/**A line in the list: on the left are marks (tick after completion, solid number for the current step, empty number for the unturned turn), title and gray text status on the right; [expanded] means the content of this step is placed below.*/
@Composable
private fun StepRow(
    step: SetupStep,
    number: Int,
    mark: StepMark,
    expanded: Boolean,
    first: Boolean,
    value: String?,
    onClick: (() -> Unit)?,
    body: @Composable () -> Unit,
) {
    val c = MikaTheme.colors
    val title = PhoneSetupCopy.step(step).title
    Column(Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).testTag("setup-step-${step.name}")) {
        if (!first) Hairline(start = 60.dp)
        Row(
            Modifier.fillMaxWidth().heightIn(min = MikaSize.RowMin).padding(horizontal = 16.dp),
            verticalAlignment = if (expanded) Alignment.Top else Alignment.CenterVertically,
        ) {
            StepMarker(number, mark, expanded)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f).padding(vertical = if (expanded) 15.dp else 11.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title, Modifier.weight(1f), style = if (expanded) MikaType.BodyStrong else MikaType.Body,
                        color = if (mark == StepMark.Todo || mark == StepMark.Skipped) c.ink3 else c.ink,
                    )
                    value?.let { Text(it, Modifier.padding(start = 12.dp), style = MikaType.Caption, color = c.ink3) }
                    if (onClick != null) {
                        Spacer(Modifier.width(10.dp))
                        RowChevron()
                    }
                }
                body()
            }
        }
    }
}

@Composable
private fun StepMarker(n: Int, mark: StepMark, expanded: Boolean) {
    val c = MikaTheme.colors
    Box(Modifier.width(30.dp).then(if (expanded) Modifier.padding(top = 14.dp) else Modifier), contentAlignment = Alignment.Center) {
        when (mark) {
            StepMark.Done -> DoneDot(24.dp)
            StepMark.Failed -> Icon(MikaIcons.Exclaim, null, Modifier.size(20.dp), tint = c.bad)
            StepMark.Current -> Box(Modifier.size(24.dp).background(c.ink, CircleShape), contentAlignment = Alignment.Center) {
                Text("$n", style = MikaType.Label.copy(fontWeight = FontWeight.Bold), color = c.surface)
            }
            StepMark.Todo, StepMark.Skipped -> Box(
                Modifier.size(24.dp).border(1.dp, c.ink3.copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center,
            ) {
                Text(if (mark == StepMark.Skipped) "–" else "$n", style = MikaType.Hint.copy(fontWeight = FontWeight.SemiBold), color = c.ink3)
            }
        }
    }
}

/**A button in the current step: the first [primary] is drawn as the main button, and the rest are text links.*/
private class StepAction(val text: String, val tag: String, val primary: Boolean, val onClick: () -> Unit)

@Composable
private fun CurrentStepBody(
    step: SetupStep,
    view: SetupView,
    onStepAction: (SetupStep) -> Unit,
    onFailureFix: (BuiltinShellFix) -> Unit,
    onAllowNotifications: () -> Unit,
    onOpenPairingChannel: () -> Unit,
    headsUpLowered: Boolean,
    onOpenHeadsUp: () -> Unit,
    onConfirmStep: (SetupStep) -> Unit,
    onSubmit: (String, Int?) -> Unit,
    onAppInfo: () -> Unit,
    onSkipAccessibility: () -> Unit,
    onRevisit: (SetupStep?) -> Unit,
    onDiagnostics: (() -> Unit)?,
    onConnectPort: ((Int) -> Unit)?,
    assistPairing: Boolean,
    assistAccessibility: Boolean,
    assistDeveloperOptions: Boolean,
    onManualDeveloperOptions: () -> Unit,
    onAskUsb: (() -> Unit)?,
) {
    val c = MikaTheme.colors
    val copy = PhoneSetupCopy.step(step)
    if (view.canConfirmAccessibility && step == SetupStep.Accessibility) {
        BodyText(stringResource(R.string.phone_step_a11y_confirm_body))
        StepActions(listOf(StepAction(PhoneSetupCopy.TURNED_ON_NEXT, "setup-confirm", true) { onConfirmStep(step) }))
        return
    }
    val actions = mutableListOf<StepAction>()
    var manualOpen by rememberSaveable(step) { mutableStateOf(false) }
    // Rare cases: an error, needing to go back to an earlier step, a notification problem. Shown only when they occur, each as a light-tinted block
    view.failure?.let { f ->
        val fc = PhoneSetupCopy.failure(f.reason)
        Column(Modifier.padding(top = 8.dp).fillMaxWidth().background(c.badSoft, MikaShapes.Chip).padding(horizontal = 12.dp, vertical = 9.dp)) {
            Text(fc.title, style = MikaType.BodyStrong, color = c.bad)
            Text(fc.body, Modifier.padding(top = 2.dp), style = MikaType.Caption, color = c.ink2)
        }
        // When the USB command has to be run again, the card below already has the command and a copy button, so do not repeat one here
        if (f.fix != BuiltinShellFix.RunUsbCommand || !view.usbFallback) {
            actions += StepAction(PhoneSetupCopy.fixLabel(f.fix), "setup-fix", true) { onFailureFix(f.fix) }
        }
        if (view.phase == SetupPhase.Failed) onDiagnostics?.let { actions += StepAction(PhoneSetupCopy.DIAGNOSTICS, "setup-diagnostics-failed", false, it) }
    }
    // Which earlier step is the most likely cause when it fails: say it plainly and offer a button to go back
    view.suspect?.let { s ->
        Notice(PhoneSetupCopy.suspect(s), "setup-suspect")
        actions += StepAction(PhoneSetupCopy.goBackTo(s.step), "setup-suspect-back", view.failure == null) { onRevisit(s.step) }
    }
    // Without accessibility the pairing code can only be entered in the notification: if the notification cannot be posted, fix that first, and make it this step's primary button
    val fixNotificationsFirst = step == SetupStep.PairingCode && view.needsNotifications && !view.autoRead
    if (step == SetupStep.PairingCode) {
        when (view.notifyIssue) {
            PairingNotifyIssue.NotificationsOff -> {
                Notice(PhoneSetupCopy.NEED_NOTIFICATIONS, null)
                actions += StepAction(PhoneSetupCopy.ALLOW_NOTIFICATIONS, "setup-notify-fix", fixNotificationsFirst, onAllowNotifications)
            }
            PairingNotifyIssue.ChannelOff -> {
                Notice(PhoneSetupCopy.PAIRING_CHANNEL_OFF, null)
                actions += StepAction(PhoneSetupCopy.OPEN_PAIRING_CHANNEL, "setup-notify-fix", fixNotificationsFirst, onOpenPairingChannel)
            }
            // Pulling down the shade still works for entering the code: only mention it and do not take over the primary button; with accessibility on the notification is not needed, so say nothing
            PairingNotifyIssue.NotHeadsUp -> if (!view.autoRead) {
                Notice(PhoneSetupCopy.PAIRING_LOWERED, "setup-pairing-lowered")
                actions += StepAction(PhoneSetupCopy.OPEN_HEADS_UP, "setup-pairing-lowered-open", false, onOpenPairingChannel)
            }
            null -> Unit
        }
        if (headsUpLowered && !view.needsNotifications) {
            Notice(PhoneSetupCopy.HEADS_UP_LOWERED, "setup-heads-up")
            actions += StepAction(PhoneSetupCopy.OPEN_HEADS_UP, "setup-heads-up-open", false, onOpenHeadsUp)
        }
    }

    //One sentence. One step of pairing: if barrier-free is turned on, ask Claire to read the code by itself; if it is not turned on, just three lines of "fill in the code in the notification"
    val assistedDeveloper = assistDeveloperOptions && step == SetupStep.DeveloperOptions
    val a11y = step == SetupStep.Accessibility
    when {
        step == SetupStep.PairingCode && (assistPairing || view.autoRead) -> BodyText(
            if (assistPairing) stringResource(R.string.phone_step_pair_assisted_body) else PhoneSetupCopy.AUTO_READ_HINT, "setup-pairing-hint",
        )
        step == SetupStep.PairingCode -> NotifyGuide()
        a11y && assistAccessibility -> BodyText(stringResource(R.string.phone_step_a11y_assisted_body))
        assistedDeveloper -> BodyText(stringResource(R.string.phone_step_dev_assisted_body))
        assistPairing && step == SetupStep.WirelessDebugging -> BodyText(stringResource(R.string.phone_step_wireless_assisted_body))
        //The above error description has already explained what to do when the connection fails, and no longer says "it will take a few seconds".
        step == SetupStep.Connect && view.failure != null -> Unit
        else -> BodyText(copy.body)
    }
    if (step == SetupStep.PairingCode && view.portFound && !view.autoRead) {
        Text(PhoneSetupCopy.PORT_FOUND, Modifier.padding(top = 4.dp), style = MikaType.Caption, color = c.ok)
    }

    //One main button, the rest are text links
    //When automatic assistance is not available, it is the same as before: it is recommended to skip the barrier-free step. After pairing, Claire will open it by itself and will not be blocked by "restricted settings"
    val skipFirst = a11y && !assistAccessibility
    if (skipFirst) actions += StepAction(PhoneSetupCopy.ACCESSIBILITY_SKIP, "setup-skip-a11y", true, onSkipAccessibility)
    if (view.failure == null && copy.action != null) {
        val action = when {
            assistedDeveloper -> stringResource(R.string.phone_step_dev_assisted_action)
            assistPairing -> stringResource(R.string.phone_pair_assisted_action)
            else -> copy.action
        }
        actions += StepAction(action, "setup-action", !skipFirst && !fixNotificationsFirst) { onStepAction(step) }
        if (assistedDeveloper) actions += StepAction(PhoneSetupCopy.DEV_MANUAL, "setup-dev-manual", false, onManualDeveloperOptions)
    }
    if (a11y && view.showAppInfo) actions += StepAction(PhoneSetupCopy.APP_INFO, "setup-app-info", false, onAppInfo)
    if (a11y && !skipFirst) actions += StepAction(PhoneSetupCopy.ACCESSIBILITY_SKIP_MANUAL, "setup-skip-a11y", false, onSkipAccessibility)
    //The switch I read is just for reference: the user said that once it is turned on, it will go down and it will not get stuck at any step.
    if (step in PhoneSetupFlow.CONFIRMABLE) actions += StepAction(PhoneSetupCopy.TURNED_ON_NEXT, "setup-confirm", false) { onConfirmStep(step) }
    if (step == SetupStep.PairingCode) actions += StepAction(PhoneSetupCopy.MANUAL_TOGGLE, "setup-manual", false) { manualOpen = !manualOpen }
    if (view.revisiting) actions += StepAction(PhoneSetupCopy.REVISIT_BACK, "setup-revisit-back", false) { onRevisit(null) }
    StepActions(actions)
    if (step == SetupStep.WirelessDebugging) onAskUsb?.let { AskLink(PhoneSetupCopy.USB_ASK, "setup-usb-ask", it) }

    if (step == SetupStep.PairingCode && manualOpen) ManualCode(askPort = !view.portFound, onSubmit = onSubmit)
    //Port not found automatically: Ask the user to fill in the information according to the "Wireless Debugging" page
    if (step == SetupStep.Connect && view.failure?.reason == BuiltinShellFailure.ConnectFailed) onConnectPort?.let { ConnectPort(it) }
    Trouble(PhoneSetupCopy.trouble(step, assistedDeveloper, view.autoRead))
}

@Composable
private fun BodyText(text: String, tag: String? = null) {
    Text(text, Modifier.padding(top = 6.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier), style = MikaType.Caption, color = MikaTheme.colors.ink2)
}

/**A reminder that only appears when it happens: a piece of light yellow background and a sentence or two.*/
@Composable
private fun Notice(text: String, tag: String?) {
    Text(
        text,
        Modifier.padding(top = 8.dp).fillMaxWidth().background(MikaTheme.colors.warnSoft, MikaShapes.Chip)
            .padding(horizontal = 12.dp, vertical = 9.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
        style = MikaType.Caption, color = MikaTheme.colors.ink,
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StepActions(actions: List<StepAction>) {
    if (actions.isEmpty()) return
    val c = MikaTheme.colors
    val primary = actions.firstOrNull { it.primary }
    val ordered = listOfNotNull(primary) + actions.filter { it !== primary }
    FlowRow(
        Modifier.padding(top = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ordered.forEach { a ->
            MikaButton(
                a.text, a.onClick, Modifier.testTag(a.tag),
                kind = if (a === primary) ButtonKind.Primary else ButtonKind.Tonal, size = ButtonSize.Medium,
            )
        }
    }
}

/** A line of gray text with an arrow; tapping it expands another path. */
@Composable
private fun AskLink(text: String, tag: String, onClick: () -> Unit) {
    val c = MikaTheme.colors
    Row(Modifier.padding(top = 10.dp).heightIn(min = 36.dp).clickable(onClick = onClick).testTag(tag), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MikaType.Caption, color = c.ink2)
        Spacer(Modifier.width(6.dp))
        RowChevron()
    }
}

/**"Encountering a problem?": Normally keeping it closed, clicking on it is a few lines of solutions for rare situations.*/
@Composable
private fun Trouble(lines: List<String>) {
    if (lines.isEmpty()) return
    val c = MikaTheme.colors
    var open by rememberSaveable(lines) { mutableStateOf(false) }
    Text(
        PhoneSetupCopy.TROUBLE, Modifier.padding(top = 6.dp).clickable { open = !open }.padding(vertical = 4.dp).testTag("setup-trouble"),
        style = MikaType.Hint, color = c.ink3,
    )
    if (!open) return
    lines.forEach { Text("· $it", Modifier.padding(top = 2.dp), style = MikaType.Hint, color = c.ink2) }
}

/**Accessibility is not turned on: Three lines clearly explain how to fill in the pairing code into the notification without leaving the pairing window.*/
@Composable
private fun NotifyGuide() {
    val c = MikaTheme.colors
    Column(Modifier.padding(top = 6.dp).testTag("setup-pairing-guide"), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        PhoneSetupCopy.NOTIFY_GUIDE.forEachIndexed { i, line ->
            Row {
                Text("${i + 1}.", Modifier.width(18.dp), style = MikaType.Caption, color = c.ink3)
                Text(line, Modifier.weight(1f), style = MikaType.Caption, color = c.ink2)
            }
        }
    }
}

/** Fallback when the notification did not appear: enter the code directly in the app (plus the port when the pairing window cannot be found). */
@Composable
private fun ManualCode(askPort: Boolean, onSubmit: (String, Int?) -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    Text(PhoneSetupCopy.MANUAL_HINT, Modifier.padding(top = 4.dp), style = MikaType.Hint, color = MikaTheme.colors.ink3)
    MikaTextField(
        code, { code = it; error = null }, Modifier.fillMaxWidth().padding(top = 6.dp).keepsKeyboard().testTag("setup-code"),
        label = { Text(PhoneSetupCopy.CODE_LABEL) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
    )
    if (askPort) {
        MikaTextField(
            port, { port = it; error = null }, Modifier.fillMaxWidth().padding(top = 6.dp).keepsKeyboard().testTag("setup-port"),
            label = { Text(PhoneSetupCopy.PORT_LABEL) }, supportingText = { Text(PhoneSetupCopy.PORT_HINT) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    }
    error?.let { Text(it, Modifier.padding(top = 4.dp), style = MikaType.Hint, color = MikaTheme.colors.bad) }
    PillButton(PhoneSetupCopy.SUBMIT, primary = true, tag = "setup-submit") {
        val c = PairingCode.normalize(code)
        val p = if (askPort && port.isNotBlank()) PairingCode.port(port) else null
        error = when {
            c == null -> PhoneSetupCopy.CODE_INVALID
            askPort && port.isNotBlank() && p == null -> PhoneSetupCopy.PORT_INVALID
            else -> null
        }
        if (error == null && c != null) onSubmit(c, p)
    }
}

/** The wireless debugging port the user enters: the whole "IP address and port" may have been pasted (take what follows the last colon), and it may contain spaces or full-width digits; null when outside 1–65535. */
internal object ConnectPortInput {
    fun parse(text: String): Int? {
        val tail = text.substringAfterLast(':').substringAfterLast('：')
        val digits = tail.filterNot { it.isWhitespace() }.map { c -> if (c in '０'..'９') '0' + (c - '０') else c }.joinToString("")
        return PairingCode.port(digits)
    }
}

/** Fallback when connecting fails: enter the port from the "Wireless debugging" screen and tap "Connect". */
@Composable
private fun ConnectPort(onConnect: (Int) -> Unit) {
    var port by rememberSaveable { mutableStateOf("") }
    var invalid by remember { mutableStateOf(false) }
    MikaTextField(
        port, { port = it; invalid = false }, Modifier.fillMaxWidth().padding(top = 10.dp).keepsKeyboard().testTag("setup-connect-port"),
        label = { Text(PhoneSetupCopy.CONNECT_PORT_LABEL) },
        supportingText = { Text(if (invalid) PhoneSetupCopy.PORT_INVALID else PhoneSetupCopy.CONNECT_PORT_HINT, color = if (invalid) MikaTheme.colors.bad else MikaTheme.colors.ink3) },
        singleLine = true, isError = invalid,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
    PillButton(PhoneSetupCopy.CONNECT_PORT_SUBMIT, primary = false, tag = "setup-connect-port-submit") {
        val p = ConnectPortInput.parse(port)
        invalid = p == null
        if (p != null) onConnect(p)
    }
}

@Composable
private fun WorkingLine(scanning: Boolean) {
    Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CircularProgressIndicator(Modifier.size(14.dp), color = MikaTheme.colors.accent, strokeWidth = 2.dp)
        Text(
            if (scanning) PhoneSetupCopy.SCANNING_PORTS else PhoneSetupCopy.WORKING, Modifier.testTag("setup-working"),
            style = MikaType.Caption, color = MikaTheme.colors.ink2,
        )
    }
}

@Composable
private fun PillButton(text: String, primary: Boolean, tag: String? = null, onClick: () -> Unit) {
    MikaButton(
        text, onClick, Modifier.padding(top = 10.dp).then(if (tag != null) Modifier.testTag(tag) else Modifier),
        kind = if (primary) ButtonKind.Primary else ButtonKind.Tonal, size = ButtonSize.Small,
    )
}

// ---------- Settings page "Advanced" ----------

// ---------- Chat page ----------

/** One line below a task card when the task needs the phone but phone control is not ready. */
@Composable
fun PhoneSetupLine(onOpen: () -> Unit) {
    val shape = MikaShapes.Card
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp).cardSurface(MikaTheme.colors, shape)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(PhoneSetupCopy.DEGRADED_LINE, Modifier.weight(1f), style = MikaType.Caption, color = MikaTheme.colors.ink2)
        Text(
            PhoneSetupCopy.DEGRADED_ACTION, Modifier.clickable(onClick = onOpen).padding(4.dp).testTag("phone-setup-open"),
            style = MikaType.Body.copy(fontWeight = FontWeight.SemiBold), color = MikaTheme.colors.ink,
        )
    }
}
