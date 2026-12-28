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

/**The result of a screen-on scan. Diagnostics contain only limited technical attributes and no on-screen text or credentials.*/
data class CredentialProbe(val ready: Boolean, val detectedKind: CredentialKind? = null,
    val diagnostics: List<String> = emptyList())

/**Credentials only exist briefly within the native deterministic process; no toString with text is provided. Erase when finished.*/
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
    /**Try your best to issue a bright screen request. The return value only reflects whether the request is issued, and whether the screen is lit is determined by the caller reading [state].*/
    suspend fun wake(): Boolean
    suspend fun dismiss(): Boolean
    /**
     * 系统锁屏面板暴露显式的凭据导航动作时(AOSP 锁屏面板的无障碍上滚 = showPrimaryBouncer,不经触摸注入),
     * 可在 dismiss 改变面板之前先尝试一次;认不出凭据页时在轮询里还会再试一次(dismiss 可能换成了只等指纹的页)。
     * 返回 true 只说明动作发出去了,凭据页出没出来仍按扫描判断。
     */
    suspend fun revealCredentialFromLockscreen(afterWake: Boolean, authorized: () -> Boolean): Boolean = false
    /**When the security lock screen is still stuck on the notification/fingerprint page, try a general system navigation to expose the credentials page; the text is not recognized and the credentials are not entered.*/
    suspend fun revealCredential(): Boolean = false
    /** When the biometric-first page remains after swiping up and there is no credential field, does one generic fallback tap (tapping the largest tappable target); if no target is found it does nothing. */
    suspend fun revealCredentialFallback(): Boolean = false
    /** 只读:锁屏上已经显示着能认出的凭据输入区(用户自己调出了密码页等)。这时不做任何导航,免得把它切走。 */
    suspend fun credentialShowing(): Boolean = false
    /**Use the same scan to confirm the target and retain the identification results and diagnosis; return null when the screen or lock screen is no longer active.*/
    suspend fun probeCredential(kind: CredentialKind): CredentialProbe?
    suspend fun enter(credential: DeviceCredential): Boolean
    /**
     * [enter] 刚失败之后问:是不是系统以缺权限拒绝了按键注入(一个键都没进锁屏)。
     * 有的系统在开发者选项里另设调试安全开关,关着时 shell 没有注入按键的权限;这不是凭据输错,不该留「可能输错」的占位。
     */
    suspend fun keysRefused(): Boolean = false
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
    /** 占位之后一个键都没送进锁屏(按键被系统拒绝):撤掉这次落的占位,凭据没被试过。 */
    fun releaseAttempt(local: Boolean) {}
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
        //The return of wake() only indicates whether the bright screen request has been sent, not whether the screen is on or not: no matter what is returned, wait for it to light up according to the system status before judging.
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
            port.wake() //Same as above: the return value is not regarded as the screen status, press interactive below, etc.
            woke = true
            now = await { !allowed() || it.interactive } ?: return@withLock result("device_unavailable")
            if (!allowed()) return@withLock result("disabled", now)
            if (!now.interactive) return@withLock result("wake_failed", now)
        }
        if (!allowed()) return@withLock result("disabled", now)
        val wasSecure = now.secure
        //Share a budget from dismiss. Synchronization system calls that have been issued may return late, but no new scans or navigations will be initiated after expiration.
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
        // 凭据页已经显示着(用户自己调出来的):面板动作和 dismiss 在有的系统上会把它切回只等生物识别的页,一步都不动。
        val alreadyShowing = wasSecure && budget.hasTime() && allowed() &&
            navigate("credential_showing", port::credentialShowing)
        // 面板动作「发出去了」不等于凭据页出来了:这时跳过的 dismiss 留到下面认不出凭据页时再补。
        val panelRevealed = wasSecure && !alreadyShowing && budget.hasTime() && allowed() &&
            navigate("reveal_credential_from_lockscreen") {
                port.revealCredentialFromLockscreen(woke) { budget.hasTime() && allowed() }
            }
        if (!alreadyShowing && !panelRevealed && !retrying(budget, enabled = woke, ::allowed) { navigate("dismiss", port::dismiss) }) {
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
            // 认不出凭据页时按顺序各试一次,每步之后给一个轮询周期再扫:
            // 补上开头跳过的 dismiss → 不经触摸注入的面板动作(dismiss 在 AOSP 屏下指纹机上换成只等指纹的页,
            // 它直接拉出密码页;锁屏把触摸同步给动态壁纸时定向触摸会被拒)→ 通用上滑 → 回退点击。
            // 某步没发出去(找不到目标、注入被拒)就当场试下一步,不白等。
            // 开头就认出了凭据页时一步都不导航:认不准焦点或类型时报原因,不把用户调出的页切走。
            val navigation = ArrayDeque<Pair<String, suspend () -> Boolean>>()
            if (!alreadyShowing) navigation.apply {
                if (panelRevealed) add("dismiss" to port::dismiss)
                add("reveal_credential_from_lockscreen" to {
                    port.revealCredentialFromLockscreen(false) { budget.hasTime() && allowed() }
                })
                add("reveal_credential" to port::revealCredential)
                add("reveal_credential_fallback" to port::revealCredentialFallback)
            }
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
                //After dismissing, give the system credentials page a polling cycle; do a navigation only when it is still unrecognizable to avoid unnecessary sliding on the already available PIN page.
                if (!targetReady) {
                    if (!allowed()) return@withLock result("disabled", current)
                    if (probe != null && budget.elapsedMillis() >= nextNavigationAt) {
                        while (navigation.isNotEmpty() && budget.hasTime() && allowed()) {
                            val (name, action) = navigation.removeFirst()
                            if (navigate(name, action)) break
                        }
                        nextNavigationAt = budget.elapsedMillis() + pollMs
                    }
                    budget.pause()
                }
            }
            if (!targetReady) {
                //Users may have unlocked the lock themselves during the last round of scanning: report according to the status at the end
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
            // 从此刻起中断也保留占位,不重复输入。只有系统已解锁、或按键被系统拒绝(一个键都没进去)才清掉。
            if (!allowed()) return@withLock result("disabled", read())
            if (!port.enter(it)) {
                val after = read()
                if (after?.ready == true) { store.completeAttempt(it); return@withLock result("unlocked", after) }
                // 按键被系统拒绝:凭据没进锁屏,不算可能输错,撤掉占位;改好开发者选项里的开关后下次照常试
                if (port.keysRefused()) { store.releaseAttempt(local); return@withLock result(KEYS_REFUSED, after) }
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

    companion object {
        /** 凭据页已就绪,但系统以缺权限拒绝了按键(一个键都没进锁屏);不留占位,下次照常试。 */
        const val KEYS_REFUSED = "key_inject_denied"
    }
}
