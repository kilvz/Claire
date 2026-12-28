package com.wangzan101.mika.core.device.shell

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityRepairTest {
    private val stuck = A11yObservation(enabled = true, connected = false)
    private val on = A11yObservation(enabled = true, connected = true)
    private val off = A11yObservation(enabled = false, connected = false)

    /** Fake environment: when [comesBack] is true, the service connects [connectAfterMs] after a restart. */
    private inner class Rig(
        initial: A11yObservation = stuck,
        helperStatus: BuiltinShellStatus = BuiltinShellStatus.Running,
        var consent: RecoveryConsent = RecoveryConsent(),
        var comesBack: Boolean = true,
        val connectAfterMs: Long = 500,
        val result: PermissionResult = PermissionResult.Done,
        var direct: Boolean = false,
        unlocked: Boolean = true,
        val userOff: AccessibilityRepair.UserOffStore = AccessibilityRepair.UserOffStore.InMemory(),
    ) {
        val userUnlocked = MutableStateFlow(unlocked)
        val service = MutableStateFlow(initial)
        val helper = MutableStateFlow(helperStatus)
        val restarts = mutableListOf<Long>()
        lateinit var scope: TestScope

        val repair = AccessibilityRepair(
            restart = { gap ->
                restarts += scope.currentTime
                if (comesBack && result == PermissionResult.Done) {
                    scope.launch { kotlinx.coroutines.delay(gap + connectAfterMs); service.value = on }
                }
                result
            },
            consent = { consent },
            direct = { direct },
            userOff = userOff,
            now = { scope.currentTime },
        )

        fun start(s: TestScope) {
            scope = s
            s.backgroundScope.launch { repair.watch(service, helper, userUnlocked) }
            s.runCurrent()
        }
    }

    @Test
    fun serviceTheUserSwitchesOffWhileMikaRunsIsNotWrittenBack() = runTest {
        // Three arrival orders: arrives at once, leaves the list then disconnects, disconnects then leaves the list (within the wait window)
        val orders = listOf(
            listOf(off),
            listOf(A11yObservation(enabled = false, connected = true), off),
            listOf(stuck, off),
        )
        for (steps in orders) {
            val rig = Rig(initial = on).also { it.start(this) }
            steps.forEach { rig.service.value = it; advanceTimeBy(1_000) }
            advanceTimeBy(AccessibilityRepair.WORST_CASE_MS * 2)
            assertEquals("$steps", emptyList<Long>(), rig.restarts)
            assertTrue("$steps", rig.userOff.value)
        }
    }

    @Test
    fun switchedOffStaysOffAcrossRestartsUntilTheUserTurnsItBackOn() = runTest {
        // After it is switched off, Claire is killed and restarts: it sees the service is not in the list, but remembers the user turned it off, so it is not written back
        val rig = Rig(initial = off, userOff = AccessibilityRepair.UserOffStore.InMemory(true)).also { it.start(this) }
        advanceTimeBy(AccessibilityRepair.WORST_CASE_MS * 2)
        assertEquals(emptyList<Long>(), rig.restarts)
        // The user turned it back on themselves (just not bound yet): clear the record and repair as usual
        rig.service.value = stuck
        advanceTimeBy(10_000)
        assertFalse(rig.userOff.value)
        assertEquals(1, rig.restarts.size)
        assertEquals(on, rig.service.value)
    }

    @Test
    fun removedBeforeMikaStartedIsStillRepaired() = runTest {
        // Force stop: the process is killed first, so we never see it leave the list; on the next start it is absent from the list, so it is still treated as removed and repaired
        val rig = Rig(initial = off).also { it.start(this) }
        advanceTimeBy(10_000)
        assertEquals(listOf(AccessibilityRepair.GRACE_MS), rig.restarts)
        assertFalse(rig.userOff.value)
    }

    @Test
    fun waitsForTheFirstUnlockThenRepairs() = runTest {
        // Not unlocked since boot: the service cannot bind anyway, so the system accessibility list is left untouched
        val rig = Rig(unlocked = false).also { it.start(this) }
        advanceTimeBy(AccessibilityRepair.WORST_CASE_MS * 2)
        assertEquals(emptyList<Long>(), rig.restarts)
        assertNull(rig.repair.last.value)
        assertEquals(RepairPhase.Idle, rig.repair.phase.value)
        // Unlocked but still not connected: as usual, wait a while and then repair
        val unlockedAt = currentTime
        rig.userUnlocked.value = true
        advanceTimeBy(10_000)
        assertEquals(listOf(unlockedAt + AccessibilityRepair.GRACE_MS), rig.restarts)
        assertEquals(on, rig.service.value)
        assertEquals(true, rig.repair.last.value?.restarted)
    }

    @Test
    fun repairsStuckServiceWhileHelperRuns() = runTest {
        val rig = Rig().also { it.start(this) }
        advanceTimeBy(AccessibilityRepair.GRACE_MS - 1)
        assertEquals(emptyList<Long>(), rig.restarts)
        advanceTimeBy(10_000)
        assertEquals(listOf(AccessibilityRepair.GRACE_MS), rig.restarts)
        val last = rig.repair.last.value!!
        assertTrue(last.restarted)
        assertEquals(1, last.attempts)
    }

    @Test
    fun noRepairWhenItConnectsDuringGrace() = runTest {
        val rig = Rig().also { it.start(this) }
        advanceTimeBy(1_000)
        rig.service.value = on
        advanceTimeBy(60_000)
        assertEquals(emptyList<Long>(), rig.restarts)
        assertNull(rig.repair.last.value)
    }

    @Test
    fun turnsItBackOnWhenRemovedFromTheSystemList() = runTest {
        // Force-stopping makes the system remove Claire from the accessibility list: turn it back on the same way
        val rig = Rig(initial = off).also { it.start(this) }
        advanceTimeBy(60_000)
        assertEquals(1, rig.restarts.size)
        assertTrue(rig.repair.last.value!!.restarted)
    }

    @Test
    fun noRepairWhenDeclinedInMika() = runTest {
        val rig = Rig(consent = RecoveryConsent(declined = setOf(RecoveryCapability.Accessibility))).also { it.start(this) }
        advanceTimeBy(60_000)
        assertEquals(emptyList<Long>(), rig.restarts)
    }

    @Test
    fun repairsWithoutHelperWhenAppCanWriteSettingsItself() = runTest {
        // Wireless debugging is off and the helper is absent, but the app itself holds the modify-system-settings grant: it still repairs
        val rig = Rig(initial = off, helperStatus = BuiltinShellStatus.NotPaired, direct = true).also { it.start(this) }
        advanceTimeBy(60_000)
        assertEquals(1, rig.restarts.size)
        assertTrue(rig.repair.last.value!!.restarted)
    }

    @Test
    fun waitsForHelperThenRepairs() = runTest {
        val rig = Rig(helperStatus = BuiltinShellStatus.Connecting).also { it.start(this) }
        advanceTimeBy(60_000)
        assertEquals(emptyList<Long>(), rig.restarts)
        rig.helper.value = BuiltinShellStatus.Running
        advanceTimeBy(AccessibilityRepair.GRACE_MS + 1)
        assertEquals(1, rig.restarts.size)
    }

    /** Writing system settings is denied: when giving up, record the reason the system gave, for the settings page, self-check, and diagnostics. */
    @Test
    fun givingUpKeepsTheSystemReason() = runTest {
        val rig = Rig(result = PermissionResult.Failed("settings put: SecurityException")).also { it.start(this) }
        advanceTimeBy(120_000)
        val last = rig.repair.last.value!!
        assertFalse(last.restarted)
        assertEquals("settings put: SecurityException", last.error)
    }

    @Test
    fun givesUpAfterLimitWithBackoff() = runTest {
        val rig = Rig(comesBack = false).also { it.start(this) }
        advanceTimeBy(120_000)
        assertEquals(AccessibilityRepair.MAX_ATTEMPTS, rig.restarts.size)
        // The second attempt comes after the first one waited out its connect timeout and then backed off
        val gap = rig.restarts[1] - rig.restarts[0]
        assertTrue("gap $gap", gap >= AccessibilityRepair.CONNECT_TIMEOUT_MS + AccessibilityRepair.BACKOFF_MS)
        assertFalse(rig.repair.last.value!!.restarted)
        // All commands succeeded, it just never connected: there is no reason from the system
        assertNull(rig.repair.last.value!!.error)
        // After attempts are exhausted, further state changes (helper drops and comes back) no longer trigger retries
        rig.helper.value = BuiltinShellStatus.Connecting
        runCurrent()
        rig.helper.value = BuiltinShellStatus.Running
        advanceTimeBy(120_000)
        assertEquals(AccessibilityRepair.MAX_ATTEMPTS, rig.restarts.size)
    }

    @Test
    fun newIncidentAfterItCameBackCountsAgain() = runTest {
        val rig = Rig(comesBack = false).also { it.start(this) }
        advanceTimeBy(120_000)
        assertEquals(2, rig.restarts.size)
        // After the user turned it off and on manually it connected; then it got stuck again: the count starts over
        rig.service.value = on
        runCurrent()
        rig.comesBack = true
        rig.service.value = stuck
        advanceTimeBy(60_000)
        assertEquals(3, rig.restarts.size)
        assertTrue(rig.repair.last.value!!.restarted)
    }

    @Test
    fun failedCommandCountsAsAttempt() = runTest {
        val rig = Rig(result = PermissionResult.Failed("boom")).also { it.start(this) }
        advanceTimeBy(120_000)
        assertEquals(AccessibilityRepair.MAX_ATTEMPTS, rig.restarts.size)
        assertFalse(rig.repair.last.value!!.restarted)
    }

    @Test
    fun stopsRetryingWhenDeclinedInMikaBetweenAttempts() = runTest {
        val rig = Rig(comesBack = false).also { it.start(this) }
        advanceTimeBy(AccessibilityRepair.GRACE_MS + 1)
        assertEquals(1, rig.restarts.size)
        rig.consent = RecoveryConsent(declined = setOf(RecoveryCapability.Accessibility))
        advanceTimeBy(120_000)
        assertEquals(1, rig.restarts.size)
    }

    @Test
    fun slowConnectWithinTimeoutIsSuccess() = runTest {
        val rig = Rig(connectAfterMs = AccessibilityRepair.CONNECT_TIMEOUT_MS - 2_000).also { it.start(this) }
        advanceTimeBy(60_000)
        assertEquals(1, rig.restarts.size)
        assertTrue(rig.repair.last.value!!.restarted)
    }

    @Test
    fun phaseFollowsTheRepair() = runTest {
        val rig = Rig(connectAfterMs = 2_000).also { it.start(this) }
        assertEquals(RepairPhase.Pending, rig.repair.phase.value)
        advanceTimeBy(AccessibilityRepair.GRACE_MS + 1)
        assertEquals(RepairPhase.Repairing, rig.repair.phase.value)
        advanceTimeBy(10_000)
        assertEquals(RepairPhase.Idle, rig.repair.phase.value)
        // Being removed still needs a repair; only switching off "turn on for me" in Claire keeps it Idle
        assertEquals(RepairPhase.Pending, Rig(initial = off).also { it.start(this) }.repair.phase.value)
        val declined = RecoveryConsent(declined = setOf(RecoveryCapability.Accessibility))
        assertEquals(RepairPhase.Idle, Rig(initial = off, consent = declined).also { it.start(this) }.repair.phase.value)
    }

    @Test
    fun phaseIdleAfterGivingUp() = runTest {
        val rig = Rig(comesBack = false).also { it.start(this) }
        advanceTimeBy(AccessibilityRepair.WORST_CASE_MS)
        assertEquals(RepairPhase.Idle, rig.repair.phase.value)
        assertEquals(AccessibilityRepair.MAX_ATTEMPTS, rig.restarts.size)
    }

    @Test
    fun awaitKeepsTheShortWaitWhenNothingIsBeingRepaired() = runTest {
        val service = MutableStateFlow<String?>(null)
        val phase = MutableStateFlow(RepairPhase.Idle)
        val wait = async { AccessibilityRepair.awaitService(service, phase, baseMs = 5_000) }
        advanceTimeBy(5_001)
        assertTrue(wait.isCompleted)
        assertNull(wait.await())
        // Connected right from the start: obtained immediately
        assertEquals("svc", AccessibilityRepair.awaitService(MutableStateFlow<String?>("svc"), phase, baseMs = 5_000))
    }

    @Test
    fun awaitWaitsThroughARepairThatSucceeds() = runTest {
        val service = MutableStateFlow<String?>(null)
        val phase = MutableStateFlow(RepairPhase.Repairing)
        val wait = async { AccessibilityRepair.awaitService(service, phase, baseMs = 5_000) }
        advanceTimeBy(12_000)
        assertFalse(wait.isCompleted)
        service.value = "svc"
        phase.value = RepairPhase.Idle
        runCurrent()
        assertEquals("svc", wait.await())
    }

    @Test
    fun awaitStopsWhenTheRepairGivesUp() = runTest {
        val service = MutableStateFlow<String?>(null)
        val phase = MutableStateFlow(RepairPhase.Pending)
        val wait = async { AccessibilityRepair.awaitService(service, phase, baseMs = 5_000) }
        advanceTimeBy(9_000)
        assertFalse(wait.isCompleted)
        phase.value = RepairPhase.Idle
        runCurrent()
        assertTrue(wait.isCompleted)
        assertNull(wait.await())
    }

    @Test
    fun awaitIsCapped() = runTest {
        val service = MutableStateFlow<String?>(null)
        val phase = MutableStateFlow(RepairPhase.Repairing)
        val wait = async { AccessibilityRepair.awaitService(service, phase, baseMs = 5_000, capMs = 25_000) }
        advanceTimeBy(25_001)
        assertTrue(wait.isCompleted)
        assertNull(wait.await())
    }

    @Test
    fun awaitWithTheRealRepairEndToEnd() = runTest {
        val rig = Rig(connectAfterMs = 3_000).also { it.start(this) }
        // Service instance: null until it connects
        val instance = MutableStateFlow<String?>(null)
        backgroundScope.launch { rig.service.collect { instance.value = if (it.connected) "svc" else null } }
        val wait = async { AccessibilityRepair.awaitService(instance, rig.repair.phase, baseMs = 5_000) }
        advanceTimeBy(AccessibilityRepair.WORST_CASE_MS)
        assertEquals("svc", wait.await())
    }
}
