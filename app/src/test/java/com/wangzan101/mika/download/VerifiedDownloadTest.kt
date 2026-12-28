package com.wangzan101.mika.download

import com.wangzan101.mika.about.DownloadPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.TimeUnit

/** One task downloads multiple files in order, each file switching sources and being verified independently; different tasks do not affect each other. */
class VerifiedDownloadTest {
    private lateinit var server: MockWebServer
    private val dir: File = Files.createTempDirectory("verified").toFile()
    private val http = OkHttpClient()

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown(); dir.deleteRecursively() }

    private fun url(path: String) = server.url(path).toString()
    private fun expect(text: String): (File) -> Unit = { if (it.readText() != text) throw IOException("digest mismatch") }
    private fun file(name: String, text: String, vararg paths: String) =
        DownloadFile(File(dir, name), paths.map(::url), expect(text))

    @Test fun multiFileJobCompletesInOrder() = runTest {
        server.enqueue(MockResponse().setBody("one"))
        server.enqueue(MockResponse().setBody("two"))
        val d = VerifiedDownload(http, this)
        var completed = 0
        assertTrue(d.start("pack", listOf(file("a", "one", "/a"), file("b", "two", "/b"))) { completed++ })
        advanceUntilIdle()
        assertEquals(DownloadPhase.Ready, d.progress("pack").value.phase)
        assertEquals(1, completed)
        assertEquals("/a", server.takeRequest().path)
        assertEquals("/b", server.takeRequest().path)
        assertEquals("one", File(dir, "a").readText())
        assertEquals("two", File(dir, "b").readText())
        assertEquals(6L, d.progress("pack").value.doneBytes)
    }

    @Test fun wrongHashFallsToNextSourcePerFile() = runTest {
        server.enqueue(MockResponse().setBody("one"))
        server.enqueue(MockResponse().setBody("bad"))
        server.enqueue(MockResponse().setBody("two"))
        val d = VerifiedDownload(http, this)
        d.start("pack", listOf(file("a", "one", "/a1", "/a2"), file("b", "two", "/b1", "/b2")))
        advanceUntilIdle()
        assertEquals(DownloadPhase.Ready, d.progress("pack").value.phase)
        assertEquals(listOf("/a1", "/b1", "/b2"), List(3) { server.takeRequest().path })
        assertEquals(3, server.requestCount)
        assertEquals("two", File(dir, "b").readText())
        assertTrue(dir.listFiles()!!.none { it.name.endsWith(".part") })
    }

    @Test fun allSourcesFailFailsJobAndLeavesNoTargets() = runTest {
        server.enqueue(MockResponse().setBody("one"))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(MockResponse().setBody("bad"))
        val d = VerifiedDownload(http, this)
        var completed = false
        d.start("pack", listOf(file("a", "one", "/a"), file("b", "two", "/b1", "/b2"))) { completed = true }
        advanceUntilIdle()
        val p = d.progress("pack").value
        assertEquals(DownloadPhase.Failed, p.phase)
        assertNotNull(p.error)
        assertFalse(completed)
        assertEquals(0, dir.listFiles()!!.size)
    }

    @Test fun failingOnCompleteFailsTheJob() = runTest {
        server.enqueue(MockResponse().setBody("one"))
        val d = VerifiedDownload(http, this)
        d.start("pack", listOf(file("a", "one", "/a"))) { throw IOException("cannot install") }
        advanceUntilIdle()
        assertEquals(DownloadPhase.Failed, d.progress("pack").value.phase)
    }

    /** Two keys truly downloading at the same time: cancel one, and the other finishes downloading and passes verification as usual. */
    @Test fun independentKeysDoNotCancel() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val apk = ByteArray(1_000_000) { 1 }
            val model = ByteArray(200_000) { (it % 251).toByte() }
            server.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val body = if (request.path == "/apk") apk else model
                    return MockResponse().setBody(okio.Buffer().write(body)).throttleBody(16 * 1024, 100, TimeUnit.MILLISECONDS)
                }
            }
            val d = VerifiedDownload(http, scope)
            val update = File(dir, "u.apk")
            val pack = File(dir, "m")
            assertTrue(d.start("app-update", listOf(DownloadFile(update, listOf(url("/apk")), {}))))
            assertTrue(d.start("voice-pack:x", listOf(DownloadFile(pack, listOf(url("/m")), { f ->
                if (!f.readBytes().contentEquals(model)) throw IOException("digest mismatch")
            }))))
            waitFor { d.progress("app-update").value.doneBytes > 0 && d.progress("voice-pack:x").value.doneBytes > 0 }
            assertEquals(DownloadPhase.Downloading, d.progress("voice-pack:x").value.phase)
            d.cancel("app-update")
            assertEquals(DownloadPhase.Idle, d.progress("app-update").value.phase)
            assertEquals(DownloadPhase.Downloading, d.progress("voice-pack:x").value.phase)
            waitFor { d.progress("voice-pack:x").value.phase != DownloadPhase.Downloading }
            assertEquals(DownloadPhase.Ready, d.progress("voice-pack:x").value.phase)
            assertTrue(pack.readBytes().contentEquals(model))
            waitFor { !File(dir, "u.apk.part").exists() }
            assertFalse(update.exists())
        } finally {
            scope.cancel()
        }
    }

    /** The scope is cancelled before the task starts: the task body never runs, yet the key must still be released — it can't stay stuck showing as downloading forever. */
    @Test fun cancelledScopeDoesNotStickTheKey() {
        val dead = CoroutineScope(Job().apply { cancel() })
        val d = VerifiedDownload(http, dead)
        assertTrue(d.start("pack", listOf(file("a", "one", "/a"))))
        assertEquals(DownloadPhase.Idle, d.progress("pack").value.phase)
        assertTrue(d.start("pack", listOf(file("a", "one", "/a"))))
        assertEquals(DownloadPhase.Idle, d.progress("pack").value.phase)
        assertEquals(0, server.requestCount)
    }

    /** verify throws an Error: count it as a failure, delete all target files, and don't treat it as a cancellation. */
    @Test fun errorFromVerifyFailsTheJobAndDeletesTargets() = runTest {
        server.enqueue(MockResponse().setBody("one"))
        server.enqueue(MockResponse().setBody("two"))
        val d = VerifiedDownload(http, this)
        val broken = DownloadFile(File(dir, "b"), listOf(url("/b")), { throw AssertionError("verifier bug") })
        d.start("pack", listOf(file("a", "one", "/a"), broken))
        advanceUntilIdle()
        val p = d.progress("pack").value
        assertEquals(DownloadPhase.Failed, p.phase)
        assertTrue(p.error is AssertionError)
        assertEquals(0, dir.listFiles()!!.size)
    }

    /** A CancellationException thrown while the task is still running (e.g. a timeout inside onComplete) counts as a failure, not a user cancellation. */
    @Test fun strayCancellationWhileActiveFailsTheJob() = runTest {
        server.enqueue(MockResponse().setBody("one"))
        val d = VerifiedDownload(http, this)
        d.start("pack", listOf(file("a", "one", "/a"))) { withTimeout(1) { delay(1_000) } }
        advanceUntilIdle()
        val p = d.progress("pack").value
        assertEquals(DownloadPhase.Failed, p.phase)
        assertTrue(p.error is CancellationException)
        assertFalse(File(dir, "a").exists())
        // After a failure, the same key can be started again.
        server.enqueue(MockResponse().setBody("one"))
        assertTrue(d.start("pack", listOf(file("a", "one", "/a"))))
        advanceUntilIdle()
        assertEquals(DownloadPhase.Ready, d.progress("pack").value.phase)
    }

    @Test fun sameKeyStartReturnsFalse() = runTest {
        server.enqueue(MockResponse().setBody("one"))
        val d = VerifiedDownload(http, this)
        assertTrue(d.start("pack", listOf(file("a", "one", "/a"))))
        assertFalse(d.start("pack", listOf(file("b", "two", "/b"))))
        advanceUntilIdle()
        assertEquals(1, server.requestCount)
        assertFalse(File(dir, "b").exists())
        // After it finishes, the same key can be started again.
        server.enqueue(MockResponse().setBody("two"))
        assertTrue(d.start("pack", listOf(file("b", "two", "/b"))))
        advanceUntilIdle()
        assertEquals("two", File(dir, "b").readText())
    }

    /** join waits until the cancelled task actually stops (progress has already returned to Idle); returns immediately when there is no task. */
    @Test fun joinWaitsForCancelledJobToEnd() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val d = VerifiedDownload(http, scope)
            kotlinx.coroutines.runBlocking { withTimeout(1_000) { d.join("none") } }
            server.enqueue(MockResponse().setBody(okio.Buffer().write(ByteArray(100_000))).throttleBody(1024, 100, TimeUnit.MILLISECONDS))
            var verified = false
            val target = File(dir, "big")
            d.start("pack", listOf(DownloadFile(target, listOf(url("/big")), { verified = true })))
            waitFor { d.progress("pack").value.doneBytes > 0 }
            d.cancel("pack")
            kotlinx.coroutines.runBlocking { withTimeout(3_000) { d.join("pack") } }
            assertFalse(File(dir, "big.part").exists())
            assertFalse(target.exists())
            assertFalse("verify never ran for a cancelled file", verified)
        } finally {
            scope.cancel()
        }
    }

    @Test fun cancelStopsConnectionAndDeletesPart() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val big = ByteArray(1_000_000) { 7 }
            server.enqueue(MockResponse().setBody(okio.Buffer().write(big)).throttleBody(16 * 1024, 100, TimeUnit.MILLISECONDS))
            server.enqueue(MockResponse().setBody("two"))
            val d = VerifiedDownload(http, scope)
            val target = File(dir, "big")
            d.start("pack", listOf(DownloadFile(target, listOf(url("/big")), {})))
            waitFor { d.progress("pack").value.doneBytes > 0 }
            assertTrue(File(dir, "big.part").exists())
            d.cancel("pack")
            assertEquals(DownloadPhase.Idle, d.progress("pack").value.phase)
            assertFalse(File(dir, "big.part").exists())
            // A new task starts only after the old connection actually closes; if it closes slowly (reading the 6-second slow response to completion), it won't wait.
            val next = File(dir, "next")
            assertTrue(d.start("pack", listOf(DownloadFile(next, listOf(url("/next")), expect("two")))))
            waitFor(3_000) { d.progress("pack").value.phase == DownloadPhase.Ready }
            assertFalse(target.exists())
            assertFalse(File(dir, "big.part").exists())
            assertEquals("two", next.readText())
        } finally {
            scope.cancel()
        }
    }

    @Test fun alreadyVerifiedFileIsSkipped() = runTest {
        File(dir, "a").writeText("one")
        File(dir, "b").writeText("stale")
        server.enqueue(MockResponse().setBody("two"))
        val d = VerifiedDownload(http, this)
        d.start("pack", listOf(file("a", "one", "/a"), file("b", "two", "/b")))
        advanceUntilIdle()
        assertEquals(DownloadPhase.Ready, d.progress("pack").value.phase)
        assertEquals(1, server.requestCount)
        assertEquals("/b", server.takeRequest().path)
        assertEquals("two", File(dir, "b").readText())
    }

    @Test fun knownSizesGiveJobTotal() = runTest {
        server.enqueue(MockResponse().setBody("one"))
        server.enqueue(MockResponse().setBody("two"))
        val d = VerifiedDownload(http, this)
        val files = listOf(file("a", "one", "/a").copy(size = 3), file("b", "two", "/b").copy(size = 3))
        val seen = mutableListOf<DownloadProgress>()
        backgroundScope.launch { d.progress("pack").collect { seen += it } }
        d.start("pack", files)
        advanceUntilIdle()
        assertTrue(seen.filter { it.phase == DownloadPhase.Downloading }.all { it.totalBytes == 6L })
        assertEquals(DownloadProgress(DownloadPhase.Ready, 6, 6), d.progress("pack").value)
    }

    private fun waitFor(timeoutMs: Long = 5_000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + timeoutMs
        while (!ok()) {
            check(System.currentTimeMillis() < end) { "timed out" }
            Thread.sleep(10)
        }
    }
}
