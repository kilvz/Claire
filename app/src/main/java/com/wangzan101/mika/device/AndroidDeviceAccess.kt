package com.wangzan101.mika.device

import android.app.KeyguardManager
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.os.UserManager
import android.text.InputType
import android.util.Log
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.core.device.CredentialKind
import com.wangzan101.mika.core.device.CredentialProbe
import com.wangzan101.mika.core.device.DeviceAccess
import com.wangzan101.mika.core.device.DeviceAccessPort
import com.wangzan101.mika.core.device.DeviceCredential
import com.wangzan101.mika.core.device.DeviceState
import com.wangzan101.mika.core.device.shell.KeyInjection
import com.wangzan101.mika.settings.DeviceAccessSettings
import com.wangzan101.mika.settings.KeystoreKeyCipher
import com.wangzan101.mika.shell.IMikaShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** App-level singleton: shared by the settings page and authenticated MCP, never routed through the model, the screen tools or the run record. */
class AndroidDeviceAccess(context: Context, helper: () -> IMikaShell?) {
    val settings = DeviceAccessSettings(File(context.filesDir, "settings"), KeystoreKeyCipher("mika-device-access"))
    val access = DeviceAccess(AndroidDeviceAccessPort(context, helper), settings)
}

/**
 *Entering credentials on the lock screen (reading the credentials page, directional injection into SystemUI) requires the trusted virtual screen and screen-by-screen barrier-free windows that are only available since Android 13。
 *In earlier systems, when a PIN or password is set to lock the screen, the screen lock cannot run automatically; when sliding to unlock or no lock screen is set, it will be dismissed as usual. Click here to see the settings page.。
 */
object CredentialUnlock {
    fun supported(sdk: Int = Build.VERSION.SDK_INT): Boolean = sdk >= Build.VERSION_CODES.TIRAMISU
}

internal class AndroidDeviceAccessPort(context: Context, private val helper: () -> IMikaShell?) : DeviceAccessPort {
    /** The lock screen and credentials page are both on the home screen: "On" to see the home screen, not any display group.*/
    private val mainScreen = MainScreen(context)
    private val keyguard = context.getSystemService(KeyguardManager::class.java)
    private val user = context.getSystemService(UserManager::class.java)

    override suspend fun state() = withContext(Dispatchers.IO) {
        DeviceState(mainScreen.on, keyguard.isKeyguardLocked, keyguard.isDeviceLocked,
            keyguard.isDeviceSecure, helper() != null, user.isUserUnlocked)
    }

    override suspend fun wake(): Boolean = withContext(Dispatchers.IO) { runCatching { helper()?.wakeDevice() == true }.getOrDefault(false) }
    override suspend fun dismiss(): Boolean = withContext(Dispatchers.IO) { runCatching { helper()?.dismissDeviceKeyguard() == true }.getOrDefault(false) }

    /**
     * The lockscreen panel can show the credential page directly via an accessibility action: the AOSP lockscreen panel (`notification_panel`) scroll-up/forward-scroll action is
     * showPrimaryBouncer, which pulls up the password page directly, bypassing the "fingerprint-only" page and touch injection (systems where live wallpaper also receives touches
     * reject targeted touches). Search all readable SystemUI lockscreen windows, not just the focused one: when the fingerprint-only page covers it and takes focus,
     * the panel is still underneath. Credential key presses are still injected by the assistant only to SystemUI.
     */
    override suspend fun revealCredentialFromLockscreen(afterWake: Boolean, authorized: () -> Boolean): Boolean =
        withContext(Dispatchers.IO) {
            if (!CredentialUnlock.supported()) return@withContext false
            val service = ScreenAccessibility.instance.value ?: return@withContext false
            val deadline = SystemClock.elapsedRealtime() + if (afterWake) PANEL_WAIT_MS else 0
            fun active() = mainScreen.on && keyguard.isKeyguardLocked && keyguard.isDeviceLocked && keyguard.isDeviceSecure
            var last = false
            while (!last) {
                if (!authorized() || !active()) return@withContext false
                // Right after the screen turns on, first wait for the panel in the focused window (lockscreen ready); on timeout or if the screen was already on, accept panels outside the focused window too
                last = SystemClock.elapsedRealtime() >= deadline
                val panel = runCatching { lockscreenPanel(service, focusedOnly = !last) }.getOrNull()
                if (panel != null) {
                    val (node, action) = panel
                    return@withContext authorized() && active() &&
                        runCatching { node.performAction(action) }.getOrDefault(false)
                }
                if (!last) delay(minOf(PANEL_POLL_MS, (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0)))
            }
            false
        }

