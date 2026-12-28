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
 * - 只要没在运行就修;用户在 Mika 里关掉了「替我打开无障碍」、或在系统设置里亲手关掉了 Mika 的服务([userOff])才不管。
 *   亲手关掉是看得出来的:Mika 开着时看着它从系统列表里没了,过了 [GRACE_MS] 还没回来。强行停止时进程先被杀,
 *   看不到这一下,下次启动照旧当被拿掉来修;自己去掉再加回只停一两秒,也不会被当成亲手关掉。用户再打开(系统设置里或 Mika 的修复按钮)就清掉。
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
    /** 用户亲手在系统设置里关掉了 Mika 的服务(要跨进程记着:关掉后 Mika 被杀再起来也不能写回)。 */
    private val userOff: UserOffStore = UserOffStore.InMemory(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** 记「用户亲手关掉了」;App 存在偏好里,测试用内存的。 */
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
        // 这个进程亲眼看到它从列表里没了(可能是用户在系统设置里关掉的);回到列表才清掉。
        // 没了和断开常常分两次到,要一直记着,不能只看相邻两次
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
                // 之前看到没了、或等的这段时间里没了(先断开、后出列表),过了等待时间还没回来:当亲手关掉,记下来不再写回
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
