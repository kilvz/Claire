package com.wangzan101.mika.cap.phone.setup

import android.content.Context
import android.content.Intent
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.core.device.shell.BuiltinShellFix
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.core.device.shell.PhoneSetupFlow
import com.wangzan101.mika.settings.MikaPause
import com.wangzan101.mika.ui.MainActivity

/** The results of automatic assistance: [Done] Finished or no need to do it; [Stopped] The user paused, left the settings or the accessibility was interrupted, and did not click; [Failed] The key point was not found in the middle of the click.*/
internal enum class AssistOutcome { Done, Stopped, Failed }

/**
 *The user clicks on automatic assistance once: the developer options, USB debugging and pairing windows are opened for the user, and the confirmation that the system pops up is still by the user.。
 *When it fails ([AssistOutcome.Failed]), if it is still stuck in the system settings, Mika will be called back to the front desk, and the boot page will return to the manual step.。
 */
internal suspend fun runAssistedDeveloperSetup(
    phone: PhoneServices,
    source: Context,
    service: ScreenAccessibility,
    profile: DeveloperOptionsProfile,
): AssistOutcome {
    val outcome = assist(phone, source, service, profile)
    if (outcome == AssistOutcome.Failed && DeveloperOptionsNavigator.hasForegroundSettings(service)) {
        runCatching { service.startActivity(Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    return outcome
}

private suspend fun assist(
    phone: PhoneServices,
    source: Context,
    service: ScreenAccessibility,
    profile: DeveloperOptionsProfile,
): AssistOutcome {
    val app = service.applicationContext
    val resolver = app.contentResolver
    val pause = MikaPause.get(app)
    fun canContinue(from: Context) = !pause.paused() && ScreenAccessibility.instance.value === service &&
        (from !== service || DeveloperOptionsNavigator.hasForegroundSettings(service))

    var from = source
    if (!canContinue(from)) return AssistOutcome.Stopped
    val progress = PhoneSetupProgress(service)
    try {
        if (!runCatching { DeveloperSettings.developerOptions(resolver) }.getOrDefault(false)) {
            val entry = when (profile.start) {
                DeveloperOptionsStart.AboutPhone -> DeveloperSettings.aboutPhone().take(1)
                DeveloperOptionsStart.DeveloperOptions -> DeveloperSettings.developerOptionsPage().take(1)
            }
            if (!openSetupSettings(from, entry) || !DeveloperOptionsNavigator.enable(app, profile, progress::waitingForConfirmation)) return AssistOutcome.Failed
            from = service
        }

        fun needsPairing(): Boolean = when (val status = PhoneSetupFlow.effectiveStatus(phone.shellControl.status.value, phone.pairing.repairing.value)) {
            BuiltinShellStatus.NotPaired -> true
            is BuiltinShellStatus.Failed -> status.reason.duringPairing || status.fix == BuiltinShellFix.RePair
            else -> false
        }
        if (!needsPairing()) return AssistOutcome.Done
        if (!canContinue(from)) return AssistOutcome.Stopped
        if (!runCatching { DeveloperSettings.usbDebugging(resolver) }.getOrDefault(false)) {
            if (!openSetupSettings(from, DeveloperSettings.usbDebuggingPage()) ||
                !DeveloperOptionsNavigator.enableUsbDebugging(app, service, progress::waitingForConfirmation)
            ) return AssistOutcome.Failed
            from = service
        }
        if (!needsPairing()) return AssistOutcome.Done
        if (!canContinue(from)) return AssistOutcome.Stopped
        if (!openSetupSettings(from, DeveloperSettings.wirelessDebuggingPage())) return AssistOutcome.Failed
        phone.pairing.begin()
        return if (WirelessPairingNavigator.openPairing(app, profile.wirelessLayout, progress::waitingForConfirmation)) AssistOutcome.Done
            else AssistOutcome.Failed
    } finally {
        progress.close()
    }
}

private fun openSetupSettings(source: Context, intents: List<Intent>): Boolean = intents.any { intent ->
    val target = DeveloperOptionsNavigator.trustedSettingsIntent(source, intent) ?: return@any false
    if (source is ScreenAccessibility) target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { source.startActivity(target) }.isSuccess
}
