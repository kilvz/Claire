package com.wangzan101.mika.core.model

import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Anthropic, Responses, and capabilities that don't use the pool (image, TTS, decision, video, search grounding) also rotate through the key pool:
 * each request takes one key on the fly, records a rejection (429/401/403) and moves to the next, trying each key at most once; a concatenated string of keys is never sent as a single key.
 */
class KeyPoolCoverageTest {
    private val caps = Capabilities(true, false, 32000, false)

    /** A 1x1 PNG; the image adapter detects the format from the file header, so arbitrary bytes won't pass. */
    private val png = Base64.getEncoder().encodeToString(
        Base64.getDecoder().decode(
            "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mNk+A8AAQUBAScY42YAAAAASUVORK5CYII=",
        ),
    )

    /** Records each rejected key and status, plus the key that succeeded; the pool returns the next key after a rejected one, using the same bookkeeping as [KeyPoolManager]. */
    private class Pool(vararg poolKeys: String) {
        val keys = poolKeys.toMutableList()
        val rejected = mutableListOf<Pair<String, Int>>()
        val accepted = mutableListOf<String>()
        val next = { keys.firstOrNull() }
        val reject = object : KeyLedger {
            override fun rejected(key: String, retryAfterMs: Long?, status: Int) {
                this@Pool.rejected += key to status
                keys.remove(key)
            }
            override fun accepted(key: String) { this@Pool.accepted += key }
        }
    }

