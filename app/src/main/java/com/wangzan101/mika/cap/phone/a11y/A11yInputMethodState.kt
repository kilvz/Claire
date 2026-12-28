package com.wangzan101.mika.cap.phone.a11y

import android.text.InputType
import com.wangzan101.mika.core.screen.uistate.UiElement

/** Nodes are compared by AccessibilityNodeInfo node identity. Two virtual nodes in the same window may share class and position and both lack a resource ID. */
internal data class A11yInputEditorKey(
    val displayId: Int,
    val windowId: Int,
    val packageName: String,
    val node: Any,
    val uniqueId: String? = null,
    val resourceId: String? = null,
    val className: String? = null,
    val secret: Boolean = false,
)

/** Snapshot of the currently focused window per screen, used for unambiguous ownership resolution under independent multi-screen focus. */
internal data class FocusedWindowSnapshot(
    val displayId: Int,
    val windowDisplayId: Int,
    val windowId: Int,
    val isApplication: Boolean,
    val rootPackageName: String?,
    val editor: A11yInputEditorKey?,
)

/**
 * On Android 14+, when a virtual screen has OWN_FOCUS | STEAL_TOP_FOCUS_DISABLED, the main screen and the virtual screen can both have a focused window.
 * Here we resolve the unique focused app window of [targetPackage] independently per screen:
 * - If any screen's metadata is inconsistent (display ID mismatch), or an unreadable focused app window exists (unknown package, possibly the same app), always fail-closed;
 * - If the same package has focused windows on multiple screens at once (even if one screen's focused node is unreadable), or multiple related focused windows exist on one screen, always fail-closed;
 * - Return the key only when exactly one screen on the whole device has a unique focused app window belonging to [targetPackage] and its focused editor identity matches.
 */
internal fun resolveUniqueFocusedEditor(
    targetPackage: String,
    focusedWindows: List<FocusedWindowSnapshot>,
): A11yInputEditorKey? {
    if (targetPackage.isBlank()) return null
    if (focusedWindows.any { it.displayId < 0 || it.windowDisplayId != it.displayId }) return null
    var matched: FocusedWindowSnapshot? = null
    for ((_, onDisplay) in focusedWindows.groupBy { it.displayId }) {
        if (onDisplay.size > 1) {
            if (onDisplay.any { it.rootPackageName == targetPackage || (it.isApplication && it.rootPackageName.isNullOrBlank()) }) {
                return null
            }
            continue
        }
        val window = onDisplay.single()
        if (!window.isApplication) {
            if (window.rootPackageName == targetPackage) return null
            continue
        }
        val pkg = window.rootPackageName
        if (pkg.isNullOrBlank()) return null
        if (pkg != targetPackage) continue
        if (matched != null) return null
        matched = window
    }
    val window = matched ?: return null
    val owner = window.editor ?: return null
    if (owner.displayId != window.displayId || owner.windowId != window.windowId || owner.packageName != targetPackage) {
        return null
    }
    return owner
}

/** Node limit for scanning a window's FOCUS_INPUT container for the unique focused editable descendant. */
internal const val MAX_FOCUS_SCAN_NODES = 4_096

/**
 * Resolve the unique focused editor node starting from the window's FOCUS_INPUT root:
 * - If the root itself is focused and editable, verify visible/enabled/window ownership and return it directly (no subtree scan);
 * - Otherwise (e.g. WebView / Chromium outer container FrameLayout / WebView or a custom-drawn editor container), breadth-first scan the subtree
 *   looking for a focused and editable descendant node:
 *   - If multiple matches appear or traversal exceeds [maxNodes] so uniqueness cannot be proven, always fail-closed and return null;
 *   - With exactly one match, return that descendant only if it is visible, enabled and belongs to the target window (no fallback to the container);
 *   - With no matching descendant, return the root only if the root itself is focused, visible, enabled and belongs to the target window (custom-drawn editor).
 */
