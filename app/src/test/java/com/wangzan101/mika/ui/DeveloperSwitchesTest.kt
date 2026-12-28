package com.wangzan101.mika.ui

import org.junit.Rule
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.core.agent.SpeedFlags
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.wangzan101.mika.settings.ui.DeveloperSwitches

class DeveloperSwitchesTest {
    @get:Rule val texts = ChineseTexts()

    /** Promoted speedups no longer have switches; the experimental group only keeps the unsettled ones that open the page directly. */
    @Test
    fun onlyUnsettledSwitchesRemain() {
        assertEquals(listOf("deep-links"), DeveloperSwitches.experimental(SpeedFlags.OFF).map { it.id })
    }

    @Test
    fun toggleFlipsItsFlag() {
        val sw = DeveloperSwitches.experimental(SpeedFlags.OFF).single()
        assertFalse(sw.checked)
        assertEquals(SpeedFlags(deepLinks = true), sw.change(true))
        assertTrue(DeveloperSwitches.experimental(SpeedFlags(deepLinks = true)).single().checked)
    }
}
