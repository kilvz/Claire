package com.wangzan101.mika.ui.components

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.ui.theme.MikaColors
import com.wangzan101.mika.ui.theme.MikaTheme
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/**
 * All the material parameters of one glass surface. blur is in dp, tint is overlay coverage 0..1,
 * refraction / dispersion / saturation / rim are for hero refraction (see the UpdateGlassSurface shader).
 */
@Stable
data class GlassMaterial(
    val blur: Float,
    val tint: Float,
    val refraction: Float = 0f,
    val dispersion: Float = 0f,
    val saturation: Float = 1.3f,
    val rim: Float = 0f,
    val specular: Float = 0.4f,
    /** Corner radius (dp) of the refraction lens; must match [shape]'s corner radius so edge refraction hugs the edge. */
    val radius: Float = 0f,
    /** Brightness gain of refraction. */
    val brightness: Float = 1f,
    /** Backdrop color of refraction in dark mode. */
    val darkBackdrop: Color = Color(0xFF172C29),
)

/** Input bar / bottom bar / floating button. */
val GlassBarMaterial = GlassMaterial(blur = 22f, tint = 0.55f, specular = 0.35f)

/** Small glass blocks, capsules, buttons. */
val GlassSurfaceMaterial = GlassMaterial(blur = 26f, tint = 0.5f, specular = 0.5f)

/** Cards / grouped panels: a bit more solid to keep text readable. */
val GlassPanelMaterial = GlassMaterial(blur = 24f, tint = 0.62f, specular = 0.4f)

/** Hero surfaces (status card, dialogs): real refraction + dispersion. radius 16 matches MikaShapes.Card. */
val GlassHeroMaterial = GlassMaterial(
    blur = 12f, tint = 0.42f, refraction = 1.35f, dispersion = 0.18f, saturation = 1.45f, rim = 24f, specular = 0.5f,
    radius = 16f, brightness = 1.08f, darkBackdrop = Color(0xFF16161A),
)

/**
 * Haze state shared by one glass surface. At the screen root, after `remember { HazeState() }`, provide it with
 * `CompositionLocalProvider(LocalGlassHaze provides it)` and add `.hazeSource(it)` to background content;
 * [MikaGlass] picks it up from the nearest scope, so no glass surface needs to pass backdrop.
 */
val LocalGlassHaze = staticCompositionLocalOf<HazeState?> { null }

/**
 * Backdrop layer for hero refraction. PageBackground records the page background into [GlassBackdrop] and provides it,
 * and [MikaGlass]'s Hero material picks it up from the nearest scope for refraction; non-refracting surfaces are unaffected.
 */
val LocalGlassBackdrop = staticCompositionLocalOf<GlassBackdrop?> { null }

/**
 * Unified glass surface: Haze background blur + overlay + specular highlight edge + top glow + floating shadow + press bounce.
 * [haze] explicitly passes which glass source; if omitted, [LocalGlassHaze] is used (provided at theme root, source recorded by PageBackground).
 * If neither exists (or the system is < Android 12, where Haze falls back automatically), it falls back to a solid color, never a white box.
 * [backdrop] explicitly passes the refraction backdrop; if omitted, [LocalGlassBackdrop] is used. When [material.refraction] > 0 and
 * a backdrop exists and the system is ≥ Android 13, real refraction + dispersion is used; otherwise it falls back to blur.
 */
@Composable
fun MikaGlass(
    shape: Shape,
    material: GlassMaterial,
    modifier: Modifier = Modifier,
    haze: HazeState? = null,
    backdrop: GlassBackdrop? = null,
    interaction: InteractionSource? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val effectiveHaze = haze ?: LocalGlassHaze.current
    val effectiveBackdrop = backdrop ?: LocalGlassBackdrop.current
    val c = MikaTheme.colors
    val dark = c.isDark
    val pressed = if (interaction != null) interaction.collectIsPressedAsState().value else false
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.955f else 1f,
        animationSpec = spring(dampingRatio = 0.5f, stiffness = 600f),
        label = "mika-glass-press",
    )

    Box(
        modifier
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .shadow(
                14.dp, shape, clip = false,
                ambientColor = Color.Black.copy(alpha = if (dark) 0.5f else 0.06f),
                spotColor = Color.Black.copy(alpha = if (dark) 0.6f else 0.16f),
            ),
    ) {
        if (material.refraction > 0f && effectiveBackdrop != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            RefractionSurface(effectiveBackdrop, material, shape, c, content)
        } else {
            Box(Modifier.glassSurface(effectiveHaze, c, material, shape), content = content)
        }
    }
}

