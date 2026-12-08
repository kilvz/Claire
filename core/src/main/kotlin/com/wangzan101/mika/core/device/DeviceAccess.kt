package com.wangzan101.mika.core.device

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Main-screen state, unrelated to the Agent's virtual display. When the state cannot be read the port reports an error; being unlocked is never assumed. */
data class DeviceState(val interactive: Boolean, val keyguardShowing: Boolean, val deviceLocked: Boolean,
    val secure: Boolean, val helperAvailable: Boolean, val userUnlocked: Boolean) {
    val ready: Boolean get() = interactive && !keyguardShowing && !deviceLocked && userUnlocked
}

enum class CredentialKind { Pin, Password }

/** 一次亮屏扫描的结果。诊断只含受限的技术属性,不含屏上文字或凭据。 */
data class CredentialProbe(val ready: Boolean, val detectedKind: CredentialKind? = null,
    val diagnostics: List<String> = emptyList())

/** 凭据只在本机确定性流程内短暂存在;不提供带原文的 toString。用完擦除。 */
class DeviceCredential(val kind: CredentialKind, val value: CharArray, val revision: String = "") : AutoCloseable {
    override fun close() { value.fill('\u0000') }
    override fun toString() = "DeviceCredential($kind, redacted)"

    companion object {
        fun valid(kind: CredentialKind, value: CharArray): Boolean = when (kind) {
            CredentialKind.Pin -> value.size in 4..16 && value.all { it in '0'..'9' }
            CredentialKind.Password -> value.size in 4..64 && value.all { it in ' '..'~' }
        }
    }
}

/** Platform adapter: wake, show the system credential page, confirm the input target, type. Never changes the system lock screen credential. */
interface DeviceAccessPort {
    suspend fun state(): DeviceState
    /** 尽力发出亮屏请求。返回值只反映请求是否发出,屏幕是否亮起由调用方读 [state] 判断。 */
    suspend fun wake(): Boolean
    suspend fun dismiss(): Boolean
    /** 系统锁屏面板暴露显式的凭据导航动作时,可在 dismiss 改变面板之前先尝试一次。 */
    suspend fun revealCredentialFromLockscreen(afterWake: Boolean, authorized: () -> Boolean): Boolean = false
    /** 安全锁屏还停在通知/指纹页时,尝试一次通用的系统导航来露出凭据页;不识别文字,不输入凭据。 */
    suspend fun revealCredential(): Boolean = false
    /** When the biometric-first page remains after swiping up and there is no credential field, does one generic fallback tap (tapping the largest tappable target); if no target is found it does nothing. */
    suspend fun revealCredentialFallback(): Boolean = false
    /** 使用同一次扫描确认目标,并保留识别结果与诊断;屏幕或锁屏不再活动时返回 null。 */
    suspend fun probeCredential(kind: CredentialKind): CredentialProbe?
    suspend fun enter(credential: DeviceCredential): Boolean
}

/** Permission and credential come from the phone settings and cannot be changed by the computer. A placeholder is persisted before typing, so nothing is retried automatically after a failure, cancellation, or crash. */
interface DeviceAccessStore {
    val enabled: Boolean
    /** A separate switch for on-device tasks, independent of [enabled]; off by default. */
    val localEnabled: Boolean get() = false
    val credentialConfigured: Boolean
    val attemptBlocked: Boolean
    fun credential(): DeviceCredential?
    fun beginAttempt(credential: DeviceCredential): Boolean
    /** Records its own placeholder before an on-device task types the credential; returns false when the switch is off or paused. */
    fun beginLocalAttempt(): Boolean = false
    fun completeAttempt(credential: DeviceCredential)
}

data class DeviceAccessResult(val status: String, val state: DeviceState?, val enabled: Boolean,
    val credentialConfigured: Boolean, val attemptBlocked: Boolean,
    val storedKind: CredentialKind? = null, val detectedKind: CredentialKind? = null,
    val keyguardDiagnostics: List<String> = emptyList(),
    /** This flow really brought the phone from screen-off/locked to usable (wake, swipe-up, or credential injection); a user unlocking on their own in the meantime does not count. */
    val performedUnlock: Boolean = false)

