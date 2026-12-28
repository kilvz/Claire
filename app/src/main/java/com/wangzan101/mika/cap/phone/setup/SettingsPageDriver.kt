package com.wangzan101.mika.cap.phone.setup

import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Rect
import android.provider.Settings
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.mika.cap.phone.a11y.ScreenAccessibility
import com.wangzan101.mika.cap.phone.a11y.breadthFirst
import com.wangzan101.mika.cap.phone.a11y.injectClick
import com.wangzan101.mika.cap.phone.a11y.selfAndAncestors
import com.wangzan101.mika.device.SystemPackages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Shared part for tapping things in system settings on the user's behalf: identify the Settings app, fetch its strings in the current language, read the current foreground page, find a row, tap, scroll down, and poll round by round at an interval.
 * Each navigator ([DeveloperOptionsNavigator], [WirelessPairingNavigator]) only writes its own steps: which item to tap on this page, and what to wait for after tapping.
 * Reading the accessibility tree is a cross-process call, so [poll] runs the whole round on a background thread; tap gestures are dispatched on the main thread by [ScreenAccessibility.taps] itself.
 */
internal class SettingsPageDriver(private val service: ScreenAccessibility, pm: PackageManager, val settings: String) {
    private val resources: Resources? by lazy { runCatching { pm.getResourcesForApplication(settings) }.getOrNull() }

    /** The original text of these resource names in the Settings app for the current system language; absent if the vendor removed or renamed them, and callers have built-in common translations as fallback. */
    @SuppressLint("DiscouragedApi")
    fun strings(vararg names: String): List<String> = names.mapNotNull { name ->
        val resources = resources ?: return@mapNotNull null
        runCatching {
            val id = resources.getIdentifier(name, "string", settings)
            if (id == 0) null else resources.getString(id).trim().takeIf(String::isNotEmpty)
        }.getOrNull()
    }

    /** The focused app window on the main display; null when the topmost window is not an app window (notification shade, IME). */
    private fun focusedWindow(): AccessibilityWindowInfo? = runCatching {
        val window = service.windowsOn(Display.DEFAULT_DISPLAY)
            .filter { it.isActive || it.isFocused }
            .maxByOrNull { it.layer } ?: return@runCatching null
        window.takeIf { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive && it.isFocused }
    }.getOrNull()

    fun focusedWindowId(): Int? = focusedWindow()?.id

    /** The current foreground; null when the window or package name cannot be read. */
    fun look(): SettingsFrame? = runCatching {
        val window = focusedWindow() ?: return@runCatching null
        val root = window.root ?: return@runCatching null
        val pkg = root.packageName?.toString() ?: return@runCatching null
        val nodes = if (pkg != settings) emptyList() else runCatching {
            root.breadthFirst(MAX_NODES).filter { it.packageName?.toString() == settings && it.isVisibleToUser }.toList()
        }.getOrDefault(emptyList())
        SettingsFrame(settings, pkg, window.id, window.title?.toString(), root, nodes)
    }.getOrNull()

    /**
     * Wait [intervalMs] first, then run [step] round by round until it reports done or gives up; exceeding [timeoutMs], or the accessibility service changing or disconnecting, counts as failure.
     * How long to wait between rounds is decided by [step] ([Step.Wait]).
     */
    suspend fun poll(timeoutMs: Long, intervalMs: Long, step: suspend () -> Step): Boolean = withContext(Dispatchers.Default) {
        withTimeoutOrNull(timeoutMs) {
            delay(intervalMs)
            while (ScreenAccessibility.instance.value === service) {
                when (val next = step()) {
                    Step.Done -> return@withTimeoutOrNull true
                    Step.GiveUp -> return@withTimeoutOrNull false
                    is Step.Wait -> delay(next.ms)
                }
            }
            false
        } ?: false
    }

    /** Tell the setup page whether we are waiting for the user to tap the system confirmation themselves; the callback changes UI state, so call it on the main thread. */
    suspend fun report(onConfirmation: (Boolean) -> Unit, waiting: Boolean) =
        withContext(Dispatchers.Main.immediate) { onConfirmation(waiting) }

    /** Click by node. */
    fun click(node: AccessibilityNodeInfo): Boolean =
        runCatching { node.injectClick(Display.DEFAULT_DISPLAY) }.getOrDefault(false)

    /**
     * Tap by coordinates the part of [node] visible in the window (some settings pages expose text but no ACTION_CLICK on the row).
     * Re-check before tapping: still the same window, still a settings page, not covered by a dialog, and the node still exists and is usable; otherwise do not tap.
     */
    suspend fun tap(node: AccessibilityNodeInfo): Boolean {
        val bounds = runCatching {
            val frame = look() ?: return false
            if (frame.windowId != node.windowId || frame.page == null || !node.refresh() || !node.isVisibleToUser || !node.isEnabled) return false
            val rootBounds = Rect().also(frame.root::getBoundsInScreen)
            Rect().also(node::getBoundsInScreen).takeIf { it.intersect(rootBounds) && it.width() >= 2 && it.height() >= 2 }
        }.getOrNull() ?: return false
        return service.taps(Display.DEFAULT_DISPLAY, bounds.exactCenterX(), bounds.exactCenterY(), count = 1, holdMs = 50, gapMs = 0)
    }

