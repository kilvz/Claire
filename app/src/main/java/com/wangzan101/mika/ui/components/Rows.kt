package com.wangzan101.mika.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.ui.theme.MikaColors
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaMotion
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Group subheading: 13 / 500, secondary text color. Indented 16 inward to align with the icon and text start inside cards (not at the card's outer edge). */
@Composable
fun GroupLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(start = 16.dp, top = 6.dp, bottom = 8.dp), style = MikaType.Label, color = MikaTheme.colors.ink3)
}

/** The note under a group, aligned with the text inside the cards. */
@Composable
fun FooterNote(text: String, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    Text(
        text, modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
        style = MikaType.Hint, color = color.takeOrElse { MikaTheme.colors.ink3 },
    )
}

/** One-line summary + expandable "Details": by default only [summary] shows (may be empty, leaving just "Details"); tapping "Details" expands the full [detail]. Spacing is supplied by the caller via [modifier]. */
@Composable
fun DetailNote(summary: String, detail: String, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    val reduce = MikaTheme.reduceMotion
    val chevronAngle by animateFloatAsState(if (open) 90f else 0f, MikaMotion.switch(reduce), label = "detail-chevron")
    Column(modifier) {
        if (summary.isNotBlank()) Text(summary, style = MikaType.Hint, color = MikaTheme.colors.ink3)
        if (detail.isNotBlank()) {
            Row(
                Modifier.clickable { open = !open }.padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DirectionalIcon(
                    MikaIcons.Chevron, null,
                    Modifier.size(MikaSize.SmallIcon).rotate(chevronAngle),
                    tint = MikaTheme.colors.ink2,
                )
                Text(
                    tr(R.string.details), Modifier.padding(start = 2.dp),
                    style = MikaType.Hint.copy(fontWeight = FontWeight.SemiBold), color = MikaTheme.colors.ink2,
                )
            }
            AnimatedVisibility(
                visible = open,
                enter = if (reduce) EnterTransition.None else expandVertically(tween(MikaMotion.PAGE_MS, easing = MikaMotion.Decelerate)) + fadeIn(tween(MikaMotion.SWITCH_MS, easing = MikaMotion.Decelerate)),
                exit = if (reduce) ExitTransition.None else shrinkVertically(tween(MikaMotion.PAGE_MS, easing = MikaMotion.Decelerate)) + fadeOut(tween(MikaMotion.SWITCH_MS, easing = MikaMotion.Decelerate)),
            ) {
                Text(detail, Modifier.padding(top = 6.dp), style = MikaType.Hint, color = MikaTheme.colors.ink2)
            }
        }
    }
}

/**
 * Shared helper to bring an expanded element into view with bottom breathing space.
 * Called only upon explicit user tap, preventing auto-scroll jumps on screen restoration.
 */
@OptIn(ExperimentalFoundationApi::class)
internal suspend fun BringIntoViewRequester.bringExpandedIntoView(
    sizeProvider: () -> IntSize,
    density: Density,
    reduceMotion: Boolean,
    extraBottom: Dp = 28.dp,
) {
    val extraBottomPx = with(density) { extraBottom.toPx() }
    fun currentRect(): Rect? {
        val size = sizeProvider()
        return if (size.width > 0 && size.height > 0) {
            Rect(0f, 0f, size.width.toFloat(), size.height.toFloat() + extraBottomPx)
        } else null
    }
    withFrameNanos { }
    withFrameNanos { }
    bringIntoView(currentRect())
    if (!reduceMotion) {
        delay(MikaMotion.PAGE_MS.toLong() + 32L)
        bringIntoView(currentRect())
    }
}