    /** The only visible, enabled lockscreen panel in SystemUI lockscreen windows that has a scroll-up or forward-scroll action, plus the action to send. */
    private fun lockscreenPanel(service: ScreenAccessibility, focusedOnly: Boolean): Pair<AccessibilityNodeInfo, Int>? {
        val panels = keyguardRoots(service).roots.filter { !focusedOnly || it.focused }.flatMap { keyguardRoot ->
            keyguardRoot.root.findAccessibilityNodeInfosByViewId(NOTIFICATION_PANEL).orEmpty().filter { node ->
                node.packageName?.toString() == SystemPackages.SYSTEM_UI && node.viewIdResourceName == NOTIFICATION_PANEL &&
                    (keyguardRoot.window == null || node.windowId == keyguardRoot.window.id) &&
                    node.isVisibleToUser && node.isEnabled
            }
        }
        val node = panels.singleOrNull() ?: return null
        val action = PANEL_ACTIONS.firstOrNull { id -> node.actionList.any { it.id == id } } ?: return null
        return node to action
    }

    /** A recognizable credential input area (password field or full numeric keypad) is already showing, regardless of type. Read-only, no focus. */
    override suspend fun credentialShowing(): Boolean = withContext(Dispatchers.IO) {
        scanCredentialFields()?.targets?.isNotEmpty() == true
    }

    override suspend fun revealCredential(): Boolean = withContext(Dispatchers.IO) {
        runCatching { helper()?.revealDeviceCredential() == true }.getOrDefault(false)
    }

    /**
     * When, after the swipe-up, it is still the biometric-first page and there is no credential field, tap the largest clickable non-digit target in SystemUI once (a big button such as "unlock with PIN").
     * Only large-area targets are accepted; small text links such as "cancel" and "emergency call" are excluded; if nothing qualifies, nothing is tapped.
     * Try a targeted tap first; if the system rejects it (no event lands), fall back to an accessibility click on the same node, never tapping twice.
     */
    override suspend fun revealCredentialFallback(): Boolean = withContext(Dispatchers.IO) {
        if (!CredentialUnlock.supported()) return@withContext false
        if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return@withContext false
        val service = ScreenAccessibility.instance.value ?: return@withContext false
        for (keyguardRoot in keyguardRoots(service).roots) {
            val root = keyguardRoot.root
            val windowBounds = keyguardRoot.bounds
            val candidates = mutableListOf<KeyguardReveal.Candidate>()
            val nodes = mutableListOf<AccessibilityNodeInfo>()
            fun visit(n: AccessibilityNodeInfo, depth: Int) {
                if (depth > 40) return
                val sim = "sim" in n.viewIdResourceName.orEmpty().lowercase()
                if (n.isVisibleToUser && !sim && n.isEnabled && n.isClickable) {
                    val digit = KeyguardFields.digitKey(n.text?.toString(), n.contentDescription?.toString()) != null
                    val b = Rect().also(n::getBoundsInScreen)
                    candidates += KeyguardReveal.Candidate(
                        KeyguardReveal.Bounds(b.left, b.top, b.right, b.bottom), clickable = true, digit = digit)
                    nodes += n
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1) }
            }
            visit(root, 0)
            val index = KeyguardReveal.fallbackIndex(candidates,
                KeyguardReveal.Bounds(windowBounds.left, windowBounds.top, windowBounds.right, windowBounds.bottom),
                MIN_FALLBACK_AREA_FRACTION)
            if (index != null) {
                val (cx, cy) = KeyguardReveal.center(candidates[index].bounds)
                if (runCatching { helper()?.revealDeviceCredentialTap(cx, cy) == true }.getOrDefault(false)) return@withContext true
                // Targeted tap rejected (lockscreen syncs touches to live wallpaper etc., no event injected): fall back to an accessibility click on the same target
                return@withContext mainScreen.on && keyguard.isKeyguardLocked && keyguard.isDeviceLocked &&
                    runCatching { nodes[index].performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            }
        }
        false
    }

    /**
   * Only recognize the unique password box with matching type in the main screen SystemUI. SIM PIN/unrecognized page does not try。
   * When there is no password node, a complete and consistent layout of the numeric keyboard can be used as the PIN input target; ordinary password and pattern pages are not reduced。
   * The credential buttons should only be cast to the SystemUI window, relying on the directional injection starting from Android 13; earlier systems reported that they are not supported before occupying the space, leaving no temporary stop。
   * When the input box does not have focus, ask it to focus first. If it fails, click it again; the pure numeric keyboard does not click on the container and only accepts the focused SystemUI window.。
   * The same scan retains the diagnosis, excluding on-screen text。
     */
    override suspend fun probeCredential(kind: CredentialKind): CredentialProbe? = withContext(Dispatchers.IO) {
        val scan = scanCredentialFields() ?: return@withContext null
        val matching = scan.targets.filter { it.kind == kind }
        val ready = matching.singleOrNull()?.let { (field, window) ->
            if (field == null) window.focused else field.isFocused ||
                field.performAction(AccessibilityNodeInfo.ACTION_FOCUS) ||
                field.performAction(AccessibilityNodeInfo.ACTION_CLICK) || window.focused
        } ?: false
        val detected = scan.targets.singleOrNull()?.kind
        CredentialProbe(ready, detected, scan.diagnostics + KeyguardDiagnostics.probe(matching.size, detected, ready))
    }

