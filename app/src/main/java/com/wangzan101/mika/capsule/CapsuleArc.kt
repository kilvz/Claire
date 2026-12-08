package com.wangzan101.mika.capsule

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.node.RootForTest
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityManager
import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import com.wangzan101.mika.capsule.region.pressOrHold
import com.wangzan101.mika.capsule.region.RegionCopy
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaMotion
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.animationsOff
import kotlin.math.ceil

// Capsule: the interface of the fan-shaped entrance
/**
 * In the fan-shaped window: when the fan-shaped window is open, it is a circle of entrances. When it is folded, the button retracts the capsule. After folding, there is nothing (the window is explicitly hidden at the same time, see [syncWindowVisibility])。
 */
@Composable
internal fun CapsuleController.ArcOverlay() {
    if (!arcOpen) return
    val frame = arcFrame ?: return
    val view = LocalView.current
    MikaTheme(reduceMotion = animationsOff(context)) {
        ArcContent(
            arcItems, frame, closing = arcClosing, onItem = ::onArcItem, onItemLong = ::onArcItemLong,
            onClose = { closeArc() }, onClosed = ::arcClosed, onShown = { focusFirstArcEntry(view) },
        )
    }
}

/**
 * Sector-shaped appearance (without touching the controller): [items] From top to bottom, the center of the i-th button is at the i-th position of [frame], and the label is on the side of the button close to the screen, separated by 8dp,
 *Cut off when it cannot fit. The status entrance uses the theme color background (green background is used when it is done), and the "ask this screen" solid theme color is the lightest hidden; the buttons have their own background color, which can be seen in both dark and light colors.Clear。
 * Click on an entry (button or its label) and hand it to [onItem]; click on other places in this block (including the block left after the capsule is moved away, see [ArcFrame.cover]) and hand it to [onClose],
 * This time it is caught by the window and is not passed to the following App。
 *Each entry under the reading screen is a button. Read the full text of the label (including the task name of the status entry) in order from top to bottom; there is a "Collapse" operation above each operation。
 * When expanded, the buttons grow out from the center of the capsule ([ArcFrame.from]). After they are in place, adjust [onShown] (the screen reading focus is placed on the first entry, see [focusFirstArcEntry]);
 *When [closing], retract it backwards, and then hand it over to [onClosed]. Click the button at this time.。
 *When reducing dynamic effects, appear directly and close directly.。
 */