/**
 * Shared expandable row with smooth expand/collapse, rotating chevron pill, right-aligned trailing text
 * (never fighting the title for weight), and bring-into-view triggered only on user interaction.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FoldRow(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    tone: TileTone = TileTone.Neutral,
    subtitle: String? = null,
    trailingText: String? = null,
    trailingTone: ValueTone = ValueTone.Plain,
    first: Boolean = false,
    enabled: Boolean = true,
    bottomBreathingSpace: Dp = 28.dp,
    headerModifier: Modifier = Modifier,
    stateLabel: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = MikaTheme.colors
    val reduce = MikaTheme.reduceMotion
    val requester = remember { BringIntoViewRequester() }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    Column(
        modifier
            .fillMaxWidth()
            .onSizeChanged { boxSize = it }
            .bringIntoViewRequester(requester),
    ) {
        Row(
            headerModifier
                .fillMaxWidth()
                .topHairline(first, if (icon != null) TextStartWithIcon else TextStartPlain, c.hair)
                .clickable(
                    enabled = enabled,
                    role = Role.Button,
                    onClick = {
                        val willOpen = !expanded
                        onToggle()
                        if (willOpen) {
                            scope.launch {
                                requester.bringExpandedIntoView({ boxSize }, density, reduce, bottomBreathingSpace)
                            }
                        }
                    },
                )
                .then(if (stateLabel != null) Modifier.semantics { stateDescription = stateLabel } else Modifier)
                .heightIn(min = MikaSize.RowMin)
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                IconTile(icon, tone)
                Spacer(Modifier.width(RowGap))
            }
            Column(Modifier.weight(1f).padding(vertical = 11.dp)) {
                Text(title, style = MikaType.Body, color = if (enabled) c.ink else c.ink3)
                if (!subtitle.isNullOrEmpty()) {
                    Text(subtitle, Modifier.padding(top = 2.dp), style = MikaType.Caption, color = c.ink3)
                }
            }
            Row(
                Modifier.padding(start = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (!trailingText.isNullOrEmpty()) {
                    val valColor = when (trailingTone) {
                        ValueTone.Plain -> c.ink3
                        ValueTone.Ok -> if (LocalPlainList.current) c.ink3 else c.ok
                        ValueTone.Warn -> c.warn
                        ValueTone.Bad -> c.bad
                        ValueTone.Link -> c.ink
                    }
                    Text(
                        trailingText,
                        Modifier.widthIn(max = 160.dp),
                        style = MikaType.Value,
                        fontWeight = if (trailingTone == ValueTone.Link) FontWeight.Medium else FontWeight.Normal,
                        color = valColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FoldExpandPill(expanded, reduce)
            }
        }
        AnimatedVisibility(
            visible = expanded,
            enter = if (reduce) EnterTransition.None else expandVertically(tween(MikaMotion.PAGE_MS, easing = MikaMotion.Decelerate)) + fadeIn(tween(MikaMotion.SWITCH_MS, easing = MikaMotion.Decelerate)),
            exit = if (reduce) ExitTransition.None else shrinkVertically(tween(MikaMotion.PAGE_MS, easing = MikaMotion.Decelerate)) + fadeOut(tween(MikaMotion.SWITCH_MS, easing = MikaMotion.Decelerate)),
        ) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
private fun FoldExpandPill(expanded: Boolean, reduceMotion: Boolean) {
    val c = MikaTheme.colors
    val angle by animateFloatAsState(if (expanded) -90f else 90f, MikaMotion.switch(reduceMotion), label = "fold-chevron")
    val bg by animateColorAsState(if (expanded) c.accentSoft else c.fill, MikaMotion.switch(reduceMotion), label = "fold-pill-bg")
    val tint by animateColorAsState(if (expanded) c.accent else c.ink3, MikaMotion.switch(reduceMotion), label = "fold-pill-fg")
    Box(
        Modifier.size(26.dp)
            .background(bg, CircleShape)
            .border(0.5.dp, c.edge, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(MikaIcons.Chevron, null, Modifier.size(13.dp).rotate(angle), tint = tint)
    }
}

/** Background and glyph color of the icon tile. Neutral by default; only statuses get color. [Accent] is for action rows like "Add", also black and white, no accent color. */
enum class TileTone {
    Neutral, Accent, Ok, Warn, Bad;

