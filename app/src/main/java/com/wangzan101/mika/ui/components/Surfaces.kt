package com.wangzan101.mika.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.ui.theme.MikaColors
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.ui.theme.LocalSkinBackdrop
import com.wangzan101.mika.ui.theme.SkinBackdrop
import com.wangzan101.mika.ui.theme.rememberSkinBackdrop
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy

/**
 * Page background: clean near-white (near-black in dark mode), with no gradient.
 * When a background image is set, the image is laid out full-bleed and then covered with a same-color scrim (see [SkinBackdrop]); cards and text are unchanged.
 */
@Composable
fun PageBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val backdrop = rememberSkinBackdrop()
    // With or without an image the structure is the same: the image is read asynchronously, and switching structures would rebuild the whole page inside and lose its state
    Box(
        modifier.fillMaxSize().background(MikaTheme.colors.bg).then(
            if (backdrop == null) Modifier else Modifier
                .onGloballyPositioned { backdrop.pageOrigin = it.positionInRoot(); backdrop.pageSize = it.size }
                .drawBehind { backdrop.draw(this, backdrop.pageOrigin) },
        ),
    ) {
        CompositionLocalProvider(LocalSkinBackdrop provides backdrop) { content() }
    }
}

/**
 * Page background color: used by the top bar, the fade under the input bar, and anywhere else that must hide scrolling content.
 * When a background image is set and [color] is the page background color, a page background is drawn at the same position so it joins seamlessly with the page background;
 * [fade] is a gradient from transparent to the page background color, and acts as an opacity mask when a background image is set.
 */
fun Modifier.pageBackground(color: Color, fade: Brush? = null): Modifier = composed {
    val backdrop = LocalSkinBackdrop.current
    if (backdrop == null || color != MikaTheme.colors.bg) return@composed if (fade != null) background(fade) else background(color)
    var origin by remember { mutableStateOf(Offset.Zero) }
    val placed = onGloballyPositioned { origin = it.positionInRoot() }
    if (fade == null) {
        placed.drawBehind { backdrop.draw(this, origin) }
    } else {
        // Draw the background first, then clip it by the gradient's alpha: transparent at the top, solid at the bottom
        placed.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawBehind {
                backdrop.draw(this, origin)
                drawRect(fade, blendMode = BlendMode.DstIn)
            }
    }
}

/** Card background: white base + 5% black border + a very faint shadow; in dark mode only the border. */
fun Modifier.cardSurface(colors: MikaColors, shape: Shape = MikaShapes.Card): Modifier =
    (if (colors.cardShadow.alpha > 0f) {
        shadow(6.dp, shape, clip = false, ambientColor = colors.cardShadow.copy(alpha = 0.45f), spotColor = colors.cardShadow.copy(alpha = 0.16f))
    } else this)
        .background(colors.surface, shape)
        .border(0.5.dp, colors.edge, shape)

/** Shadow for floating elements (the input bar, buttons floating above content). */
fun Modifier.floatShadow(colors: MikaColors, shape: Shape): Modifier =
    shadow(14.dp, shape, clip = false, ambientColor = colors.floatShadow.copy(alpha = 0.3f), spotColor = colors.floatShadow.copy(alpha = 0.35f))

/** A card whose content is clipped inside the rounded corners (so a row's press effect doesn't spill out). */
@Composable
fun MikaCard(modifier: Modifier = Modifier, shape: Shape = if (LocalPlainList.current) PlainCardShape else MikaShapes.Card, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().cardSurface(MikaTheme.colors, shape).clip(shape), content = content)
}

/**
 * Group cards: a group of [ListRow]. The following comes with a 12dp spacing, which together with the next group of [GroupLabel](8) is 20 between groups.
 *The dividing line between lines is drawn by the line itself, starting from the text。
 *[note] When it is not empty, a description tape is embedded at the bottom of the card, which is integrated with the rounded corners and strokes of the card.。
 */