@Composable
internal fun ArcContent(
    items: List<ArcItem>, frame: ArcFrame, onItem: (ArcItem) -> Unit, onClose: () -> Unit,
    closing: Boolean = false, onClosed: () -> Unit = {}, onShown: () -> Unit = {},
    onItemLong: ((ArcItem) -> Unit)? = null,
) {
    if (items.isEmpty() || items.size != frame.spots.size) return
    val still = MikaTheme.reduceMotion
    val shown = remember { Animatable(if (still) 1f else 0f) }
    val total = ARC_IN_MS + ARC_STAGGER_MS * (items.size - 1).coerceAtLeast(0)
    val pick by rememberUpdatedState(onItem)
    val longPick by rememberUpdatedState(onItemLong)
    val done by rememberUpdatedState(onClosed)
    val shut by rememberUpdatedState(closing)
    val dismiss by rememberUpdatedState(onClose)
    val ready by rememberUpdatedState(onShown)
    LaunchedEffect(closing) {
        if (!closing) {
            // Receive half of it and unfold it: From the current size, it will continue to grow, and the rest of the way will be proportional.
            runOverlayOpen(still) { shown.animateTo(1f, tween((total * (1f - shown.value)).toInt(), easing = LinearEasing)) }
            // When the frame stops (the floating layer cannot receive the next frame), the walk above cannot be completed: it goes directly to the position without leaving a circle of buttons that cannot be seen but can be clicked.
            shown.snapTo(1f)
            // Draw this frame in place, and the tree on the other side of the screen has caught up, and then move the focus of the screen reading (the invisible button cannot be touched when reading the screen)
            withFrameNanos { }
            ready()
        } else {
            runOverlayClose(still) {
                shown.animateTo(0f, tween((ARC_OUT_MS * shown.value).toInt(), easing = LinearEasing))
                // Draw the completely invisible frame first, then hide the window, leaving no translucent button frame
                withFrameNanos { }
            }
            // Even if the frame stops, the intermediate frame will not be left on the screen.
            shown.snapTo(0f)
            done()
        }
    }
    val tap = { item: ArcItem -> if (!shut) pick(item) }
    val density = LocalDensity.current.density
    // Same button radius as [ArcLayout.spots]
    val half = ceil(ArcLayout.BUTTON_DP * density / 2).toInt()
    val pad = with(LocalDensity.current) { CapsuleShadowRoom.roundToPx() }
    val right = frame.side == DockSide.Right
    val close = CustomAccessibilityAction(CardCopy.COLLAPSE) { dismiss(); true }
    // The positions are calculated according to the screen ([ArcFrame.spots], which side is on the screen): it will not be mirrored in languages ​​from right to left, otherwise the buttons and labels will be swapped in one line.
    // The button leaves the calculated position and the label moves to the side of the screen. The words themselves are arranged from right to left according to the content as usual.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Layout(
            content = {
                items.forEachIndexed { i, item ->
                    val spot = frame.spots[i]
                    ArcEntry(
                        item, labelFirst = right, order = i, close = close, onClick = { tap(item) },
                        onRegion = longPick?.takeIf { item.isAskScreen() }?.let { handler ->
                            { if (!shut) handler(item) }
                        },
                        modifier = Modifier.graphicsLayer {
                            val p = MikaMotion.Decelerate.transform(((shown.value * total - i * ARC_STAGGER_MS) / ARC_IN_MS).coerceIn(0f, 1f))
                            // Move from the center of the capsule to your own position, while zooming in and fading in; zooming is centered on the button
                            translationX = (if (right) spot.x - frame.from.x else frame.from.x - spot.x) * (1f - p)
                            translationY = (frame.from.y - spot.y) * (1f - p)
                            val scale = ARC_FROM_SCALE + (1f - ARC_FROM_SCALE) * p
                            scaleX = scale
                            scaleY = scale
                            alpha = (p * 2f).coerceAtMost(1f)
                            val ox = if (size.width > 0f) half / size.width else 0.5f
                            transformOrigin = TransformOrigin(if (right) 1f - ox else ox, 0.5f)
                        },
                    )
                }
            },
            modifier = Modifier.testTag("capsule-arc")
                .semantics { isTraversalGroup = true }
                .pointerInput(Unit) { detectTapGestures { dismiss() } },
        ) { measurables, _ ->
            // Each entrance (button with label) is arranged from the side of the button close to the screen inward, and the widest is [ArcFrame.reach]
            val rows = measurables.mapIndexed { i, m ->
                val edge = frame.spots[i].x - half
                m.measure(Constraints(maxWidth = (frame.reach - edge).coerceAtLeast(2 * half)))
            }
            // The piece left behind after the capsule got out of the way is also in the window ([ArcFrame.cover])
            val width = maxOf(rows.indices.maxOf { frame.spots[it].x - half + rows[it].width } + pad, frame.cover.x)
            val height = maxOf(rows.indices.maxOf { frame.spots[it].y + rows[it].height / 2 } + pad, frame.cover.y)
            layout(width, height) {
                rows.forEachIndexed { i, r ->
                    val s = frame.spots[i]
                    val edge = s.x - half
                    r.place(if (right) width - edge - r.width else edge, s.y - r.height / 2)
                }
            }
        }
    }
}

/**An entrance: the button and its label together are a button (anywhere you click counts), and the screen reader reads all labels。
 * "Ask this screen" also has a long press: you can press and hold the entire row, and when the point is reached, the frame selection will be opened immediately (same as the camera button). After that, letting go will no longer count as a short press, nor will it be handed over to the outside to close the fan shape.*/
@Composable
private fun ArcEntry(
    item: ArcItem, labelFirst: Boolean, order: Int, close: CustomAccessibilityAction,
    onClick: () -> Unit, onRegion: (() -> Unit)?, modifier: Modifier,
) {
    val text = arcLabel(item)
    val tone = ArcTone.of(item)
    val click = rememberUpdatedState(onClick)
    val longClick = rememberUpdatedState(onRegion)
    val view = LocalView.current
    Row(
        modifier
            .clearAndSetSemantics {
                contentDescription = text
                role = Role.Button
                onClick { click.value(); true }
                if (onRegion != null) onLongClick(label = RegionCopy.action) { longClick.value?.invoke(); true }
                customActions = listOf(close)
                traversalIndex = order.toFloat()
            }
            .then(
                if (onRegion != null) Modifier.pressOrHold(view, onClick = { click.value() }, onLongPress = { longClick.value?.invoke() })
                else Modifier.clickable(remember { MutableInteractionSource() }, indication = null, onClick = { click.value() })
            ),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LABEL_GAP),
    ) {
        if (labelFirst) ArcLabel(text, tone, Modifier.weight(1f, fill = false))
        ArcButton(arcIcon(item), tone)
        if (!labelFirst) ArcLabel(text, tone, Modifier.weight(1f, fill = false))
    }
}

@Composable
private fun ArcButton(icon: ImageVector, tone: ArcTone) {
    val c = MikaTheme.colors
    val (tint, fg) = when (tone) {
        ArcTone.Primary -> c.accent to c.onAccent
        ArcTone.Status -> c.accentSoft to c.accent
        ArcTone.Done -> c.okSoft to c.ok
        ArcTone.Plain -> null to c.ink
        ArcTone.Quiet -> null to c.ink3
    }
    Box(
        Modifier.size(ArcLayout.BUTTON_DP.dp).glass(c, CircleShape, need = false)
            .then(if (tint != null) Modifier.background(tint) else Modifier),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, null, Modifier.size(22.dp), tint = fg) }
}

