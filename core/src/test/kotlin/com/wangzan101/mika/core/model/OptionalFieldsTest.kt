package com.wangzan101.mika.core.model

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Optional fields rejected by name by the service are dropped and resent, then omitted afterwards: a rule shared by the four chat adapters. */
class OptionalFieldsTest {
    private val ok = RawResponse(200, null, "{}")
    private val vague = RawResponse(422, null, """{"error":{"message":"字段不受支持或格式错误，请检查请求参数。","param":""}}""")
    private fun unexplained(r: RawResponse) = "context" !in r.body
    private fun fields(vararg names: String) = names.map { OptionalFields.Field(it) }

    /** Replies in order per [replies], recording the fields omitted each time. */
    private suspend fun run(optional: OptionalFields, sent: List<OptionalFields.Field>, vararg replies: RawResponse): Pair<RawResponse, List<Set<String>>> {
        val omitted = mutableListOf<Set<String>>()
        val queue = ArrayDeque(replies.toList())
        return optional.send(sent, ::unexplained) { omit -> omitted += omit; queue.removeFirst() } to omitted
    }

    @Test fun namedFieldsAreDroppedOneByOneAndStayDropped() = runTest {
        val optional = OptionalFields()
        val (reply, omitted) = run(optional, fields("alpha", "beta", "gamma"),
            RawResponse(400, null, """{"error":{"message":"Unknown parameter: 'beta'"}}"""),
            RawResponse(422, null, """{"detail":"extra field alpha not permitted"}"""), ok)
        assertEquals(200, reply.status)
        assertEquals(listOf(emptySet(), setOf("beta"), setOf("alpha", "beta")), omitted)
        // Subsequent requests omit them from the start
        assertEquals(listOf(setOf("alpha", "beta")), run(optional, fields("alpha", "beta", "gamma"), ok).second)
    }

    @Test fun errorParamAndRegisteredMarksNameAField() = runTest {
        val include = OptionalFields.Field("include", listOf("reasoning.encrypted_content"))
        assertEquals(listOf(emptySet(), setOf("include")),
            run(OptionalFields(), listOf(include), RawResponse(400, null, """{"error":{"param":"include","message":"no"}}"""), ok).second)
        assertEquals(listOf(emptySet(), setOf("include")),
            run(OptionalFields(), listOf(include), RawResponse(400, null, "reasoning.encrypted_content is not supported"), ok).second)
    }

    @Test fun otherFailuresAreReturnedAsTheyAre() = runTest {
        // Other status codes, rejections naming a different parameter, or causes the adapter recognizes (context too long, etc.): never retry
        val tooLong = RawResponse(400, null, "maximum context length exceeded")
        for (reply in listOf(RawResponse(500, null, "alpha"), RawResponse(400, null, """{"error":{"param":"tools[0]","message":"no"}}"""), tooLong)) {
            val (got, omitted) = run(OptionalFields(), fields("alpha"), reply)
            assertSame(reply, got)
            assertEquals(listOf(emptySet<String>()), omitted)
        }
    }

    /** No parameter named: drop them all and retry, and if it succeeds use that reply; afterwards try adding one back per request, keeping only the truly rejected one omitted. */
    @Test fun unnamedRejectionFindsTheFieldAndKeepsTheOthers() = runTest {
        val optional = OptionalFields()
        val sent = fields("alpha", "beta", "gamma")
        val log = mutableListOf<Set<String>>()
        suspend fun ask() = optional.send(sent, ::unexplained) { omit -> log += omit; if ("beta" in omit) ok else vague }.status
        repeat(4) { assertEquals(200, ask()) }
        assertEquals(listOf(
            emptySet(), setOf("alpha", "beta", "gamma"),
            setOf("beta", "gamma"),
            setOf("gamma"), setOf("beta", "gamma"),
            setOf("beta"),
        ), log)
        ask()
        assertEquals(setOf("beta"), log.last())
    }

    /** If it still fails after removing them (whatever this error is): return the original error, retry only once, and don't mark the fields as rejected. */
    @Test fun unnamedRejectionThatStillFailsKeepsTheFirstErrorAndTheFields() = runTest {
        for (second in listOf(RawResponse(400, null, "another"), RawResponse(500, null, "down"))) {
            val optional = OptionalFields()
            val (got, omitted) = run(optional, fields("alpha", "beta"), vague, second)
            assertSame(vague, got)
            assertEquals(listOf(emptySet(), setOf("alpha", "beta")), omitted)
            assertEquals(listOf(emptySet<String>()), run(optional, fields("alpha", "beta"), ok).second)
            // They already succeeded with these fields, so later errors that don't name them aren't blamed on them
            assertEquals(1, run(optional, fields("alpha", "beta"), vague).second.size)
        }
    }

    /** Gemini, which originally had no such path: when the output limit exceeding the model limit is called out, drop it and resend, then omit it afterwards. */
    @Test fun geminiDropsARejectedOutputLimit() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            val model = GeminiModel(server.url("/").toString().trimEnd('/'), "k", "m", Capabilities(true, false, 32000, false, maxOutputTokens = 8000), OkHttpClient())
            val user = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.User))
            val reply = """{"candidates":[{"content":{"parts":[{"text":"ok"}]},"finishReason":"STOP"}]}"""
            server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"maxOutputTokens value of 8000 but the supported range is from 1 to 4097","status":"INVALID_ARGUMENT"}}"""))
            server.enqueue(MockResponse().setBody(reply))
            server.enqueue(MockResponse().setBody(reply))
            model.complete("s", user, emptyList())
            model.complete("s", user, emptyList())
            fun sentLimit() = (Json.parseToJsonElement(server.takeRequest().body.readUtf8()) as JsonObject).toString().contains("maxOutputTokens")
            assertTrue(sentLimit())
            assertFalse(sentLimit())
            assertFalse(sentLimit())
        } finally { server.shutdown() }
    }
}