    fun colors(c: MikaColors): Pair<Color, Color> = when (this) {
        Neutral -> c.neutralSoft to c.ink
        Accent -> c.neutralSoft to c.ink
        Ok -> c.okSoft to c.ok
        Warn -> c.warnSoft to c.warn
        Bad -> c.badSoft to c.bad
    }
}

/**
 * Icon tile to the left of a row: 30dp, corner radius 9, with an 18dp glyph inside.
 * When [brandTile] is non-null it is a self-colored brand mark: its color is used as the background (the same in both modes) and the glyph keeps its own colors.
 */
@Composable
fun IconTile(icon: ImageVector, tone: TileTone = TileTone.Neutral, brandTile: Color? = null) {
    val (bg, fg) = if (brandTile != null) (brandTile to Color.Unspecified) else tone.colors(MikaTheme.colors)
    // Plain list: draw the icon directly with no backing block; the placeholder width stays the same so dividers and text still line up
    if (brandTile == null && LocalPlainList.current) {
        Box(Modifier.size(MikaSize.Tile), contentAlignment = Alignment.Center) {
            // Icon is one step lighter than the title: text is seen first, the icon only helps recognition
            Icon(icon, null, Modifier.size(22.dp), tint = if (tone == TileTone.Neutral || tone == TileTone.Ok) MikaTheme.colors.ink2 else fg)
        }
        return
    }
    Box(Modifier.size(MikaSize.Tile).background(bg, MikaShapes.Tile), contentAlignment = Alignment.Center) {
        Icon(icon, null, Modifier.size(MikaSize.TileIcon), tint = fg)
    }
}

/** Divider between rows, drawn from [start] to the right edge; the first row of a group ([first]) gets none. */
private fun Modifier.topHairline(first: Boolean, start: Dp, color: Color): Modifier = topHairline(first, color) { start }

/** Divider whose start is decided at draw time (the start follows whether the group's icon is kept, decided after measurement). */
private fun Modifier.topHairline(first: Boolean, color: Color, start: () -> Dp): Modifier =
    if (first) this
    else drawBehind {
        val y = 0.25.dp.toPx()
        drawLine(color, Offset(start().toPx(), y), Offset(size.width, y), strokeWidth = 0.5.dp.toPx())
    }

/** When [shown] is false this block takes no space and draws nothing. Read at measurement time, so the group's per-row decision takes effect on the first frame. */
private fun Modifier.collapsedUnless(shown: () -> Boolean): Modifier = layout { measurable, constraints ->
    if (!shown()) layout(0, 0) {}
    else {
        val p = measurable.measure(constraints)
        layout(p.width, p.height) { p.placeRelative(0, 0) }
    }
}

/** Where text starts when there is an icon tile: left padding 16 + icon tile 30 + gap 14. */
private val TextStartWithIcon = 60.dp
private val TextStartPlain = 16.dp

/**
 * A list row: optional icon tile on the left, title and description in the middle, [trailing] on the right (value, pill, switch, chevron).
 * [detail] is a small line of text under the description (such as "last result"), colored by [detailColor].
 * With [first] the top divider is not drawn for the first row of a group; when [onClick] is null the whole row is not clickable.
 */
