package com.wangzan101.mika.core.device.shell

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Claire's accessibility service as the App sees it: whether it is in the system list ([enabled]) and whether the service instance is connected ([connected]). */
data class A11yObservation(val enabled: Boolean, val connected: Boolean) {
    /**
     * The service is not running, so it must be repaired: whether it is on in the system but not bound (after the process is killed the system treats it as crashed),
     * or it was removed from the system list (the system does that on a force stop). To turn it off, the user disables "turn on accessibility for me".
     */
    val stuck: Boolean get() = !connected
}

/** How far the automatic restart of the accessibility service has got: a party that needs the service uses this to decide whether to wait a bit longer or give up immediately. */
enum class RepairPhase {
    /** Nothing to repair (the service is connected, the user turned off turn-on-for-me in Claire, the helper is not there, or it gave up after two attempts). */
    Idle,
    /** Stuck; wait a while first to see whether the system connects it by itself. */
    Pending,
    /** Removing and re-adding it, waiting for the service to connect. */
    Repairing,
}

/**
 *The result of the last automatic restart of accessibility services (only recorded in memory, say something about the settings page, self-test and diagnostic information)。
 *[error] is the reason why the last time writing system settings failed when it failed; it is null when the commands are successful but the service is not connected.。
 */
data class RepairOutcome(val restarted: Boolean, val atMillis: Long, val attempts: Int, val error: String? = null)

/**
 * Turns Claire's accessibility service back on automatically when it is not running: while the built-in helper is running, use it to write Claire's service back into the system list
 * ([RecoveryPermissions.restartAccessibility]: if it is in the list, remove and re-add it so the system binds it again; if not, just add it).
 * When the App itself holds the permission to modify system settings ([direct]) it writes directly, without waiting for the helper (repair also works with wireless debugging off).
 * Only three inputs are watched: the service ([A11yObservation]), the built-in helper, and whether the user has unlocked; any change triggers a fresh decision, with no polling.
 *
 * - Repair whenever it is not running; only skip if the user turned off "Turn on accessibility for me" in Claire, or manually turned off Claire's service in system settings ([userOff]).
 *   A manual turn-off is detectable: while Claire is running, it is seen disappearing from the system list and not coming back after [GRACE_MS]. On force stop the process is killed first,
 *   so that is not seen and the next start still repairs it as removed; removing and re-adding it itself only pauses for a second or two, and is not treated as a manual turn-off. When the user turns it on again (in system settings or via Claire's repair button) it is cleared.
 * - Before the user has unlocked once since boot (the credential-encrypted storage is not yet unlocked), services that do not support direct start cannot be bound anyway: no repair then,
 *   and once the user unlocks (unlocked of [watch] becomes true) it decides again and repairs when needed.
 * - When it first gets stuck, wait [GRACE_MS] first: right after the process starts the system usually connects at once, so no action is needed.
 * - Each stuck episode is tried at most [MAX_ATTEMPTS] times with growing intervals; if it still does not connect, stop and leave it to the hint for manual handling in the UI.
 *   This episode counts as over only once the service is connected; a later disconnect starts the count again.
 */
