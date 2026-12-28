package com.wangzan101.mika.core.device.adb

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

class LocalPortScanTest {
    @Test
    fun parsesTheSystemPortRangeOrFallsBack() {
        assertEquals(32768..60999, LocalPortScan.parseRange("32768\t60999\n"))
        assertEquals(40000..40000, LocalPortScan.parseRange(" 40000 40000 "))
        val fallback = LocalPortScan.FALLBACK_RANGE
        assertEquals(30000..65535, fallback)
        for (bad in listOf(null, "", "abc", "32768", "1 2 3", "60999 32768", "80 9000", "32768 70000")) {
            assertEquals(bad, fallback, LocalPortScan.parseRange(bad))
        }
    }

    /** Every sweep and probe moves the fake clock forward: once the budget is used up it stops, without sweeping the next address or probing the remaining ports. */
    private class SlowScanner(val clock: LongArray, val sweepMs: Long, val probeMs: Long, val open: List<Int>) : LocalPortScanner {
        val swept = mutableListOf<String>()
        val probed = mutableListOf<Int>()
        val ranges = mutableListOf<IntRange>()
        var skip: Set<Int> = emptySet()
        override suspend fun openPorts(host: String, ports: IntRange, skip: Set<Int>, budgetMs: Long): List<Int> {
            if (swept.lastOrNull() != host) swept += host
            ranges += ports
            this.skip = skip
            clock[0] += minOf(sweepMs, budgetMs)
            return open.filter { it in ports && it !in skip }
        }
        override fun speaksAdbTls(host: String, port: Int, timeoutMs: Int): Boolean {
            probed += port
            clock[0] += probeMs
            return false
        }
    }

    @Test
    fun timeCapStopsProbingAndSkipsTheNextHost() = runTest {
        val clock = longArrayOf(0)
        val scanner = SlowScanner(clock, sweepMs = 6_000, probeMs = 1_500, open = listOf(40001, 40002, 40003, 40004, 40005))
        val scan = LocalPortScan(scanner, { listOf("127.0.0.1", "192.0.2.10") }, range = { 40000..40005 }, budgetMs = 10_000, now = { clock[0] })
        val r = scan.scan(emptySet())
        assertEquals(listOf("127.0.0.1"), scanner.swept)
        // A 6 s sweep plus three 1.5 s probes reaches 10.5 s, so the rest is not probed
        assertEquals(listOf(40001, 40002, 40003), scanner.probed)
        assertEquals(ScanResult(emptyList(), open = 5, adb = 0), r)
        assertTrue(clock[0] <= 10_500)
    }

    @Test
    fun bothHostsScannedWithinBudgetWhenNothingAnswers() = runTest {
        val clock = longArrayOf(0)
        val scanner = SlowScanner(clock, sweepMs = 2_000, probeMs = 10, open = listOf(40001))
        val r = LocalPortScan(scanner, { listOf("127.0.0.1", "192.0.2.10", "127.0.0.1") }, range = { 40000..40005 }, now = { clock[0] }).scan(emptySet())
        assertEquals(listOf("127.0.0.1", "192.0.2.10"), scanner.swept)
        assertEquals(2, r.open)
        assertEquals(0, r.adb)
    }

    @Test
    fun usesTheGivenRangeAndSkipsTriedAndOwnPorts() = runTest {
        val clock = longArrayOf(0)
        val scanner = SlowScanner(clock, sweepMs = 1, probeMs = 1, open = listOf(40001, 40002, 40003))
        val scan = LocalPortScan(scanner, { listOf("127.0.0.1") }, range = { 32768..60999 }, ownPorts = { setOf(40002) }, now = { clock[0] })
        scan.scan(setOf(40001))
        // Scanned in batches: batches are contiguous, with no overlaps or gaps, covering exactly the given range
        assertEquals((32768..60999).toList(), scanner.ranges.flatMap { it.toList() })
        assertTrue(scanner.ranges.all { it.count() <= LocalPortScan.PORT_BATCH_SIZE })
        assertEquals(setOf(40001, 40002), scanner.skip)
        assertEquals(listOf(40003), scanner.probed)
    }

    /** When scanning is slow, scanning the whole range in one go would exhaust the budget: an adbd that was already open must be verified right after its batch is scanned, without waiting for later batches. */
    @Test
    fun anEarlyAdbdIsVerifiedBeforeTheWholeRangeUsesTheBudget() = runTest {
        var now = 0L
        val verified = mutableListOf<Int>()
        val scanner = object : LocalPortScanner {
            // Each port scan costs 1 ms; stop when the budget runs out
            override suspend fun openPorts(host: String, ports: IntRange, skip: Set<Int>, budgetMs: Long): List<Int> {
                val scanned = minOf(ports.count().toLong(), budgetMs).toInt()
                now += scanned
                return listOf(44339).filter { it in ports.first until ports.first + scanned && it !in skip }
            }
            override fun speaksAdbTls(host: String, port: Int, timeoutMs: Int): Boolean {
                verified += port
                now += 50
                return port == 44339
            }
        }
        val r = LocalPortScan(scanner, { listOf("127.0.0.1") }, range = { 40000..60000 }, budgetMs = 10_000, now = { now })
            .scan(emptySet())
        assertEquals(listOf(44339), verified)
        assertEquals(listOf(AdbEndpoint("127.0.0.1", 44339)), r.endpoints)
        assertTrue(now <= 10_000)
    }