@Composable
fun ListRow(
    icon: ImageVector?,
    title: String,
    subtitle: String? = null,
    first: Boolean = false,
    titleColor: Color = Color.Unspecified,
    tone: TileTone = TileTone.Neutral,
    brandTile: Color? = null,
    detail: String? = null,
    detailColor: Color = Color.Unspecified,
    onClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** Maximum lines for the title, ellipsized beyond that (long titles in lists use 1). */
    titleMaxLines: Int = Int.MAX_VALUE,
    /** The note explaining what this row is: in the plain list it moves below the card as a footnote; elsewhere it stays under the title as before. */
    note: String? = null,
    /** Small tag after the title (e.g. access method "Remote", "USB"); if the title is long, the title is ellipsized and the tag stays. */
    titleTag: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = MikaTheme.colors
    val noteInCard = rememberCardNote(title, note)
    // Whether the group allows drawing the icon is decided at measurement time (see rememberCardIcon); here only whether there is an icon
    val iconShown = if (brandTile != null) AlwaysShowIcon else rememberCardIcon(icon)
    val sub = listOfNotNull(subtitle?.takeIf { it.isNotEmpty() }, note?.takeIf { !noteInCard && it.isNotEmpty() }).joinToString("\n").ifEmpty { null }
    RowSlots(
        modifier.fillMaxWidth()
            .topHairline(first, c.hair) { if (icon != null && iconShown()) TextStartWithIcon else TextStartPlain }
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = MikaSize.RowMin)
            .padding(horizontal = 16.dp),
        icon = {
            if (icon != null) {
                Row(Modifier.collapsedUnless(iconShown), verticalAlignment = Alignment.CenterVertically) {
                    IconTile(icon, tone, brandTile)
                    Spacer(Modifier.width(RowGap))
                }
            }
        },
        title = {
            Column(Modifier.padding(vertical = 11.dp)) {
                if (titleTag == null) Text(title, style = MikaType.Body, color = titleColor.takeOrElse { c.ink },
                    maxLines = titleMaxLines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                else Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, Modifier.weight(1f, fill = false), style = MikaType.Body, color = titleColor.takeOrElse { c.ink },
                        maxLines = titleMaxLines, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Text(titleTag, Modifier.padding(start = 8.dp).background(c.fill, RoundedCornerShape(5.dp)).padding(horizontal = 6.dp, vertical = 1.dp),
                        style = MikaType.Caption, color = c.ink2, maxLines = 1)
                }
                if (!sub.isNullOrEmpty()) Text(sub, Modifier.padding(top = 2.dp), style = MikaType.Caption, color = c.ink3)
                if (!detail.isNullOrEmpty()) Text(detail, Modifier.padding(top = 2.dp), style = MikaType.Hint, color = detailColor.takeOrElse { c.ink3 })
            }
        },
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RowGap),
                content = trailing,
            )
        },
    )
}

/** Spacing between the icon block, title and row end within a row. */
private val RowGap = 14.dp

/** When neither side fits, the row end ([ListRow]'s trailing) takes at most this fraction of the width outside the icon block. */
private const val TrailingMaxFraction = 0.52f

/**
 * How icon, title and trailing content split the width in one row: title and trailing each take the width they need, and if it fits neither is ellipsized
 * (a long value next to a short title, like "0.1.62 update available", is no longer cut off by a one-size-fits-all ratio);
 * when both together don't fit, the trailing takes at most [TrailingMaxFraction] and the title gets the rest — it's the trailing value that gets ellipsized, the title is never squeezed out.
 * When the trailing has no content it takes no space at all and the title runs all the way to the end. Each block is vertically centered, measured once, no subcomposition.
 */