@Composable
fun GroupCard(
    modifier: Modifier = Modifier,
    note: String? = null,
    noteColor: Color = Color.Unspecified,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (!LocalPlainList.current) {
        MikaCard(modifier.padding(bottom = 12.dp)) {
            content()
            if (!note.isNullOrBlank()) AttachedCardNote(note, noteColor)
        }
        return
    }
    // Plain list mode: row notes (from ListRow / RadioRow) are collected into CardNotes and
    // rendered inside the bottom of MikaCard together with any explicit GroupCard note.
    val notes = remember { CardNotes() }
    MikaCard(modifier.padding(bottom = 12.dp)) {
        CompositionLocalProvider(LocalCardNotes provides notes) {
            content()
        }
        val rowNote = notes.footnote()?.takeIf { it.isNotBlank() }
        val cardNote = note?.takeIf { it.isNotBlank() }
        when {
            rowNote != null && cardNote != null && rowNote != cardNote -> {
                AttachedCardNote(rowNote)
                AttachedCardNote(cardNote, noteColor)
            }
            cardNote != null -> AttachedCardNote(cardNote, noteColor)
            rowNote != null -> AttachedCardNote(rowNote)
        }
    }
}

@Composable
private fun AttachedCardNote(note: String, color: Color = Color.Unspecified) {
    val c = MikaTheme.colors
    Box(Modifier.fillMaxWidth().height(0.5.dp).background(c.hair))
    Box(
        Modifier.fillMaxWidth()
            .background(c.fill)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(note, style = MikaType.Hint, color = color.takeOrElse { c.ink3 })
    }
}

/** Notes submitted by the rows in a card. */
class CardNotes {
    internal class Note(val title: String, val text: String, val selected: Boolean?)
    internal val items = androidx.compose.runtime.mutableStateMapOf<Any, Note>()
    /** Icons for the rows (null when a row has no icon). */
    internal val icons = androidx.compose.runtime.mutableStateMapOf<Any, Any?>()

    /** When the same icon appears three or more times in one group, or some rows have icons and others do not, the whole group drops icons: icons appear only when they help tell rows apart. */
    internal val hideIcons: Boolean
        get() {
            val all = icons.values.toList()
            if (all.size < 2) return false
            val shown = all.filterNotNull()
            return shown.isNotEmpty() && (shown.size < all.size || shown.groupingBy { it }.eachCount().values.any { it >= 3 })
        }

    /** A radio group states only the selected item; with one item it says it directly; with several it lists "title: note" line by line. */
    internal fun footnote(): String? {
        val all = items.values.toList()
        if (all.isEmpty()) return null
        all.firstOrNull { it.selected == true }?.let { return it.text }
        if (all.any { it.selected != null }) return null
        if (all.size == 1) return all[0].text
        return all.joinToString("\n") { "${it.title}:${it.text}" }
    }
}

val LocalCardNotes = androidx.compose.runtime.staticCompositionLocalOf<CardNotes?> { null }

/** Hand this row's note to its card; returns false when not inside a plain-list card, in which case the row displays it itself. */
@Composable
internal fun rememberCardNote(title: String, note: String?, selected: Boolean? = null): Boolean {
    val sink = LocalCardNotes.current ?: return false
    if (note.isNullOrEmpty()) return true
    val key = remember { Any() }
    androidx.compose.runtime.DisposableEffect(sink, key) { onDispose { sink.items.remove(key) } }
    androidx.compose.runtime.SideEffect { sink.items[key] = CardNotes.Note(title, note, selected) }
    return true
}

