package com.wangzan101.mika.chat.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

/** Claire leaves 12dp between two utterances (8dp between blocks within the same turn); when a user message separates them, no extra gap is added. */
class TurnGapTest {
    private fun desk(goal: String, reply: String) =
        Exchange(goal, emptyList(), ExchangeStatus.Done(reply, null), live = false, deskReply = reply)

    @Test
    fun anotherTurnWithoutUserWordsStandsApart() {
        val list = listOf(desk("问", "第一条"), desk("", "汇报"), desk("", "接着说"), desk("再问", "再答"))
        assertEquals(0.dp, turnGapAbove(list, 0))
        assertEquals(TurnGap, ReplyGap + turnGapAbove(list, 1))
        assertEquals(TurnGap, ReplyGap + turnGapAbove(list, 2))
        assertEquals(0.dp, turnGapAbove(list, 3))
    }
}