@Composable
private fun RowSlots(
    modifier: Modifier,
    icon: @Composable () -> Unit,
    title: @Composable () -> Unit,
    trailing: @Composable () -> Unit,
) {
    Layout(contents = listOf(icon, title, trailing), modifier = modifier) { (iconM, titleM, trailM), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val gapPx = RowGap.roundToPx()
        val iconP = iconM.firstOrNull()?.measure(loose)
        val iconW = iconP?.width ?: 0
        val titleItem = titleM.first()
        val trailItem = trailM.firstOrNull()
        val trailP: Placeable?
        val titleP: Placeable
        if (constraints.hasBoundedWidth) {
            val avail = (constraints.maxWidth - iconW).coerceAtLeast(0)
            val trailNeed = trailItem?.maxIntrinsicWidth(Constraints.Infinity) ?: 0
            val gapW = if (trailNeed > 0) gapPx else 0
            val titleNeed = titleItem.maxIntrinsicWidth(Constraints.Infinity)
            // If it fits, give each what it needs; if not, a modest title hands the rest to the trailing, otherwise the trailing falls back to the ratio cap
            val cap = ((avail * TrailingMaxFraction).roundToInt() - gapW).coerceAtLeast(0)
            val spare = (avail - gapW - titleNeed).coerceAtLeast(0)
            trailP = trailItem?.measure(loose.copy(maxWidth = trailNeed.coerceAtMost(maxOf(cap, spare))))
            val used = (trailP?.width ?: 0).let { if (it > 0) it + gapPx else 0 }
            val titleW = (avail - used).coerceAtLeast(0)
            titleP = titleItem.measure(loose.copy(minWidth = titleW, maxWidth = titleW))
        } else {
            trailP = trailItem?.measure(loose)
            titleP = titleItem.measure(loose)
        }
        val trailW = trailP?.width ?: 0
        val w = if (constraints.hasBoundedWidth) constraints.maxWidth
        else iconW + titleP.width + if (trailW > 0) trailW + gapPx else 0
        val h = maxOf(iconP?.height ?: 0, titleP.height, trailP?.height ?: 0)
            .coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(w, h) {
            fun place(p: Placeable?, x: Int) = p?.placeRelative(x, (h - p.height) / 2)
            place(iconP, 0)
            place(titleP, iconW)
            place(trailP, w - trailW)
        }
    }
}

enum class ValueTone { Plain, Ok, Warn, Bad, Link }

/** The row-end value. Ellipsized when it does not fit, yielding first to the switch and arrow at the same row end. */
@Composable
fun RowScope.RowValue(text: String, tone: ValueTone = ValueTone.Plain, modifier: Modifier = Modifier) {
    val c = MikaTheme.colors
    Text(
        text, modifier.weight(1f, fill = false), style = MikaType.Value,
        fontWeight = if (tone == ValueTone.Link) FontWeight.Medium else FontWeight.Normal,
        color = when (tone) {
            ValueTone.Plain -> c.ink3
            // In the plain list, "normal" is not colored; only things that need you get a color
            ValueTone.Ok -> if (LocalPlainList.current) c.ink3 else c.ok
            ValueTone.Warn -> c.warn
            ValueTone.Bad -> c.bad
            ValueTone.Link -> c.ink
        },
        maxLines = 1,
        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
    )
}

/**
 * The small arrow at the row's end: tapping it opens another page. One shade fainter than the trailing value, so dozens of arrows on a page don't draw attention.
 * The glyph only occupies a thin strip in the middle of the 16dp icon, with empty space on its left: shift left by [ChevronTuck] so there's no big gap between value and arrow,
 * while the arrow itself stays in place.
 */
@Composable
fun RowChevron() {
    DirectionalIcon(
        MikaIcons.Chevron, null,
        Modifier.layout { m, c ->
            val p = m.measure(c)
            val tuck = ChevronTuck.roundToPx().coerceAtMost(p.width)
            layout(p.width - tuck, p.height) { p.placeRelative(-tuck, 0) }
        }.size(MikaSize.SmallIcon),
        tint = MikaTheme.colors.ink3.copy(alpha = 0.6f),
    )
}

private val ChevronTuck = 8.dp

