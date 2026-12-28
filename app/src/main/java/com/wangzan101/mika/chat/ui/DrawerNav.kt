package com.wangzan101.mika.chat.ui

import android.content.Context
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.wangzan101.mika.R
import com.wangzan101.mika.ui.components.DirectionalIcon
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlin.math.roundToInt

/** One feature in the drawer: the [key] used for storing order, icon, name, test tag and what tapping does. */
internal data class DrawerEntry(val key: String, val icon: ImageVector, val label: String, val tag: String, val onClick: () -> Unit)

/** The divider in the order (the "More" row): features above it show in the drawer, those below are tucked into "More". */
internal const val NAV_DIVIDER = "|"

/**
 * On first open: put "let AI use Claire", message channels and browser first (finding Claire outside the phone, the two things most different about Claire, and the most-used tool),
 * followed by saved tasks and scheduled tasks; files and the rest are tucked into "More".
 */
internal val DefaultNavOrder = listOf("connect", "channels", "browser", "saved", "plans", NAV_DIVIDER, "files", "mini", "calls", "teach")

/** These first few in the drawer were added later: people who saved an order before get them moved to the top the first time, then they drag freely as usual. */
private val RaisedNav = listOf("connect", "channels", "browser")

/**
 * Align the saved order with the features that exist now: unknown ones are dropped; newly added features go at the end, i.e. tucked into "More".
 * If the saved order has no "let AI use Claire" yet (it wasn't in the drawer then), move [RaisedNav] to the top; once dragged and saved it includes them and won't move again.
 */
internal fun normalizeNavOrder(saved: List<String>?, keys: List<String>): List<String> {
    val base = saved?.takeIf { NAV_DIVIDER in it }?.let { s -> if ("connect" in s) s else RaisedNav + (s - RaisedNav.toSet()) } ?: DefaultNavOrder
    val kept = base.filter { it == NAV_DIVIDER || it in keys }.distinct()
    return kept + keys.filter { it !in kept }
}

/** Move [key] to position [to]; crossing the divider means putting it into or taking it out of the drawer. */
internal fun moveNav(order: List<String>, key: String, to: Int): List<String> {
    val rest = order - key
    return rest.toMutableList().apply { add(to.coerceIn(0, rest.size), key) }
}

/** Put into the drawer: move to just above the divider (the last one in the drawer). */
internal fun pinNav(order: List<String>, key: String): List<String> = moveNav(order, key, (order - key).indexOf(NAV_DIVIDER))

/** Remove from the drawer: move to just below the divider (the first one in "More"). */
internal fun unpinNav(order: List<String>, key: String): List<String> = moveNav(order, key, (order - key).indexOf(NAV_DIVIDER) + 1)

/** The drawer feature order and whether "More" is expanded, stored locally. */
internal object DrawerNavPrefs {
    private const val PREFS = "drawer_nav"
    private const val ORDER = "order"
    private const val OPEN = "open"
    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    fun order(context: Context): List<String>? = prefs(context).getString(ORDER, null)?.split(',')
    fun setOrder(context: Context, order: List<String>) = prefs(context).edit().putString(ORDER, order.joinToString(",")).apply()
    fun open(context: Context): Boolean = prefs(context).getBoolean(OPEN, false)
    fun setOpen(context: Context, open: Boolean) = prefs(context).edit().putBoolean(OPEN, open).apply()
}

private val NavRowHeight = DrawerNavRowHeight
private val NavRowShape = RoundedCornerShape(24.dp)
private val NavBlockShape = RoundedCornerShape(16.dp)
private const val TAP = 1
private const val CANCEL = 2
private const val LONG = 3

/**
 * The drawer feature list: one feature per row, the "More" row is the divider, those above show in the drawer, those below are collapsed, tapping it expands or collapses in place.
 * When expanded, "More" plus the collapsed items sit on a light background, like a pulled-out drawer; the right side of the "More" row says it can be long-pressed to drag.
 * Hold a row for about 0.4s (a buzz) and it lifts, drag to reorder; crossing the divider puts it into or takes it out of the drawer, and while dragging the divider spells out what's above and below.
 * When collapsed, a long press expands first, and it returns to its original state after dropping. In accessibility each row has move up, move down, put into drawer / remove from drawer.
 */
