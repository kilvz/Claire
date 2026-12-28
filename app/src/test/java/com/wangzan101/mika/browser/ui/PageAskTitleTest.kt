package com.wangzan101.mika.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The conversation name ([pageAskTitle]) in the top line when continuing to chat in "Ask this page". */
class PageAskTitleTest {
    @Test fun shortTitlesStayAsTheyAre() {
        assertEquals("这一页讲了什么", pageAskTitle("这一页讲了什么"))
        assertEquals("", pageAskTitle(null))
        assertEquals("字".repeat(16), pageAskTitle("字".repeat(16)))
    }

    @Test fun aLongTitleIsCutToSixteenUnits() {
        assertEquals("字".repeat(16), pageAskTitle("字".repeat(20)))
    }

    // emoji take two units: when the cut falls in the middle of one, don't leave half (which shows as half a character in the UI); step back one
    @Test fun aTitleIsNotCutInsideAnEmoji() {
        assertEquals("字".repeat(15), pageAskTitle("字".repeat(15) + "🎉后面还有"))
        // when the emoji fits entirely within the limit, keep it as usual
        assertEquals("字".repeat(14) + "🎉", pageAskTitle("字".repeat(14) + "🎉后面还有"))
    }
}