/** Radio row: a circle on the left, solid accent color when selected. The divider starts at the text. */
@Composable
fun RadioRow(
    title: String,
    selected: Boolean,
    onClick: () -> Unit,
    subtitle: String? = null,
    first: Boolean = false,
    enabled: Boolean = true,
    titleStyle: TextStyle = MikaType.Body,
    /** Extra content under the title (e.g. small capability tags). */
    below: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
    /** The note for this item: in the plain list it is shown below the card only when selected; elsewhere it is shown under the title. */
    note: String? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = MikaTheme.colors
    val noteInCard = rememberCardNote(title, note, selected)
    val sub = listOfNotNull(subtitle?.takeIf { it.isNotEmpty() }, note?.takeIf { !noteInCard && it.isNotEmpty() }).joinToString("\n").ifEmpty { null }
    Row(
        modifier.fillMaxWidth()
            .topHairline(first, 50.dp, c.hair)
            .selectable(selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioMark(selected, enabled)
        Column(Modifier.weight(1f).padding(vertical = 9.dp)) {
            Text(title, style = titleStyle, color = if (enabled) c.ink else c.ink3)
            if (!sub.isNullOrEmpty()) Text(sub, Modifier.padding(top = 2.dp), style = MikaType.Caption, color = c.ink3)
            if (below != null) Box(Modifier.padding(top = 4.dp)) { below() }
        }
        trailing()
    }
}

@Composable
private fun RadioMark(selected: Boolean, enabled: Boolean = true) {
    val c = MikaTheme.colors
    val reduce = MikaTheme.reduceMotion
    val active = selected && enabled
    val fillTarget = if (active) (if (LocalPlainList.current) c.ink else c.accent) else Color.Transparent
    val borderTarget = if (active) fillTarget else c.hair
    val fill by animateColorAsState(fillTarget, MikaMotion.switch(reduce), label = "radio-fill")
    val borderColor by animateColorAsState(borderTarget, MikaMotion.switch(reduce), label = "radio-border")
    val dotScale by animateFloatAsState(
        targetValue = if (active) 1f else 0f,
        animationSpec = if (reduce) snap() else spring(dampingRatio = 0.72f, stiffness = 580f),
        label = "radio-dot",
    )
    Box(
        Modifier.size(22.dp)
            .background(fill, CircleShape)
            .border(1.6.dp, borderColor, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (dotScale > 0.01f) {
            Box(
                Modifier.size(10.dp)
                    .graphicsLayer { scaleX = dotScale; scaleY = dotScale }
                    .background(if (LocalPlainList.current) c.surface else c.onAccent, CircleShape),
            )
        }
    }
}

/**
 * Input row inside a card: fixed-width label on the left, a single-line field on the right (shows [placeholder] when empty).
 * When [secret] is true it is displayed as a password; [trailing] goes to the right of the field (e.g. "show").
 * When [onClear] is non-null and the field has text, a clear button is placed to the right of the text (the same set as the search field's X).
 */
@Composable
fun InputRow(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    first: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    secret: Boolean = false,
    labelWidth: Dp = 84.dp,
    modifier: Modifier = Modifier,
    onClear: (() -> Unit)? = null,
    clearDescription: String = "",
    clearModifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    val c = MikaTheme.colors
    Row(
        Modifier.fillMaxWidth().topHairline(first, TextStartPlain, c.hair).keepsKeyboard()
            .heightIn(min = MikaSize.RowMin).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.width(labelWidth), style = MikaType.Body, color = c.ink)
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, style = MikaType.Body, color = c.ink3, maxLines = 1)
            BasicTextField(
                value, onChange, modifier.fillMaxWidth(), singleLine = true,
                textStyle = MikaType.Body.copy(color = c.ink, textDirection = androidx.compose.ui.text.style.TextDirection.Content),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
                visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
            )
        }
        if (onClear != null && value.isNotEmpty()) {
            FieldClearButton(clearDescription, onClear, clearModifier.padding(start = 4.dp))
        }
        if (trailing != null) Box(Modifier.padding(start = 8.dp)) { trailing() }
    }
}

/** The X at the end of the input field: tap to clear. Same size and colour as the search field's clear button; the caller only shows it when there is content. */
@Composable
fun FieldClearButton(description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(30.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClickLabel = description) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(MikaIcons.Close, description, Modifier.size(14.dp), tint = MikaTheme.colors.ink3)
    }
}

/** Divider between self-arranged blocks inside a card, drawn from [start] to the right edge. */
@Composable
fun Hairline(start: Dp = TextStartWithIcon) {
    Box(Modifier.fillMaxWidth().padding(start = start).height(0.5.dp).background(MikaTheme.colors.hair))
}
