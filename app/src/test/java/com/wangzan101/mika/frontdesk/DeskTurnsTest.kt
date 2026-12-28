package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.DeskLedger
import com.wangzan101.mika.core.frontdesk.DeskTaskPort
import com.wangzan101.mika.core.frontdesk.DeskToolExecutor
import com.wangzan101.mika.core.frontdesk.DispatchOutcome
import com.wangzan101.mika.core.frontdesk.ReplyContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** One front-desk turn (the shared one used by both the chat page and external entry points). */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskTurnsTest {
    @get:Rule val tmp = TemporaryFolder()

    private object NoPort : DeskTaskPort {
        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?) = DispatchOutcome.Failed("none")
        override fun state(taskId: String): StateFlow<TaskState>? = null
        override fun queuePosition(taskId: String): Int? = null
        override fun steer(taskId: String, words: String) = false
        override fun answer(taskId: String, words: String) = false
        override fun cancel(taskId: String) = false
    }

    private class SaysBrain(val words: String) : DeskBrain {
        val seeded = mutableListOf<List<Turn>>()
        override suspend fun reply(userText: String, ctx: ReplyContext) { ctx.say(words) }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) {}
        override fun remember(assistantText: String) {}
        override fun seed(prior: List<Turn>) { seeded += prior }
    }

    private fun TestScope.turns(store: ConversationStore) = DeskTurns(
        store, { id, words -> DeskToolExecutor(NoPort, DeskLedger(), words, { 0L }, id) }, { _, _ -> },
        backgroundScope, StandardTestDispatcher(testScheduler),
    )

    @Test fun externalWriteFailureIsVisibleWithoutLosingLocalUiFallback() = runTest {
        // Use a regular file in place of the conversation directory so the write fails deterministically.
        val line = turns(ConversationStore(tmp.newFile())).line("c")
        val turn = Turn("question", "answer", DeskTurn.STATUS, via = "Claude")
        val failure = runCatching { line.persist(turn) }.exceptionOrNull()
        assertEquals(true, failure is java.io.IOException)
        line.persist(turn.copy(via = null))
    }

    @Test fun externalPersistOfDeletedConversationFailsWhileChatPersistStaysSilent() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("旧话", "旧回话", DeskTurn.STATUS))
        val turns = turns(store)
        runCurrent()
        val line = turns.line("c")
        store.delete("c")
        val external = Turn("question", "answer", DeskTurn.STATUS, via = "Claude")
        val failure = runCatching { line.persist(external) }.exceptionOrNull()
        assertTrue(failure is java.io.IOException)
        line.persist(external.copy(via = null))
        assertTrue(store.turns("c").isEmpty())
    }

    @Test fun everyEntryGetsTheSameLineSoOneConversationHasOneQueue() = runTest {
        val turns = turns(ConversationStore(tmp.newFolder()))
        assertSame(turns.line("c"), turns.line("c"))
        assertSame(turns.line("c").queue, turns.line("c").queue)
    }

    @Test fun wordsFromAnotherAssistantAreStoredWithWhereTheyCameFrom() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("在 Claire 里说的", "好", DeskTurn.STATUS))
        val line = turns(store).line("c")
        val brain = SaysBrain("好的,我去查。")
        val outcome = line.queue.withLock { line.reply(brain, "帮我比较三款扫地机器人", "desk-1", 5L, object : DeskTurnSink {}, via = "Claude") }
        assertEquals("好的,我去查。", outcome.spoken)
        // Saved turns are ordered by time; this turn is looked up by the user's words
        val saved = store.turns("c").single { it.runId == "desk-1" }
        assertEquals("Claude", saved.via)
        assertEquals("帮我比较三款扫地机器人", saved.userText)
        assertEquals("好的,我去查。", saved.outcome)
        // What is seeded to the front desk is the saved turns, including what was said in Claire
        assertEquals(listOf("在 Claire 里说的"), brain.seeded.single().map { it.userText })
    }

    /** A front desk that speaks step by step: each item is what one step said (an empty string means that step said nothing). */
    private class RoundsBrain(val rounds: List<String>) : DeskBrain {
        override suspend fun reply(userText: String, ctx: ReplyContext) {
            rounds.forEachIndexed { i, words -> if (i > 0) ctx.nextRound(); if (words.isNotEmpty()) ctx.say(words) }
        }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) {}
        override fun remember(assistantText: String) {}
        override fun seed(prior: List<Turn>) {}
    }

    // A turn keeps only one reply: if it speaks again after seeing a tool result, that replaces what earlier steps said; if later steps stay silent, the earlier words are the reply
    @Test fun aTurnKeepsTheWordsOfTheLastRoundThatSpoke() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val line = turns(store).line("c")
        val live = mutableListOf<String>()
        val sink = object : DeskTurnSink { override suspend fun said(now: String) { live += now } }
        suspend fun turn(id: String, vararg rounds: String) =
            line.queue.withLock { line.reply(RoundsBrain(rounds.toList()), "看下我的主页", id, 1L, sink) }.spoken
        assertEquals("已经开始了:点「我」进主页,读昵称和数据。", turn("d1", "我来接着操作。", "", "已经开始了:点「我」进主页,读昵称和数据。"))
        assertEquals("好,我去查。", turn("d2", "好,我去查。", ""))
        assertEquals("已经开始了:点「我」进主页,读昵称和数据。", store.turns("c").single { it.runId == "d1" }.outcome)
        // On the chat page it is likewise replaced, not appended
        assertEquals("已经开始了:点「我」进主页,读昵称和数据。", live[1])
    }

    // After deletion, late replies from the old entry are not written back; when the id is reused after deletion a fresh entry is created, and a late delete notification does not drop the new entry
    @Test fun deletingAConversationDropsLateRepliesAndStartsAFreshLineWhenTheIdIsReused() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("旧话", "旧回话", DeskTurn.STATUS))
        val turns = turns(store)
        runCurrent()
        val stale = turns.line("c")
        assertEquals(0L, stale.epoch)

        // The delete notification has not been collected yet (no runCurrent): writing back under the old epoch must not bring the conversation back
        store.delete("c")
        val fresh = turns.line("c")
        assertNotSame(stale, fresh)
        assertTrue(fresh.epoch > stale.epoch)
        stale.persist(Turn("迟到的回话", "旧", DeskTurn.STATUS))
        assertTrue(store.turns("c").isEmpty())

        // A plan triggered after deletion leaves its result under the original id; the new entry writes as usual, while replies from the old entry are still dropped
        store.append("c", Turn("定时结果", "早上好", "succeeded"), runEpoch = store.epoch("c"))
        stale.persist(Turn("迟到的回话", "旧", DeskTurn.STATUS))
        fresh.persist(Turn("新话", "新回话", DeskTurn.STATUS))
        assertEquals(listOf("定时结果", "新话"), store.turns("c").map { it.userText })
        // A late delete notification only drops the old entry; the new entry remains
        assertSame(fresh, turns.line("c"))
    }
}