internal fun <T : Any> resolveFocusedEditorNode(
    root: T,
    isFocused: (T) -> Boolean,
    isEditable: (T) -> Boolean,
    isVisible: (T) -> Boolean,
    isEnabled: (T) -> Boolean,
    isInWindow: (T) -> Boolean,
    childrenOf: (T) -> List<T>,
    maxNodes: Int = MAX_FOCUS_SCAN_NODES,
): T? {
    if (isFocused(root) && isEditable(root)) {
        return root.takeIf { isVisible(it) && isEnabled(it) && isInWindow(it) }
    }
    val visited = HashSet<T>().apply { add(root) }
    val queue = ArrayDeque<T>().apply { addAll(childrenOf(root)) }
    var candidate: T? = null
    while (queue.isNotEmpty()) {
        val node = queue.removeFirst()
        if (!visited.add(node)) continue
        if (visited.size > maxNodes) return null
        if (isFocused(node) && isEditable(node)) {
            if (candidate != null) return null
            candidate = node
        }
        for (child in childrenOf(node)) {
            if (child !in visited) queue.add(child)
        }
    }
    if (candidate != null) {
        return candidate.takeIf { isVisible(it) && isEnabled(it) && isInWindow(it) }
    }
    return root.takeIf { isFocused(it) && isVisible(it) && isEnabled(it) && isInWindow(it) }
}

/** At the onStartInput entry, block empty packages, denylisted apps and our own sensitive pages early to avoid cross-package queries on the main thread. */
internal fun shouldBlockInputPackage(
    pkg: String?,
    ownPackage: String?,
    sensitiveUi: Boolean,
    denied: Boolean,
): Boolean {
    if (pkg.isNullOrBlank()) return true
    if (sensitiveUi && pkg == ownPackage) return true
    return denied
}

/**
 * Merge the live text read back after commit into the snapshot element:
 * - Non-empty text overrides possibly frozen old text and clears the hint flag;
 * - After clearing (empty string), if the node already shows the hint keep the hint semantics; if the node is frozen on old text but has a placeholder, restore the hint semantics.
 */
internal fun applyCommitReadback(field: UiElement, actual: String): UiElement {
    if (actual.isNotEmpty()) return field.copy(name = actual, hint = false)
    if (field.hint) return field
    val placeholder = field.placeholder?.takeIf { it.isNotEmpty() }
    return if (placeholder != null) field.copy(name = placeholder, hint = true) else field.copy(name = "", hint = false)
}

/** VISIBLE_PASSWORD shown in plaintext doesn't count: many ordinary input fields just use it to turn off suggestions, and the text is already displayed on screen. */
internal fun passwordInput(type: Int): Boolean {
    val variation = type and InputType.TYPE_MASK_VARIATION
    return when (type and InputType.TYPE_MASK_CLASS) {
        InputType.TYPE_CLASS_TEXT -> variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        InputType.TYPE_CLASS_NUMBER -> variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        else -> false
    }
}

/** The limit is one character more than the longest body of phone_type_text. Truncation, non-zero positive offset and out-of-range selection cannot be used for whole-field replacement or verification. */
internal const val SURROUNDING_LIMIT = 10_001

/** Unknown offset value the framework returns by default when BaseInputConnection does not override getSurroundingText. */
internal const val UNKNOWN_OFFSET = -1

internal class EditorText(val text: String, val offset: Int, val start: Int, val end: Int) {
    val unknownOffset get() = offset == UNKNOWN_OFFSET

    fun complete() = (offset == 0 || unknownOffset) &&
        text.length < SURROUNDING_LIMIT && start in 0..text.length && end in 0..text.length

    fun allSelected() = minOf(start, end) == 0 && maxOf(start, end) == text.length
}

internal interface EditorConnection {
    fun surrounding(): EditorText?
    fun select(length: Int)
    fun selectAll()
    fun commit(text: String)
}

/** Each start (including restart on the same field) creates a new session. Slow queries don't hold the state lock, so finish / disconnect can invalidate the old session immediately. */
internal class A11yInputMethodState {
    internal class Session(
        val packageName: String,
        val fieldId: Int,
        val connection: EditorConnection,
        initialOwner: A11yInputEditorKey?,
        initialSecret: Boolean,
    ) {
        @Volatile var owner: A11yInputEditorKey? = initialOwner
            internal set
        @Volatile var secret: Boolean = initialSecret
            internal set
        @Volatile var pendingReadback = false
    }

