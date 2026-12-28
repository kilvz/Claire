package com.wangzan101.mika.task

import com.wangzan101.mika.core.run.ChildPhase
import com.wangzan101.mika.core.run.ChildRecord
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FileChildRunStoreTest {
    @Test fun runningChildBecomesUnknownAfterRestart() {
        val file = Files.createTempDirectory("child-test").resolve("children.json").toFile()
        FileChildRunStore(file).save(ChildRecord("child", "parent", ChildPhase.Running, atMs = 10))
        val restored = FileChildRunStore(file)
        assertEquals(ChildPhase.Unknown, restored.get("child")?.phase)
        assertEquals(ChildPhase.Unknown, FileChildRunStore(file).get("child")?.phase)
    }

    @Test fun endedChildrenAreTrimmedToTheMostRecentWhileRunningOnesStay() {
        val file = Files.createTempDirectory("child-trim").resolve("children.json").toFile()
        val store = FileChildRunStore(file, maxEnded = 2)
        store.save(ChildRecord("running", "parent", ChildPhase.Running, atMs = 1))
        listOf(ChildPhase.Completed, ChildPhase.Failed, ChildPhase.Interrupted, ChildPhase.Completed)
            .forEachIndexed { i, phase -> store.save(ChildRecord("ended$i", "parent", phase, atMs = 2L + i)) }
        assertEquals(listOf("running", "ended2", "ended3"), store.all().map { it.id })
        assertEquals(listOf("ended2", "ended3"), FileChildRunStore(file).all().map { it.id }.filter { it != "running" })
    }

    /** Like the run ledger and delivery ledger, write to disk before updating memory: if the write fails, memory still matches disk and the trimmed old records remain. */
    @Test fun failedWriteKeepsTheDiskAndMemoryAtThePreviousCommittedState() {
        val dir = Files.createTempDirectory("child-failure").toFile()
        try {
            val file = dir.resolve("children.json")
            val store = FileChildRunStore(file, maxEnded = 1)
            val first = ChildRecord("first", "parent", ChildPhase.Completed, atMs = 1)
            store.save(first)
            val disk = file.readText()
            // The temp file cannot be written, so the committed file stays untouched
            assertTrue(dir.resolve("children.json.tmp").mkdir())
            try {
                store.save(ChildRecord("second", "parent", ChildPhase.Completed, atMs = 2))
                fail("写盘失败时保存必须抛出")
            } catch (_: IOException) { }
            assertEquals(listOf(first), store.all())
            assertEquals(disk, file.readText())
            assertEquals(listOf(first), FileChildRunStore(file).all())
        } finally { dir.deleteRecursively() }
    }
}
