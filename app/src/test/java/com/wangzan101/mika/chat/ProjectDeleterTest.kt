package com.wangzan101.mika.chat

import com.wangzan101.mika.core.agent.Turn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.async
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
import kotlin.coroutines.EmptyCoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class ProjectDeleterTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun failedMemberDeletionKeepsTheProjectOnDisk() {
        val dir = tmp.newFolder("projects")
        val projects = ProjectStore(dir)
        val p = projects.create("test").getOrThrow()
        assertTrue(runCatching { projects.deleteWithMembers(p.id) { error("failed member") } }.isFailure)
        assertEquals(p, projects.get(p.id))
        assertEquals(p, ProjectStore(dir).get(p.id))
    }

    @Test fun failedProjectWritePreservesMembersAndWorkspaceForRetry() = runTest {
        val dir = tmp.newFolder("projects")
        val projects = ProjectStore(dir)
        val p = projects.create("test").getOrThrow()
        val conversations = ConversationStore(tmp.newFolder("chats"))
        conversations.append("member", Turn("q", "a", "succeeded"))
        conversations.setProject("member", p.id)
        val calls = mutableListOf<String>()
        val deleter = ProjectDeleter(
            projects, conversations, MutableStateFlow(emptyList()), {}, { emptyList() },
            deleteProjectWorkspace = { calls += "workspace" }, io = EmptyCoroutineContext,
            forgetRemoteTasks = { calls += it }, onDeleted = { _, _ -> calls += "done" },
        )
        val index = dir.resolve("projects-v1.json")
        val backup = dir.resolve("saved")
        assertTrue(index.renameTo(backup))
        assertTrue(index.mkdir())
        index.resolve("block").writeText("block replacement")
        assertTrue(runCatching { deleter.delete(p.id) }.isFailure)
        assertEquals(p, projects.get(p.id))
        assertEquals(p.id, conversations.projectId("member"))
        assertEquals("q", conversations.turns("member").single().userText)
        assertTrue(calls.isEmpty())

        assertTrue(index.resolve("block").delete())
        assertTrue(index.delete())
        assertTrue(backup.renameTo(index))
        deleter.delete(p.id)
        assertEquals(listOf("member", "workspace", "done"), calls)
        assertNull(projects.get(p.id))
    }

    @Test fun projectDeletionIncludesHiddenChildrenOnlyWhenTheyBelongToTheProject() = runTest {
        val projects = ProjectStore(tmp.newFolder("projects"))
        val dir = tmp.newFolder("chats")
        val p1 = projects.create("科研").getOrThrow()
        val p2 = projects.create("日常").getOrThrow()
        ConversationStore(dir).apply {
            append("parent", Turn("安排任务", "已完成", "desk"))
            setProject("parent", p1.id)
            for (id in listOf("member", "archived", "legacy", "other")) {
                setDeskParent(id, "parent")
                append(id, Turn(id, "已完成", "succeeded"))
            }
            setProject("member", p1.id)
            setProject("archived", p1.id)
            setArchived("archived", true)
            // Sub-conversations spawned by older versions have no project sidecar file; they may also explicitly belong to another project.
            setProject("other", p2.id)
        }
        val conversations = ConversationStore(dir)
        assertEquals(listOf("parent"), conversations.list(includeArchived = true).map { it.id })

        val active = MutableStateFlow<List<String>>(emptyList())
        val cleaned = mutableListOf<String>()
        val deleter = ProjectDeleter(
            projects, conversations, active,
            cancelTasks = {}, schedulesOf = { id -> if (id == "member") listOf("schedule") else emptyList() },
            deleteProjectWorkspace = {}, io = EmptyCoroutineContext,
            onDeleted = { _, ids -> cleaned += ids },
        )
        val impact = deleter.impact(p1.id)
        deleter.delete(p1.id)

        val reloaded = ConversationStore(dir)
        assertEquals(setOf("legacy", "other"), reloaded.list(includeArchived = true).map { it.id }.toSet())
        assertEquals(ProjectDeleteImpact(conversations = 3, runningTasks = 0, schedules = 1, keptChildren = 2), impact)
        assertEquals(setOf("parent", "member", "archived"), cleaned.toSet())
        assertTrue(reloaded.turns("member").isEmpty())
        assertTrue(reloaded.turns("archived").isEmpty())
        assertNull(reloaded.projectId("member"))
        assertNull(reloaded.projectId("archived"))
        assertNull(projects.get(p1.id))
        assertEquals(p2.id, reloaded.projectId("other"))
        assertEquals(p2, projects.get(p2.id))
    }

    @Test fun impactAndDeleteStopActiveMembersDeleteHistoryAndRemoveProjectWorkspace() = runTest {
        val projects = ProjectStore(tmp.newFolder("projects"))
        val conversations = ConversationStore(tmp.newFolder("chats"))
        val p1 = projects.create("科研").getOrThrow()
        val p2 = projects.create("日常").getOrThrow()

        conversations.append("c1", Turn("q1", "a1", "succeeded"))
        conversations.setProject("c1", p1.id)
        conversations.append("c2", Turn("q2", "a2", "succeeded"))
        conversations.setProject("c2", p1.id)
        conversations.append("other", Turn("q3", "a3", "succeeded"))
        conversations.setProject("other", p2.id)

        val active = MutableStateFlow(listOf("c1", "other"))
        val cancelled = mutableListOf<String>()
        val deletedWorkspaces = mutableListOf<String>()
        var onDeletedArgs: Pair<String, List<String>>? = null
        val deleter = ProjectDeleter(
            projects, conversations, active,
            cancelTasks = { cancelled += it },
            schedulesOf = { id -> if (id == "c2") listOf("sched-1", "sched-2") else emptyList() },
            deleteProjectWorkspace = { deletedWorkspaces += it },
            stopWaitMs = 5_000,
            io = EmptyCoroutineContext,
            onDeleted = { pid, ids -> onDeletedArgs = pid to ids },
        )

        assertEquals(ProjectDeleteImpact(conversations = 2, runningTasks = 1, schedules = 2), deleter.impact(p1.id))

        val emittedDeletion = async { projects.deletions.take(1).let { flow ->
            var got: String? = null
            flow.collect { got = it }
            got
        } }
        runCurrent()

        val job = launch { deleter.delete(p1.id) }
        runCurrent()
        assertEquals(listOf("c1"), cancelled)
        assertTrue(deletedWorkspaces.isEmpty())

        active.value = listOf("other")
        job.join()

        assertEquals(p1.id, emittedDeletion.await())
        assertNull(projects.get(p1.id))
        assertEquals(listOf("other"), conversations.list().map { it.id })
        assertNull(conversations.projectId("c1"))
        assertNull(conversations.projectId("c2"))
        assertEquals(listOf(p1.id), deletedWorkspaces)
        assertEquals(p1.id, onDeletedArgs?.first)
        assertEquals(setOf("c1", "c2"), onDeletedArgs?.second?.toSet())
        assertFalse(projects.get(p2.id) == null)
    }

    /**
     * A task in the project that hasn't finished within the wait limit (15 seconds): the member conversation is still deleted. The old task only writes back its cancelled turn afterwards
     * (the run recorded the pre-deletion generation when it was created), so it won't resurrect as an orphan conversation with no project; conversations outside the project are unaffected.
     */
    @Test fun memberTaskThatOutlivesTheWaitCannotWriteBackAnOrphanConversation() = runTest {
        val projects = ProjectStore(tmp.newFolder("projects"))
        val conversations = ConversationStore(tmp.newFolder("chats"))
        val p = projects.create("科研").getOrThrow()
        conversations.append("m1", Turn("q1", "a1", "succeeded"))
        conversations.setProject("m1", p.id)
        conversations.append("m2", Turn("q2", "a2", "succeeded"))
        conversations.setProject("m2", p.id)
        conversations.append("other", Turn("q3", "a3", "succeeded"))
        val staleEpoch = conversations.epoch("m1")
        val otherEpoch = conversations.epoch("other")

        val active = MutableStateFlow(listOf("m1"))
        val job = launch {
            ProjectDeleter(
                projects, conversations, active,
                cancelTasks = {}, schedulesOf = { emptyList() }, deleteProjectWorkspace = {},
                io = EmptyCoroutineContext,
            ).delete(p.id)
        }
        runCurrent()
        // The wait limit has been reached (15 seconds by default in production; virtual time here), the task hasn't finished yet, and it is deleted anyway
        advanceTimeBy(15_001)
        job.join()
        assertNull(projects.get(p.id))
        assertEquals(listOf("other"), conversations.list(includeArchived = true).map { it.id })

        // The old member's task finishes only now: this round is rejected by the generation, so it won't become an orphan conversation without a project
        conversations.append("m1", Turn("q1", "", "cancelled", runId = "r-old"), runEpoch = staleEpoch)
        conversations.append("m2", Turn("q2", "", "cancelled", runId = "r-old-2"), runEpoch = staleEpoch)
        assertEquals(listOf("other"), conversations.list(includeArchived = true).map { it.id })
        assertNull(conversations.projectId("m1"))

        // Conversations outside the project that were never deleted are written as usual
        conversations.append("other", Turn("q4", "a4", "succeeded"), runEpoch = otherEpoch)
        assertEquals(listOf("q3", "q4"), conversations.turns("other").map { it.userText })
    }

    /** A new conversation has sent its first message and the task is still running: there is a `.project` sidecar file, the first turn is written to the conversation file only after the task finishes, and it is also a conversation in the project. */
    @Test fun deleteAlsoStopsAndRemovesAMemberWhoseFirstTurnIsNotSavedYet() = runTest {
        val projects = ProjectStore(tmp.newFolder("projects"))
        val conversations = ConversationStore(tmp.newFolder("chats"))
        val p = projects.create("科研").getOrThrow()
        val p2 = projects.create("日常").getOrThrow()
        // Same as ChatViewModel.begin: write the sidecar before handing the message to the service
        conversations.setProject("fresh", p.id)
        // One in another project whose first turn is likewise not saved yet does not count
        conversations.setProject("elsewhere", p2.id)
        conversations.append("other", Turn("q", "a", "succeeded"))

        val active = MutableStateFlow(listOf("fresh", "elsewhere", "other"))
        val cancelled = mutableListOf<String>()
        var onDeletedArgs: Pair<String, List<String>>? = null
        val deleter = ProjectDeleter(
            projects, conversations, active,
            cancelTasks = { cancelled += it },
            schedulesOf = { emptyList() },
            deleteProjectWorkspace = {},
            stopWaitMs = 5_000,
            io = EmptyCoroutineContext,
            onDeleted = { pid, ids -> onDeletedArgs = pid to ids },
        )

        assertEquals(listOf("fresh"), deleter.memberConversationIds(p.id))
        assertEquals(ProjectDeleteImpact(conversations = 1, runningTasks = 1, schedules = 0), deleter.impact(p.id))

        val job = launch { deleter.delete(p.id) }
        runCurrent()
        assertEquals(listOf("fresh"), cancelled)
        // When the task stops, this turn is still written in as usual, and only then does it exit
        conversations.append("fresh", Turn("q", "", "cancelled"))
        active.value = listOf("elsewhere", "other")
        job.join()

        assertNull(projects.get(p.id))
        assertNull(conversations.projectId("fresh"))
        assertEquals(listOf("other"), conversations.list(includeArchived = true).map { it.id })
        assertEquals(listOf("fresh"), onDeletedArgs?.second)
        assertEquals(p2.id, conversations.projectId("elsewhere"))
    }
}
