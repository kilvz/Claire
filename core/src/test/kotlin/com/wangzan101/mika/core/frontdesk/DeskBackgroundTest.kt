package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.Turn
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskBackgroundTest {
    private val asked = mutableListOf<String>()
    private val background = deskBackground({ emptyList() }) { q -> asked += q; "- 用户不吃辣" }

    // A live call has no per-turn background note: the opening is produced once, and besides the task board it includes memory retrieved from this conversation's most recent user words
    @Test fun theOpeningCarriesMemoryForTheLatestUserWords() = runBlocking {
        val prior = listOf(
            Turn("帮我订日料", "好", DeskTurn.STATUS),
            Turn("明天订个川菜馆", "好", DeskTurn.STATUS),
            Turn("", "订好了", DeskTurn.REPORT_STATUS),
        )
        val opening = background.opening(prior)!!
        assertEquals(listOf("明天订个川菜馆"), asked)
        assertTrue(opening, opening.contains(DeskBackground.MEMORY_HEADING))
        assertTrue(opening.contains("- 用户不吃辣"))
    }

    // The front desk must know which mini apps the user has (E3): otherwise "lunch cost 32" only gets a counter-question about where to record it, and "about the ledger: ..." isn't recognized either
    @Test fun miniAppsComeAfterMemoryUnderTheirOwnHeading() = runBlocking {
        val said = mutableListOf<String>()
        val withApps = deskBackground({ emptyList() }, { "- 用户不吃辣" }) { q -> said += q; "账本 · 记花销时用" }
        val text = withApps.render("午饭花了 32 块")!!
        assertEquals(listOf("午饭花了 32 块"), said)
        val heading = text.indexOf(DeskBackground.miniAppsHeading())
        assertTrue(text, heading > text.indexOf(DeskBackground.MEMORY_HEADING))
        assertTrue(text, text.endsWith("${DeskBackground.miniAppsHeading()}\n账本 · 记花销时用"))
    }

    // Data sources can only be switched on by the user in the mini apps page (real device 27e: the front desk dispatched a subtask to enable it, and after ten steps the subtask told the user to go to system settings): the mini apps section must state this and say where to tap
    @Test fun miniAppsSectionSaysOnlyTheUserSwitchesDataSourcesOnAndWhere() {
        val heading = DeskBackground.miniAppsHeading()
        assertTrue(heading, "only be switched on by the user" in heading && "menu → Data sources" in heading && "notification access" in heading)
    }

    @Test fun noMiniAppsNoSection() = runBlocking {
        val none = deskBackground({ emptyList() }, { null }) { null }
        assertNull(none.render("你好"))
        // The original two-parameter form works as before: no mini apps section
        assertNull(deskBackground({ emptyList() }) { null }.render("你好"))
    }

    @Test fun aNewConversationOpensWithoutMemory() = runBlocking {
        assertNull(background.opening(emptyList()))
        assertTrue(asked.isEmpty())
    }
}
