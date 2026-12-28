package com.wangzan101.mika.skydive.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.R
import com.wangzan101.mika.skydive.SkydiveController
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.MikaButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Skydive sign-in page (design mockup `docs/design/prototypes/2026-12-21-skydive-home-entry.html`):
 * A small virtual screen on top, a finger moves and taps inside it, showing what it does first; three lines below explain how to use it, how to stop it, and whose quota it uses;
 * The button sits at the bottom within thumb reach. The whole page is black and white; only the finger in the small screen moves.
 * - [busy]: signing in via the browser, the button turns light gray with a small spinner, and a "Cancel" below;
 * - Last sign-in failed: a red line under the button gives the reason, and the button becomes "Try again";
 * - [noPlan]: ChatGPT rejected this account (403). The account has no Skydive and the Claire version is too old, the server returns the same,
 *   so the copy mentions both and does not assert it is a plan issue; the primary button is "Reconnect", and "Use another account" is a small line below.
 */
@Composable
internal fun SkydiveSignInPage(busy: Boolean, noPlan: Boolean) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val problem by SkydiveController.problem.collectAsState()
    val failed = problem != null && !busy && !noPlan
    Column(
        Modifier.fillMaxSize().padding(top = 50.dp, start = 28.dp, end = 28.dp, bottom = 22.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            MiniScreen()
            Spacer(Modifier.height(26.dp))
            Text(
                stringResource(if (noPlan) R.string.skydive_noplan_title else R.string.skydive_signin_title),
                style = MikaType.Title.copy(fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold), color = c.ink, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(if (noPlan) R.string.skydive_noplan_body else R.string.skydive_signin_body),
                style = MikaType.Caption.copy(fontSize = 14.sp, lineHeight = 21.sp), color = c.ink2, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(22.dp))
            Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Point(MikaIcons.Mic, null, stringResource(R.string.skydive_signin_say), stringResource(R.string.skydive_signin_say_eg))
                Point(null, { PauseBars() }, stringResource(R.string.skydive_signin_pause), stringResource(R.string.skydive_signin_pause_eg))
                Point(MikaIcons.Person, null, stringResource(R.string.skydive_signin_own), stringResource(R.string.skydive_signin_own_eg))
            }
        }
        Spacer(Modifier.height(16.dp))
        if (busy) {
            BusyPill(stringResource(R.string.skydive_signin_running))
            Text(
                stringResource(R.string.cancel), style = MikaType.Caption, color = c.ink,
                modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) { SkydiveController.cancelSignIn() }
                    .padding(horizontal = 12.dp, vertical = 8.dp).testTag("skydive-signin-cancel"),
            )
        } else {
            val label = when {
                noPlan -> R.string.skydive_reconnect
                failed -> R.string.skydive_signin_retry
                else -> R.string.skydive_signin_button
            }
            MikaButton(
                stringResource(label),
                { if (noPlan) SkydiveController.connect(context) else SkydiveController.signIn(context) },
                size = ButtonSize.Large, modifier = Modifier.fillMaxWidth().testTag("skydive-primary"),
            )
            if (noPlan) Text(
                stringResource(R.string.skydive_switch_account), style = MikaType.Caption, color = c.ink,
                modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button) { SkydiveController.signOut(context); SkydiveController.signIn(context) }
                    .padding(horizontal = 12.dp, vertical = 8.dp).testTag("skydive-switch-account"),
            ) else Text(
                if (failed) problem.orEmpty() else stringResource(R.string.skydive_signin_note),
                style = MikaType.Caption, color = if (failed) c.bad else c.ink3, textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 12.dp, bottom = 8.dp),
            )
        }
    }
}

/** One explanation row: a small icon on a light gray circle on the left, a sentence on the right, and a gray example or note below. */
@Composable
private fun Point(icon: ImageVector?, custom: (@Composable () -> Unit)?, title: String, sub: String) {
    val c = MikaTheme.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(30.dp).clip(CircleShape).background(c.fill), contentAlignment = Alignment.Center) {
            if (icon != null) Icon(icon, null, Modifier.size(16.dp), tint = c.ink) else custom?.invoke()
        }
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MikaType.Caption.copy(fontSize = 14.sp, lineHeight = 20.sp), color = c.ink)
            Text(sub, style = MikaType.Hint.copy(fontSize = 12.5.sp), color = c.ink3)
        }
    }
}