    private data class CredentialTarget(val node: AccessibilityNodeInfo?, val window: KeyguardRoot, val kind: CredentialKind)

    /** One readable piece of SystemUI lock screen content. When falling back to the active window root, the window object may be unavailable, so bounds and focus are taken from the root. */
    private class KeyguardRoot(val window: AccessibilityWindowInfo?, val root: AccessibilityNodeInfo) {
        val bounds: Rect = Rect().also { if (window != null) window.getBoundsInScreen(it) else root.getBoundsInScreen(it) }
        val focused: Boolean get() = window?.isFocused ?: false
    }

    private class KeyguardRootScan(val roots: List<KeyguardRoot>, val displayWindows: List<AccessibilityWindowInfo>,
        val diagnostic: String)

    /** See [KeyguardRoots]: when the main display's window list has no SystemUI, try the legacy window list and the active window root in order. */
    private fun keyguardRoots(service: ScreenAccessibility): KeyguardRootScan {
        val displayWindows = service.windowsOn(Display.DEFAULT_DISPLAY)
        val displayIds = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { service.windowsOnAllDisplays.let { all -> (0 until all.size()).map(all::keyAt) } }.getOrDefault(emptyList())
        } else listOf(Display.DEFAULT_DISPLAY)
        var legacyCount = 0
        var activePackage: CharSequence? = null
        fun rootsOf(windows: List<AccessibilityWindowInfo>) = windows.mapNotNull { w -> w.root?.let { KeyguardRoot(w, it) } }
        val pick = KeyguardRoots.pick(
            display = rootsOf(displayWindows),
            legacy = {
                @Suppress("DEPRECATION")
                val legacy = runCatching { service.windows.orEmpty() }.getOrDefault(emptyList())
                legacyCount = legacy.size
                rootsOf(legacy)
            },
            activeRoot = {
                runCatching { service.rootInActiveWindow }.getOrNull()?.let { root ->
                    activePackage = root.packageName
                    KeyguardRoot(runCatching { root.window }.getOrNull(), root)
                }
            },
            systemUi = { it.root.packageName?.toString() == SystemPackages.SYSTEM_UI },
        )
        val diagnostic = KeyguardDiagnostics.source(pick.source.tag, displayIds, legacyCount, activePackage)
        if (pick.source != KeyguardRoots.Source.Display) Log.i(TAG, "keyguard: $diagnostic")
        return KeyguardRootScan(pick.roots, displayWindows, diagnostic)
    }
    private data class CredentialScan(val targets: List<CredentialTarget>, val diagnostics: List<String>)

    private fun scanCredentialFields(): CredentialScan? {
        if (!mainScreen.on || !keyguard.isKeyguardLocked || !keyguard.isDeviceLocked) return null
        if (!CredentialUnlock.supported()) {
            return CredentialScan(emptyList(), listOf("api_below_33"))
        }
        val service = ScreenAccessibility.instance.value
            ?: return CredentialScan(emptyList(), listOf("accessibility_unavailable")).also {
                Log.i(TAG, "keyguard: accessibility off")
            }
        val fields = mutableListOf<CredentialTarget>()
        val pinPads = mutableListOf<CredentialTarget>()
        val diagnostics = mutableListOf<String>()
        var passwordNodes = 0
        val scan = keyguardRoots(service)
        val windows = scan.displayWindows
        diagnostics += "display_windows=${windows.size}"
        windows.take(MAX_WINDOW_DIAGNOSTICS).forEachIndexed { index, window ->
            diagnostics += KeyguardDiagnostics.windowInfo(index, window.type, window.root?.packageName,
                window.isFocused, window.isActive)
        }
        val systemUi = scan.roots
        diagnostics += "systemui_windows=${systemUi.size}"
        diagnostics += scan.diagnostic
        for ((windowIndex, window) in systemUi.withIndex()) {
            val root = window.root
            val digits = mutableSetOf<Char>()
            val candidates = mutableListOf<AccessibilityNodeInfo>()
            val padKeys = mutableListOf<KeyguardPinPad.DigitKey>()
            fun visit(n: AccessibilityNodeInfo, depth: Int, sim: Boolean = false) {
                if (depth > 40) return
                val id = n.viewIdResourceName.orEmpty()
                val simChallenge = sim || "sim" in id.lowercase()
                if (n.isVisibleToUser && !simChallenge) {
                    if (n.isPassword) candidates += n
                    else KeyguardFields.digitKey(n.text?.toString(), n.contentDescription?.toString())?.let { digit ->
                        digits += digit
                        if (n.isEnabled && (n.isClickable || n.isFocusable)) {
                            val bounds = Rect().also(n::getBoundsInScreen)
                            padKeys += KeyguardPinPad.DigitKey(digit,
                                KeyguardPinPad.Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom))
                        }
                    }
                }
                for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1, simChallenge) }
            }
            visit(root, 0)
            passwordNodes += candidates.size
            val pad = KeyguardFields.isDigitPad(digits)
            val bounds = window.bounds
            val pinLayout = KeyguardPinPad.matches(padKeys,
                KeyguardPinPad.Bounds(bounds.left, bounds.top, bounds.right, bounds.bottom))
            diagnostics += KeyguardDiagnostics.window(windowIndex, window.focused, candidates.size,
                digits.size, padKeys.size, pinLayout)
            for (n in candidates) {
                val cls = n.inputType and InputType.TYPE_MASK_CLASS
                val numeric = cls == InputType.TYPE_CLASS_NUMBER
                val untyped = n.inputType == InputType.TYPE_NULL
                val kind = CredentialKind.entries.singleOrNull { kind ->
                    KeyguardFields.matches(kind, n.viewIdResourceName.orEmpty(), n.className?.toString().orEmpty(), n.isPassword,
                        n.isEditable, numeric = numeric, untyped = untyped, digitPad = pad)
                }
                if (diagnostics.count { it.startsWith("field[") } < MAX_FIELD_DIAGNOSTICS) {
                    diagnostics += KeyguardDiagnostics.field(n.viewIdResourceName, n.className, n.isEditable,
                        numeric, untyped, pad, n.isFocused, kind)
                }
                if (kind != null) fields += CredentialTarget(n, window, kind)
            }
            if (pinLayout) pinPads += CredentialTarget(null, window, CredentialKind.Pin)
        }
        // With password nodes present, stay on the original path: even if they cannot be recognized, nothing is guessed; only when there are none is the pure numeric PIN page considered.
        val targets = if (passwordNodes == 0) pinPads else fields
        return CredentialScan(targets, diagnostics.take(MAX_DIAGNOSTICS))
    }

    override suspend fun enter(credential: DeviceCredential): Boolean {
        if (probeCredential(credential.kind)?.ready != true) return false
        return withContext(Dispatchers.IO) {
            val clear = residualClear(credential.kind)
            val bytes = ByteArray(credential.value.size) { credential.value[it].code.toByte() }
            try { runCatching { helper()?.enterDeviceCredential(credential.kind.ordinal, bytes, clear) == true }.getOrDefault(false) }
            finally { bytes.fill(0) }
        }
    }

    /** Keys were refused by the system during the last input (assistant lacks INJECT_EVENTS, see [KeyInjection]); when the assistant can't be queried, treat as not refused. */
    override suspend fun keysRefused(): Boolean = withContext(Dispatchers.IO) {
        runCatching { helper()?.keyInjectState() }.getOrNull() == KeyInjection.DENIED
    }

    /** When the credential field already has input, backspace as many times as its current length; an empty field (the most common case, and also the biometric-first page) is not cleared, so a DEL on an empty field cannot dismiss the password page. */
    private fun residualClear(kind: CredentialKind): Int {
        val target = scanCredentialFields()?.targets?.singleOrNull { it.kind == kind } ?: return 0
        val node = target.node ?: return 0
        val length = runCatching { node.text?.length ?: 0 }.getOrDefault(0)
        return length.coerceIn(0, MAX_CLEAR)
    }

    private companion object {
        const val TAG = "MikaDeviceAccess"
        const val NOTIFICATION_PANEL = "${SystemPackages.SYSTEM_UI}:id/notification_panel"
        /** The AOSP lock screen panel calls showPrimaryBouncer for both actions; prefer scrolling up. */
        val PANEL_ACTIONS = listOf(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_UP.id,
            AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD.id)
        const val PANEL_WAIT_MS = 750L
        const val PANEL_POLL_MS = 100L
        const val MAX_WINDOW_DIAGNOSTICS = 6
        const val MAX_FIELD_DIAGNOSTICS = 8
        const val MAX_DIAGNOSTICS = 20
        const val MAX_CLEAR = 16
        const val MIN_FALLBACK_AREA_FRACTION = 0.08f
    }
}
