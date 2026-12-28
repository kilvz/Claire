package com.wangzan101.mika.core.cap.phone

import org.junit.Assert.assertEquals
import org.junit.Test

/** Text collection two-screen merge: when the "Read" / timestamp order of the same bubble differs between the two screens, don't append duplicates if the content lines match. */
class PhoneAutomationEngineMergeTest {
    private fun content(xs: List<String>) = xs.map { it.replace("​", "").trim() }.filter { it.length > 2 && !Regex("""\d{1,2}:\d{2}""").matches(it) }

    // First screen: for the bottom message "Any seats tomorrow afternoon?", the "Read" marker comes after the timestamp
    private val first = listOf("12/17(三)", "想订两位", "​", "已读", "9:25", "好的帮您保留", "​", "已读", "11:01", "明天下午有位子吗", "​", "已读", "13:51")
    // Second screen: scrolled down a bit, and the same message's "Read" marker now comes before the content
    private val second = listOf("好的帮您保留", "​", "已读", "11:01", "已读", "明天下午有位子吗", "​", "13:51", "12/18(四)", "三点可以吗", "​", "16:31")

    @Test fun statusLinesInADifferentOrderDoNotDoubleTheChat() {
        val merged = PhoneAutomationEngine.appendPage(first, second)
        assertEquals(listOf("12/17(三)", "想订两位", "好的帮您保留", "明天下午有位子吗", "12/18(四)", "三点可以吗"), content(merged))
    }

    @Test fun prependIsSymmetric() {
        assertEquals(content(PhoneAutomationEngine.appendPage(first, second)), content(PhoneAutomationEngine.prependPage(second, first)))
    }

    /** "OK" looks like a status line, but it wasn't on the previous screen: it's a new message, so it must not be dropped. */
    @Test fun aNewShortMessageAfterTheOverlapIsKept() {
        val a = listOf("明天几点开会", "下午三点可以吗", "已读", "16:31")
        val b = listOf("明天几点开会", "下午三点可以吗", "16:31", "已读", "好的", "16:32", "那到时候见")
        assertEquals(a + listOf("好的", "16:32", "那到时候见"), PhoneAutomationEngine.appendPage(a, b))
        val older = listOf("那就这样", "嗯", "明天几点开会", "已读", "下午三点可以吗", "16:31")
        val newer = listOf("明天几点开会", "下午三点可以吗", "已读", "16:31", "再见啦")
        assertEquals(listOf("那就这样", "嗯") + newer, PhoneAutomationEngine.prependPage(newer, older))
    }

    @Test fun exactOverlapAndSingleLineMatchUnchanged() {
        assertEquals(listOf("a1", "b1", "c1", "d1"), PhoneAutomationEngine.appendPage(listOf("a1", "b1", "c1"), listOf("b1", "c1", "d1")))
        val acc = listOf("第一条消息", "已读", "第二条消息", "9:01")
        val page = listOf("第二条消息", "已读", "第三条消息")
        assertEquals("只有 1 行内容相同不算重叠,照旧整段接", acc + page, PhoneAutomationEngine.appendPage(acc, page))
    }
}