    @Test fun `anthropic rotates to the next key when one is rejected`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}"""))
            val pool = Pool("k1", "k2", "k3")
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertEquals(listOf("k1" to 401, "k2" to 429), pool.rejected)
            assertEquals(listOf("k3"), pool.accepted)
            assertEquals(listOf("k1", "k2", "k3"), (1..3).map { server.takeRequest().getHeader("x-api-key") })
        } finally { server.shutdown() }
    }

    @Test fun `anthropic streaming rotates before any event is delivered`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(403).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "event: message_start\ndata: {\"type\":\"message_start\",\"message\":{}}\n\n" +
                    "event: content_block_start\ndata: {\"type\":\"content_block_start\",\"index\":0," +
                    "\"content_block\":{\"type\":\"text\",\"text\":\"\"}}\n\n" +
                    "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":0," +
                    "\"delta\":{\"type\":\"text_delta\",\"text\":\"ok\"}}\n\n" +
                    "event: message_delta\ndata: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"end_turn\"}}\n\n" +
                    "event: message_stop\ndata: {\"type\":\"message_stop\"}\n\n",
            ))
            val pool = Pool("k1", "k2")
            val chunks = mutableListOf<String>()
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val reply = model.completeStreaming("s", emptyList(), emptyList(), chunks::add)

            assertEquals(listOf(Part.Text("ok")), reply.parts)
            assertEquals("ok", chunks.last())
            assertEquals(listOf("k1" to 403), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(listOf("k1", "k2"), (1..2).map { server.takeRequest().getHeader("x-api-key") })
        } finally { server.shutdown() }
    }

    @Test fun `responses with a fixed key rotates when one is rejected`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"type\":\"response.completed\",\"response\":{\"output\":[" +
                    "{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"ok\"}]}]}}\n\n",
            ))
            val pool = Pool("k1", "k2")
            val model = ResponsesModel(server.url("/v1").toString(), BearerToken.fixed(null), "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertEquals(listOf("k1" to 401), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2"),
                (1..2).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    /** Responses for subscription login and account login do not use the key pool: a rejected token still errors out, with no key rotation. */
    @Test fun `responses without a pool does not rotate`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            val model = ResponsesModel(server.url("/v1").toString(), BearerToken.fixed("fixed"), "m", caps, OkHttpClient())

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(1, server.requestCount)
            assertEquals("Bearer fixed", server.takeRequest().getHeader("Authorization"))
        } finally { server.shutdown() }
    }

    @Test fun `openai images rotates to the next key when one is rejected`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"data":[{"b64_json":"$png"}]}"""))
            val pool = Pool("k1", "k2")
            val model = OpenAiImagesModel(server.url("/v1").toString(), null, "m", ImageCapabilities(supportsEdit = false),
                OkHttpClient(), keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(1, model.generate(ImageRequest("a cat")).images.size)
            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2"),
                (1..2).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    @Test fun `gemini image rotates to the next key when one is rejected`() = runTest {
        val image = MockWebServer().also { it.start() }
        try {
            image.enqueue(MockResponse().setResponseCode(403).setBody("{}"))
            image.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$png"}}]}}]}""",
            ))
            val pool = Pool("k1", "k2")
            val model = GeminiImageModel(image.url("/").toString(), "", "m", ImageCapabilities(supportsEdit = false),
                OkHttpClient(), keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(1, model.generate(ImageRequest("a cat")).images.size)
            // Both 403 and 401 map to ModelError.Auth in the adapter, and the pool marks both as exhausted the same way; here we only check that the right key was swapped out and swapped in
            assertEquals(listOf("k1"), pool.rejected.map { it.first })
            assertEquals(listOf("k1", "k2"), (1..2).map { image.takeRequest().getHeader("x-goog-api-key") })
        } finally { image.shutdown() }
    }

    @Test fun `gemini tts rotates to the next key when one is rejected`() = runTest {
        val tts = MockWebServer().also { it.start() }
        try {
            tts.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            tts.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;rate=24000","data":"aGVsbG8="}}]}}]}""",
            ))
            val pool = Pool("k1", "k2")
            val model = GeminiTtsModel(tts.url("/").toString(), "", "m", TtsCapabilities(), OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            model.synthesize(TtsRequest("hi", "Kore"))

            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(listOf("k1", "k2"), (1..2).map { tts.takeRequest().getHeader("x-goog-api-key") })
        } finally { tts.shutdown() }
    }

    @Test fun `openai speech rotates to the next key when one is rejected`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            server.enqueue(MockResponse().setHeader("Content-Type", "audio/wav")
                .setBody(Buffer().write(Pcm16.wav(byteArrayOf(1, 2, 3, 4), 24_000))))
            val pool = Pool("k1", "k2")
            val model = OpenAiSpeechModel(server.url("/v1").toString(), null, "tts-1", TtsCapabilities(voices = setOf("alloy")),
                OkHttpClient(), keySupplier = pool.next, keyLedger = pool.reject)

            model.synthesize(TtsRequest("hi", "alloy"))

            assertEquals(listOf("k1" to 401), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2"),
                (1..2).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    /** Streaming speech: when a key is rejected, switch to the next key and resend; only if the switched-to key is also rejected does it report an error as usual, and it never tries the same key twice. */
    @Test fun `streaming speech rotates before any audio is delivered`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            val pool = Pool("k1", "k2")
            val model = OpenAiSpeechModel(server.url("/v1").toString(), null, "tts-1",
                TtsCapabilities(voices = setOf("alloy"), formats = setOf("wav", "pcm")), OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching {
                model.streamAudio(TtsRequest("hi", "alloy", format = "pcm")).toList()
            }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(listOf("k1" to 429, "k2" to 401), pool.rejected)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    @Test fun `a pool with one rejected key reports the failure without retrying it`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("{}"))
            val pool = Pool("only")
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(listOf("only" to 401), pool.rejected)
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Adapters without a pool still use the single key given at construction; if none was given, no Key header is sent. */
    @Test fun `adapters without a pool keep sending the single configured key`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}"""))
            val model = AnthropicModel(server.url("/").toString(), "single", "m", caps, OkHttpClient())

            model.complete("s", emptyList(), emptyList())

            assertEquals("single", server.takeRequest().getHeader("x-api-key"))
        } finally { server.shutdown() }
    }

    @Test fun `failures that are not key rejections are rethrown without rotating`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(500).setBody("{}"))
            val pool = Pool("k1", "k2")
            val model = AnthropicModel(server.url("/").toString(), "", "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue(error is ModelError.Server)
            assertTrue(pool.rejected.isEmpty())
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Video: when submission is rejected, rotate to the next key and resend; after the task is created, polling and cancellation both use the key used at submission. */
    @Test fun `video submit rotates and later polls keep the submitting key`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody("{}"))
            server.enqueue(MockResponse().setBody("""{"id":"job-1"}"""))
            server.enqueue(MockResponse().setBody("""{"status":"succeeded","content":{"video_url":"http://cdn/v.mp4"}}"""))
            val pool = Pool("k1", "k2")
            val model = ArkSeedanceModel(server.url("/api/v3").toString().trimEnd('/'), "", "m",
                ArkSeedance.COMMON, OkHttpClient(), pollMs = 1, timeoutMs = 5_000,
                keySupplier = pool.next, keyLedger = pool.reject)

            val out = model.generate(VideoRequest("a cat", 5, "16:9", "720p"))

            assertEquals("http://cdn/v.mp4", out.url)
            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2", "Bearer k2"),
                (1..3).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    /** OpenAI video (same structure as the previous test): when submission is rejected, rotate to the next key and resend; once the task is created, polling and downloading both use the key that submitted it. */
    @Test fun `openai video submit rotates and later polls and downloads keep the submitting key`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody("""{"error":{"message":"slow down","type":"rate_limit_exceeded"}}"""))
            server.enqueue(MockResponse().setBody("""{"id":"video_1","status":"queued"}"""))
            server.enqueue(MockResponse().setBody("""{"id":"video_1","status":"completed"}"""))
            server.enqueue(MockResponse().setBody("mp4"))
            val pool = Pool("k1", "k2")
            val model = OpenAiVideosModel(server.url("/v1").toString().trimEnd('/'), "", "sora-2",
                OpenAiVideos.capabilities("sora-2"), OkHttpClient(), pollMs = 1, timeoutMs = 5_000,
                keySupplier = pool.next, keyLedger = pool.reject)

            val out = model.generate(VideoRequest("a cat", 5, "16:9", "720p"))

            assertEquals("video_1", out.jobId)
            assertEquals("mp4", out.bytes?.decodeToString())
            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(
                listOf("Bearer k1", "Bearer k2", "Bearer k2", "Bearer k2"),
                (1..4).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    @Test fun `openai video submit rotates on an invalid key and rethrows when the pool runs out`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            fun rejected() = MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Incorrect API key","type":"invalid_api_key"}}""")
            server.enqueue(rejected())
            server.enqueue(rejected())
            val pool = Pool("k1", "k2")
            val model = OpenAiVideosModel(server.url("/v1").toString().trimEnd('/'), "", "sora-2",
                OpenAiVideos.capabilities("sora-2"), OkHttpClient(), pollMs = 1, timeoutMs = 5_000,
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.generate(VideoRequest("a cat", 5, "16:9", "720p")) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(listOf("k1" to 401, "k2" to 401), pool.rejected)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Without a pool, behave as before: one Key, throw on rejection, no resend. */
    @Test fun `openai video submit without a pool does not rotate`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Incorrect API key","type":"invalid_api_key"}}"""))
            val model = OpenAiVideosModel(server.url("/v1").toString().trimEnd('/'), "", "sora-2",
                OpenAiVideos.capabilities("sora-2"), OkHttpClient(), pollMs = 1, timeoutMs = 5_000)

            val error = runCatching { model.generate(VideoRequest("a cat", 5, "16:9", "720p")) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    /** The wiring puts the pool in VideoEndpoint: the backend must hand it over to the adapter. */
    @Test fun `openai video backend hands the pool to the adapter`() = runBlocking {
        val server = MockWebServer().also { it.start() }
        try {
            fun rejected() = MockResponse().setResponseCode(401).setBody("""{"error":{"message":"Incorrect API key","type":"invalid_api_key"}}""")
            server.enqueue(rejected())
            server.enqueue(rejected())
            val pool = Pool("k1", "k2")
            val model = OpenAiVideos.create(VideoEndpoint(server.url("/v1").toString().trimEnd('/'), "", "sora-2", OkHttpClient(),
                nextKey = pool.next, keyLedger = pool.reject))

            val error = runCatching { model.generate(VideoRequest("a cat", 5, "16:9", "720p")) }.exceptionOrNull()

            assertTrue(error is ModelError.Auth)
            assertEquals(listOf("k1" to 401, "k2" to 401), pool.rejected)
            assertEquals(
                listOf("Bearer k1", "Bearer k2"),
                (1..2).map { server.takeRequest().getHeader("Authorization") },
            )
        } finally { server.shutdown() }
    }

    /** Calls that throw failures directly: each key is tried at most once, and when no other usable key remains in the pool, the last exception is rethrown as-is. */
    @Test fun `failure based rotation tries each key once and rethrows the last failure`() = runTest {
        val pool = Pool("k1", "k2")
        val sent = mutableListOf<String?>()
        val error = runCatching {
            withKeyRotationOnFailure(pool.next, pool.reject) { key ->
                sent += key
                throw ModelError.Auth()
            }
        }.exceptionOrNull()

        assertTrue(error is ModelError.Auth)
        assertEquals(listOf("k1", "k2"), sent)
        assertEquals(listOf("k1" to 401, "k2" to 401), pool.rejected)
    }

    @Test fun `failure based rotation stops when retrying is no longer allowed`() = runTest {
        val pool = Pool("k1", "k2")
        var retried = false
        val error = runCatching {
            withKeyRotationOnFailure(pool.next, pool.reject, mayRetry = { retried }) { throw ModelError.RateLimited(null) }
        }.exceptionOrNull()

        assertTrue(error is ModelError.RateLimited)
        assertTrue(pool.rejected.isEmpty())
    }

    /**
     * A 403 means "this account can't use this model": multiple keys often come from different accounts, so this request succeeds by switching to the next key (another account may have the model enabled);
     * The first key is not marked in the pool — it still works for other models.
     */
    @Test fun `403 model not available switches key for this request without marking it`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(403).setBody(
                """{"type":"error","error":{"type":"permission_error","message":"Request denied. Model not available for this organization."}}""",
            ))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"content":[{"type":"text","text":"ok"}],"stop_reason":"end_turn"}""",
            ))
            // Round-robin like the real pool: the key that wasn't marked is still in the pool
            val keys = listOf("k1", "k2")
            var turn = 0
            val rejected = mutableListOf<Pair<String, Int>>()
            val model = AnthropicModel(server.url("/").toString(), "", "claude-x", caps, OkHttpClient(),
                keySupplier = { keys[turn++ % keys.size] }, keyLedger = { key, _, status -> rejected += key to status })

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertTrue("不该记账:$rejected", rejected.isEmpty())
            assertEquals(listOf("k1", "k2"), (1..2).map { server.takeRequest().getHeader("x-api-key") })
        } finally { server.shutdown() }
    }

    /** No key in the pool has this model enabled: try each once, report the last error, and mark none. */
    @Test fun `403 model not available on every key reports the last error without marking any`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            repeat(2) {
                server.enqueue(MockResponse().setResponseCode(403).setBody(
                    """{"error":{"code":403,"message":"Your project does not have access to the model gemini-x.","status":"PERMISSION_DENIED"}}""",
                ))
            }
            val keys = listOf("k1", "k2")
            var turn = 0
            val rejected = mutableListOf<Pair<String, Int>>()
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = { keys[turn++ % keys.size] }, keyLedger = { key, _, status -> rejected += key to status })

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue("期望 ModelNotAvailable,实际 $error", error is ModelError.ModelNotAvailable)
            assertTrue("不该记账:$rejected", rejected.isEmpty())
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /** A Responses 429 saying `insufficient_quota` means the account owning this key has run out of balance: cool down this key and rotate to the next one to resend. */
    @Test fun `responses 429 insufficient quota cools down the key and rotates`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(429).setBody(
                """{"error":{"message":"You exceeded your current quota, please check your plan and billing details.","type":"insufficient_quota","code":"insufficient_quota"}}""",
            ))
            server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: {\"type\":\"response.completed\",\"response\":{\"output\":[" +
                    "{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"ok\"}]}]}}\n\n",
            ))
            val pool = Pool("k1", "k2")
            val model = ResponsesModel(server.url("/v1").toString(), BearerToken.fixed(null), "m", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            assertEquals(listOf("k1" to 429), pool.rejected)
            assertEquals(listOf("k2"), pool.accepted)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /**
     * Gemini's 429 says this account's quota for this model is zero (limit: 0): quota is per-account, so cool down this key and rotate to the next one;
     * when every key in the pool is the same, report honestly that this model is unusable and let the fallback switch models.
     */
    @Test fun `gemini 429 zero quota for the model cools down the key and rotates`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            repeat(2) {
                server.enqueue(MockResponse().setResponseCode(429).setBody(
                    """{"error":{"code":429,"message":"Quota exceeded for metric: generativelanguage.googleapis.com/generate_content_free_tier_requests, limit: 0, model: gemini-x","status":"RESOURCE_EXHAUSTED"}}""",
                ))
            }
            val pool = Pool("k1", "k2")
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue("期望 ModelNotAvailable,实际 $error", error is ModelError.ModelNotAvailable)
            assertEquals(listOf("k1" to 429, "k2" to 429), pool.rejected)
            assertEquals(2, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Gemini returns HTTP 400 + API_KEY_INVALID for an invalid key: the bad key is exhausted, then the next healthy key is used to resend and succeeds. */
    @Test fun `gemini http 400 api key invalid exhausts that key and rotates`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(400).setBody(
                """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT","details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID","domain":"googleapis.com"}]}}""",
            ))
            server.enqueue(MockResponse().setHeader("Content-Type", "application/json")
                .setBody("""{"candidates":[{"content":{"parts":[{"text":"ok"}]},"finishReason":"STOP"}]}"""))
            val pool = Pool("bad", "good")
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            assertEquals(listOf(Part.Text("ok")), model.complete("s", emptyList(), emptyList()).parts)
            // Accounting records the upstream 400 as-is: the pool marks the bad key exhausted for statuses other than 429 too
            assertEquals(listOf("bad" to 400), pool.rejected)
            assertEquals(listOf("bad", "good"), (1..2).map { server.takeRequest().getHeader("x-goog-api-key") })
        } finally { server.shutdown() }
    }

    /** A plain 400 (bad parameters) is not a key issue: fail immediately, neither exhausting the key nor rotating to resend. */
    @Test fun `gemini plain 400 fails without burning or rotating the key`() = runTest {
        val server = MockWebServer().also { it.start() }
        try {
            server.enqueue(MockResponse().setResponseCode(400).setBody(
                """{"error":{"code":400,"message":"Invalid JSON payload received. Unknown name at 'contents'.","status":"INVALID_ARGUMENT"}}""",
            ))
            val pool = Pool("k1", "k2")
            val model = GeminiModel(server.url("/").toString(), "", "gemini-x", caps, OkHttpClient(),
                keySupplier = pool.next, keyLedger = pool.reject)

            val error = runCatching { model.complete("s", emptyList(), emptyList()) }.exceptionOrNull()

            assertTrue("期望 400 的失败,实际 $error", error is ModelError.Server && error.status == 400)
            assertTrue("不该记账:${pool.rejected}", pool.rejected.isEmpty())
            assertEquals(1, server.requestCount)
        } finally { server.shutdown() }
    }

    /** Gemini image and TTS share the same 400 API_KEY_INVALID check: the bad key is exhausted, and switching to the next healthy key succeeds. */
    @Test fun `gemini image and tts also treat http 400 api key invalid as a rejected key`() = runTest {
        val image = MockWebServer().also { it.start() }
        val tts = MockWebServer().also { it.start() }
        try {
            val invalidKey = {
                MockResponse().setResponseCode(400).setBody(
                    """{"error":{"code":400,"message":"API key not valid. Please pass a valid API key.","status":"INVALID_ARGUMENT"}}""",
                )
            }
            val pool = Pool("bad", "good")
            image.enqueue(invalidKey())
            image.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"image/png","data":"$png"}}]}}]}""",
            ))
            GeminiImageModel(image.url("/").toString(), "", "m", ImageCapabilities(supportsEdit = false),
                OkHttpClient(), keySupplier = pool.next, keyLedger = pool.reject)
                .generate(ImageRequest("a cat"))

            val ttsPool = Pool("bad", "good")
            tts.enqueue(invalidKey())
            tts.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody(
                """{"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;rate=24000","data":"aGVsbG8="}}]}}]}""",
            ))
            GeminiTtsModel(tts.url("/").toString(), "", "m", TtsCapabilities(), OkHttpClient(),
                keySupplier = ttsPool.next, keyLedger = ttsPool.reject)
                .synthesize(TtsRequest("hi", "Kore"))

            // Failure-driven rotation reports Auth as 401 (the pool marks it exhausted based on that); the bad key is swapped out and the good one succeeds
            assertEquals(listOf("bad" to 401), pool.rejected)
            assertEquals(listOf("bad" to 401), ttsPool.rejected)
            assertEquals(2, image.requestCount)
            assertEquals(2, tts.requestCount)
        } finally {
            image.shutdown()
            tts.shutdown()
        }
    }
}
