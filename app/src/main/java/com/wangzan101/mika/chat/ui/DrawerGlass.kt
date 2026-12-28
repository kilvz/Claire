package com.wangzan101.mika.chat.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

private val PillShape = RoundedCornerShape(percent = 50)

/**
 * The bottom-most row of the drawer: two pieces of glass, the search box and new conversation, floating above the conversation list; conversations scrolling underneath show through the glass, blurred.
 * While searching ([searching]) the keyboard is below, the right side switches from "Settings" to "Cancel"; the search box is still the same piece of glass, no grey background swap.
 * When there is no search index ([canSearch] is false) only the new conversation remains, aligned right.
 */
@Composable
internal fun DrawerBottomBar(
    haze: HazeState,
    searching: Boolean,
    canSearch: Boolean,
    query: String,
    onQueryChange: (String) -> Unit,
    onFocusChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    settingsDot: Boolean,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth()
            // The outer edges of the search box and settings are as wide as the current conversation's light grey background
            .padding(start = DrawerRowOuter, end = DrawerRowOuter, top = 8.dp, bottom = 12.dp)
            .testTag("drawer-bottom"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
    ) {
        if (canSearch) {
            val source = remember { MutableInteractionSource() }
            DrawerSearchField(
                query, onQueryChange,
                Modifier.weight(1f).glass(haze, PillShape, source),
                onFocusChange = onFocusChange,
                interactionSource = source,
            )
        }
        if (searching) {
            DrawerSearchCancel(haze, onCancel)
        } else {
            // Settings in the bottom-right corner: least used, but people look for it at the bottom
            SettingsButton(haze, dot = settingsDot, onClick = onSettings)
        }
    }
}

/** The "Cancel" on the right in search state: a glass capsule of the same material as the search box, with text inside; tap to exit search. */
@Composable
private fun DrawerSearchCancel(haze: HazeState, onClick: () -> Unit) {
    val c = MikaTheme.colors
    val label = stringResource(R.string.cancel)
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.height(DrawerBottomHeight).glass(haze, PillShape, source)
            .clickable(source, indication = null, role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = 18.dp)
            .testTag("drawer-search-cancel"),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MikaType.Body.copy(fontWeight = FontWeight.Medium), color = c.ink, maxLines = 1)
    }
}

/**
 * A piece of glass: content behind is blurred and brightened (Android 12+; older systems lack this blur, falling back to a nearly opaque background).
 * In light mode the glass is slightly grey, otherwise white glass on a white background has no visible edge; a white highlight on top, an extremely thin dark edge at the bottom, and a shadow layer underneath to make it float.
 * Shrinks a little when pressed, springs back on release.
 */
@Composable
internal fun Modifier.glass(haze: HazeState, shape: Shape, interaction: InteractionSource): Modifier {
    val c = MikaTheme.colors
    val dark = c.bg.luminance() < 0.5f
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.955f else 1f, spring(dampingRatio = 0.5f, stiffness = 600f), label = "glass-press")
    val style = remember(c.bg, c.surface, dark) {
        HazeStyle(
            backgroundColor = c.bg,
            // Light mode is white glass: no grey tint, separated from the white background by a thin line and two light shadows; larger blur so text scrolled behind becomes just a soft wash of colour
            tints = listOf(HazeTint(if (dark) c.surface.copy(alpha = 0.55f) else Color.White.copy(alpha = 0.78f))),
            blurRadius = 22.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(if (dark) c.surface.copy(alpha = 0.94f) else Color.White.copy(alpha = 0.96f)),
        )
    }
    val glow = Color.White.copy(alpha = if (dark) 0.10f else 0.35f)
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .then(
            if (dark) {
                Modifier.shadow(14.dp, shape, ambientColor = Color.Black.copy(alpha = 0.5f), spotColor = Color.Black.copy(alpha = 0.6f))
            } else {
                // One large, faint shadow for airiness, one tight small shadow to make it float; both very light, so the bottom isn't greyed out
                Modifier
                    .shadow(14.dp, shape, ambientColor = Color.Black.copy(alpha = 0.03f), spotColor = Color.Black.copy(alpha = 0.10f))
                    .shadow(2.dp, shape, ambientColor = Color.Black.copy(alpha = 0.05f), spotColor = Color.Black.copy(alpha = 0.10f))
            },
        )
        .clip(shape)
        .hazeEffect(haze, style)
        .drawBehind {
            drawRect(
                Brush.radialGradient(
                    listOf(glow, Color.Transparent),
                    center = Offset(size.width * 0.28f, -size.height * 0.1f),
                    radius = maxOf(size.width * 0.6f, size.height),
                ),
            )
        }
        .then(
            if (dark) {
                Modifier.border(
                    1.dp,
                    Brush.linearGradient(0f to Color.White.copy(alpha = 0.32f), 0.4f to Color.White.copy(alpha = 0.06f), 0.65f to Color.White.copy(alpha = 0.02f), 1f to Color.White.copy(alpha = 0.22f)),
                    shape,
                )
            } else {
                // A uniform thin light-grey line to separate it on a white background; consistent with the light glass stroke in Glass.kt
                Modifier.border(0.5.dp, Color.Black.copy(alpha = 0.12f), shape)
            },
        )
}
