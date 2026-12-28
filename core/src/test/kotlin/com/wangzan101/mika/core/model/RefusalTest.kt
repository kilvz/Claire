package com.wangzan101.mika.core.model

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** All four adapters' "content refused" cases — streaming and non-streaming, with or without partial content — are all surfaced as ContentRefused, never as an empty reply. */
class RefusalTest {
    private lateinit var server: MockWebServer
    private val caps = Capabilities(true, false, 32000, false)
    private val user = listOf(Message(Role.User, listOf(Part.Text("hi")), Author.User))

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)
    private fun sse(vararg data: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody(data.joinToString("") { "data: $it\n\n" })
    private fun base() = server.url("/v1").toString().trimEnd('/')

    private suspend fun refused(call: suspend () -> ModelReply) {
        val e = runCatching { call() }.exceptionOrNull()
        assertTrue("expected ContentRefused, got $e", e is ModelError.ContentRefused)
    }

    @Test fun openAiCompat() = runTest {
        val m = OpenAiCompatModel(base(), "k", "m", caps, OkHttpClient())
        server.enqueue(json("""{"choices":[{"finish_reason":"content_filter","message":{"content":""}}]}"""))
        refused { m.complete("s", user, emptyList()) }
        server.enqueue(json("""{"choices":[{"finish_reason":"stop","message":{"content":null,"refusal":"I can't help with that."}}]}"""))
        refused { m.complete("s", user, emptyList()) }
        // Stream emitted partial content then got blocked: partial content is discarded
        server.enqueue(sse("""{"choices":[{"delta":{"content":"半"}}]}""", """{"choices":[{"delta":{},"finish_reason":"content_filter"}]}""", "[DONE]"))
        refused { m.completeStreaming("s", user, emptyList()) {} }
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"code":"content_filter","message":"filtered"}}"""))
        refused { m.complete("s", user, emptyList()) }
    }

    @Test fun anthropic() = runTest {
        val m = AnthropicModel(base(), "k", "m", caps, OkHttpClient())
        server.enqueue(json("""{"content":[],"stop_reason":"refusal","usage":{"input_tokens":1,"output_tokens":0}}"""))
        refused { m.complete("s", user, emptyList()) }
        server.enqueue(sse(
            """{"type":"message_start","message":{"usage":{"input_tokens":1}}}""",
            """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"半"}}""",
            """{"type":"message_delta","delta":{"stop_reason":"refusal"},"usage":{"output_tokens":1}}""",
            """{"type":"message_stop"}""",
        ))
        refused { m.completeStreaming("s", user, emptyList()) {} }
    }

    @Test fun gemini() = runTest {
        val m = GeminiModel(server.url("/").toString(), "k", "m", caps, OkHttpClient())
        server.enqueue(json("""{"candidates":[{"content":{"parts":[{"text":"半"}]},"finishReason":"SAFETY"}]}"""))
        refused { m.complete("s", user, emptyList()) }
        // Streaming: the frame where the prompt is blocked contains only promptFeedback; it must not be treated as a dropped stream and retried
        server.enqueue(sse("""{"promptFeedback":{"blockReason":"SAFETY"}}"""))
        refused { m.completeStreaming("s", user, emptyList()) {} }
        server.enqueue(sse(
            """{"candidates":[{"content":{"parts":[{"text":"半"}]}}]}""",
            """{"candidates":[{"finishReason":"PROHIBITED_CONTENT"}],"usageMetadata":{"promptTokenCount":1}}""",
        ))
        refused { m.completeStreaming("s", user, emptyList()) {} }
    }

    @Test fun responses() = runTest {
        val m = ResponsesModel(base(), BearerToken.fixed("k"), "m", caps, OkHttpClient())
        server.enqueue(sse(
            """{"type":"response.output_text.delta","delta":"半"}""",
            """{"type":"response.incomplete","response":{"status":"incomplete","incomplete_details":{"reason":"content_filter"}}}""",
        ))
        refused { m.completeStreaming("s", user, emptyList()) {} }
        server.enqueue(sse(
            """{"type":"response.output_item.done","item":{"type":"message","content":[{"type":"refusal","refusal":"no"}]}}""",
            """{"type":"response.completed","response":{"status":"completed"}}""",
        ))
        refused { m.completeStreaming("s", user, emptyList()) {} }
    }
}
