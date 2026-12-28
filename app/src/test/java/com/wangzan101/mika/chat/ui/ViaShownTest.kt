package com.wangzan101.mika.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** In the bubble, "via …" is written for every message that carries a source; the report turn (which has no user message) is not written. */
class ViaShownTest {
    private fun desk(goal: String, via: String? = null) =
        Exchange(goal, emptyList(), ExchangeStatus.Done("好", null), live = false, deskReply = "好", via = via)

    @Test
    fun writtenOnEveryTurnThatCarriesASource() {
        val list = listOf(
            desk("帮我订高铁", "Claude"),
            desk("要二等座", "Claude"),
            desk("", null), // the report turn has no user message, so no source is written
            desk("再加一张", "Claude"),
            desk("要靠窗的"),
            desk("付好了", "Claude"),
            desk("顺便看下天气", "Today"),
        )
        assertEquals(listOf("Claude", "Claude", null, "Claude", null, "Claude", "Today"), list.indices.map { viaShown(list, it) })
    }
}