@Composable
private fun PauseBars() {
    val ink = MikaTheme.colors.ink
    Canvas(Modifier.size(14.dp)) {
        val w = size.width * 0.26f
        val r = CornerRadius(w * 0.35f)
        drawRoundRect(ink, Offset(size.width * 0.14f, size.height * 0.08f), Size(w, size.height * 0.84f), r)
        drawRoundRect(ink, Offset(size.width * 0.60f, size.height * 0.08f), Size(w, size.height * 0.84f), r)
    }
}

/** Signing in: light gray capsule, small spinner and a sentence; not clickable. */
@Composable
private fun BusyPill(text: String) {
    val c = MikaTheme.colors
    val spin by rememberInfiniteTransition(label = "spin").animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "spin")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(26.dp)).background(c.fill),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(16.dp).rotate(if (MikaTheme.reduceMotion) 0f else spin)) {
            drawCircle(c.hair, style = Stroke(2.dp.toPx()))
            drawArc(c.ink, -90f, 90f, false, style = Stroke(2.dp.toPx()))
        }
        Spacer(Modifier.width(10.dp))
        Text(text, style = MikaType.Body, color = c.ink)
    }
}

/**
 * Small virtual screen: light gray background, search bar, 3×4 grid of icons; a small black arrow moves between cells, and when it lands that cell turns black with a ripple ring.
 * With reduced motion the arrow stays on the first cell.
 */
@Composable
private fun MiniScreen() {
    val c = MikaTheme.colors
    val reduce = MikaTheme.reduceMotion
    val spots = remember { listOf(0, 1, 5, 6, 10, 2) }
    var at by remember { mutableIntStateOf(0) }
    val x = remember { Animatable(0f) }
    val y = remember { Animatable(0f) }
    val ripple = remember { Animatable(1f) }
    var lit by remember { mutableIntStateOf(-1) }
    LaunchedEffect(reduce) {
        if (reduce) { lit = spots[0]; return@LaunchedEffect }
        while (true) {
            val cell = spots[at % spots.size]
            lit = -1
            coroutineScope {
                launch { x.animateTo((cell % 3).toFloat(), tween(1000)) }
                y.animateTo((cell / 3).toFloat(), tween(1000))
            }
            lit = cell
            ripple.snapTo(0f)
            ripple.animateTo(1f, tween(600))
            delay(500)
            at++
        }
    }
    val tile = Color(0xFFD9DADF)
    Box(
        Modifier.size(width = 150.dp, height = 300.dp)
            .shadow(16.dp, RoundedCornerShape(20.dp), ambientColor = Color.Black.copy(alpha = 0.08f), spotColor = Color.Black.copy(alpha = 0.08f))
            .clip(RoundedCornerShape(20.dp)).background(Color(0xFFEDEEF1)).border(0.5.dp, c.hair, RoundedCornerShape(20.dp)),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val u = size.width / 150f
            drawRoundRect(Color.White, Offset(12 * u, 22 * u), Size(126 * u, 20 * u), CornerRadius(10 * u))
            val cell = 28 * u
            fun origin(i: Int) = Offset((14 + 46f * (i % 3) + (46 - 28) / 2f - 4) * u, (58 + 44f * (i / 3)) * u)
            for (i in 0 until 12) drawRoundRect(if (i == lit) c.ink else tile, origin(i), Size(cell, cell), CornerRadius(8 * u))
            // Arrow tip is at the cell center
            val tip = Offset((14 + 46f * x.value + 14) * u, (58 + 44f * y.value + 14) * u)
            if (ripple.value < 1f) drawCircle(c.ink.copy(alpha = 0.45f * (1 - ripple.value)), radius = (5 + 13 * ripple.value) * u, center = tip, style = Stroke(1.5f * u))
            val p = Path().apply {
                moveTo(tip.x, tip.y); lineTo(tip.x + 11 * u, tip.y + 6.5f * u); lineTo(tip.x + 6 * u, tip.y + 7.5f * u); lineTo(tip.x + 4 * u, tip.y + 12.5f * u); close()
            }
            drawPath(p, Color.White, style = Stroke(2.4f * u, join = StrokeJoin.Round))
            drawPath(p, c.ink)
        }
    }
}
