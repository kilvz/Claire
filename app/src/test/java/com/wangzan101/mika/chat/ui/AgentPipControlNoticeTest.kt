package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.R
import org.junit.Assert.assertEquals
import org.junit.Test

/** Hint for the PiP takeover button: tapping the picture in PiP is not the entry point for taking over / handing back (before takeover it only drags the window; after takeover, tapping the picture operates the virtual screen), so stop using the split-screen wording "Tap to take over / Tap to hand back". */
class AgentPipControlNoticeTest {
    @Test fun noticesNeverPointAtTappingThePicture() {
        assertEquals(R.string.pip_control_hint, pipControlNotice(operate = false, needsYou = false))
        assertEquals(R.string.pip_control_active, pipControlNotice(operate = true, needsYou = false))
        assertEquals(R.string.pip_control_active, pipControlNotice(operate = true, needsYou = true))
        // When you're needed, the button is already "Go handle it", so reuse that wording
        assertEquals(R.string.screen_control_start, pipControlNotice(operate = false, needsYou = true))
    }
}