    @Volatile private var current: Session? = null

    @Synchronized
    fun start(
        pkg: String?,
        inputType: Int,
        observed: A11yInputEditorKey?,
        connection: EditorConnection?,
        fieldId: Int = 0,
    ) {
        current = if (observed == null || observed.displayId < 0 || observed.windowId < 0 ||
            pkg.isNullOrBlank() || observed.packageName != pkg || inputType == InputType.TYPE_NULL || connection == null
        ) null else Session(pkg, fieldId, connection, observed, observed.secret || passwordInput(inputType))
    }

    /**
     * IMMS onStartInput may come before AMS refreshes windowsOnAllDisplays (especially the first tap across screens).
     * Keep the valid connection and attributes first, then verify the sole focus owner and fieldId in real time before actual use and bind once;
     * password field attributes take effect from onStartInput, and are equally protected by protects() while delayed binding is pending.
     */
    @Synchronized
    fun startPending(
        pkg: String?,
        inputType: Int,
        connection: EditorConnection?,
        fieldId: Int = 0,
    ) {
        current = if (pkg.isNullOrBlank() || inputType == InputType.TYPE_NULL || connection == null) {
            null
        } else {
            Session(pkg, fieldId, connection, initialOwner = null, initialSecret = passwordInput(inputType))
        }
    }

    @Synchronized
    fun finish() {
        current = null
    }

    fun protects(node: Any, packageName: String? = null): Boolean {
        val session = current ?: return false
        if (!session.secret) return false
        val owner = session.owner
        if (owner != null) return owner.node == node
        return packageName.isNullOrBlank() || packageName == session.packageName
    }

    internal fun activeOwner(): A11yInputEditorKey? = current?.owner

    internal fun hasPendingFor(pkg: String): Boolean {
        val session = current ?: return false
        return session.owner == null && session.packageName == pkg
    }

    internal val hasPendingReadback: Boolean get() = current?.pendingReadback == true

    @Synchronized
    fun focusChanged(
        displayId: Int,
        windowId: Int,
        node: Any?,
        packageName: String? = null,
        containerKeepingOwner: Boolean = false,
    ) {
        val session = current ?: return
        if (displayId < 0) {
            current = null
            return
        }
        val owner = session.owner
        if (owner == null) {
            // During delayed binding, don't drop a valid connection because of waiting for AMS-refreshed focus events or unrelated package events on other screens; unknown package fails closed.
            if (packageName.isNullOrBlank()) current = null
            return
        }
        if (displayId != owner.displayId) {
            // Focus on the same package or an unknown package on another screen introduces cross-screen ambiguity, so invalidate immediately; focus events from unrelated packages don't affect this screen's independent focus session.
            if (packageName.isNullOrBlank() || packageName == owner.packageName) current = null
            return
        }
        if (windowId != owner.windowId) {
            current = null
            return
        }
        if (node != owner.node && !containerKeepingOwner) current = null
    }

    val active get() = current != null

    fun editor(
        target: A11yInputEditorKey,
        verifyFieldId: (fieldId: Int, owner: A11yInputEditorKey) -> Boolean = { _, _ -> true },
        observe: () -> A11yInputEditorKey?,
    ): Editor? {
        val session = current ?: return null
        val boundOwner = session.owner
        if (boundOwner != null) {
            if (boundOwner != target) return null
            return Editor(session, boundOwner, observe)
        }
        if (target.displayId < 0 || target.windowId < 0 || target.packageName != session.packageName) return null
        val focused = runCatching { observe() }.getOrNull() ?: return null
        if (focused != target) return null
        if (!runCatching { verifyFieldId(session.fieldId, focused) }.getOrDefault(false)) return null
        val owner = synchronized(this) {
            if (current !== session) return@synchronized null
            val existing = session.owner
            if (existing != null) {
                existing.takeIf { it == target }
            } else {
                session.secret = session.secret || focused.secret
                session.owner = focused
                focused
            }
        } ?: return null
        return Editor(session, owner, observe)
    }

