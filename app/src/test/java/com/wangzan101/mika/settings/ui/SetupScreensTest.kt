package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.core.device.shell.BuiltinShellFailure
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.core.device.shell.PhoneSetupFlow
import com.wangzan101.mika.core.device.shell.SetupInputs
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which screen the setup flow shows: the user only turns on accessibility, the rest is automatic; the result is one of success, switch to manual, or switch to computer. */
class SetupScreensTest {
    private val a11yOff = SetupInputs(false, false, BuiltinShellStatus.NotPaired, accessibility = false, accessibilityFirst = true, accessibilityConfirmationPending = true)
    private val a11yOn = a11yOff.copy(accessibility = true)
    private fun pick(i: SetupInputs, auto: Boolean = true, assisting: Boolean = false) =
        SetupScreens.pick(PhoneSetupFlow.view(i), i.wirelessMissing, auto, assisting)

    @Test fun startsWithTurningOnAccessibility() = assertEquals(SetupScreen.Start, pick(a11yOff))

    @Test fun waitsForTheUserToStartAfterAccessibilityIsOn() {
        assertEquals(SetupScreen.Ready, pick(a11yOn))
        // Returning to Claire in the middle of automatic setup: keep tapping on the same screen
        assertEquals(SetupScreen.Ready, pick(a11yOn.copy(accessibilityConfirmationPending = false, developerOptions = true)))
    }

    @Test fun showsProgressWhileMikaTapsOrConnects() {
        assertEquals(SetupScreen.Running, pick(a11yOn.copy(accessibilityConfirmationPending = false), assisting = true))
        assertEquals(SetupScreen.Running, pick(a11yOn.copy(accessibilityConfirmationPending = false, developerOptions = true, wirelessDebugging = true, status = BuiltinShellStatus.Connecting)))
    }

    @Test fun failuresAndManualChoiceUseTheChecklist() {
        assertEquals(SetupScreen.Checklist, pick(a11yOn, auto = false))
        val failed = a11yOn.copy(accessibilityConfirmationPending = false, developerOptions = true, wirelessDebugging = true, status = BuiltinShellStatus.Failed(BuiltinShellFailure.WrongCode))
        assertEquals(SetupScreen.Checklist, pick(failed))
    }

    @Test fun phonesWithoutWirelessDebuggingGoToTheComputerOnceUsbDebuggingIsOn() {
        val missing = a11yOn.copy(accessibilityConfirmationPending = false, wirelessMissing = true, wirelessDebugging = null)
        // First two steps aren't done yet: auto-enable developer options and USB debugging first
        assertEquals(SetupScreen.Ready, pick(missing))
        assertEquals(SetupScreen.Running, pick(missing, assisting = true))
        // Done: whether automatic or manual, switch to the computer command
        assertEquals(SetupScreen.Computer, pick(missing.copy(developerOptions = true)))
        assertEquals(SetupScreen.Computer, pick(missing.copy(developerOptions = true), auto = false))
    }

    @Test fun huaweiWithTheHiddenWirelessSwitchAlsoGoesToTheComputer() {
        val hidden = a11yOn.copy(
            accessibilityConfirmationPending = false, developerOptions = true, usbDebugging = true,
            wirelessDebugging = false, wirelessMissing = true,
        )
        assertEquals(SetupScreen.Computer, pick(hidden))
    }
}