class AccessibilityRepair(
    private val restart: suspend (gapMs: Long) -> PermissionResult,
    private val consent: () -> RecoveryConsent,
    /** True when the App itself can write system settings (it holds the permission to modify system settings): then the built-in helper is not waited for. */
    private val direct: () -> Boolean = { false },
    /** The user manually turned off Claire's service in system settings (must persist across processes: after turning it off, Claire being killed and restarted must not write it back). */
    private val userOff: UserOffStore = UserOffStore.InMemory(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Records "the user turned it off manually"; the App stores it in preferences, tests use the in-memory one. */
    interface UserOffStore {
        var value: Boolean

        class InMemory(override var value: Boolean = false) : UserOffStore
    }

    private val _last = MutableStateFlow<RepairOutcome?>(null)
    val last: StateFlow<RepairOutcome?> = _last.asStateFlow()

    private val _phase = MutableStateFlow(RepairPhase.Idle)
    val phase: StateFlow<RepairPhase> = _phase.asStateFlow()

    private enum class Result { Restored, GaveUp, Interrupted }

    private data class WatchInputs(
        val service: A11yObservation,
        val helper: BuiltinShellStatus,
        val unlocked: Boolean,
    )

    /**
     * Watches continuously until cancelled. Changes of state during a repair (including its own removal and re-adding) cause one more decision on the latest state.
     * [unlocked] is whether the user has unlocked since boot; nothing is repaired while it is false, and its change on unlock makes this decide again.
     */
    suspend fun watch(
        service: StateFlow<A11yObservation>,
        helper: StateFlow<BuiltinShellStatus>,
        unlocked: StateFlow<Boolean> = MutableStateFlow(true),
    ) {
        var exhausted = false
        var wasEnabled: Boolean? = null
        // This process saw it disappear from the list (possibly turned off by the user in system settings); cleared only when it returns to the list.
        // Disappearing and disconnecting often arrive as two separate events, so keep remembering it; do not look only at two adjacent events
        var removedWhileWatching = false
        combine(service, helper, unlocked, ::WatchInputs).conflate().collect { (s, h, u) ->
            if (wasEnabled == true && !s.enabled) removedWhileWatching = true
            if (s.enabled) removedWhileWatching = false
            wasEnabled = s.enabled
            if (s.enabled && userOff.value) userOff.value = false
            if (s.connected) {
                exhausted = false
                return@collect
            }
            if (exhausted || !eligible(s, h, u)) return@collect
            try {
                _phase.value = RepairPhase.Pending
                delay(GRACE_MS)
                // Saw it gone earlier, or it went gone during the wait (disconnects first, leaves the list later), and it has not returned after the wait: treat as a manual turn-off, record it and do not write it back
                if ((removedWhileWatching || s.enabled) && !service.value.enabled) {
                    userOff.value = true
                    return@collect
                }
                if (!eligible(service.value, helper.value, unlocked.value)) return@collect
                _phase.value = RepairPhase.Repairing
                exhausted = repair(service, helper, unlocked) == Result.GaveUp
            } finally {
                _phase.value = RepairPhase.Idle
            }
        }
    }

    private fun eligible(s: A11yObservation, h: BuiltinShellStatus, unlocked: Boolean) =
        s.stuck && unlocked &&
            (direct() || h == BuiltinShellStatus.Running) && consent().wants(RecoveryCapability.Accessibility) && !userOff.value

    private suspend fun repair(
        service: StateFlow<A11yObservation>,
        helper: StateFlow<BuiltinShellStatus>,
        unlocked: StateFlow<Boolean>,
    ): Result {
        var error: String? = null
        for (attempt in 1..MAX_ATTEMPTS) {
            if (attempt > 1) {
                delay(BACKOFF_MS * (attempt - 1))
                val s = service.value
                if (s.connected) return Result.Restored.also { record(true, attempt - 1) }
                if (!eligible(s, helper.value, unlocked.value)) return Result.Interrupted
            }
            val result = restart(GAP_MS * attempt)
            error = (result as? PermissionResult.Failed)?.detail
            if (result == PermissionResult.Done &&
                withTimeoutOrNull(CONNECT_TIMEOUT_MS) { service.first { it.connected } } != null
            ) {
                return Result.Restored.also { record(true, attempt) }
            }
        }
        record(false, MAX_ATTEMPTS, error)
        return Result.GaveUp
    }

    private fun record(restarted: Boolean, attempts: Int, error: String? = null) {
        _last.value = RepairOutcome(restarted, now(), attempts, error)
    }

    companion object {
        const val GRACE_MS = 3_000L
        const val MAX_ATTEMPTS = 2
        /** Pause between the removal and the re-adding, growing each time (1 s, 2 s): when two writes are too close together, the system may only see the final list. */
        const val GAP_MS = 1_000L
        const val BACKOFF_MS = 5_000L
        const val CONNECT_TIMEOUT_MS = 8_000L
        /** The longest it takes from getting stuck to giving up: the initial wait, two remove-and-re-add rounds each waiting for the connect, one backoff in between, plus some margin for running commands. */
        const val WORST_CASE_MS = GRACE_MS + MAX_ATTEMPTS * CONNECT_TIMEOUT_MS + GAP_MS * 3 + BACKOFF_MS + 2_000L

        /**
         * Waits for the accessibility service when it is needed: first waits [baseMs] as usual; if it is still not connected but a repair is pending or under way ([phase] is not Idle),
         * keep waiting until it connects or the repair side stops (on success the service is already connected; on giving up it returns null), never exceeding [capMs] in total.
         * With nothing to repair it behaves as before and returns null once [baseMs] has elapsed.
         */
        suspend fun <T : Any> awaitService(
            service: StateFlow<T?>,
            phase: StateFlow<RepairPhase>,
            baseMs: Long,
            capMs: Long = WORST_CASE_MS,
        ): T? {
            withTimeoutOrNull(baseMs) { service.filterNotNull().first() }?.let { return it }
            if (phase.value == RepairPhase.Idle) return service.value
            return withTimeoutOrNull((capMs - baseMs).coerceAtLeast(0)) {
                combine(service, phase, ::Pair).first { (s, p) -> s != null || p == RepairPhase.Idle }.first
            }
        }
    }
}
