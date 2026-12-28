package com.wangzan101.mika.diag

import java.io.File
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class MikaLogTest {
    private val files = Files.createTempDirectory("files").toFile()
    private val forwarded = mutableListOf<String>()

    @Before fun setUp() {
        MikaLog.clearForTest()
        MikaLog.logcat = { level, tag, msg, _ -> forwarded += "$level/$tag: $msg" }
    }

    @After fun tearDown() = MikaLog.clearForTest()

    /** Forwards to logcat as usual while keeping entries in the ring buffer; drops the oldest when full. */
    @Test fun keepsTheNewestEntriesAndStillForwards() {
        repeat(MikaLog.CAPACITY + 10) { MikaLog.w("T", "#$it") }
        MikaLog.e("T", "bad", IllegalStateException("boom"))
        val recent = MikaLog.recent()
        assertEquals(MikaLog.CAPACITY, recent.size)
        assertTrue(recent.first(), recent.first().endsWith("W/T: #11"))
        assertTrue(recent.last(), recent.last().contains("E/T: bad | java.lang.IllegalStateException: boom"))
        assertEquals("E/T: bad", forwarded.last())
    }

    /** Writes to files/logs/recent.log; when the next process starts, the previous run's file is renamed to previous.log. */
    @Test fun flushWritesRecentAndInitKeepsThePreviousRun() {
        MikaLog.init(files)
        MikaLog.w("T", "before crash")
        MikaLog.flush()
        val logs = File(files, MikaLog.DIR)
        assertTrue(File(logs, MikaLog.RECENT).readText().contains("before crash"))
        MikaLog.init(files)
        assertTrue(File(logs, MikaLog.PREVIOUS).readText().contains("before crash"))
        assertTrue(MikaLog.files().any { it.name == MikaLog.PREVIOUS })
    }
}
