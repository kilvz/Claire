package com.wangzan101.mika.cap.phone.a11y

import android.graphics.Rect
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.wangzan101.mika.core.cap.phone.WheelMath
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.screen.uistate.ElementLocator
import com.wangzan101.mika.core.screen.uistate.UiElement
import com.wangzan101.mika.core.screen.uistate.UiStates
import com.wangzan101.mika.core.screen.uistate.UiTreeNode
import com.wangzan101.mika.core.screen.uistate.UiWindowTree
import com.wangzan101.mika.core.screen.uistate.ambiguousFieldReadback
import com.wangzan101.mika.core.screen.uistate.normalize

/**
 * The result of one screen read. [hash] covers the text, type, bounds, checked state,
 * input focus and cursor/selection of every visible node (including those flagged as "not important
 * for accessibility"), and is used to tell whether the UI changed: tapping an input field that only
 * moves focus still counts as a change.
 */
internal class ScreenRead(
    val entries: List<NodeEntry>,
    val hash: Long,
    val texts: List<String>,
    val passwordField: Boolean,
    val hasAppWindow: Boolean,
    val topPackage: String?,
    val windows: List<UiWindowTree> = emptyList(),
    /** Has an application window (regardless of whether the root node can be read). */
    val anyAppWindow: Boolean = hasAppWindow,
)

/** Reads the element list, UI fingerprint and diagnostic texts from the windows of a screen. */
internal object ScreenReader {
    private const val MIN_SIZE = 5
    private const val MAX_DEPTH = 80
    private const val AGGREGATE_MAX = 60
    private val defaultFallback: (AccessibilityNodeInfo) -> String? = { ScreenAccessibility.fallbackTextFor(it) }

    // The input method and accessibility overlays do not belong to the app being operated
    private val SKIPPED_TYPES = setOf(
        AccessibilityWindowInfo.TYPE_INPUT_METHOD,
        AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY,
        AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY,
        AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER,
    )

    /** Windows that belong to UI content, ordered from top to bottom. */
    fun contentWindows(windows: List<AccessibilityWindowInfo>): List<AccessibilityWindowInfo> =
        windows.filter { it.type !in SKIPPED_TYPES }.sortedByDescending { it.layer }

    // The topmost application window may be an overlay whose content cannot be read (popup menus,
    // the character-selection popup of an input field, etc.); skip those
    fun topPackage(windows: List<AccessibilityWindowInfo>): String? =
        contentWindows(windows).filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .firstNotNullOfOrNull { it.root?.packageName?.toString() }