    /** Stop once adbd is confirmed in a batch: don't scan later batches, nor the next address. */
    @Test
    fun scanningStopsAfterTheBatchThatFindsAdbd() = runTest {
        val swept = mutableListOf<IntRange>()
        val scanner = object : LocalPortScanner {
            override suspend fun openPorts(host: String, ports: IntRange, skip: Set<Int>, budgetMs: Long): List<Int> {
                swept += ports
                return listOf(40500, 41500, 50000).filter { it in ports }
            }
            override fun speaksAdbTls(host: String, port: Int, timeoutMs: Int) = port != 50000
        }
        val r = LocalPortScan(scanner, { listOf("127.0.0.1", "192.0.2.10") }, range = { 40000..60000 }).scan(emptySet())
        assertEquals(listOf(40000..41023), swept)
        assertEquals(listOf(AdbEndpoint("127.0.0.1", 40500)), r.endpoints)
        assertEquals(ScanResult(listOf(AdbEndpoint("127.0.0.1", 40500)), open = 1, adb = 1), r)
    }

    /** Even if the ports never finish scanning, it stays bounded: stop when the budget runs out and don't open a new batch. */
    @Test
    fun batchesStopWhenTheBudgetRunsOut() = runTest {
        val clock = longArrayOf(0)
        val scanner = SlowScanner(clock, sweepMs = 3_000, probeMs = 1, open = emptyList())
        val r = LocalPortScan(scanner, { listOf("127.0.0.1", "192.0.2.10") }, range = { 30000..65535 }, budgetMs = 10_000, now = { clock[0] })
            .scan(emptySet())
        assertEquals(4, scanner.ranges.size)
        assertEquals(listOf("127.0.0.1"), scanner.swept)
        assertEquals(ScanResult(emptyList(), 0, 0), r)
        assertEquals(10_000, clock[0])
    }

    @Test
    fun theLastPortOfTheRangeIsScannedWithoutOverflow() = runTest {
        val clock = longArrayOf(0)
        val scanner = SlowScanner(clock, sweepMs = 1, probeMs = 1, open = listOf(65535))
        LocalPortScan(scanner, { listOf("127.0.0.1") }, range = { 65000..65535 }, now = { clock[0] }).scan(emptySet())
        assertEquals(listOf(65000..65535), scanner.ranges)
        assertEquals(listOf(65535), scanner.probed)
    }

    @Test
    fun ownListeningPortsAreTracked() {
        OwnListeningPorts.add(45678)
        assertTrue(45678 in OwnListeningPorts.snapshot())
        OwnListeningPorts.remove(45678)
        assertFalse(45678 in OwnListeningPorts.snapshot())
    }

    /** Real sockets: sweeps a small port range holding the fake adbd and a service that does not speak adb; only adbd answers STLS. */
    @Test
    fun nioScannerFindsOpenPortsAndOnlyAdbdAnswersStls() = runBlocking {
        FakeAdbd(emptyList()).use { adbd ->
            ServerSocket(0, 4, InetAddress.getLoopbackAddress()).use { other ->
                val scanner = NioPortScanner()
                val lo = minOf(adbd.port, other.localPort)
                val hi = maxOf(adbd.port, other.localPort)
                // When the range is too large, only the areas around the two ports are swept
                val ports = if (hi - lo > 2_000) listOf(lo..lo, hi..hi) else listOf(lo..hi)
                val open = ports.flatMap { scanner.openPorts("127.0.0.1", it, emptySet(), 5_000) }
                assertTrue(open.toString(), adbd.port in open && other.localPort in open)
                assertTrue(scanner.speaksAdbTls("127.0.0.1", adbd.port, 1_000))
                assertFalse(scanner.speaksAdbTls("127.0.0.1", other.localPort, 300))
                assertTrue(scanner.openPorts("127.0.0.1", adbd.port..adbd.port, setOf(adbd.port), 1_000).isEmpty())
            }
        }
    }

    @Test
    fun nioScannerRejectsNonLocalHostsInsteadOfResolvingOrConnecting() = runBlocking {
        val scanner = NioPortScanner()
        for (host in listOf("127.evil.com", "127.0.0.1.example.com", "192.0.2.1")) {
            assertTrue(host, scanner.openPorts(host, 40000..40001, emptySet(), 50).isEmpty())
            assertFalse(host, scanner.speaksAdbTls(host, 40000, 50))
        }
    }
}