/** Status card: round icon on the left, title and description on the right. Used for the overall status at the top of a page. */
@Composable
fun StateCard(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    tone: TileTone = TileTone.Neutral,
    modifier: Modifier = Modifier,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val c = MikaTheme.colors
    MikaCard(modifier.padding(bottom = 12.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val (bg, fg) = tone.colors(c)
            if (LocalPlainList.current) {
                // Plain list: no round background; normal states use the body color, and only things that need you are colored
                val tint = if (tone == TileTone.Neutral || tone == TileTone.Ok) c.ink else fg
                Icon(icon, null, Modifier.size(22.dp), tint = tint)
            } else Box(Modifier.size(36.dp).background(bg, CircleShape), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(20.dp), tint = fg)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(title, style = MikaType.BodyStrong, color = c.ink)
                if (!subtitle.isNullOrEmpty()) Text(subtitle, style = MikaType.Caption, color = c.ink3)
            }
            trailing()
        }
    }
}

/**
 *Description banner at the top of the page: replaces a large block of plain text floating at the top of the page。
 *Use soft filled bottoms, thin strokes and theme color icons/vertical bars on the left to focus on the visual focus, which is clean and durable in dark and light colors.。
 */
@Composable
fun PageIntro(
    text: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = MikaIcons.Info,
) {
    val c = MikaTheme.colors
    val shape = if (LocalPlainList.current) PlainCardShape else MikaShapes.Card
    Row(
        modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .clip(shape)
            .background(c.fill, shape)
            .border(0.5.dp, c.edge, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .then(if (icon == null) Modifier.height(IntrinsicSize.Min) else Modifier),
        verticalAlignment = if (icon != null) Alignment.CenterVertically else Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) {
            Box(
                Modifier.size(26.dp).background(c.accentSoft, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, null, Modifier.size(14.dp), tint = c.accent)
            }
        } else {
            Box(
                Modifier.padding(vertical = 2.dp).width(3.dp).fillMaxHeight()
                    .background(c.accent, RoundedCornerShape(50)),
            )
        }
        Text(text, Modifier.weight(1f), style = MikaType.Hint, color = c.ink2)
    }
}

/**
 *Status banner: light background + icon + a paragraph of text, the default is an error message with a red background (failed to save, failed to load)。
 *Replace [tone] with [TileTone.Warn] / [TileTone.Ok] to remind and complete. Text can be in multiple lines, and icons are aligned to the first line。
 *Screen Reader will read it when it appears. It does not come with its own margins, and is added by the caller when placed on the page (usually `padding(bottom = 12.dp)`)。
 */
@Composable
fun NoticeBanner(
    text: String,
    modifier: Modifier = Modifier,
    tone: TileTone = TileTone.Bad,
    icon: ImageVector = if (tone == TileTone.Ok) MikaIcons.Check else MikaIcons.Exclaim,
) {
    val (bg, fg) = tone.colors(MikaTheme.colors)
    val shape = if (LocalPlainList.current) PlainCardShape else MikaShapes.Card
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bg, shape)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(icon, null, Modifier.padding(top = 1.dp).size(16.dp), tint = fg)
        Text(text, Modifier.weight(1f), style = MikaType.Caption, color = fg)
    }
}

//---------- Suspended glass ----------

/** Background blur is available (RenderEffect since Android 12); when it isn't, glass falls back to the opaque card background. */
val GlassBlurSupported: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** The image of the content layer behind the glass: content is drawn into it via [glassSource], and [GlassBar] takes it, blurs it and lays it underneath itself. */
@Stable
class GlassBackdrop internal constructor(internal val layer: GraphicsLayer) {
    internal var origin by mutableStateOf(Offset.Zero)
}

/** null when blur is unsupported, in which case [GlassBar] uses an opaque background. */
@Composable
fun rememberGlassBackdrop(): GlassBackdrop? {
    if (!GlassBlurSupported) return null
    val layer = rememberGraphicsLayer()
    return remember(layer) { GlassBackdrop(layer) }
}

/** Records this content as the glass backdrop. The glass itself must not be inside this content. */
fun Modifier.glassSource(backdrop: GlassBackdrop?): Modifier =
    if (backdrop == null) this
    else onGloballyPositioned { backdrop.origin = it.positionInRoot() }
        .drawWithContent {
            backdrop.layer.record { this@drawWithContent.drawContent() }
            drawLayer(backdrop.layer)
        }