    fun read(
        windows: List<AccessibilityWindowInfo>,
        width: Int,
        height: Int,
        fallback: (AccessibilityNodeInfo) -> String? = defaultFallback,
    ): ScreenRead {
        val content = contentWindows(windows)
        val entries = mutableListOf<NodeEntry>()
        val texts = mutableListOf<String>()
        val seen = HashSet<String>()
        var hash = FNV_OFFSET
        var password = false
        var lastLabel: String? = null
        val rect = Rect()

        fun visit(n: AccessibilityNodeInfo, depth: Int, inList: Boolean): List<UiTreeNode> {
            if (depth > MAX_DEPTH) return emptyList()
            val visible = n.isVisibleToUser
            val editable = visible && canSetText(n)
            val secret = visible && n.secretEditor
            var ref: String? = null
            var fallbackText: String? = null
            var clippedBounds = listOf(0, 0, 0, 0)
            var onScreen = false
            if (visible) {
                fallbackText = fallbackTextOf(n, fallback, secret)
                n.getBoundsInScreen(rect)
                hash = mixNode(hash, n, rect, fallbackText, secret)
                if (secret) password = true
                val own = ownLabelWith(n, fallbackText, secret)
                clip(rect, width, height)
                // Nodes whose area is 0 after clipping to the screen (entirely off-screen or clipped away) are not on the current screen:
                // their text does not go into texts and the node does not go into the window tree (children are still collected as usual), so the model does not think these texts are on screen
                onScreen = hasArea(rect.left, rect.top, rect.right, rect.bottom)
                if (onScreen) own?.let(texts::add)
                clippedBounds = listOf(normalize(rect.left, width), normalize(rect.top, height),
                    normalize(rect.right, width), normalize(rect.bottom, height))
                val usable = rect.width() >= MIN_SIZE && rect.height() >= MIN_SIZE
                // Long-press-only nodes (a row in a list whose menu only appears on hold) also get an index, otherwise a row with no text of its own gets no index and there is nothing to long-press;
                // it has no name and is not clickable, so the element table keeps it via longClickable (ScreenJson), and it is also marked on the window tree node
                val interactive = n.isClickable || n.isLongClickable || editable || n.isScrollable
                if (usable && (own != null || interactive)) {
                    val label = if (secret) own.orEmpty() else labelOfWith(n, own, fallback)
                    val role = roleOf(n)
                    if (seen.add("$role|$label|${rect.flattenToString()}")) {
                        val id = "@e${entries.size + 1}"
                        ref = id
                        val rid = n.viewIdResourceName
                        val element = UiElement(
                            ref = id, role = role, name = label,
                            centerX = rect.centerX(), centerY = rect.centerY(),
                            bounds = listOf(
                                normalize(rect.left, width), normalize(rect.top, height),
                                normalize(rect.right, width), normalize(rect.bottom, height),
                            ),
                            // Input fields always carry a resource ID: it is needed to recognize the
                            // search box before pressing Enter (the name is often just a suggestion)
                            resourceId = if (label.isEmpty() || editable) readableResourceId(rid) else null,
                            clickable = n.isClickable, editable = editable, scrollable = n.isScrollable,
                            longClickable = n.isLongClickable,
                            hint = own != null && (secret || showingHint(n, fallbackText)),
                            focused = n.isFocused,
                            secret = secret,
                            placeholder = if (editable) n.hintText?.toString()?.trim()?.ifEmpty { null } else null,
                            // Android's search box widget (the input field inside SearchView) is
                            // recognized by class name
                            searchField = editable && n.className?.toString()?.contains("Search", ignoreCase = true) == true,
                            states = uiStates(n),
                        )
                        val locator = ElementLocator(role, label, rid, rect.centerX(), rect.centerY(), lastLabel, element.hint, inList)
                        entries += NodeEntry(element, locator, n)
                        if (label.isNotEmpty()) lastLabel = label
                    }
                }
            }
            val childrenInList = inList || isList(n)
            val children = buildList {
                for (i in 0 until n.childCount) n.getChild(i)?.let { addAll(visit(it, depth + 1, childrenInList)) }
            }
            if (!visible || !onScreen) return children
            return listOf(UiTreeNode(
                role = roleOf(n), bounds = clippedBounds, ref = ref,
                text = if (secret) null else (n.text?.toString()?.takeUnless { it.isBlank() } ?: fallbackText),
                description = if (secret) null else n.contentDescription?.toString()?.takeUnless { it.isBlank() },
                hintText = n.hintText?.toString()?.takeUnless { it.isBlank() },
                resourceId = n.viewIdResourceName,
                clickable = n.isClickable, editable = editable, scrollable = n.isScrollable,
                longClickable = n.isLongClickable,
                checkable = n.isCheckable, checked = n.isChecked, selected = n.isSelected,
                enabled = n.isEnabled, focused = n.isFocused, secret = secret,
                wheel = isWheel(n),
                children = children,
            ))
        }

        val trees = content.map { w ->
            val root = w.root
            UiWindowTree(
                id = w.id,
                type = when (w.type) {
                    AccessibilityWindowInfo.TYPE_APPLICATION -> "application"
                    AccessibilityWindowInfo.TYPE_SYSTEM -> "system"
                    else -> "other"
                },
                layer = w.layer, title = w.title?.toString(), packageName = root?.packageName?.toString(),
                active = w.isActive, focused = w.isFocused,
                nodes = root?.let { visit(it, 0, false) }.orEmpty(),
            )
        }
        return ScreenRead(
            entries = entries,
            hash = hash,
            texts = texts,
            passwordField = password,
            hasAppWindow = content.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root != null },
            anyAppWindow = content.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION },
            topPackage = topPackage(windows),
            windows = trees,
        )
    }

    /** The current characteristics of a single node (without context); null when the node is invisible or too small. */
    fun locatorOf(n: AccessibilityNodeInfo, width: Int, height: Int): ElementLocator? {
        if (!n.isVisibleToUser) return null
        val rect = Rect().also { n.getBoundsInScreen(it) }
        clip(rect, width, height)
        if (rect.width() < MIN_SIZE || rect.height() < MIN_SIZE) return null
        val secret = n.secretEditor
        val fallbackText = fallbackTextOf(n, defaultFallback, secret)
        val own = ownLabelWith(n, fallbackText, secret)
        return ElementLocator(
            roleOf(n), if (secret) own.orEmpty() else labelOf(n, own), n.viewIdResourceName, rect.centerX(), rect.centerY(), null,
            hint = own != null && (secret || showingHint(n, fallbackText)), inList = inList(n),
        )
    }

    /**
     * Looks like a wheel picker: the stock numeric wheel widget, or a scrollable container holding a few
     * short values evenly spaced vertically around the center (rules in [WheelMath.looksLikeWheel]; a miss
     * is preferred over a false match). If any single item's label cannot be read, it does not count.
     */
    fun isWheel(n: AccessibilityNodeInfo): Boolean {
        if (n.className?.toString()?.endsWith("NumberPicker") == true) return true
        if (!n.isScrollable || n.childCount !in 3..12) return false
        val box = Rect().also(n::getBoundsInScreen)
        val r = Rect()
        val items = mutableListOf<WheelMath.Item>()
        for (i in 0 until n.childCount) {
            val c = n.getChild(i) ?: continue
            if (!c.isVisibleToUser) continue
            val label = ownLabel(c) ?: c.takeIf { it.childCount == 1 }?.getChild(0)?.let(::ownLabel) ?: return false
            c.getBoundsInScreen(r)
            items += WheelMath.Item(label, r.centerX(), r.centerY())
        }
        return WheelMath.looksLikeWheel(items.sortedBy { it.centerY }, box.left, box.right)
    }

    /** List-like container: child items are recycled, so the same position may hold a different entry. */
    private fun isList(n: AccessibilityNodeInfo): Boolean {
        if (n.collectionInfo != null) return true
        val cls = n.className?.toString() ?: return false
        return cls.endsWith("RecyclerView") || cls.endsWith("ListView") || cls.endsWith("GridView")
    }

    private fun inList(n: AccessibilityNodeInfo): Boolean = n.ancestors(MAX_DEPTH).any(::isList)

    /** A clipped rect counts as on the current screen only if it still has area (width and height both > 0); the element table additionally requires [MIN_SIZE], which is unaffected here. */
    internal fun hasArea(left: Int, top: Int, right: Int, bottom: Int): Boolean = right > left && bottom > top

    private fun clip(rect: Rect, width: Int, height: Int) {
        if (!rect.intersect(0, 0, width, height)) rect.setEmpty()
    }

    private fun roleOf(n: AccessibilityNodeInfo) = n.className?.toString()?.substringAfterLast('.')?.ifEmpty { null } ?: "View"

    fun labelOf(n: AccessibilityNodeInfo, own: String? = ownLabel(n)) = labelOfWith(n, own, defaultFallback)

    private fun labelOfWith(
        n: AccessibilityNodeInfo,
        own: String?,
        fallback: (AccessibilityNodeInfo) -> String?,
    ) = own ?: if (n.isClickable) descendantLabel(n, fallback) else ""

    /** Computes the UI fingerprint only, without building the element table (used to compare before and after an action). */
    fun hash(
        windows: List<AccessibilityWindowInfo>,
        fallback: (AccessibilityNodeInfo) -> String? = defaultFallback,
    ): Long {
        var hash = FNV_OFFSET
        val rect = Rect()
        fun visit(n: AccessibilityNodeInfo, depth: Int) {
            if (depth > MAX_DEPTH) return
            if (n.isVisibleToUser) {
                val secret = n.secretEditor
                val fallbackText = fallbackTextOf(n, fallback, secret)
                n.getBoundsInScreen(rect)
                hash = mixNode(hash, n, rect, fallbackText, secret)
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1) }
        }
        for (w in contentWindows(windows)) w.root?.let { visit(it, 0) }
        return hash
    }

    /** Widget states used to judge the effect of an action (the same set that [hash] looks at). */
    private fun uiStates(n: AccessibilityNodeInfo): Set<String> = buildSet {
        if (n.isChecked) add(UiStates.CHECKED)
        if (n.isSelected) add(UiStates.SELECTED)
        if (!n.isEnabled) add(UiStates.DISABLED)
    }

    /**
     * Mixes one visible node into the screen fingerprint: class name, text, description, on-screen position ([rect], just read by the caller) and control state.
     * Position and state are mixed in as numbers, not spliced through strings; the fingerprint is only compared before and after within the same process, so changing the algorithm does not affect anything else.
     */
    // isChecked was replaced by the tri-state checked in API 36; minSdk 29 still needs it
    @Suppress("DEPRECATION")
    private fun mixNode(
        h0: Long,
        n: AccessibilityNodeInfo,
        rect: Rect,
        fallbackText: String? = null,
        secret: Boolean = n.secretEditor,
    ): Long {
        var h = mix(h0, n.className)
        if (!secret) {
            h = mix(h, fallbackText ?: n.text)
            h = mix(h, n.contentDescription)
        }
        h = mixInt(h, rect.left)
        h = mixInt(h, rect.top)
        h = mixInt(h, rect.right)
        h = mixInt(h, rect.bottom)
        h = mixBool(h, n.isChecked)
        h = mixBool(h, n.isSelected)
        h = mixBool(h, n.isEnabled)
        h = mixBool(h, n.isFocused)
        h = mixInt(h, n.textSelectionStart)
        return mixInt(h, n.textSelectionEnd)
    }

    /** Only when the node is not a password, is not explicitly in hint-text state, and both its own `text` and `contentDescription` are empty, query the event fallback text. */
    internal fun resolveFallbackText(
        text: CharSequence?,
        description: CharSequence?,
        isPassword: Boolean,
        isShowingHintText: Boolean = false,
        fallback: () -> String?,
    ): String? {
        if (isPassword || isShowingHintText) return null
        if (!text.isNullOrBlank() || !description.isNullOrBlank()) return null
        return fallback()?.trim()?.ifEmpty { null }
    }

    internal fun ownLabelFrom(
        text: CharSequence?,
        description: CharSequence?,
        hintText: CharSequence?,
        fallbackText: String?,
    ): String? {
        val own = text?.toString()?.trim()
        if (!own.isNullOrEmpty()) return own
        val desc = description?.toString()?.trim()
        if (!desc.isNullOrEmpty()) return desc
        val fallback = fallbackText?.trim()
        if (!fallback.isNullOrEmpty()) return fallback
        return hintText?.toString()?.trim()?.ifEmpty { null }
    }

    internal fun isShowingHint(
        showingHintFlag: Boolean,
        text: CharSequence?,
        description: CharSequence?,
        hintText: CharSequence?,
        fallbackText: String? = null,
    ): Boolean {
        if (showingHintFlag) return true
        val hint = hintText?.toString()?.trim()
        if (hint.isNullOrEmpty()) return false
        val effective = text?.toString()?.trim()?.ifEmpty { null } ?: fallbackText?.trim()?.ifEmpty { null }
        return if (effective == null) description.isNullOrBlank() else effective == hint
    }

    private fun fallbackTextOf(
        n: AccessibilityNodeInfo,
        fallback: (AccessibilityNodeInfo) -> String?,
        secret: Boolean = n.secretEditor,
    ): String? = resolveFallbackText(n.text, n.contentDescription, secret, n.isShowingHintText) { fallback(n) }

    /** The node's own name: text (hint text counts too, input fields use it to state their purpose), else the content description; if both are empty, query event text as fallback. */
    fun ownLabel(n: AccessibilityNodeInfo): String? {
        val secret = n.secretEditor
        return ownLabelWith(n, fallbackTextOf(n, defaultFallback, secret), secret)
    }

    private fun ownLabelWith(
        n: AccessibilityNodeInfo,
        fallbackText: String?,
        secret: Boolean = n.secretEditor,
    ): String? =
        if (secret) n.hintText?.toString()?.trim()?.ifEmpty { null }
        else ownLabelFrom(n.text, n.contentDescription, n.hintText, fallbackText)

    /**
     * The node is displaying its hint text: the system flagged showingHintText, or there is no actual
     * text and the name comes from the hint, or the reported text is the hint itself (some input fields
     * do not set that flag).
     */
    private fun showingHint(n: AccessibilityNodeInfo, fallbackText: String? = null): Boolean =
        isShowingHint(n.isShowingHintText, n.text, n.contentDescription, n.hintText, fallbackText)

    /** The hint text the input field is currently showing; null when no hint is being shown. */
    fun placeholderOf(n: AccessibilityNodeInfo): String? {
        val fallbackText = fallbackTextOf(n, defaultFallback)
        return if (showingHint(n, fallbackText)) n.text?.toString()?.trim()?.ifEmpty { null } ?: n.hintText?.toString()?.trim() else null
    }

    /** Some accessibility providers expose the action without setting the editable flag. */
    fun canSetText(n: AccessibilityNodeInfo): Boolean =
        n.isEditable || n.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }

    /**
     * The actual text visible to the user inside the input field; an empty string when the hint text is
     * being displayed, and null when a password field cannot be read.
     * [placeholder] is the hint seen before typing: some input fields stop flagging "showing hint" after
     * text is entered yet still report it as the text, which also counts as empty.
     * But when the [typing] target itself equals the hint, the same text without the "showing hint" flag
     * is treated as already entered.
     * When the readback reads as "hint + whitespace + target text", the label and the user's body text
     * cannot be told apart; return null, and neither strip the prefix nor trigger a rewrite.
     */
    fun fieldText(n: AccessibilityNodeInfo, placeholder: String? = null, typing: String? = null): String? {
        if (n.secretEditor) return null
        if (n.isShowingHintText) return ""
        val raw = n.text?.toString()
        val fallbackText = if (raw.isNullOrBlank()) fallbackTextOf(n, defaultFallback, secret = false) else null
        val text = fallbackText ?: raw ?: return ""
        val shown = text.trim()
        if (typing != null && shown == typing.trim()) return text
        if (showingHint(n, fallbackText) || (placeholder != null && shown == placeholder)) return ""
        if (ambiguousFieldReadback(shown, placeholder, typing)) return null
        return text
    }

    /** A clickable container without a name uses its child nodes' text as its name. */
    private fun descendantLabel(
        n: AccessibilityNodeInfo,
        fallback: (AccessibilityNodeInfo) -> String? = defaultFallback,
    ): String {
        val parts = mutableListOf<String>()
        fun walk(c: AccessibilityNodeInfo, depth: Int) {
            if (depth > 6 || parts.joinToString(" ").length > AGGREGATE_MAX) return
            for (i in 0 until c.childCount) {
                val child = c.getChild(i) ?: continue
                if (!child.isVisibleToUser) continue
                val childSecret = child.secretEditor
                ownLabelWith(child, fallbackTextOf(child, fallback, childSecret), childSecret)?.let { if (it !in parts) parts += it }
                // Interactive descendants become their own element (with their own name), so don't recurse: otherwise the outer clickable container would grab their whole text again,
                // and the same row turns into three same-named elements: FrameLayout/ViewGroup/TextView
                if (!child.isClickable && !child.isLongClickable && !child.isEditable && !child.isScrollable) {
                    walk(child, depth + 1)
                }
            }
        }
        walk(n, 0)
        val joined = parts.joinToString(" ")
        return if (joined.length > AGGREGATE_MAX) joined.takeWhole(AGGREGATE_MAX) + "…" else joined
    }

    // Checked for every node, so compile the regex once
    private val ID_WORD = Regex("^[A-Za-z0-9_]{4,}$")
    private val ID_LETTERS = Regex("[A-Za-z]{3}")

    /** `com.x:id/cart_icon` → `cart_icon`; obfuscated short names reveal no purpose, so return null. */
    private fun readableResourceId(id: String?): String? {
        val short = id?.substringAfterLast('/') ?: return null
        return short.takeIf { ID_WORD.matches(it) && ID_LETTERS.containsMatchIn(it) }
    }

    private const val FNV_OFFSET = -0x340d631b7bdddcdbL
    private const val FNV_PRIME = 0x100000001b3L

    // Mix a separator value after each segment so adjacent segments shifting position do not hash the same
    private fun end(h: Long) = (h xor 0x1f) * FNV_PRIME

    /** Mix in text character by character; null and the empty string are kept distinct. */
    private fun mix(h0: Long, s: CharSequence?): Long {
        if (s == null) return end(h0 * FNV_PRIME) // Same as mixing in one 0 character
        var h = h0
        for (i in 0 until s.length) h = (h xor s[i].code.toLong()) * FNV_PRIME
        return end(h)
    }

    /** Mix in an integer as 4 bytes. */
    private fun mixInt(h0: Long, v: Int): Long {
        var h = h0
        for (shift in 0 until 32 step 8) h = (h xor ((v ushr shift) and 0xff).toLong()) * FNV_PRIME
        return end(h)
    }

    private fun mixBool(h: Long, b: Boolean) = end((h xor if (b) 1L else 2L) * FNV_PRIME)
}