/**
 * Visual layer of glass: clip + blur (or solid color) + top glow + specular highlight edge.
 * Shared by [MikaGlass] and [cardSurface], so all glass in the app comes from the same engine.
 */
internal fun Modifier.glassSurface(haze: HazeState?, c: MikaColors, material: GlassMaterial, shape: Shape): Modifier = composed {
    val dark = c.isDark
    val style = remember(c.bg, c.surface, dark, material) {
        HazeStyle(
            backgroundColor = c.bg,
            tints = listOf(HazeTint(if (dark) c.surface.copy(alpha = material.tint) else Color.White.copy(alpha = material.tint))),
            blurRadius = material.blur.dp,
            noiseFactor = 0f,
            fallbackTint = HazeTint(if (dark) c.surface.copy(alpha = 0.94f) else Color.White.copy(alpha = 0.96f)),
        )
    }
    this
        .clip(shape)
        .then(if (haze != null) Modifier.hazeEffect(haze, style) else Modifier.background(if (dark) c.surface else c.glass))
        .drawBehind {
            val glow = Color.White.copy(alpha = if (dark) 0.10f else material.specular)
            drawRect(
                Brush.radialGradient(
                    listOf(glow, Color.Transparent),
                    center = Offset(size.width * 0.28f, -size.height * 0.1f),
                    radius = maxOf(size.width * 0.6f, size.height),
                ),
            )
        }
        .then(if (dark) Modifier.border(1.dp, darkEdgeBrush(), shape) else Modifier.border(0.5.dp, lightEdgeBrush(), shape))
}

/**
 * Real refraction for hero surfaces: refract + disperse the background recorded in [GlassBackdrop] with a RuntimeShader (Android 13+),
 * then overlay the tint and top glow. Structure matches UpdateGlassSurface.
 */
@Composable
private fun RefractionSurface(
    backdrop: GlassBackdrop,
    material: GlassMaterial,
    shape: Shape,
    c: MikaColors,
    content: @Composable BoxScope.() -> Unit,
) {
    val dark = c.isDark
    val base = if (dark) material.darkBackdrop else Color(0xFFF1F1F4)
    val tint = if (dark) Color(0xFF0C1028) else Color.White
    var origin by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier
            .clip(shape)
            .onGloballyPositioned { origin = it.positionInRoot() }
            .border(if (dark) 1.dp else 0.5.dp, if (dark) darkEdgeBrush() else lightEdgeBrush(), shape),
    ) {
        Box(
            Modifier.matchParentSize()
                .graphicsLayer {
                    renderEffect = if (size.width > 0f && size.height > 0f) {
                        refractedEffect(material, size.width, size.height, density, base, dark)
                    } else null
                    clip = true
                }
                .drawBehind {
                    val delta = backdrop.origin - origin
                    translate(delta.x, delta.y) { drawLayer(backdrop.layer) }
                },
        )
        Box(Modifier.matchParentSize().background(tint.copy(alpha = material.tint)))
        Box(
            Modifier.matchParentSize().drawBehind {
                drawRect(
                    Brush.radialGradient(
                        listOf(Color.White.copy(alpha = 0.23f), Color.Transparent),
                        center = Offset.Zero,
                        radius = size.width * 0.82f,
                    ),
                )
            },
        )
        content()
    }
}

@RequiresApi(33)
private fun refractedEffect(
    material: GlassMaterial,
    width: Float,
    height: Float,
    density: Float,
    base: Color,
    dark: Boolean,
): androidx.compose.ui.graphics.RenderEffect {
    val shader = RuntimeShader(GLASS_SHADER).apply {
        setFloatUniform("extent", width, height)
        setFloatUniform("lens", material.radius * density, material.rim * density, material.refraction, material.dispersion)
        setFloatUniform("filter", material.saturation, material.brightness)
        setFloatUniform("backdropTone", base.red, base.green, base.blue, if (dark) 0.095f else 0.12f)
    }
    val refraction = RenderEffect.createRuntimeShaderEffect(shader, "image")
    val blur = material.blur * density
    return RenderEffect.createChainEffect(
        refraction,
        RenderEffect.createBlurEffect(blur, blur, android.graphics.Shader.TileMode.CLAMP),
    ).asComposeRenderEffect()
}

/** Light glass edge: a uniform thin light-gray line that separates glass on white backgrounds; the body stays white. */
private fun lightEdgeBrush(): Brush = SolidColor(Color.Black.copy(alpha = 0.12f))

private fun darkEdgeBrush(): Brush = Brush.linearGradient(
    0f to Color.White.copy(alpha = 0.32f),
    0.4f to Color.White.copy(alpha = 0.06f),
    0.65f to Color.White.copy(alpha = 0.02f),
    1f to Color.White.copy(alpha = 0.22f),
)