private val GlassBlur = BlurEffect(30f, 30f, TileMode.Clamp)

/**
 * The shell of the glass input bar: translucent base + background blur + floating shadow, at least 52 high.
 * When [backdrop] is null (blur unsupported, or nothing behind it), an opaque base is used.
 */
@Composable
fun GlassBar(
    modifier: Modifier = Modifier,
    backdrop: GlassBackdrop? = null,
    shape: Shape = MikaShapes.Composer,
    content: @Composable RowScope.() -> Unit,
) {
    val c = MikaTheme.colors
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier.floatShadow(c, shape).clip(shape)
            .then(if (backdrop != null) Modifier.onGloballyPositioned { origin = it.positionInRoot() } else Modifier),
    ) {
        if (backdrop != null) {
            Box(
                Modifier.matchParentSize()
                    .graphicsLayer { renderEffect = GlassBlur; clip = true }
                    .drawBehind {
                        val d = backdrop.origin - origin
                        translate(d.x, d.y) { drawLayer(backdrop.layer) }
                    },
            )
        }
        Row(
            Modifier.fillMaxWidth().background(if (backdrop != null) c.glass else c.surface)
                .border(0.5.dp, c.glassEdge, shape)
                .heightIn(min = MikaSize.Composer).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}

/**
 * A small piece of floating frosted glass: 72% white + background blur + hairline border + floating shadow, sized to its content (used by the top bar's menu/title/new button).
 * When [backdrop] is null (blur unsupported, or nothing behind it), an opaque base is used.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    backdrop: GlassBackdrop? = null,
    shape: Shape = MikaShapes.Pill,
    content: @Composable BoxScope.() -> Unit,
) {
    val c = MikaTheme.colors
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier.floatShadow(c, shape).clip(shape)
            .then(if (backdrop != null) Modifier.onGloballyPositioned { origin = it.positionInRoot() } else Modifier),
    ) {
        if (backdrop != null) {
            Box(
                Modifier.matchParentSize().graphicsLayer { renderEffect = GlassBlur; clip = true }
                    .drawBehind {
                        val d = backdrop.origin - origin
                        translate(d.x, d.y) { drawLayer(backdrop.layer) }
                    },
            )
        }
        Box(
            Modifier.background(if (backdrop != null) c.glass else c.surface)
                .border(0.5.dp, c.glassEdge, shape),
            content = content,
        )
    }
}

/** Plain-list style is on: groups are large rounded pure white cards, icons have no backing block, and status capsules are written in grey. */
val LocalPlainList = androidx.compose.runtime.staticCompositionLocalOf { false }

/** Corner radius of group cards in the plain list. */
val PlainCardShape = androidx.compose.foundation.shape.RoundedCornerShape(22.dp)

/** List pages such as settings and AI calls: switch to the plain-list palette and style. */
@Composable
fun PlainListTheme(content: @Composable () -> Unit) {
    val base = MikaTheme.colors
    val colors = androidx.compose.runtime.remember(base) { base.forPlainList() }
    androidx.compose.runtime.CompositionLocalProvider(
        com.wangzan101.mika.ui.theme.LocalMikaColors provides colors,
        LocalPlainList provides true,
        content = content,
    )
}

/** Submit this row's icon and get back the icon it should actually draw (null when its group decided to drop icons). */
@Composable
internal fun rememberCardIcon(icon: androidx.compose.ui.graphics.vector.ImageVector?): androidx.compose.ui.graphics.vector.ImageVector? {
    val sink = LocalCardNotes.current ?: return icon
    val key = remember { Any() }
    androidx.compose.runtime.DisposableEffect(sink, key) { onDispose { sink.icons.remove(key) } }
    androidx.compose.runtime.SideEffect { sink.icons[key] = icon }
    return if (sink.hideIcons) null else icon
}
