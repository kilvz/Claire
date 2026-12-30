package com.wangzan101.mika.task

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.ui.ChatReduce
import com.wangzan101.mika.chat.ui.ExchangeStatus
import com.wangzan101.mika.chat.ui.directCardShown
import com.wangzan101.mika.chat.ui.recordedRun
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.run.DeliveryState
import com.wangzan101.mika.core.trigger.TriggerDefinition
import com.wangzan101.mika.core.trigger.TriggerEngine
import com.wangzan101.mika.core.trigger.TriggerWindowState
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunPhase
import com.wangzan101.mika.core.run.StoredRun
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * During a scheduled task run, the conversation is deleted and then, after an interruption recovery, the backfill writes "result unknown": the backfill carries the conversation generation from when the run was created,
 * deleted conversations are not resurrected; conversations of the same generation (never deleted) are written as usual.
 */
class TriggerRuntimeTest {
    @get:Rule val tmp = TemporaryFolder()

    @get:Rule val texts = ChineseTexts()

    @Test fun pendingAndUncertainReminderReceiptsNeverShowTaskCompletion() {
        val store = FileTriggerStore(tmp.newFolder().resolve("triggers.json"))
        val conversations = ConversationStore(tmp.newFolder())
        val plan = TriggerDefinition("p", thread, "提醒", 100L, reminderText = "喝水")
        store.upsert(plan)
        val window = store.claimDue(100L).single()
        for (result in listOf(DeliveryState.Pending, DeliveryState.Uncertain)) {
            recordReminder(store, conversations, plan, window.key, conversations.epoch(thread), result)
            val ex = ChatReduce.fromTurn(conversations.turns(thread).single())
            assertEquals("reminder:${window.key}", ex.runId)
            assertFalse(directCardShown(ex))
            assertNull(ex.recordedRun)
            val reply = ex.status as ExchangeStatus.Done
            assertFalse(reply.verified)
            assertNull(reply.unverifiedLine)
            assertEquals("定时任务结果待确认\n喝水", reply.answer)
        }
        val task = ChatReduce.fromTurn(Turn("查天气", "晴", "unverified", runId = "run-1"))
        assertTrue(directCardShown(task))
        assertEquals("run-1", task.recordedRun)
        assertTrue((task.status as ExchangeStatus.Done).unverifiedLine != null)
    }

    /** A scheduled run that finishes before a run record opens (no main model configured, or the run record fails to start) has no id: the owning chat must still get its report line. */
    @Test fun aScheduledRunWithoutARunRecordStillLeavesItsReportLine() = runBlocking {
        val conversations = ConversationStore(tmp.newFolder())
        val chat = conversations.newConversation()
        conversations.append(chat, Turn("每天早上看新闻", "好的", "desk", runId = "desk:1"))
        val child = conversations.newConversation()
        conversations.setDeskParent(child, chat)

        val failed = Turn("看新闻", "没配置主模型", "failed", runId = null)
        conversations.append(child, failed)
        reportScheduled(conversations, child, failed, runKey = "run-1")

        assertEquals(listOf(chat), conversations.listPage(0, 10).map { it.id })
        assertEquals(listOf("看新闻：\n\n没配置主模型"), conversations.turns(chat).drop(1).map { it.outcome })
        assertEquals("desk:no-record:run-1", conversations.turns(chat).last().runId)
    }

