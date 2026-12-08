package com.wangzan101.mika.ui

import org.junit.Rule
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.core.device.shell.AutoOnBlock
import com.wangzan101.mika.core.device.shell.HelperRestart
import com.wangzan101.mika.core.device.shell.RecoveryCapability
import com.wangzan101.mika.core.device.shell.RecoveryConsent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.core.device.shell.PermissionResult
import com.wangzan101.mika.core.device.shell.RepairOutcome
import com.wangzan101.mika.core.device.shell.RestoreOutcome
import com.wangzan101.mika.settings.ui.RecoveryCopy

class RecoveryCopyTest {
    @get:Rule val texts = ChineseTexts()

    @Test
    fun pendingNoteOnlyForDefaultOnesNotYetApplied() {
        val a11y = RecoveryCapability.Accessibility
        val fresh = RecoveryConsent()
        // 还没配好手机操作:开关显示打开,下面说要先完成设置
        assertNotNull(RecoveryCopy.pending(a11y, fresh, paired = false, autoFailed = emptyMap()))
        // 配好了、正在补上:不多说;补上没成功:照实说
        assertNull(RecoveryCopy.pending(a11y, fresh, paired = true, autoFailed = emptyMap()))
        assertNotNull(RecoveryCopy.pending(a11y, fresh, paired = true, autoFailed = mapOf(a11y to "x")))
        // 已经生效,或用户亲手关掉:什么都不说
        assertNull(RecoveryCopy.pending(a11y, RecoveryConsent(applied = setOf(a11y)), paired = false, autoFailed = mapOf(a11y to "x")))
        assertNull(RecoveryCopy.pending(a11y, RecoveryConsent(declined = setOf(a11y)), paired = false, autoFailed = emptyMap()))
    }

    /** The helper was only ever started with the USB command: the two items that restart the helper over wireless debugging say it is not needed; the other items stay as they are. */
    @Test
    fun wirelessOnlyCapabilitiesSayTheyNeedPairingWhenStartedOverUsb() {
        val usb = HelperRestart.UsbCommand
        listOf(RecoveryCapability.RestoreAfterReboot, RecoveryCapability.AutoWirelessDebugging).forEach { c ->
            val note = RecoveryCopy.pending(c, RecoveryConsent(applied = setOf(c)), paired = true, autoFailed = emptyMap(), restart = usb)
            assertNotNull(c.name, note)
            // 用户关掉的不多说;配对过的照旧
            assertNull(RecoveryCopy.pending(c, RecoveryConsent(declined = setOf(c)), paired = true, autoFailed = emptyMap(), restart = usb))
            assertNull(RecoveryCopy.pending(c, RecoveryConsent(applied = setOf(c)), paired = true, autoFailed = emptyMap(), restart = HelperRestart.Wireless))
        }
        assertNull(RecoveryCopy.pending(RecoveryCapability.Accessibility, RecoveryConsent(), paired = true, autoFailed = emptyMap(), restart = usb))
    }

    /** Started with Shizuku: the two items that restart over wireless debugging explain that no wireless-debugging pairing is needed; accessibility and the battery whitelist stay as they are. */
    @Test
    fun shizukuRestartExplainsNoWirelessPairingNeeded() {
        val shizuku = HelperRestart.Shizuku
        listOf(RecoveryCapability.RestoreAfterReboot, RecoveryCapability.AutoWirelessDebugging).forEach { c ->
            val note = RecoveryCopy.pending(c, RecoveryConsent(applied = setOf(c)), paired = false, autoFailed = emptyMap(), restart = shizuku)
            assertNotNull(c.name, note)
            assertNull(RecoveryCopy.pending(c, RecoveryConsent(declined = setOf(c)), paired = false, autoFailed = emptyMap(), restart = shizuku))
        }
        assertNull(RecoveryCopy.pending(RecoveryCapability.Accessibility, RecoveryConsent(applied = setOf(RecoveryCapability.Accessibility)), paired = false, autoFailed = emptyMap(), restart = shizuku))
        assertNull(RecoveryCopy.pending(RecoveryCapability.BatteryWhitelist, RecoveryConsent(applied = setOf(RecoveryCapability.BatteryWhitelist)), paired = false, autoFailed = emptyMap(), restart = shizuku))
    }

    /** 每条失败的路都带上系统给的原因和按厂商取的提示:拨开关、自动补上、自动重启无障碍、替你打开无线调试被拒、开机恢复。 */
    @Test
    fun failuresCarryTheSystemReasonAndTheVendorHint() {
        val hint = R.string.rec_hint_oplus
        val reason = "pm grant: SecurityException"
        val tip = tr(hint)
        fun check(note: String?, withReason: Boolean = true) {
            assertNotNull(note)
            assertTrue(note, note!!.contains(tip))
            if (withReason) assertTrue(note, note.contains(reason))
        }
        check(RecoveryCopy.result(PermissionResult.Failed(reason), hint))
        check(RecoveryCopy.pending(RecoveryCapability.Accessibility, RecoveryConsent(), paired = true,
            autoFailed = mapOf(RecoveryCapability.Accessibility to reason), hint = hint))
        check(RecoveryCopy.restartFailed(RepairOutcome(restarted = false, atMillis = 0, attempts = 2, error = reason), hint))
        check(RecoveryCopy.autoOnBlocked(AutoOnBlock.Refused, reason, hint))
        check(RecoveryCopy.lastRestore(RestoreOutcome.PermissionMissing, hint), withReason = false)
        // 成功了、或命令都成功只是没连上:不说失败
        assertNull(RecoveryCopy.result(PermissionResult.Done, hint))
        assertNull(RecoveryCopy.restartFailed(RepairOutcome(restarted = false, atMillis = 0, attempts = 2), hint))
        assertNull(RecoveryCopy.restartFailed(RepairOutcome(restarted = true, atMillis = 0, attempts = 1, error = reason), hint))
    }

    @Test
    fun autoOnNoteOnlyWhenStopped() {
        assertNull(RecoveryCopy.autoOnBlocked(null))
        assertNotNull(RecoveryCopy.autoOnBlocked(AutoOnBlock.NotAllowedHere))
        assertEquals(AutoOnBlock.entries.size, AutoOnBlock.entries.mapNotNull(RecoveryCopy::autoOnBlocked).toSet().size)
    }
}