    enum class Delivery {
        /** commit has been called and returned normally. */
        Sent,
        /** commit has been entered (or the same already-attempted Editor called again); result is uncertain, no retry or fallback. */
        Uncertain,
        /** commit was not called; aborted due to focus drift, cross-screen or invalidated session; caller must report not sent directly. */
        NotSent,
        /** commit was not called; focus and session still valid; gave up the new channel because original text unavailable or select-all failed; safe to fall back to the old channel. */
        Fallback,
    }

    private sealed interface Surrounding {
        class Ok(val text: EditorText) : Surrounding
        data object Invalid : Surrounding
        data object Unavailable : Surrounding
    }

    /** The connection obtained for one action is fixed at start; even if the same package and same frame start again, never switch to a new connection. */
    inner class Editor(
        private val session: Session,
        private val owner: A11yInputEditorKey,
        private val observe: () -> A11yInputEditorKey?,
    ) {
        val secret get() = session.secret
        private var attempted = false

        private fun valid(): Boolean {
            if (current !== session || session.owner != owner) return false
            val focused = runCatching { observe() }.getOrNull()
            return synchronized(this@A11yInputMethodState) {
                if (current !== session || session.owner != owner) return@synchronized false
                if (focused != owner) current = null
                current === session
            }
        }

        private fun readSurrounding(): Surrounding {
            if (secret) return Surrounding.Unavailable
            if (!valid()) return Surrounding.Invalid
            val result = runCatching { session.connection.surrounding() }.getOrNull()
            if (!valid()) return Surrounding.Invalid
            return if (result != null && result.complete()) Surrounding.Ok(result) else Surrounding.Unavailable
        }

        fun read(): String? = synchronized(session) { (readSurrounding() as? Surrounding.Ok)?.text?.text }

        /** Only supplement the one screen read after commit; do not query what the user is typing on every subsequent screen read. */
        fun readAfterCommit(): String? = synchronized(session) {
            if (!session.pendingReadback) return null
            session.pendingReadback = false
            (readSurrounding() as? Surrounding.Ok)?.text?.text
        }

        /**
         * Strictly distinguish "aborted before sending" from "commit attempted but result unknown":
         * Only after actually entering the commit call can Sent / Uncertain be returned; any earlier focus drift, session invalidation or select-all failure never returns Uncertain.
         */
        fun replace(text: String): Delivery = synchronized(session) {
            if (attempted) return Delivery.Uncertain
            val connection = session.connection
            if (secret) {
                if (!valid()) return Delivery.NotSent
                // Do not query password length or content. Both select-all and commit are sent to the connection captured by this start.
                if (runCatching { connection.selectAll() }.isFailure) {
                    return if (valid()) Delivery.Fallback else Delivery.NotSent
                }
            } else {
                val before = when (val s = readSurrounding()) {
                    is Surrounding.Ok -> s.text
                    Surrounding.Invalid -> return Delivery.NotSent
                    Surrounding.Unavailable -> return Delivery.Fallback
                }
                // When offset == -1, cannot assume absolute start is 0; even if it appears all-selected or the box is empty, must still run selectAll then re-verify text and selection.
                if (before.unknownOffset || !before.allSelected()) {
                    val selectResult = if (before.unknownOffset) {
                        runCatching { connection.selectAll() }
                    } else {
                        runCatching { connection.select(before.text.length) }
                    }
                    if (selectResult.isFailure) {
                        return if (valid()) Delivery.Fallback else Delivery.NotSent
                    }
                    val selected = when (val s = readSurrounding()) {
                        is Surrounding.Ok -> s.text
                        Surrounding.Invalid -> return Delivery.NotSent
                        Surrounding.Unavailable -> return Delivery.Fallback
                    }
                    if (!selected.allSelected() || before.text != selected.text) {
                        return if (valid()) Delivery.Fallback else Delivery.NotSent
                    }
                }
            }
            if (!valid()) return Delivery.NotSent
            synchronized(this@A11yInputMethodState) {
                if (current !== session || session.owner != owner) return Delivery.NotSent
                attempted = true
                try {
                    connection.commit(text)
                    session.pendingReadback = !secret
                    Delivery.Sent
                } catch (_: Exception) {
                    Delivery.Uncertain
                }
            }
        }
    }
}
