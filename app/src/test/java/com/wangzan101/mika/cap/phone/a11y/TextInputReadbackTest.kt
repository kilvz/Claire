package com.wangzan101.mika.cap.phone.a11y

import com.wangzan101.mika.core.screen.uistate.Verification
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Readback check after a single commit through the IME channel on Android 13+: uses the same normalization as the SET_TEXT path (typeAndVerify) — strip whitespace, unify full-width and half-width.
 * #1551 only added NFKC to the latter, not here: if the input field or IME turns WLAN into ＷＬＡＮ, the same text is still judged as mistyped on this path.
 */
class TextInputReadbackTest {
    @Test fun fullWidthReadbackCountsAsTyped() {
        assertEquals(Verification.MATCH, commitReadback("ＷＬＡＮ", "WLAN"))
        assertEquals(Verification.MATCH, commitReadback("Ｈｅｌｌｏ　１２３", "Hello 123"))
    }

    @Test fun whitespaceIsIgnoredAndOtherDifferencesStay() {
        assertEquals(Verification.MATCH, commitReadback("138 0013 8000", "13800138000"))
        assertEquals(Verification.MISMATCH, commitReadback("WLANX", "WLAN"))
        assertEquals(Verification.MISMATCH, commitReadback("", "WLAN"))
    }
}