/** One instance is shared by the whole process. Concurrent calls are serialized, and success is judged by the system state, not by key-press or command return codes. */
class DeviceAccess(private val port: DeviceAccessPort, private val store: DeviceAccessStore,
    private val pollMs: Long = 150, private val waitMs: Long = 5_000,
    private val monotonicMillis: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private val mutex = Mutex()

    suspend fun state(): DeviceAccessResult {
        val s = read()
        return result(if (s == null) "device_unavailable" else "state", s)
    }

    suspend fun wake(): DeviceAccessResult = mutex.withLock {
        prepare(local = false) { true }?.let { return@withLock it }
        val before = read() ?: return@withLock result("device_unavailable")
        if (before.interactive) return@withLock result("awake", before)
        // wake() 的返回只说明亮屏请求有没有发出去,不代表屏幕亮没亮:无论返回什么都按系统状态等它亮起再判。
        port.wake()
        val after = await { it.interactive }
        result(if (after?.interactive == true) "awake" else "wake_failed", after)
    }

    /** Unlock for a remote source (a connected computer): only the remote switch applies. */
    suspend fun unlock(authorized: () -> Boolean = { true }): DeviceAccessResult = unlockUsing(local = false, authorized)

    /** Unlock for on-device tasks (started from the UI or by a schedule): only the on-device switch applies, independently of the remote switch. */
    suspend fun unlockLocal(authorized: () -> Boolean = { true }): DeviceAccessResult = unlockUsing(local = true, authorized)

    /** The source authorization can only narrow the corresponding switch further; it is re-checked before every operation, including after waiting on the lock and system UI. */
    private suspend fun unlockUsing(local: Boolean, authorized: () -> Boolean): DeviceAccessResult = mutex.withLock {
        fun allowed() = (if (local) store.localEnabled else store.enabled) && authorized()
        prepare(local, authorized)?.let { return@withLock it }
        var now = read() ?: return@withLock result("device_unavailable")
        if (now.ready) return@withLock result("unlocked", now)
        var woke = false
        if (!now.interactive) {
            if (!allowed()) return@withLock result("disabled", now)
            port.wake() // 同上:返回值不当作屏幕状态,下面按 interactive 等
            woke = true
            now = await { !allowed() || it.interactive } ?: return@withLock result("device_unavailable")
            if (!allowed()) return@withLock result("disabled", now)
            if (!now.interactive) return@withLock result("wake_failed", now)
        }
        if (!allowed()) return@withLock result("disabled", now)
        val wasSecure = now.secure
        // 从 dismiss 起共用一份预算。已经发出的同步系统调用可能晚返回,但到期后不再发起新的扫描或导航。
        val budget = WaitBudget()
        val steps = linkedMapOf<String, NavigationStep>()
        suspend fun navigate(name: String, action: suspend () -> Boolean): Boolean {
            val started = budget.elapsedMillis()
            val sent = action()
            steps[name] = NavigationStep(sent, budget.elapsedMillis() - started, (steps[name]?.attempts ?: 0) + 1)
            return sent
        }
        fun navigationDiagnostics() = steps.map { (name, step) ->
            "$name[sent=${step.sent},elapsed_ms=${step.elapsedMillis},attempts=${step.attempts}]"
        }
        val panelRevealed = wasSecure && budget.hasTime() && allowed() && navigate("reveal_credential_from_lockscreen") {
            port.revealCredentialFromLockscreen(woke) { budget.hasTime() && allowed() }
        }
        if (!panelRevealed && !retrying(budget, enabled = woke, ::allowed) { navigate("dismiss", port::dismiss) }) {
            if (!allowed()) return@withLock result("disabled", now)
            return@withLock result("dismiss_failed", read() ?: now, keyguardDiagnostics = navigationDiagnostics())
        }
        now = await(budget, now) { !allowed() || it.ready || it.secure && it.keyguardShowing }
            ?: return@withLock result("device_unavailable")
        if (!allowed()) return@withLock result("disabled", now)
        // A non-secure lock screen dismissed by this flow's swipe, or a screen-off woken by this flow, counts as unlocked by this flow; a secure lock screen that opened without a credential was unlocked by the user at the same time
        if (now.ready) return@withLock result("unlocked", now, performedUnlock = woke || !wasSecure)
        if (!now.secure) return@withLock result("unlock_failed", now)
        // The remote branch checks the placeholder before loading the credential, saving one decryption; the on-device branch's separate placeholder is checked atomically by beginLocalAttempt before typing
        if (!local && store.attemptBlocked) return@withLock result("attempt_blocked", now)
        val credential = store.credential() ?: return@withLock result("credential_required", now)
        credential.use {
            if (!DeviceCredential.valid(it.kind, it.value)) return@withLock result("credential_unavailable", now)
            var targetReady = false
            var revealed = false
            var fallbackTried = false
            var lastProbe: CredentialProbe? = null
            var nextNavigationAt = budget.elapsedMillis() + pollMs
            while (!targetReady && budget.hasTime()) {
                val current = read() ?: return@withLock result("device_unavailable")
                now = current
                if (current.ready) return@withLock result("unlocked", current)
                if (!allowed()) return@withLock result("disabled", current)
                if (!current.helperAvailable) return@withLock result("helper_unavailable", current)
                if (!current.interactive || !budget.hasTime()) break
                val probe = port.probeCredential(it.kind)
                if (probe != null) lastProbe = probe
                if (!budget.hasTime()) break
                targetReady = probe?.ready == true
                // dismiss 后先给系统凭据页一个轮询周期;仍认不出时才做一次导航,避免在已经可用的 PIN 页上多余滑动。
                if (!targetReady) {
                    if (!allowed()) return@withLock result("disabled", current)
                    if (probe != null && budget.elapsedMillis() >= nextNavigationAt) {
                        if (!revealed) {
                            revealed = true
                            navigate("reveal_credential", port::revealCredential)
                            nextNavigationAt = budget.elapsedMillis() + pollMs
                        } else if (!fallbackTried) {
                            fallbackTried = true
                            navigate("reveal_credential_fallback", port::revealCredentialFallback)
                        }
                    }
                    budget.pause()
                }
            }
            if (!targetReady) {
                // 最后一轮扫描期间用户可能自己解了锁:按收尾时的状态报
                read()?.let { now = it }
                if (now.ready) return@withLock result("unlocked", now)
                if (!allowed()) return@withLock result("disabled", now)
                val active = now.interactive && now.keyguardShowing && now.deviceLocked
                val detected = lastProbe?.detectedKind?.takeIf { active }
                val diagnostics = navigationDiagnostics() +
                    (lastProbe?.diagnostics ?: if (active) emptyList() else listOf("keyguard_not_active"))
                if (detected != null && detected != it.kind) {
                    return@withLock result("credential_kind_mismatch", now, it.kind, detected, diagnostics)
                }
                return@withLock result("unsupported_keyguard", now, keyguardDiagnostics = diagnostics)
            }
            if (!allowed()) return@withLock result("disabled", read())
            val reserved = if (local) store.beginLocalAttempt() else store.beginAttempt(it)
            if (!reserved) return@withLock result("attempt_blocked", read())
            // From this point on, even an interruption keeps the placeholder so nothing is typed twice. It is only cleared once the system is unlocked.
            if (!allowed()) return@withLock result("disabled", read())
            if (!port.enter(it)) {
                val after = read()
                if (after?.ready == true) { store.completeAttempt(it); return@withLock result("unlocked", after) }
                return@withLock result("input_failed", after)
            }
            now = await { s -> s.ready } ?: return@withLock result("device_unavailable")
            if (now.ready) { store.completeAttempt(it); result("unlocked", now, performedUnlock = true) }
            else result("unlock_failed", now)
        }
    }

    private suspend fun prepare(local: Boolean, authorized: () -> Boolean): DeviceAccessResult? {
        val on = if (local) store.localEnabled else store.enabled
        if (!on || !authorized()) return result("disabled", read())
        val s = read() ?: return result("device_unavailable")
        if (!s.userUnlocked) return result("first_unlock_required", s)
        if (!s.helperAvailable) return result("helper_unavailable", s)
        return null
    }

    private suspend fun read(): DeviceState? = try { port.state() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
    private suspend fun await(budget: WaitBudget = WaitBudget(), previous: DeviceState? = null,
        done: (DeviceState) -> Boolean): DeviceState? {
        var latest = previous
        while (budget.hasTime()) {
            latest = read() ?: return null
            if (done(latest)) break
            budget.pause()
        }
        return latest
    }
    private suspend fun retrying(budget: WaitBudget, enabled: Boolean, allowed: () -> Boolean, action: suspend () -> Boolean): Boolean {
        while (budget.hasTime() && allowed()) {
            if (action()) return true
            if (!enabled || !allowed()) break
            budget.pause()
        }
        return false
    }

    private data class NavigationStep(val sent: Boolean, val elapsedMillis: Long, val attempts: Int)

    private inner class WaitBudget {
        private val start = monotonicMillis()
        fun elapsedMillis() = monotonicMillis() - start
        fun hasTime() = elapsedMillis() < waitMs
        suspend fun pause() {
            val remaining = waitMs - elapsedMillis()
            if (remaining > 0) delay(minOf(pollMs, remaining))
        }
    }
    private fun result(status: String, s: DeviceState? = null, storedKind: CredentialKind? = null, detectedKind: CredentialKind? = null,
        keyguardDiagnostics: List<String> = emptyList(), performedUnlock: Boolean = false) =
        DeviceAccessResult(status, s, store.enabled, store.credentialConfigured, store.attemptBlocked, storedKind, detectedKind,
            keyguardDiagnostics, performedUnlock)
}