@Composable
private fun ArcLabel(text: String, tone: ArcTone, modifier: Modifier) {
    val c = MikaTheme.colors
    Text(
        text, modifier.glass(c, MikaShapes.Pill, need = false).padding(horizontal = 10.dp, vertical = 5.dp),
        style = ArcText, color = if (tone == ArcTone.Quiet) c.ink2 else c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
    )
}

/** The background color of the button: "Ask this screen" is the most prominent, the status entrance has the theme color (green when done), the hidden color is the lightest, and the rest is an ordinary glass bottom.*/
private enum class ArcTone {
    Primary, Status, Done, Plain, Quiet;

    companion object {
        fun of(item: ArcItem): ArcTone = when (item) {
            is ArcItem.Status -> if (item.kind == CapsuleKind.Done) Done else Status
            is ArcItem.Result -> of(item.status)
            is ArcItem.Slot -> if (item.slot.entry == LaunchEntry.AskScreen) Primary else Plain
            ArcItem.Hide -> Quiet
        }
    }
}

/** The words next to the entrance (screen readers also read it).*/
internal fun arcLabel(item: ArcItem): String = when (item) {
    is ArcItem.Status -> CapsuleLauncher.statusLabel(item)
    is ArcItem.Result -> CapsuleLauncher.statusLabel(item.status)
    is ArcItem.Slot -> item.label
    ArcItem.Hide -> tr(R.string.capsule_arc_hide)
}

private fun arcIcon(item: ArcItem): ImageVector = when (item) {
    is ArcItem.Status -> when (item.kind) {
        CapsuleKind.Done -> MikaIcons.Check
        CapsuleKind.Failed -> MikaIcons.Exclaim
        CapsuleKind.Cancelled -> MikaIcons.Stop
        CapsuleKind.KeptPage -> MikaIcons.Globe
        CapsuleKind.Notice -> MikaIcons.Bell
        else -> MikaIcons.Spark
    }
    is ArcItem.Result -> arcIcon(item.status)
    is ArcItem.Slot -> launchIcon(item.slot.entry)
    ArcItem.Hide -> MikaIcons.EyeOff
}

/** Fixed the icon of an entrance in four grids (common to sectors and settings pages).*/
internal fun launchIcon(entry: LaunchEntry): ImageVector = when (entry) {
    LaunchEntry.AskScreen -> MikaIcons.Camera
    LaunchEntry.Talk -> MikaIcons.Mic
    LaunchEntry.Type -> MikaIcons.Keyboard
    LaunchEntry.Favorites -> MikaIcons.Star
    LaunchEntry.NewChat -> MikaIcons.New
    LaunchEntry.VoiceCall -> MikaIcons.Handset
    LaunchEntry.Teach -> MikaIcons.Hand
    LaunchEntry.OpenMika -> MikaIcons.External
    LaunchEntry.Saved -> MikaIcons.Bookmark
    LaunchEntry.MiniApp -> MikaIcons.Apps
}

private val ArcText = TextStyle(fontSize = 12.5.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
private val LABEL_GAP = 8.dp
/** How long does it take for each button to grow out, how long does it take to grow one after another, and how long does it start from? How long does it take for the whole circle to shrink back (faster than unfolding).*/
private const val ARC_IN_MS = 260
private const val ARC_OUT_MS = 180
private const val ARC_STAGGER_MS = 26
private const val ARC_FROM_SCALE = 0.3f

/**
 *When the screen reading is on, the fan shape is expanded, and the screen reading focus is placed on the top entry (the first one in the screen reading order), and does not stay in the capsule or the app below.,
 * The user does not need to touch the whole screen to touch the circle of buttons that just appeared; then swipe left and right to enter each entry from top to bottom. If the screen reader is not opened and the entrance cannot be found, do nothing and return false.e。
 * [view] is the Compose view (LocalView) in the sector window)。
 */
internal fun focusFirstArcEntry(view: View): Boolean {
    val a11y = view.context.getSystemService(AccessibilityManager::class.java) ?: return false
    if (!a11y.isEnabled || !a11y.isTouchExplorationEnabled) return false
    val first = firstArcEntry(view) ?: return false
    // Compose gives the virtual node number for screen reading the number of the semantic node.
    return view.accessibilityNodeProvider?.performAction(first.id, AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) == true
}

/** The first entry in the screen reading sequence in the sector (the button, the one with [traversalIndex] is 0); it is null when it is not the Compose view and has not been arranged yet.*/
internal fun firstArcEntry(view: View): SemanticsNode? {
    fun find(node: SemanticsNode): SemanticsNode? {
        val c = node.config
        if (c.getOrNull(SemanticsProperties.Role) == Role.Button && c.getOrNull(SemanticsProperties.TraversalIndex) == 0f) return node
        return node.children.firstNotNullOfOrNull(::find)
    }
    return (view as? RootForTest)?.semanticsOwner?.unmergedRootSemanticsNode?.let(::find)
}
