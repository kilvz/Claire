package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.learn.knowledge.GuideInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class GuideRecommenderTest {
    /** Each skill description in the index is first truncated to 199 units: if the cut lands inside an emoji, back off one so it never ends with half a surrogate. */
    @Test fun anIndexedDescriptionIsNotCutInsideAnEmoji() {
        val long = GuideInfo("skill", "s", "S", "d".repeat(198) + "🎉还有", emptyList(), emptyList(), emptyList())
        assertEquals("- skill:s(S):" + "d".repeat(198) + "…", GuideRecommender.skillLines(listOf(long), budget = 10_000))
    }
}
