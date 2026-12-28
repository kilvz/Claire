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
import androidx.compose.ui.graphics.Shape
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
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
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
    val haze = LocalGlassHaze.current
    val glassBackdrop = rememberGlassBackdrop()
    val c = MikaTheme.colors
    // Ambient light at the top: a very faint pure black-and-white glow that gives the solid background some depth; with no wallpaper it is drawn on the solid background,
    // with a wallpaper the wallpaper covers the glow, so the wallpaper's look is unaffected.
    val glow = if (c.isDark) Color(0xFF1F1F26) else Color(0xFFE6E6EC)
    // Same structure with or without an image: the image is read asynchronously, and changing the structure would rebuild the pages inside and lose their state.
    // The background is drawn on its own layer below the content and registered as the glass blur source: cards/top bar blur it nearby, and content scrolling behind still uses its own hazeSource.
    // The same layer is also registered in glassBackdrop, which hero surfaces use for real refraction.
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier.matchParentSize().background(c.bg)
                .drawBehind {
                    drawRect(
                        Brush.radialGradient(
                            0f to glow.copy(alpha = if (c.isDark) 0.5f else 0.4f),
                            0.6f to Color.Transparent,
                            center = Offset(size.width * 0.5f, -size.height * 0.12f),
                            radius = size.width * 1.05f,
                        ),
                    )
                }
                .then(
                    if (backdrop == null) Modifier else Modifier
                        .onGloballyPositioned { backdrop.pageOrigin = it.positionInRoot(); backdrop.pageSize = it.size }
                        .drawBehind { backdrop.draw(this, backdrop.pageOrigin) },
                )
                .then(if (haze != null) Modifier.hazeSource(haze) else Modifier)
                .then(if (glassBackdrop != null) Modifier.glassSource(glassBackdrop) else Modifier),
        )
        CompositionLocalProvider(
            LocalSkinBackdrop provides backdrop,
            LocalGlassBackdrop provides glassBackdrop,
        ) { content() }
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

/** Card background: frosted glass when there is a glass source and it is not a plain list, otherwise white background + 5% black stroke + very faint shadow (in dark mode only the stroke). */
fun Modifier.cardSurface(colors: MikaColors, shape: Shape = MikaShapes.Card): Modifier = composed {
    val haze = LocalGlassHaze.current
    if (haze != null && !LocalPlainList.current) {
        (if (colors.cardShadow.alpha > 0f) {
            Modifier.shadow(6.dp, shape, clip = false, ambientColor = colors.cardShadow.copy(alpha = 0.45f), spotColor = colors.cardShadow.copy(alpha = 0.16f))
        } else Modifier)
            .glassSurface(haze, colors, GlassPanelMaterial, shape)
    } else {
        this
            .shadow(6.dp, shape, clip = false, ambientColor = colors.cardShadow.copy(alpha = 0.45f), spotColor = colors.cardShadow.copy(alpha = 0.16f))
            .background(colors.surface, shape)
            .border(0.5.dp, colors.edge, shape)
    }
}

/** Shadow for floating elements (the input bar, buttons floating above content). */
fun Modifier.floatShadow(colors: MikaColors, shape: Shape): Modifier =
    shadow(14.dp, shape, clip = false, ambientColor = colors.floatShadow.copy(alpha = 0.3f), spotColor = colors.floatShadow.copy(alpha = 0.35f))

/** A card whose content is clipped to the rounded corners (row press effects don't spill out). Glass is decided by [cardSurface]. */
@Composable
fun MikaCard(modifier: Modifier = Modifier, shape: Shape = if (LocalPlainList.current) PlainCardShape else MikaShapes.Card, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().cardSurface(MikaTheme.colors, shape).clip(shape), content = content)
}

/**
 * Group card: a group of [ListRow]. It has an 8dp bottom padding built in, which together with the next group's [GroupLabel] (6 top, 18 text height, 8 bottom) makes 40 between two cards.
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
        MikaCard(modifier.padding(bottom = 8.dp)) {
            content()
            if (!note.isNullOrBlank()) AttachedCardNote(note, noteColor)
        }
        return
    }
    // Plain list: each row's (ListRow / RadioRow) note is collected into CardNotes and drawn at the bottom of the card together with GroupCard's own note.
    // Rows submit in SideEffect, so at this point in composition this frame's submissions haven't arrived yet: the footnote is composed at measure time, so it's there on the first frame and the card doesn't grow taller on the next frame.
    val notes = remember { CardNotes() }
    MikaCard(modifier.padding(bottom = 8.dp)) {
        CompositionLocalProvider(LocalCardNotes provides notes) {
            content()
        }
        ComposedAfterRows {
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
}

/**
 * Composes [content] at measure time: by then everything the rows above submitted to [CardNotes] in SideEffect this frame has arrived.
 * Card content determined by what the rows submitted is composed here, so the first frame already has its final look.
 */
