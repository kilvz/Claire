package com.wangzan101.mika.cap.phone.skydive

import android.content.Intent
import com.wangzan101.mika.core.screen.uistate.ActionResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SkydiveSearchFocusTest {
    /** Launching the virtual screen desktop carries single-top and clear-top reuse flags; entering search attaches a search flag and an incrementing sequence number. */
    @Test fun homeStartCommandSetsReuseFlagsAndSearchExtras() {
        val expectedFlags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        assertEquals(expectedFlags, SkydiveStage.HOME_LAUNCH_FLAGS)
        val hex = "0x${expectedFlags.toString(16)}"

        val plain = SkydiveStage.homeStartCommand(7, "com.wangzan101.mika/.skydive.SkydiveHomeActivity", search = false)
        assertEquals("am start --display 7 -n com.wangzan101.mika/.skydive.SkydiveHomeActivity -f $hex", plain)

        val search = SkydiveStage.homeStartCommand(7, "com.wangzan101.mika/.skydive.SkydiveHomeActivity", search = true, searchId = 3)
        assertEquals(
            "am start --display 7 -n com.wangzan101.mika/.skydive.SkydiveHomeActivity -f $hex --ez ${SkydiveStage.EXTRA_SEARCH} true --ei ${SkydiveStage.EXTRA_SEARCH_ID} 3",
            search,
        )
    }

    /** Returns success when focus-ready arrives within the timeout (including the fast path where the callback fires before the launch command returns); no pending waiters remain afterwards. */
    @Test fun searchFocusSucceedsWhenMatchingCallbackArrives() = runTest {
        val gate = SearchFocusGate(timeoutMs = 1_200L)

        // Fast path: the desktop page reports ready with the same token before launch returns
        val fast = SkydiveStage.launchHome(search = true, gate = gate) { _, token ->
            assertTrue(gate.notifyReady(token))
            true
        }
        assertTrue(fast is ActionResult.Ok)
        assertFalse(gate.hasPending)

        // Async path: the home page reports ready shortly after launch
        var launchedToken = 0
        val pending = async {
            SkydiveStage.launchHome(search = true, gate = gate) { _, token ->
                launchedToken = token
                true
            }
        }
        runCurrent()
        assertTrue(gate.hasPending)
        assertTrue(launchedToken > 0)
        assertTrue(gate.notifyReady(launchedToken))
        assertTrue(pending.await() is ActionResult.Ok)
        assertFalse(gate.hasPending)
    }

    /** Search box focus timeout must return an explicit failure (not silently report success), clean up waiters, and a late callback from an old request must not stand in for the next readiness. */
    @Test fun searchFocusTimeoutFailsCleanlyAndIgnoresStaleCallback() = runTest {
        val gate = SearchFocusGate(timeoutMs = 1_200L)
        var firstToken = 0

        val first = async {
            SkydiveStage.launchHome(search = true, gate = gate) { _, token ->
                firstToken = token
                true
            }
        }
        runCurrent()
        assertTrue(gate.hasPending)
        advanceTimeBy(1_200L)
        runCurrent()

        val firstResult = first.await()
        assertEquals(ActionResult.Failed(SkydiveStage.SEARCH_FOCUS_TIMEOUT), firstResult)
        assertFalse(gate.hasPending)

        var secondToken = 0
        val second = async {
            SkydiveStage.launchHome(search = true, gate = gate) { _, token ->
                secondToken = token
                true
            }
        }
        runCurrent()
        assertTrue(secondToken > firstToken)

        // A stale callback from the previous timeout arriving late: it must be ignored so the second attempt doesn't mistakenly think it is focused
        assertFalse(gate.notifyReady(firstToken))
        assertTrue(gate.hasPending)
        assertFalse(second.isCompleted)

        // Only the callback matching the second token counts as ready
        assertTrue(gate.notifyReady(secondToken))
        assertTrue(second.await() is ActionResult.Ok)
        assertFalse(gate.hasPending)
    }

    /** When the launch command fails, the coroutine is cancelled, or the stage closes, the waiter must be cleaned up promptly and fail explicitly. */
    @Test fun searchFocusCleansUpOnLaunchFailureCancellationAndClose() = runTest {
        val gate = SearchFocusGate(timeoutMs = 1_200L)

        // Non-search mode does not occupy a waiter
        assertTrue(SkydiveStage.launchHome(search = false, gate = gate) { _, _ -> true } is ActionResult.Ok)
        assertEquals(ActionResult.Failed("inject_failed"), SkydiveStage.launchHome(search = false, gate = gate) { _, _ -> false })
        assertFalse(gate.hasPending)

        // Launch failure in search mode
        assertEquals(ActionResult.Failed("inject_failed"), SkydiveStage.launchHome(search = true, gate = gate) { _, _ -> false })
        assertFalse(gate.hasPending)

        // Clean up pending waiters when the coroutine is cancelled
        val cancelled = async {
            SkydiveStage.launchHome(search = true, gate = gate) { _, _ -> true }
        }
        runCurrent()
        assertTrue(gate.hasPending)
        cancelled.cancel()
        runCurrent()
        assertFalse(gate.hasPending)

        // When the stage closes, immediately finish pending waiters and reject subsequent waits
        val closing = async {
            SkydiveStage.launchHome(search = true, gate = gate) { _, _ -> true }
        }
        runCurrent()
        assertTrue(gate.hasPending)
        gate.close()
        assertEquals(ActionResult.Failed(SkydiveStage.SEARCH_FOCUS_CANCELLED), closing.await())
        assertFalse(gate.hasPending)

        var startedAfterClose = false
        val afterClose = SkydiveStage.launchHome(search = true, gate = gate) { _, _ ->
            startedAfterClose = true
            true
        }
        assertEquals(ActionResult.Failed(SkydiveStage.SEARCH_FOCUS_CANCELLED), afterClose)
        assertFalse(startedAfterClose)
    }
}
