package com.wangzan101.mika.cap.phone.a11y

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class EventClockTest {
    @Test fun returnsImmediatelyWhenAlreadyQuiet() = runTest {
        val clock = EventClock(now = { testScheduler.currentTime })
        clock.mark()
        delay(500L)
        assertTrue(clock.awaitQuiet(500L, 1_500L))
        assertEquals(500L, testScheduler.currentTime)
    }

    @Test fun reusesQuietTimeAfterChangeWaitWithoutColdRestart() = runTest {
        val clock = EventClock(now = { testScheduler.currentTime })
        clock.mark()
        val eventJob = launch {
            delay(100L)
            clock.mark()
        }
        val changed = ChangeWait.awaitStableChange(
            now = { testScheduler.currentTime },
            sleep = { delay(it) },
            frame = { null },
            quietForMs = clock::quietForMs,
            treeChanged = { testScheduler.currentTime >= 50L },
            beforeFrame = null,
        )
        eventJob.join()
        assertTrue(changed)
        assertEquals(500L, testScheduler.currentTime)

        // The action check has already been quiet for 400ms, so the following settle wait only needs the remaining 100ms instead of waiting the full 500ms from scratch
        assertTrue(clock.awaitQuiet(AndroidScreen.QUIET_MS, 1_500L))
        assertEquals(600L, testScheduler.currentTime)

        // Once the 500ms quiet period is satisfied, waiting for settle again returns immediately
        assertTrue(clock.awaitQuiet(AndroidScreen.QUIET_MS, 1_500L))
        assertEquals(600L, testScheduler.currentTime)
    }

    @Test fun wakesImmediatelyAndExtendsWhenNewEventArrivesDuringWait() = runTest {
        val clock = EventClock(now = { testScheduler.currentTime })
        clock.mark()
        val wait = async { clock.awaitQuiet(500L, 1_500L) }
        advanceTimeBy(300L)
        runCurrent()
        assertFalse(wait.isCompleted)

        clock.mark()
        advanceTimeBy(499L)
        runCurrent()
        assertFalse("新事件后应重新等满安静时长", wait.isCompleted)

        advanceTimeBy(1L)
        runCurrent()
        assertTrue(wait.await())
        assertEquals(800L, testScheduler.currentTime)
    }

    @Test fun lateEventBetweenActionAndWaitStableStillWaitsForQuiet() = runTest {
        val clock = EventClock(now = { testScheduler.currentTime })
        clock.mark()
        delay(420L)
        // Another UI event arrives right after the action returns, before waitStable has started
        clock.mark()
        delay(30L)
        val wait = async { clock.awaitQuiet(500L, 1_500L) }
        advanceTimeBy(469L)
        runCurrent()
        assertFalse(wait.isCompleted)
        advanceTimeBy(1L)
        runCurrent()
        assertTrue(wait.await())
        assertEquals(920L, testScheduler.currentTime)
    }

    @Test fun returnsFalseAtCapWhenEventsKeepArriving() = runTest {
        val clock = EventClock(now = { testScheduler.currentTime })
        clock.mark()
        val noise = launch {
            repeat(10) {
                delay(200L)
                clock.mark()
            }
        }
        assertFalse(clock.awaitQuiet(500L, 1_000L))
        assertEquals(1_000L, testScheduler.currentTime)
        noise.cancel()
    }

    @Test fun freshActionMarkProtectsAgainstSkippingWait() = runTest {
        val clock = EventClock(now = { testScheduler.currentTime })
        clock.mark()
        delay(1_000L)
        // The page had long been quiet, but refreshing the clock when a new action is just issued must re-establish the quiet window
        clock.mark()
        assertTrue(clock.awaitQuiet(500L, 1_500L))
        assertEquals(1_500L, testScheduler.currentTime)
    }

    @Test fun unsetClockWaitsFullWindowThenReusesObservedBaseline() = runTest {
        val clock = EventClock(now = { testScheduler.currentTime })
        delay(1_000L)
        assertEquals(0L, clock.quietForMs())
        assertTrue(clock.awaitQuiet(500L, 1_500L))
        assertEquals(1_500L, testScheduler.currentTime)
        // After the first observation has completed the quiet window, the immediately following check reuses the baseline directly
        assertTrue(clock.awaitQuiet(500L, 1_500L))
        assertEquals(1_500L, testScheduler.currentTime)
    }

    @Test fun fromNowWaitsFreshWindowWithoutResettingPersistentTimestamp() = runTest {
        val clock = EventClock(now = { testScheduler.currentTime })
        clock.mark()
        delay(1_000L)
        assertTrue(clock.awaitQuiet(300L, 800L, fromNow = true))
        assertEquals(1_300L, testScheduler.currentTime)
        assertEquals(1_300L, clock.quietForMs())
        assertTrue(clock.awaitQuiet(500L, 1_500L))
        assertEquals(1_300L, testScheduler.currentTime)

        // If a new event really arrives during fromNow, still defer based on the new event
        val wait = async { clock.awaitQuiet(300L, 800L, fromNow = true) }
        advanceTimeBy(100L)
        runCurrent()
        clock.mark()
        advanceTimeBy(299L)
        runCurrent()
        assertFalse(wait.isCompleted)
        advanceTimeBy(1L)
        runCurrent()
        assertTrue(wait.await())
        assertEquals(1_700L, testScheduler.currentTime)
    }

    @Test fun displaysStayIsolatedAndReleaseCleansActiveTracking() = runTest {
        val clocks = DisplayEventClocks(now = { testScheduler.currentTime })
        assertFalse(clocks.hasActive())
        clocks.clockFor(-1)
        assertFalse("无效屏号不应登记", clocks.hasActive())

        val d1 = clocks.clockFor(1)
        val d2 = clocks.clockFor(2)
        assertTrue(clocks.hasActive())
        d1.mark()
        d2.mark()

        val w1 = async { d1.awaitQuiet(500L, 1_500L) }
        val w2 = async { d2.awaitQuiet(500L, 1_500L) }
        advanceTimeBy(300L)
        runCurrent()
        // Only send events to display 2 and unregistered display 99: must not affect display 1
        clocks.onEvent(2)
        clocks.onEvent(99)

        advanceTimeBy(200L)
        runCurrent()
        assertTrue(w1.isCompleted)
        assertTrue(w1.await())
        assertFalse("2 号屏的新事件必须继续等待", w2.isCompleted)

        advanceTimeBy(299L)
        runCurrent()
        assertFalse(w2.isCompleted)
        advanceTimeBy(1L)
        runCurrent()
        assertTrue(w2.await())
        assertEquals(800L, testScheduler.currentTime)

        clocks.release(1)
        assertTrue(clocks.hasActive())
        clocks.release(2)
        assertFalse(clocks.hasActive())
    }

    @Test fun resetAllClearsHistoryAcrossReconnectAndWakesInFlightWaiter() = runTest {
        val clocks = DisplayEventClocks(now = { testScheduler.currentTime })
        val d1 = clocks.clockFor(1)
        d1.mark()
        delay(600L)
        assertEquals(600L, d1.quietForMs())

        // After a service disconnect/reconnect, the blind period must not be treated as already quiet
        clocks.resetAll()
        assertEquals(0L, d1.quietForMs())
        assertTrue(d1.awaitQuiet(500L, 1_500L))
        assertEquals(1_100L, testScheduler.currentTime)

        // If a reconnect happens mid-wait, wake immediately and restart waiting for quiet from the reconnect moment
        d1.mark()
        val wait = async { d1.awaitQuiet(500L, 1_500L) }
        advanceTimeBy(200L)
        runCurrent()
        clocks.resetAll()
        advanceTimeBy(499L)
        runCurrent()
        assertFalse(wait.isCompleted)
        advanceTimeBy(1L)
        runCurrent()
        assertTrue(wait.await())
        assertEquals(1_800L, testScheduler.currentTime)
    }

    @Test fun cancellationStopsWaitingImmediately() = runTest {
        val clock = EventClock(now = { testScheduler.currentTime })
        clock.mark()
        val wait = launch { clock.awaitQuiet(500L, 1_500L) }
        runCurrent()
        wait.cancelAndJoin()
        assertTrue(wait.isCancelled)
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test fun windowDisplayCacheHitsWithoutReloadAndRefreshesAfterInvalidate() {
        val cache = WindowDisplayCache(invalidDisplay = -1)
        var windows = mapOf(10 to 0, 20 to 2)
        var loads = 0
        val load = { loads++; windows }

        assertEquals(-1, cache.resolve(-1, load))
        assertEquals(0, loads)

        assertEquals(0, cache.resolve(10, load))
        assertEquals(2, cache.resolve(20, load))
        repeat(20) {
            assertEquals(0, cache.resolve(10, load))
            assertEquals(2, cache.resolve(20, load))
        }
        assertEquals("窗口稳定期高频查询只应加载一次", 1, loads)

        // Move the window to another display and invalidate the cache on window change
        windows = mapOf(10 to 2, 20 to 0)
        cache.invalidate()
        assertEquals(2, cache.resolve(10, load))
        assertEquals(0, cache.resolve(20, load))
        assertEquals(2, loads)
    }

    @Test fun windowDisplayCacheControlsMissRefreshesAndCachesMissingWindows() {
        val cache = WindowDisplayCache(invalidDisplay = -1, maxMissRefreshes = 2)
        var windows = mapOf(10 to 0)
        var loads = 0
        val load = { loads++; windows }

        assertEquals(0, cache.resolve(10, load))
        assertEquals(1, loads)

        // Before the window change event arrives, the new window triggers one controlled refresh
        windows = mapOf(10 to 0, 20 to 2)
        assertEquals(2, cache.resolve(20, load))
        assertEquals(2, cache.resolve(20, load))
        assertEquals(2, loads)

        // Closed/unlisted windows that miss are cached as an invalid screen id; repeated events no longer trigger IPC
        assertEquals(-1, cache.resolve(99, load))
        repeat(10) { assertEquals(-1, cache.resolve(99, load)) }
        assertEquals(3, loads)

        // After exceeding the per-cycle miss refresh limit, stop refreshing until the next window change invalidates the cache
        assertEquals(-1, cache.resolve(100, load))
        assertEquals(3, loads)

        windows = mapOf(10 to 0, 20 to 2, 100 to 3)
        cache.invalidate()
        assertEquals(3, cache.resolve(100, load))
        assertEquals(4, loads)
    }

    @Test fun windowDisplayCacheDiscardsSnapshotInvalidatedDuringLoad() {
        val cache = WindowDisplayCache(invalidDisplay = -1)
        var loads = 0
        val first = cache.resolve(10) {
            loads++
            cache.invalidate()
            mapOf(10 to 0)
        }
        assertEquals(0, first)
        assertEquals(1, loads)

        // A stale snapshot invalidated mid-load must not be persisted; the next query must re-read the new table
        val second = cache.resolve(10) {
            loads++
            mapOf(10 to 2)
        }
        assertEquals(2, second)
        assertEquals(2, loads)
    }

    @Test fun onlyScreensMikaOperatesAreTracked() {
        val clocks = DisplayEventClocks(now = { 0L })
        clocks.clockFor(9)
        org.junit.Assert.assertTrue(clocks.tracks(9))
        org.junit.Assert.assertFalse(clocks.tracks(0))
        clocks.release(9)
        org.junit.Assert.assertFalse(clocks.tracks(9))
    }
}