    sealed interface Step {
        data object Done : Step
        data object GiveUp : Step
        class Wait(val ms: Long) : Step
    }

    companion object {
        private const val MAX_NODES = 400

        /** Packages in the foreground when the system shows a confirmation dialog (allow debugging, WLAN prompt). */
        val systemPromptPackages = setOf("android", SystemPackages.SYSTEM_UI)

        fun of(service: ScreenAccessibility, pm: PackageManager = service.packageManager): SettingsPageDriver? =
            settingsPackage(pm)?.let { SettingsPageDriver(service, pm, it) }

        /** The system's own Settings app; only system apps count, so another app handling the settings intent is not mistaken for Settings. */
        fun settingsPackage(pm: PackageManager): String? =
            systemPackageFor(pm, Intent(Settings.ACTION_SETTINGS), PackageManager.MATCH_DEFAULT_ONLY)

        /** Which system app handles [intent]; null when no system app handles it. */
        fun systemPackageFor(pm: PackageManager, intent: Intent, flags: Int = 0): String? = runCatching {
            pm.resolveActivity(intent, PackageManager.MATCH_SYSTEM_ONLY or flags)?.activityInfo?.packageName
        }.getOrNull()
    }
}

/** Buttons and title of confirmation dialogs, and the lock-screen password page: stop when they appear and wait for the user to finish tapping and typing. */
private val modalIds = setOf("alertTitle", "button1", "button2", "password_entry", "pinEntry", "lockPattern", "lockPatternView", "lock_password")

/** The foreground window seen in one round: [nodes] are the visible nodes in the Settings app, empty when the foreground is not Settings. */
internal class SettingsFrame(
    private val settings: String,
    val packageName: String,
    val windowId: Int,
    val title: String?,
    val root: AccessibilityNodeInfo,
    val nodes: List<AccessibilityNodeInfo>,
) {
    val isSystemPrompt: Boolean get() = packageName in SettingsPageDriver.systemPromptPackages

    /** The settings page and confirmation dialog are in the same window (some vendors do this), or this is the lock-screen password page. */
    val modal: Boolean = nodes.any { it.isPassword || it.viewIdResourceName?.substringAfterLast('/') in modalIds }

    /** The settings page that can be searched and tapped; null when the foreground is not Settings, nothing was read, or a confirmation dialog covers it. */
    val page: SettingsPage? = if (nodes.isEmpty() || modal) null else SettingsPage(settings, title, nodes)
}

/** One operable page in Settings. */
internal class SettingsPage(val pkg: String, val title: String?, val nodes: List<AccessibilityNodeInfo>) {
    /** Whether this page is one of [labels]: the window title matches, or the page has a non-clickable text with the same name (a header). */
    fun matchesHeading(labels: Set<String>): Boolean = runCatching {
        title.isLabel(labels) || nodes.any { node ->
            node.hasLabel(labels) && node.selfAndAncestors(3).none { it.isClickable || it.isCheckable }
        }
    }.getOrDefault(false)

    /**
     * The row whose text is one of [labels] or whose resource name is in [ids]: take the first clickable one within three levels up; if two rows match on a page, reject it.
     * [isToggle] says which nodes count as toggles (toggles are not treated as rows); when [bareLabel] is true, if the row offers no click action, fall back to the text itself and let the caller tap by coordinates.
     */
    fun findRow(
        labels: Set<String>,
        ids: Set<String>,
        isToggle: (AccessibilityNodeInfo) -> Boolean = { it.isCheckable },
        bareLabel: Boolean = false,
    ): AccessibilityNodeInfo? = runCatching {
        nodes.asSequence()
            .filter { it.isEnabled && !isToggle(it) && (it.hasLabel(labels) || it.viewIdResourceName in ids) }
            .mapNotNull { node ->
                node.selfAndAncestors(3).firstOrNull { it.clickableIn(pkg) && !isToggle(it) }
                    ?: node.takeIf { bareLabel && it.className == "android.widget.TextView" && it.hasLabel(labels) }
            }
            .distinct().take(2).toList().singleOrNull()
    }.getOrNull()

    /** The only text on the page that reads [labels]. */
    fun findLabel(labels: Set<String>): AccessibilityNodeInfo? =
        nodes.singleOrNull { it.className == "android.widget.TextView" && it.isEnabled && it.hasLabel(labels) }

    /** Scroll the list down one screen: true if scrolled, false if the list refuses to scroll, null if this page has no list that can scroll down. */
    fun scrollForward(): Boolean? = runCatching {
        nodes.firstOrNull { node ->
            node.isEnabled && node.isScrollable && node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }
        }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
    }.getOrNull()
}

internal fun AccessibilityNodeInfo.clickableIn(pkg: String): Boolean =
    packageName?.toString() == pkg && isVisibleToUser && isEnabled && isClickable

/** The node's text or content description is one of [labels] (trimmed, case-insensitive). */
internal fun AccessibilityNodeInfo.hasLabel(labels: Set<String>): Boolean = text.isLabel(labels) || contentDescription.isLabel(labels)

internal fun CharSequence?.isLabel(labels: Set<String>): Boolean = this != null && labels.any { it.equals(trim().toString(), ignoreCase = true) }