    /** A schedule created in a chat hangs under a hidden sub-conversation: its result is also written into the visible chat and is searchable; a single run has only one row, updated when the receipt arrives (#1634). */
    @Test fun scheduledResultsAlsoShowInTheChatThatOwnsTheHiddenConversation() = runBlocking {
        val conversations = ConversationStore(tmp.newFolder())
        val chat = conversations.newConversation()
        conversations.append(chat, Turn("每天早上看新闻", "好的", "desk", runId = "desk:1"))
        val child = conversations.newConversation()
        conversations.setDeskParent(child, chat)

        val result = Turn("看新闻", "今天的头条", "succeeded", runId = "run-1")
        conversations.append(child, result)
        reportScheduled(conversations, child, result)
        val listed = conversations.listPage(0, 10)
        assertEquals(listOf(chat), listed.map { it.id })
        assertEquals(listOf(chat), conversations.search.search("头条", listed).hits.map { it.id })
        assertEquals(listOf(child), conversations.turns(chat).last().deskTasks)

        val store = FileTriggerStore(tmp.newFolder().resolve("triggers.json"))
        val plan = TriggerDefinition("p", child, "提醒", 100L, reminderText = "喝水")
        store.upsert(plan)
        val key = store.claimDue(100L).single().key
        for (r in listOf(DeliveryState.Pending, DeliveryState.Delivered)) recordReminder(store, conversations, plan, key, conversations.epoch(child), r)
        writeUncertainTurn(emptyList(), conversations, child, "看天气", "结果待确认", "w")
        assertEquals(listOf("看新闻：\n\n今天的头条", "提醒：\n\n喝水", "看天气：\n\n结果待确认"),
            conversations.turns(chat).drop(1).map { it.outcome })

        // The plan is already in the visible conversation: don't write it again
        reportScheduled(conversations, chat, result)
        assertEquals(4, conversations.turns(chat).size)
    }

    @Test fun onlyConfirmedDeliveryRetiresAOneShotReminder() {
        for (result in listOf(DeliveryState.Delivered, DeliveryState.Failed, DeliveryState.Uncertain)) {
            val file = tmp.newFolder().resolve("triggers.json")
            val store = FileTriggerStore(file)
            val conversations = ConversationStore(tmp.newFolder())
            val plan = TriggerDefinition("p", thread, "提醒", 100L, reminderText = "喝水")
            store.upsert(plan)
            // The channel receipt arrives after dispatch. Re-delivering the alarm broadcast below must not write the conversation twice.
            val engine = TriggerEngine(store, {}) { t, w ->
                recordReminder(store, conversations, t, w.key, conversations.epoch(thread), DeliveryState.Pending)
            }
            engine.fire(100L)
            assertEquals("unverified", conversations.turns(thread).single().status)
            val window = store.windows().single()
            assertEquals(TriggerWindowState.Dispatched, window.state)
            recordReminder(store, conversations, plan, window.key, conversations.epoch(thread), result)
            engine.fire(101L)
            val saved = FileTriggerStore(file)
            val turn = conversations.turns(thread).single()
            assertTrue("喝水" in turn.outcome)
            when (result) {
                DeliveryState.Delivered -> {
                    assertEquals("succeeded", turn.status)
                    assertNull(saved.get(plan.id))
                }
                DeliveryState.Failed -> {
                    assertEquals("failed", turn.status)
                    assertTrue("提醒未送达" in turn.outcome)
                    assertEquals(TriggerWindowState.Failed, saved.windows().single().state)
                    assertFalse(saved.get(plan.id)!!.enabled)
                }
                else -> {
                    assertEquals("unverified", turn.status)
                    assertEquals(TriggerWindowState.Unknown, saved.windows().single().state)
                    assertFalse(saved.get(plan.id)!!.enabled)
                }
            }
        }
    }

    @Test fun lateChannelReceiptKeepsTheNextReminderAndDoesNotReviveDeletedChat() {
        val store = FileTriggerStore(tmp.newFolder().resolve("triggers.json"))
        val conversations = ConversationStore(tmp.newFolder())
        val plan = TriggerDefinition("p", thread, "提醒", 100L, intervalMs = 60_000L, reminderText = "喝水")
        store.upsert(plan)
        val window = store.claimDue(100L).single()
        store.mark(window.key, TriggerWindowState.Dispatched)
        val epoch = conversations.epoch(thread)
        conversations.append(thread, Turn("before", "ok", "succeeded"))
        conversations.delete(thread)
        recordReminder(store, conversations, plan, window.key, epoch, DeliveryState.Delivered)
        assertFalse(conversations.exists(thread))
        assertEquals(60_100L, store.get(plan.id)!!.nextAtMs)
        assertEquals(TriggerWindowState.Delivered, store.windows().single().state)
    }

    private val key = "plan:2026-12-05T08:00"
    private val thread = "thread-plan"
    private val message = "这次运行中断了，结果不明。"
    private val runId = "schedule-uncertain:$key"

