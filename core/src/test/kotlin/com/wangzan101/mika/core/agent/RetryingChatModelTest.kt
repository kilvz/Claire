package com.wangzan101.mika.core.agent

import com.wangzan101.mika.core.model.Author
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.model.StreamingChatModel
import com.wangzan101.mika.core.model.ToolSpec
import kotlinx.coroutines.CancellationException
import com.wangzan101.mika.core.net.RateLimitGovernor
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryingChatModelTest {
    private val caps = Capabilities(toolCalls = true, vision = false, contextTokens = 8192, reasoning = false)

    private class FakeChatModel(
        override val name: String,
        private val onComplete: suspend () -> ModelReply,
        private val onStream: (suspend ((String) -> Unit) -> ModelReply)? = null,
    ) : StreamingChatModel {
        var calls = 0
        override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8192, reasoning = false)

        override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply {
            calls++
            return onComplete()
        }

        override suspend fun completeStreaming(
            system: String,
            messages: List<Message>,
            tools: List<ToolSpec>,
            onText: (String) -> Unit,
        ): ModelReply {
            calls++
            return onStream?.invoke(onText) ?: onComplete().also { reply ->
                val text = reply.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                if (text.isNotEmpty()) onText(text)
            }
        }
    }

    private fun textReply(text: String) = ModelReply(listOf(Part.Text(text)), StopReason.EndTurn, usage = null)

    @Test
    fun primarySuccessSkipsFallbacks() = runBlocking {
        val primary = FakeChatModel("primary", onComplete = { textReply("from-primary") })
        val backup = FakeChatModel("backup", onComplete = { textReply("from-backup") })
        val model = RetryingChatModel(listOf(primary, backup), RetryPolicy.NONE)

        val reply = model.complete("sys", emptyList(), emptyList())
        assertEquals("from-primary", (reply.parts.first() as Part.Text).text)
        assertEquals(1, primary.calls)
        assertEquals(0, backup.calls)
    }

    @Test
    fun failsOverOnRecoverableErrorInCompleteAndStreaming() = runBlocking {
        val primary = FakeChatModel("primary", onComplete = { throw ModelError.Server(503, "down") })
        val second = FakeChatModel("second", onComplete = { throw ModelError.RateLimited(null) })
        val third = FakeChatModel(
            "third",
            onComplete = { textReply("from-third") },
            onStream = { onText ->
                onText("from-third")
                textReply("from-third")
            },
        )
        val model = RetryingChatModel(listOf(primary, second, third), RetryPolicy.NONE)

        val reply = model.complete("sys", emptyList(), emptyList())
        assertEquals("from-third", (reply.parts.first() as Part.Text).text)

        val chunks = mutableListOf<String>()
        val streamReply = model.completeStreaming("sys", emptyList(), emptyList()) { chunks += it }
        assertEquals("from-third", (streamReply.parts.first() as Part.Text).text)
        // Each model switch first emits "" to clear already-emitted text; the fallback's answer comes last
        assertEquals(listOf("", "", "from-third"), chunks)
        assertEquals(2, primary.calls)
        assertEquals(2, second.calls)
        assertEquals(2, third.calls)
    }

    @Test
    fun cancellationIsNeverSwallowedOrRetriedOnBackup() = runBlocking {
        val primary = FakeChatModel("primary", onComplete = { throw CancellationException("stopped") })
        val backup = FakeChatModel("backup", onComplete = { textReply("should-not-run") })
        val model = RetryingChatModel(listOf(primary, backup), RetryPolicy.NONE)

        var caught: Throwable? = null
        try {
            model.completeStreaming("sys", emptyList(), emptyList()) {}
        } catch (e: CancellationException) {
            caught = e
        }
        assertTrue(caught is CancellationException)
        assertEquals(0, backup.calls)
    }

    @Test
    fun nonFailoverErrorStopsImmediately() = runBlocking {
        val primary = FakeChatModel("primary", onComplete = { throw ModelError.ContentRefused() })
        val backup = FakeChatModel("backup", onComplete = { textReply("should-not-run") })
        val model = RetryingChatModel(listOf(primary, backup), RetryPolicy.NONE)

        var caught: Throwable? = null
        try {
            model.complete("sys", emptyList(), emptyList())
        } catch (e: Throwable) {
            caught = e
        }
        assertTrue(caught is ModelError.ContentRefused)
        assertEquals(0, backup.calls)
    }

    /** When switching to a backup, strip other providers' thinking content and tool-call private fields; for streaming, clear already-emitted text first (consistent with GroupPool's bypass transfer). */
    @Test
    fun backupSeesStrippedHistoryAndStreamIsReset() = runBlocking {
        val history = listOf(
            Message(Role.User, listOf(Part.Text("hi")), Author.User),
            Message(Role.Assistant, listOf(Part.Thinking("t", opaque = "sig"), Part.ToolCall("c1", "tool", "{}", opaque = "x")), Author.Mika),
        )
        var primarySaw: List<Message>? = null
        var backupSaw: List<Message>? = null
        val primary = object : StreamingChatModel {
            override val name = "primary"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8192, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = error("unused")
            override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply {
                primarySaw = messages
                onText("half")
                throw ModelError.Server(503, "down")
            }
        }
        val backup = object : StreamingChatModel {
            override val name = "backup"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 8192, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply = error("unused")
            override suspend fun completeStreaming(system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit): ModelReply {
                backupSaw = messages
                onText("ok")
                return textReply("ok")
            }
        }
        val streamed = mutableListOf<String>()
        RetryingChatModel(listOf(primary, backup), RetryPolicy.NONE).completeStreaming("sys", history, emptyList()) { streamed += it }

        assertEquals(history, primarySaw)
        val assistant = backupSaw!![1].parts
        assertTrue(assistant.none { it is Part.Thinking })
        assertEquals(null, (assistant.single() as Part.ToolCall).opaque)
        assertEquals(listOf("half", "", "ok"), streamed)
    }

    /** Transient failures are retried on the same model first, even when it is the only model; for streaming, clear the text already emitted before retrying. */
    @Test
    fun transientErrorRetriesSameModelEvenWhenAlone() = runTest {
        RateLimitGovernor.reset()
        var n = 0
        val only = FakeChatModel("only", onComplete = {
            when (++n) {
                1 -> throw ModelError.RateLimited(1_000)
                2 -> throw ModelError.Server(503, "down")
                3 -> throw ModelError.StreamCut()
                else -> textReply("ok")
            }
        })
        val chunks = mutableListOf<String>()
        val reply = RetryingChatModel(listOf(only), RetryPolicy(maxRetries = 3, jitter = { 0.0 })).completeStreaming("sys", emptyList(), emptyList()) { chunks += it }
        assertEquals("ok", (reply.parts.first() as Part.Text).text)
        assertEquals(4, only.calls)
        assertEquals(listOf("", "", "", "ok"), chunks)
    }

    /** Fail over only after retries are exhausted; non-transient failures (quota exhausted) are not retried on the same model and fail over immediately. */
    @Test
    fun retriesExhaustThenFailOver() = runTest {
        val flaky = FakeChatModel("flaky", onComplete = { throw ModelError.Network() })
        val broke = FakeChatModel("broke", onComplete = { throw ModelError.QuotaExceeded() })
        val backup = FakeChatModel("backup", onComplete = { textReply("from-backup") })
        val reply = RetryingChatModel(listOf(flaky, broke, backup), RetryPolicy(maxRetries = 2, jitter = { 0.0 })).complete("sys", emptyList(), emptyList())
        assertEquals("from-backup", (reply.parts.first() as Part.Text).text)
        assertEquals(3, flaky.calls)
        assertEquals(1, broke.calls)
    }

    /** Primary model is still in rate-limit cooldown with a backup available: the next call skips waiting for the primary's cooldown and asks the backup directly; when only the last model remains, wait as usual. */
    @Test
    fun coolingModelIsSkippedWhileBackupRemains() = runTest {
        RateLimitGovernor.reset { testScheduler.currentTime }
        try {
            val primary = FakeChatModel("primary", onComplete = { throw ModelError.RateLimited(30_000) })
            val backup = FakeChatModel("backup", onComplete = { textReply("from-backup") })
            val model = RetryingChatModel(listOf(primary, backup), RetryPolicy(jitter = { 0.0 }))
            model.complete("sys", emptyList(), emptyList())
            val start = testScheduler.currentTime
            val reply = model.complete("sys", emptyList(), emptyList())
            assertEquals("from-backup", (reply.parts.first() as Part.Text).text)
            assertEquals("waited ${testScheduler.currentTime - start} ms", start, testScheduler.currentTime)
            assertEquals(1, primary.calls)

            // Only this one model: wait for the cooldown to pass before sending
            var n = 0
            val alone = FakeChatModel("primary", onComplete = { if (++n == 1) throw ModelError.RateLimited(null) else textReply("ok") })
            val waitFrom = testScheduler.currentTime
            RetryingChatModel(listOf(alone), RetryPolicy(jitter = { 0.0 })).complete("sys", emptyList(), emptyList())
            assertTrue(testScheduler.currentTime - waitFrom >= 30_000)
        } finally {
            RateLimitGovernor.reset()
        }
    }

    /** A later model cools down longer: don't skip the primary model; still wait for the primary model's cooldown instead of waiting for the longer one. */
    @Test
    fun coolingModelIsKeptWhenLaterModelsCoolLonger() = runTest {
        RateLimitGovernor.reset { testScheduler.currentTime }
        try {
            RateLimitGovernor.reportRateLimited("primary", 20_000)
            RateLimitGovernor.reportRateLimited("backup", 30_000)
            val primary = FakeChatModel("primary", onComplete = { textReply("from-primary") })
            val backup = FakeChatModel("backup", onComplete = { textReply("from-backup") })
            val reply = RetryingChatModel(listOf(primary, backup), RetryPolicy(jitter = { 0.0 })).complete("sys", emptyList(), emptyList())
            assertEquals("from-primary", (reply.parts.first() as Part.Text).text)
            assertEquals(20_000L, testScheduler.currentTime)
            assertEquals(0, backup.calls)
        } finally {
            RateLimitGovernor.reset()
        }
    }

    /** The cooling primary model was skipped and all later models failed: go back, wait for the primary model's cooldown, then ask it again. */
    @Test
    fun skippedModelIsAskedAfterLaterModelsFail() = runTest {
        RateLimitGovernor.reset { testScheduler.currentTime }
        try {
            RateLimitGovernor.reportRateLimited("primary", 30_000)
            val primary = FakeChatModel("primary", onComplete = { textReply("from-primary") })
            val backup = FakeChatModel("backup", onComplete = { throw ModelError.QuotaExceeded() })
            val reply = RetryingChatModel(listOf(primary, backup), RetryPolicy(jitter = { 0.0 })).complete("sys", emptyList(), emptyList())
            assertEquals("from-primary", (reply.parts.first() as Part.Text).text)
            assertEquals(1, backup.calls)
            assertEquals(30_000L, testScheduler.currentTime)
        } finally {
            RateLimitGovernor.reset()
        }
    }
}
