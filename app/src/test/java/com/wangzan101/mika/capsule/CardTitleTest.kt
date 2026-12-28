package com.wangzan101.mika.capsule

import org.junit.Assert.assertEquals
import org.junit.Test

/** The characters used as the title in the card title bar ([cardTitle]). */
class CardTitleTest {
    @Test fun shortTitlesStayAsTheyAre() {
        assertEquals("帮我给张三发个祝福", cardTitle("帮我给张三发个祝福"))
        assertEquals("", cardTitle(null))
        assertEquals("字".repeat(12), cardTitle("字".repeat(12)))
    }

    @Test fun aLongTitleIsCutToTwelveUnits() {
        assertEquals("字".repeat(11) + "再…", cardTitle("字".repeat(11) + "再长一点"))
        assertEquals("字".repeat(12) + "…", cardTitle("字".repeat(13)))
    }

    // An emoji takes two units: if the cut falls in the middle of it, don't keep half (which would show as half a character in the UI); step back one unit
    @Test fun aTitleIsNotCutInsideAnEmoji() {
        assertEquals("字".repeat(11) + "…", cardTitle("字".repeat(11) + "🎉生日快乐"))
        // When the emoji fits entirely within the limit, keep it as usual
        assertEquals("字".repeat(10) + "🎉", cardTitle("字".repeat(10) + "🎉"))
    }
}