    private fun storedRun(threadId: String, epoch: Long) = StoredRun(
        RunId("run-$threadId"), threadId, "看天气", RunPhase.Interrupted, triggerWindowKey = key, epoch = epoch,
    )

    @Test fun uncertainTurnCarriesTheRunEpochSoADeletedConversationStaysDeleted() {
        val dir = tmp.newFolder()
        val beforeRestart = ConversationStore(dir)
        beforeRestart.append(thread, Turn("看天气", "晴", "succeeded"))
        val epoch = beforeRestart.epoch(thread)
        beforeRestart.delete(thread)

        // Recovery after process restart: a fresh ConversationStore has no in-process deleted tombstone, only the epoch on disk;
        // The run was created before the deletion, and the ledger records the pre-deletion epoch, so this write-back is voided
        val restarted = ConversationStore(dir)
        writeUncertainTurn(listOf(storedRun(thread, epoch)), restarted, thread, "看天气", message, key)

        assertFalse(restarted.exists(thread))
        assertTrue(restarted.turns(thread).isEmpty())
        assertTrue(restarted.list().isEmpty())
        assertEquals(epoch + 1, restarted.epoch(thread))

        // Control: when nothing was deleted and the epoch matches, the write proceeds as usual
        val liveThread = "thread-live"
        beforeRestart.append(liveThread, Turn("看天气", "晴", "succeeded"))
        val liveEpoch = beforeRestart.epoch(liveThread)
        writeUncertainTurn(listOf(storedRun(liveThread, liveEpoch)), restarted, liveThread, "看天气", message, key)

        val written = restarted.turns(liveThread).single { it.runId == runId }
        assertEquals("unverified", written.status)
        assertEquals(message, written.outcome)
        assertEquals("看天气", written.userText)
    }

    // On restart recovery: the run dispatched for this window is still queued and never started → re-dispatch it, don't treat it as an unknown result
    @Test fun onlyARunStillQueuedBeforeItStartedIsRestarted() {
        val queued = StoredRun(RunId("run-queued"), thread, "看天气", RunPhase.Queued, triggerWindowKey = key)
        assertEquals(queued.id, neverStartedScheduledRun(listOf(queued), key)?.id)

        // Runs that already started, or were marked interrupted during cleanup, are still reported as unknown result; same for other schedules and runs with no ledger record
        assertNull(neverStartedScheduledRun(listOf(queued.copy(phase = RunPhase.Running)), key))
        assertNull(neverStartedScheduledRun(listOf(queued.copy(phase = RunPhase.Interrupted)), key))
        assertNull(neverStartedScheduledRun(listOf(queued.copy(triggerWindowKey = "plan:other")), key))
        assertNull(neverStartedScheduledRun(emptyList(), key))
    }

    // Process killed between dispatch and registration with the task service: the handoff record is already on disk, so recovery re-dispatches it as queued (no pending-confirmation result);
    // First dispatch, conditional-schedule action dispatch, and post-restart re-dispatch all use the same record; when the task service registers the new run, a single write replaces it
    @Test fun handoffSurvivesAKillBeforeRegistrationAndIsReplacedWhenTheRunRegisters() {
        val file = tmp.newFolder().resolve("runs.json")
        FileRunStateStore(file).save(triggerHandoff(key, thread, "看天气", epoch = 3))

        val afterKill = FileRunStateStore(file)
        val pending = neverStartedScheduledRun(afterKill.all(), key)
        assertEquals(RunId("trigger-handoff:$key"), pending?.id)
        assertEquals(3L, pending?.epoch)

        val center = TaskCenter({ ParallelLimit(2, null) }, { it }, { "run:$it" }, store = afterKill) { c, _ -> c }
        center.tryStart(thread, "看天气", queueInConversation = true, triggerWindowKey = key)

        val reopened = FileRunStateStore(file).all()
        assertEquals(listOf(RunId("run:$thread")), reopened.filter { it.triggerWindowKey == key }.map { it.id })
        assertNull(neverStartedScheduledRun(reopened, key))
    }
}
