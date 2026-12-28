package com.wangzan101.mika.core.run

import org.junit.Assert.assertEquals
import org.junit.Test

class RunStoreTest {
    @Test fun recoveryMarksOnlyUnfinishedRunsAndNeverRestartsThem() {
        val store = MemoryRunStore()
        val running = StoredRun(RunId("a"), "thread", "send a note", RunPhase.Running, roundInProgress = true)
        val completed = StoredRun(RunId("b"), "thread", "read a file", RunPhase.Ended, reply = "done")
        store.save(running)
        store.save(completed)

        assertEquals(listOf(running), store.interruptUnfinished())
        assertEquals(RunPhase.Interrupted, store.get(running.id)?.phase)
        assertEquals(completed, store.get(completed.id))
        assertEquals(emptyList<StoredRun>(), store.interruptUnfinished())
    }

    // Both restart cleanup and task-service teardown go through this single call: queued, not-yet-started scheduled runs are left to the scheduler side; all other unfinished runs (including queued normal tasks) are still marked interrupted
    @Test fun queuedScheduledRunsAreLeftForTheSchedulerOnEveryInterruptPath() {
        val store = MemoryRunStore()
        val queuedPlan = StoredRun(RunId("q"), "thread", "check weather", RunPhase.Queued, triggerWindowKey = "plan:1")
        val startedPlan = StoredRun(RunId("s"), "thread", "check weather", RunPhase.Running, triggerWindowKey = "plan:2")
        val queuedChat = StoredRun(RunId("c"), "thread", "send a note", RunPhase.Queued)
        listOf(queuedPlan, startedPlan, queuedChat).forEach(store::save)

        assertEquals(setOf(startedPlan.id, queuedChat.id), store.interruptUnfinished().map { it.id }.toSet())
        assertEquals(RunPhase.Queued, store.get(queuedPlan.id)?.phase)
    }

    // Takeover rule: a newly registered scheduled run replaces the never-started record of the same window (handover records, runs queued before restart); other windows and updates to existing records are unaffected
    @Test fun newScheduledRunTakesOverTheNeverStartedRecordOfItsWindow() {
        val store = MemoryRunStore()
        val handoff = StoredRun(RunId("handoff"), "thread", "check weather", RunPhase.Queued, triggerWindowKey = "plan:1")
        val otherPlan = handoff.copy(id = RunId("other"), triggerWindowKey = "plan:2")
        listOf(handoff, otherPlan).forEach(store::save)
        store.save(otherPlan.copy(goal = "updated"))
        assertEquals(RunPhase.Queued, store.get(handoff.id)?.phase)

        val started = StoredRun(RunId("run"), "thread", "check weather", RunPhase.Preparing, triggerWindowKey = "plan:1")
        store.save(started)

        assertEquals(listOf(otherPlan.copy(goal = "updated"), started), store.all())
    }
}
