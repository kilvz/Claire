package com.wangzan101.mika.task

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.run.RunId
import com.wangzan101.mika.core.run.RunPhase
import com.wangzan101.mika.core.run.StoredRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/**
 * 定时任务运行期间对话被删、随后中断恢复补写「结果不明」:补写带上运行创建时的对话代次,
 * 已删的对话不复活;同代次(没删过)的对话照常写入。
 */
class TriggerRuntimeTest {
    @get:Rule val tmp = TemporaryFolder()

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

        // 进程重启后恢复:新开的一份 ConversationStore,进程内没有 deleted 墓碑,只剩盘上的代次;
        // 运行在删除前创建,账本里记的是删前的代次,这次补写作废
        val restarted = ConversationStore(dir)
        writeUncertainTurn(listOf(storedRun(thread, epoch)), restarted, thread, "看天气", message, key)

        assertFalse(restarted.exists(thread))
        assertTrue(restarted.turns(thread).isEmpty())
        assertTrue(restarted.list().isEmpty())
        assertEquals(epoch + 1, restarted.epoch(thread))

        // 对照:没删过、代次一致时照常写入
        val liveThread = "thread-live"
        beforeRestart.append(liveThread, Turn("看天气", "晴", "succeeded"))
        val liveEpoch = beforeRestart.epoch(liveThread)
        writeUncertainTurn(listOf(storedRun(liveThread, liveEpoch)), restarted, liveThread, "看天气", message, key)

        val written = restarted.turns(liveThread).single { it.runId == runId }
        assertEquals("unverified", written.status)
        assertEquals(message, written.outcome)
        assertEquals("看天气", written.userText)
    }
}
