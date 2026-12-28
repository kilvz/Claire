package com.wangzan101.mika.ui

import com.wangzan101.mika.about.Diagnostics
import com.wangzan101.mika.core.selfcheck.Advice
import com.wangzan101.mika.core.selfcheck.CheckResult
import com.wangzan101.mika.core.selfcheck.CheckStatus
import com.wangzan101.mika.core.selfcheck.DeviceFacts
import com.wangzan101.mika.core.selfcheck.SelfCheck
import com.wangzan101.mika.core.selfcheck.SelfCheckReport
import com.wangzan101.mika.core.selfcheck.SelfCheckState
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.selfcheck.ui.SelfCheckCopy
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SelfCheckCopyTest {
    @get:Rule val texts = ChineseTexts()

    private val jargon = listOf("shell", "Binder", "uid", "adb", "SDK", "ABI")

    /** The report goes through the same sanitizing as "Copy diagnostics": IPs, ports, email addresses and credential-like values never appear. */
    @Test
    fun reportIsSanitizedLikeDiagnostics() {
        val facts = DeviceFacts("Acme", "Phone 7", "14", 34, listOf("arm64-v8a"), 8L shl 30, 1080, 2400, true, "0.1.21", "abc1234")
        val state = SelfCheckState(
            SelfCheckState.Phase.Done,
            SelfCheck.entries.map { CheckResult(it, CheckStatus.Pass, "ok") }.toMutableList().also {
                it[SelfCheck.HELPER.ordinal] = CheckResult(SelfCheck.HELPER, CheckStatus.Fail, "connect 192.168.1.20:37011 failed, token=abcdef123456 me@example.com", Advice.Error)
            },
            facts, 30_000,
        )
        val text = SelfCheckReport.render(state, Diagnostics::sanitize)
        assertFalse(text.contains("192.168"))
        assertFalse(text.contains("me@example.com"))
        assertFalse(text.contains("abcdef123456"))
        assertTrue(text.contains("3 helper: FAIL — connect <ip> failed"))
    }

    /** Key press rejected by the system (#1107): item 7's line explains the cause (missing permission to inject key events), then notes which switch to change in Developer options; no jargon. */
    @Test
    fun keyInjectDeniedSaysWhyAndWhereToFixIt() {
        val line = SelfCheckCopy.line(CheckResult(SelfCheck.ACTIONS, CheckStatus.Fail, "back failed", Advice.KeyInjectDenied))
        assertTrue(line, line.contains("没有注入按键的权限"))
        // Unit tests can't read the device model, so use the generic wording
        assertTrue(line, line.contains("开发者选项"))
        jargon.forEach { assertFalse("「$it」 in: $line", line.contains(it, ignoreCase = true)) }
    }
}