@Composable
private fun ComposedAfterRows(content: @Composable ColumnScope.() -> Unit) {
    androidx.compose.ui.layout.SubcomposeLayout(Modifier.fillMaxWidth()) { constraints ->
        val p = subcompose(Unit) { Column(Modifier.fillMaxWidth(), content = content) }.single().measure(constraints)
        layout(p.width, p.height) { p.place(0, 0) }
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

/**
 * Notes and icons submitted by the rows of a card. Rows submit them in SideEffect, so they are not all in place during the same composition frame:
 * what they decide (footnotes, whether the whole icon group is kept) is only read during measure and draw (footnotes see [ComposedAfterRows], icons see [rememberCardIcon]),
 * not read during composition, otherwise the first frame shows the incomplete state and the next frame changes (icons flash, the card suddenly grows taller).
 */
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

/** State card: circular icon on the left, title and description on the right. Used for the overall status at the top of a page; uses hero refractive glass when not in the compact list. */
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
    val plain = LocalPlainList.current
    val shape = if (plain) PlainCardShape else MikaShapes.Card
    val content: @Composable ColumnScope.() -> Unit = {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val (bg, fg) = tone.colors(c)
            if (plain) {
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
    if (plain) {
        MikaCard(modifier.padding(bottom = 12.dp), shape = shape, content = content)
    } else {
        MikaGlass(
            shape = shape,
            material = GlassHeroMaterial,
            modifier = modifier.padding(bottom = 12.dp).fillMaxWidth(),
        ) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

/** Intro at the top of a page: one line of gray text, styled the same as the footer note, with no separate background, icon or vertical bar. */
@Composable
fun PageIntro(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text,
        modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 12.dp),
        style = MikaType.Caption,
        color = MikaTheme.colors.ink3,
    )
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

/**
 * Shell for the glass input bar: Haze background blur + specular highlight edge + floating shadow, at least 52 tall.
 * When [haze] is null (no glass source, or system < Android 12), falls back to an opaque background.
 */
@Composable
fun GlassBar(
    modifier: Modifier = Modifier,
    haze: HazeState? = null,
    shape: Shape = MikaShapes.Composer,
    content: @Composable RowScope.() -> Unit,
) {
    MikaGlass(shape = shape, material = GlassBarMaterial, modifier = modifier, haze = haze) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = MikaSize.Composer).padding(6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            content = content,
        )
    }
}

/**
 * A small floating frosted glass piece: background blur + specular highlight edge + floating shadow, sized to content (used by the top bar's menu/title/new button).
 * When [haze] is null (no glass source, or system < Android 12), falls back to an opaque background.
 */
@Composable
fun GlassSurface(
    modifier: Modifier = Modifier,
    haze: HazeState? = null,
    shape: Shape = MikaShapes.Pill,
    content: @Composable BoxScope.() -> Unit,
) {
    MikaGlass(shape = shape, material = GlassSurfaceMaterial, modifier = modifier, haze = haze, content = content)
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

/**
 * Submit this row's icon, returns "whether the group allows drawing icons". The group's decision ([CardNotes.hideIcons]) waits until every row has submitted,
 * The returned function is only called during measure and draw; calling it in composition draws first, then collapses the whole group on the next frame.
 */
@Composable
internal fun rememberCardIcon(icon: androidx.compose.ui.graphics.vector.ImageVector?): () -> Boolean {
    val sink = LocalCardNotes.current ?: return AlwaysShowIcon
    val key = remember { Any() }
    androidx.compose.runtime.DisposableEffect(sink, key) { onDispose { sink.icons.remove(key) } }
    androidx.compose.runtime.SideEffect { sink.icons[key] = icon }
    return remember(sink) { { !sink.hideIcons } }
}

internal val AlwaysShowIcon: () -> Boolean = { true }
