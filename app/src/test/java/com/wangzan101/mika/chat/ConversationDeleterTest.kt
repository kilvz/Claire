package com.wangzan101.mika.chat

import com.wangzan101.mika.core.agent.Turn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationDeleterTest {
    @get:Rule val tmp = TemporaryFolder()

    private val active = MutableStateFlow<List<String>>(emptyList())
    private val calls = mutableListOf<String>()
    /** Scheduled task id → the conversation it is bound to. */
    private val schedules = mutableMapOf("t1" to "a", "t2" to "a", "t3" to "b")
    private val workspaces = mutableSetOf("a", "b")

    private fun deleter(store: ConversationStore) = ConversationDeleter(
        store, active,
        cancelTasks = { calls += "cancel:$it" },
        schedulesOf = { id -> schedules.filterValues { it == id }.keys.sorted() },
        deleteWorkspace = { calls += "workspace:$it"; workspaces.remove(it) },
        stopWaitMs = 5_000,
        io = EmptyCoroutineContext,
    )

    private fun store(): ConversationStore = ConversationStore(tmp.newFolder()).also {
        it.append("a", Turn("查天气", "晴", "succeeded"))
        it.setTitle("a", "天气")
        it.append("b", Turn("订票", "好了", "succeeded"))
    }

    @Test fun impactCountsRunningTaskAndSchedules() {
        val d = deleter(store())
        assertEquals(DeleteImpact(runningTask = false, schedules = 2), d.impact("a"))
        active.value = listOf("b")
        assertEquals(DeleteImpact(runningTask = true, schedules = 1), d.impact("b"))
        assertEquals(DeleteImpact(runningTask = false, schedules = 0), d.impact("c"))
    }

    /** Child chats spawned by a foreground chat's task dispatch are kept when it is deleted (they return to the list): count them accurately in the impact so the confirmation dialog doesn't claim "everything will be deleted". */
    @Test fun impactCountsDeskChildrenThatAreKept() = runTest {
        val store = store()
        store.append("c1", Turn("订明早的票", "订好了", "succeeded"))
        store.append("c2", Turn("查车次", "查到了", "succeeded"))
        store.setDeskParent("c1", "a")
        store.setDeskParent("c2", "a")
        store.setProject("a", "proj-shared")
        store.setProject("c1", "proj-shared")
        val d = deleter(store)
        // a is in a project: deleting the chat does not delete the shared workspace
        assertEquals(DeleteImpact(runningTask = false, schedules = 2, keptChildren = 2, sharedWorkspace = true), d.impact("a"))
        assertEquals(0, d.impact("b").keptChildren)
        d.delete("a")
        assertEquals(setOf("b", "c1", "c2"), store.list().map { it.id }.toSet())
        assertEquals("proj-shared", store.projectId("c1"))
    }

    /** Chats in a project use the project's shared workspace, which is not deleted with the chat: flag it accurately in the impact so the confirmation dialog doesn't claim "the files inside will all be deleted". */
    @Test fun impactMarksChatsThatShareAProjectWorkspace() {
        val store = store()
        store.setProject("a", "proj-shared")
        val d = deleter(store)
        assertTrue(d.impact("a").sharedWorkspace)
        assertFalse(d.impact("b").sharedWorkspace)
    }

    /** No task running: delete its workspace and records, keep scheduled tasks; leave other conversations untouched; don't stop tasks. */
    @Test fun deletesRecordsAndWorkspaceButKeepsSchedules() = runTest {
        val store = store()
        store.setPinned("a", true, at = 1L)
        deleter(store).delete("a")
        assertEquals(listOf("workspace:a"), calls)
        assertEquals(mapOf("t1" to "a", "t2" to "a", "t3" to "b"), schedules)
        assertEquals(setOf("b"), workspaces)
        assertEquals(listOf("b"), store.list().map { it.id })
        assertEquals(null, store.title("a"))
        assertEquals(null, store.pinnedAt("a"))
    }

    /** A task is running: stop the task first and wait for it to wind down (the turn stored while winding down is deleted too), and only then delete the files. */
    @Test fun stopsTheRunningTaskAndWaitsForItToEnd() = runTest {
        val store = store()
        active.value = listOf("a", "b")
        val job = launch { deleter(store).delete("a") }
        runCurrent()
        assertEquals(listOf("cancel:a"), calls)
        assertTrue("a" in workspaces)
        // The task winds down: the cancelled turn is stored, then the task is removed from the running set
        store.append("a", Turn("查天气", "已停止", "cancelled"))
        active.value = listOf("b")
        job.join()
        assertEquals("workspace:a", calls.last())
        assertEquals(listOf("b"), store.list().map { it.id })
        assertFalse("a" in workspaces)
    }

    /** The task takes a long time to wind down: after waiting up to the limit it is deleted anyway. */
    @Test fun givesUpWaitingAfterTheLimit() = runTest {
        val store = store()
        active.value = listOf("a")
        val job = launch { deleter(store).delete("a") }
        advanceTimeBy(4_000)
        assertTrue("a" in workspaces)
        advanceTimeBy(2_000)
        job.join()
        assertEquals(emptyList<Turn>(), store.turns("a"))
        assertFalse("a" in workspaces)
    }

    /**
     * Task hasn't finished after 15 seconds: delete anyway. Later the old task writes its cancel/ending turn (the epoch recorded when the run was created),
     * the deleted conversation stays gone and does not come back.
     */
    @Test fun taskThatOutlivesTheWaitCannotWriteItsEndingBack() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir).also {
            it.append("a", Turn("查天气", "晴", "succeeded"))
            it.setProject("a", "proj-shared")
            it.append("b", Turn("订票", "好了", "succeeded"))
        }
        val staleEpoch = store.epoch("a")
        active.value = listOf("a")
        // Use the production default wait (15 seconds); virtual time advances, no real waiting
        val job = launch {
            ConversationDeleter(store, active,
                cancelTasks = { calls += "cancel:$it" },
                schedulesOf = { id -> schedules.filterValues { it == id }.keys.sorted() },
                deleteWorkspace = { calls += "workspace:$it"; workspaces.remove(it) },
                io = EmptyCoroutineContext,
            ).delete("a")
        }
        runCurrent()
        advanceTimeBy(15_001)
        job.join()
        assertEquals(emptyList<Turn>(), store.turns("a"))

        // Only after the timeout does the old task finish, writing the cancelled turn
        store.append("a", Turn("查天气", "已停止", "cancelled", runId = "r-old"), runEpoch = staleEpoch)

        assertEquals(emptyList<Turn>(), store.turns("a"))
        assertEquals(listOf("b"), store.list().map { it.id })
        assertFalse(File(dir, "a.json").exists())
        assertFalse(File(dir, "a.project").exists())
    }

    /** When a retained schedule fires later, only the new result is kept under the original id; deleted history is not resurrected. */
    @Test fun futureScheduledResultStartsAFreshConversation() = runTest {
        val store = store()
        val staleEpoch = store.epoch("a")
        deleter(store).delete("a")
        // A run triggered after deletion gets the incremented epoch and writes as usual
        val freshEpoch = store.epoch("a")
        store.append("a", Turn("每天查天气", "昨天的", "succeeded"), runEpoch = staleEpoch)
        assertTrue(store.turns("a").isEmpty())
        store.append("a", Turn("每天查天气", "今天晴", "succeeded"), runEpoch = freshEpoch)
        assertEquals(listOf("每天查天气"), store.turns("a").map { it.userText })
        assertEquals(mapOf("t1" to "a", "t2" to "a", "t3" to "b"), schedules)
    }

    /** The records are deleted anyway even if the workspace cannot be deleted (for example the device does not support a runtime environment). */
    @Test fun recordsAreDeletedEvenIfTheWorkspaceFails() = runTest {
        val store = store()
        ConversationDeleter(store, active, {}, { emptyList() }, { error("no sandbox") }, io = EmptyCoroutineContext).delete("a")
        assertEquals(listOf("b"), store.list().map { it.id })
    }

    @Test fun failedHistoryDeletionLeavesTheWorkspaceForRetry() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        store.append("a", Turn("查天气", "晴", "succeeded"))
        assertTrue(File(dir, "a.json.tmp").mkdir())

        assertTrue(runCatching { deleter(store).delete("a") }.exceptionOrNull() is IOException)
        assertTrue("a" in workspaces)
        assertTrue(calls.isEmpty())
    }

    @Test fun deletingProjectConversationDeletesHistoryButKeepsSharedWorkspace() = runTest {
        val store = store()
        store.setProject("a", "proj-shared")
        var removedImportFor: String? = null
        ConversationDeleter(
            store, active,
            cancelTasks = { calls += "cancel:$it" },
            schedulesOf = { emptyList() },
            deleteWorkspace = { calls += "workspace:$it"; workspaces.remove(it) },
            stopWaitMs = 5_000,
            io = EmptyCoroutineContext,
            onDeleted = { removedImportFor = it },
        ).delete("a")

        assertEquals(listOf("b"), store.list().map { it.id })
        assertNull(store.projectId("a"))
        assertTrue("deleting a conversation must not delete the shared workspace", "a" in workspaces)
        assertFalse(calls.any { it.startsWith("workspace:") })
        assertEquals("a", removedImportFor)
    }
}
