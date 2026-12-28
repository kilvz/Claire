package com.wangzan101.mika.cap.phone.setup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsPageDriverTest {
    /** Text on the settings page is compared with the name being looked for: only a whole-text match counts, ignoring leading/trailing whitespace and case; mere containment does not count ("Wireless debugging" is not "Enable wireless debugging"). */
    @Test fun labelsMatchWholeTextIgnoringCaseAndPadding() {
        val labels = setOf("Developer options", "无线调试")
        assertTrue(" developer Options ".isLabel(labels))
        assertTrue("无线调试".isLabel(labels))
        assertFalse("启用无线调试".isLabel(labels))
        assertFalse((null as CharSequence?).isLabel(labels))
    }
}