@Composable
internal fun DrawerNavList(entries: List<DrawerEntry>, modifier: Modifier = Modifier) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val haptic = LocalHapticFeedback.current
    val keys = entries.map { it.key }
    var saved by remember { mutableStateOf(DrawerNavPrefs.order(context)) }
    val order = remember(saved, keys) { normalizeNavOrder(saved, keys) }
    var open by remember { mutableStateOf(DrawerNavPrefs.open(context)) }
    var dragKey by remember { mutableStateOf<String?>(null) }
    var dragY by remember { mutableFloatStateOf(0f) }
    var pressed by remember { mutableStateOf<String?>(null) }
    val divider = order.indexOf(NAV_DIVIDER)
    val expanded = open || dragKey != null
    val height by animateDpAsState(NavRowHeight * (if (expanded) order.size else divider + 1), tween(280, easing = FastOutSlowInEasing), label = "nav-height")
    val rowPx = with(LocalDensity.current) { NavRowHeight.toPx() }
    val byKey = entries.associateBy { it.key }
    // The gesture is installed once, so the order and callbacks read inside must be the latest
    val latestOrder by rememberUpdatedState(order)
    val latestEntries by rememberUpdatedState(byKey)
    fun setOrder(o: List<String>) {
        saved = o
        DrawerNavPrefs.setOrder(context, o)
    }
    fun toggleOpen() {
        open = !open
        DrawerNavPrefs.setOpen(context, open)
    }
    val upLabel = stringResource(R.string.drawer_nav_move_up)
    val downLabel = stringResource(R.string.drawer_nav_move_down)
    val pinLabel = stringResource(R.string.drawer_nav_pin)
    val unpinLabel = stringResource(R.string.drawer_nav_unpin)
    Box(
        modifier.fillMaxWidth().height(height).clipToBounds().testTag("drawer-nav")
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val start = (down.position.y / rowPx).toInt()
                    val k = latestOrder.getOrNull(start) ?: return@awaitEachGesture
                    pressed = k
                    // Releasing within 0.4s is a tap; sliding out first (list scroll) doesn't count; holding the full time is a long press
                    val outcome = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        var r = 0
                        while (r == 0) {
                            val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                            r = when {
                                ch == null -> CANCEL
                                ch.changedToUpIgnoreConsumed() -> if (ch.isConsumed) CANCEL else TAP
                                ch.isConsumed || (ch.position - down.position).getDistance() > viewConfiguration.touchSlop -> CANCEL
                                else -> 0
                            }
                        }
                        r
                    } ?: LONG
                    pressed = null
                    when {
                        outcome == TAP && k == NAV_DIVIDER -> toggleOpen()
                        outcome == TAP -> latestEntries[k]?.onClick?.invoke()
                        outcome == LONG && k != NAV_DIVIDER -> {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            dragY = start * rowPx
                            dragKey = k
                            drag(down.id) { ch ->
                                // Read the delta before marking consumed: a consumed delta reads as zero
                                val dy = ch.positionChange().y
                                ch.consume()
                                val o = latestOrder
                                dragY = (dragY + dy).coerceIn(0f, (o.size - 1) * rowPx)
                                val to = (dragY / rowPx).roundToInt().coerceIn(0, o.size - 1)
                                if (o.indexOf(k) != to) setOrder(moveNav(o, k, to))
                            }
                            dragKey = null
                        }
                    }
                }
            },
    ) {
        // Faint background: fills from the divider row to the end, height follows the expand animation; fades out when collapsed
        val blockAlpha by animateFloatAsState(if (expanded) 1f else 0f, tween(220), label = "nav-block")
        if (blockAlpha > 0f) {
            val top = NavRowHeight * divider
            Box(
                Modifier.offset(y = top).fillMaxWidth().height((height - top).coerceAtLeast(NavRowHeight))
                    .padding(horizontal = DrawerRowOuter).graphicsLayer { alpha = blockAlpha }
                    .background(c.fill, NavBlockShape),
            )
        }
        order.forEachIndexed { i, k ->
            key(k) {
                val hidden = !expanded && i > divider
                val lifted = k == dragKey
                val slot by animateDpAsState(NavRowHeight * i, tween(200, easing = FastOutSlowInEasing), label = "nav-slot")
                val lift by animateFloatAsState(if (lifted) 1f else 0f, tween(180), label = "nav-lift")
                val entry = byKey[k]
                val a11y = if (hidden) Modifier.clearAndSetSemantics {} else if (entry == null) {
                    Modifier.semantics(mergeDescendants = true) {
                        role = Role.Button
                        onClick { toggleOpen(); true }
                    }
                } else {
                    Modifier.semantics(mergeDescendants = true) {
                        role = Role.Button
                        onClick { entry.onClick(); true }
                        customActions = buildList {
                            if (i > 0) add(CustomAccessibilityAction(upLabel) { setOrder(moveNav(order, k, i - 1)); true })
                            if (i < order.size - 1) add(CustomAccessibilityAction(downLabel) { setOrder(moveNav(order, k, i + 1)); true })
                            if (i > divider) add(CustomAccessibilityAction(pinLabel) { setOrder(pinNav(order, k)); true })
                            else add(CustomAccessibilityAction(unpinLabel) { setOrder(unpinNav(order, k)); true })
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().height(NavRowHeight)
                        .offset { IntOffset(0, if (lifted) dragY.roundToInt() else slot.roundToPx()) }
                        .zIndex(if (lifted) 1f else 0f)
                        .padding(horizontal = DrawerRowOuter)
                        .graphicsLayer {
                            val s = 1f + 0.035f * lift
                            scaleX = s
                            scaleY = s
                            shadowElevation = 10.dp.toPx() * lift
                            shape = NavRowShape
                            clip = true
                        }
                        .background(
                            when {
                                lifted -> c.bg
                                pressed == k && dragKey == null -> c.fill
                                else -> androidx.compose.ui.graphics.Color.Transparent
                            },
                        )
                        .then(a11y)
                        .then(if (entry != null) Modifier.testTag(entry.tag) else Modifier.testTag("drawer-all-features"))
                        .padding(horizontal = DrawerRowInner),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(DrawerIconGap),
                ) {
                    if (entry != null) {
                        Icon(entry.icon, null, Modifier.size(DrawerIconColumn), tint = c.ink)
                        Text(entry.label, Modifier.weight(1f), style = NavText, color = c.ink, maxLines = 1)
                        if (dragKey != null) Icon(MikaIcons.Grip, null, Modifier.size(20.dp), tint = c.ink3)
                    } else if (dragKey == null) {
                        // Chevron right after the text (same as project groups): expands in place, not "tap in for another page"
                        val turn by animateFloatAsState(if (open) 90f else 0f, tween(250), label = "nav-chevron")
                        Icon(MikaIcons.Apps, null, Modifier.size(DrawerIconColumn), tint = c.ink)
                        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.drawer_all_features), style = NavText, color = c.ink, maxLines = 1)
                            DirectionalIcon(MikaIcons.Chevron, null, Modifier.size(12.dp).rotate(turn), tint = c.ink3)
                        }
                        // Shown on the divider when expanded: dragging past this row puts into / takes out of the sidebar
                        if (open) Text(stringResource(R.string.drawer_nav_drag_hint), style = MikaType.Hint, color = c.ink3, maxLines = 1)
                    } else {
                        // While dragging, the divider spells out what's above and below
                        Text("↑ " + stringResource(R.string.drawer_nav_pinned_hint), style = MikaType.Hint, color = c.ink3, maxLines = 1)
                        Box(Modifier.weight(1f).height(1.dp).background(c.hair))
                        Text(stringResource(R.string.drawer_nav_more_hint) + " ↓", style = MikaType.Hint, color = c.ink3, maxLines = 1)
                    }
                }
            }
        }
    }
}

// Navigation uses the same text size as conversations, distinguished by icons
private val NavText = ConversationTitle
