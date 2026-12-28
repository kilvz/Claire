package com.wangzan101.mika.core.safety.verify

import org.junit.Assert.assertEquals
import org.junit.Test

/** Literal verification only checks concrete facts in the answer: the answer's own narration (counts, rankings, step numbers) and citation numbers are not values to verify; fabricated values are still blocked. */
class GroundingClaimsTest {
    private val hot = "当前 App:com.example.qa\n热榜\n为什么秋天的天空特别蓝\n1561 万热度\n城市里还能看到银河吗\n982 万热度\n" +
        "长期熬夜有哪些代价\n655 万热度\n猫为什么喜欢纸箱\n431 万热度\n第一份工作该怎么选\n307 万热度"
    // Observed: the 1 and 5 in "visible ranks 1 to 5" in the basis were taken for on-screen values, while the screen only showed a heat figure of 15.61M, so a correct answer was marked unverifiable
    @Test fun narrativeCountsAndRanksInBasisAreNotRequired() {
        val answer = "热榜前五:\n1. 为什么秋天的天空特别蓝(1561万热度)\n2. 城市里还能看到银河吗\n3. 长期熬夜有哪些代价\n4. 猫为什么喜欢纸箱\n5. 第一份工作该怎么选\n" +
            "依据: 热榜页可见排名从1到5的问题列表,共5条,第1条热度1561万"
        assertEquals(true, Grounding.found("热榜前五是什么", answer, listOf(hot)))
        // Small counts and step numbers in the conclusion are not values either
        assertEquals(true, Grounding.found("热榜第一是什么", "第3步看到热榜,共 5 条,第一是「为什么秋天的天空特别蓝」\n依据: 热榜页", listOf(hot)))
    }

    // Observed: \b does not see a CJK character boundary, so the 46 in "@e46" followed by a Chinese character was taken for a number to verify
    @Test fun citationRefsGluedToChineseAreStripped() {
        val styles = listOf(
            "热榜第一是「为什么秋天的天空特别蓝」,1561万热度\n依据: @e46显示「为什么秋天的天空特别蓝」,@e47显示1561 万热度",
            "热榜第一是「为什么秋天的天空特别蓝」@e46,热度1561万@e47。\n依据: 热榜页(@e46)显示该标题",
            "热榜第一是「为什么秋天的天空特别蓝」[@e46、@e47]\n依据:@v2里写着「1561 万热度」",
        )
        for (a in styles) assertEquals(a, true, Grounding.found("热榜第一是什么", a, listOf(hot)))
        assertEquals(" 显示", Grounding.stripRefs("@e46显示"))
    }

    @Test fun madeUpNumberWithUnitIsCaught() {
        val answer = "热榜第一是「为什么秋天的天空特别蓝」,热度 1800 万\n依据: 热榜页第1条"
        val g = Grounding.check("热榜第一是什么", answer, listOf(hot))
        assertEquals(false, g.found)
        assertEquals(listOf("1800万"), g.unmatched.map { it.text })
        // Prices and percentages work the same way
        assertEquals(false, Grounding.found("多少钱", "现价 ¥39\n依据: 商品页", listOf("商品页\n现价 ¥49")))
        assertEquals(false, Grounding.found("好评率", "好评率 97%\n依据: 商品页", listOf("商品页\n好评率 96%")))
    }

    @Test fun madeUpQuotedTitleIsCaught() {
        val answer = "热榜第一是「秋天为什么容易犯困」\n依据: 热榜页第1条「秋天为什么容易犯困」"
        assertEquals(false, Grounding.found("热榜第一是什么", answer, listOf(hot)))
        // Unquoted "label:value" is not a literal fact to verify; write it as a quotation and it will be verified
        val detail = listOf("标题:为什么秋天的天空特别蓝\n作者 小王")
        assertEquals(false, Grounding.found("文章标题", "标题:「秋天为什么容易犯困」\n依据: 详情页", detail))
        assertEquals(true, Grounding.found("文章标题", "标题:「为什么秋天的天空特别蓝」\n依据: 详情页", detail))
        // The answer's own structure ("Conclusion:") is not a field on the screen
        assertEquals(true, Grounding.found("热榜第一", "结论:第一条最热,是「为什么秋天的天空特别蓝」\n依据: 热榜页", listOf(hot)))
    }

    @Test fun datesAndTimesAreClaims() {
        val s = listOf("订单详情\n下单时间 2026-10-23 14:05\n已发货")
        assertEquals(true, Grounding.found("什么时候下的单", "10月23日 14:05 下的单\n依据: 订单详情「已发货」", s))
        assertEquals(false, Grounding.found("什么时候下的单", "10月22日 14:05 下的单\n依据: 订单详情「已发货」", s))
        assertEquals(false, Grounding.found("什么时候下的单", "10月23日 15:05 下的单\n依据: 订单详情「已发货」", s))
    }
}
