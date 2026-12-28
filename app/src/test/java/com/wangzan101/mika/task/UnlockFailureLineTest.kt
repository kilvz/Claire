package com.wangzan101.mika.task

import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.i18n.tr
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class UnlockFailureLineTest {
    @get:Rule val texts = ChineseTexts()

    /** Paused: append where to re-save credentials after the original line; all sources point to the same place, "Phone operations". */
    @Test
    fun pausedAppendsHowToResume() {
        val base = tr(R.string.device_local_unlock_failed)
        assertEquals(base + " " + tr(R.string.device_local_unlock_paused), unlockFailureLine(paused = true))
    }

    /** When not paused (placeholder never set or already cleared), keep the original line so users aren't misled into re-saving credentials. */
    @Test
    fun notPausedKeepsTheOriginalLine() {
        assertEquals(tr(R.string.device_local_unlock_failed), unlockFailureLine(paused = false))
    }
}
