package com.wangzan101.mika.core.frontdesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeskLinesTest {
    // Progress is the task's own words: quoted app names and titles are important content, so keep them
    @Test
    fun quotedDetailsAreKept() {
        assertEquals("打开「汽水音乐」,找「领会员」入口", stripDetails("打开「汽水音乐」,找「领会员」入口"))
        assertEquals("Opened the event 'Dinner with Sam'", stripDetails("Opened the event 'Dinner with Sam'"))
    }

    // Coordinates are for machines, so strip them; collapse whitespace into one line
    @Test
    fun coordinatesAreStrippedAndWhitespaceCollapsed() {
        assertEquals("打开了「周五晚饭」 点了", stripDetails("打开了「周五晚饭」\n 点了 [120, 340]"))
    }

    // Do not truncate by character count
    @Test
    fun longLinesAreNotCut() {
        val long = "查北京南到上海虹桥 12 月 19 日的车次,".repeat(10)
        assertEquals(long.trim(), deskLine(long))
        assertNull(deskLine("  [1, 2] "))
    }
}
