package com.wangzan101.mika.chat.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.ui.components.keepsKeyboard
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaMotion
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalTime

/**
 * Empty dialogue: The top is the App Nebula, the bottom is a greeting, a value proposition and an example of following Nebula (promotions are published first in order)。
 *When the keyboard pops up, the nebula stops and fades, and a row of examples appears above the input box while it is still empty. Click the icon in the example or nebula and fill in the prompt word. box。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmptyState(
    conversation: String?,
    modifier: Modifier = Modifier,
    reduceMotion: Boolean = false,
    inputEmpty: Boolean = true,
    /** The input box has focus at the moment: the suggestion bar begins to retreat the moment it loses focus, without waiting for the keyboard closing animation to finish.*/
    fieldFocused: Boolean = false,
    onPick: (RecommendedTask) -> Unit,
) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val hour = remember(conversation) { LocalTime.now().hour }
    // Each time you open a space, the dialogue changes to a different arrangement.
    val seed = remember(conversation) { System.nanoTime() }
    val ideas by produceState<EmptyIdeas?>(null, seed) {
        value = withContext(Dispatchers.IO) { loadEmptyIdeas(context, kotlin.random.Random(seed)) }
    }
    val density = LocalDensity.current
    // The target height of the keyboard animation: when it starts to retract, it first changes to 0 (the focus is still there), the suggestion bar retreats at this moment, and is placed together with the animation of retracting the keyboard.
    val keyboardStaying = WindowInsets.imeAnimationTarget.getBottom(density) > 0
    // Typing: There is focus and the keyboard is not closed. Nebula dimming and the suggestion bar use the same signal, and are activated together when the focus is exited, without waiting for the keyboard to be closed.
    val active = fieldFocused && keyboardStaying
    val dim by animateFloatAsState(if (active) 0.32f else 1f, if (reduceMotion) snap() else tween(360, easing = MikaMotion.Decelerate), label = "nebula-dim")
    var linked by remember(conversation) { mutableStateOf<Linked?>(null) }
    Column(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().graphicsLayer { alpha = dim }) {
            ideas?.takeIf { it.apps.isNotEmpty() }?.let { all ->
                // Nebula appears only after the icon is read: fade in and slightly zoom in, no frame pops out
                val enter = remember(all) { Animatable(if (reduceMotion) 1f else 0f) }
                LaunchedEffect(all) { enter.animateTo(1f, tween(520)) }
                AppNebula(
                    all.apps, all.promos, paused = active, reduceMotion = reduceMotion,
                    onShow = { idea, promo, tint -> linked = Linked(idea, promo) },
                    onTap = { app -> app.idea?.let { onPick(it.task) } },
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        alpha = enter.value
                        scaleX = 0.96f + 0.04f * enter.value
                        scaleY = scaleX
                    },
                )
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 24.dp).graphicsLayer { alpha = 0.35f + 0.65f * (dim - 0.32f) / 0.68f },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(ChatCopy.greeting(hour), style = EmptyGreeting, color = c.ink, textAlign = TextAlign.Center)
            Text(ChatCopy.EMPTY_VALUE, Modifier.padding(top = 6.dp), style = EmptyLead, color = c.ink3, textAlign = TextAlign.Center)
            Box(Modifier.padding(top = 16.dp).heightIn(min = 40.dp), contentAlignment = Alignment.Center) {
                LinkedIdea(linked, reduceMotion) { l ->
                    l.promo?.let { PromoSeen.mark(context, it.id) }
                    onPick(l.idea.task)
                }
            }
        }
        Spacer(Modifier.weight(0.2f))
        val suggestions = ideas?.suggestions.orEmpty()
        AnimatedVisibility(fieldFocused && keyboardStaying && inputEmpty && suggestions.isNotEmpty(), enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Row(
                // The suggestion bar is part of the input: you can slide or click on it without closing the keyboard.
                Modifier.fillMaxWidth().keepsKeyboard().horizontalScroll(rememberScrollState()).padding(horizontal = ComposerInset).padding(bottom = 8.dp).testTag("empty-suggestions"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) { suggestions.forEach { Pill(it, onPick) } }
        }
    }
}

/** Greetings to the one below: Which App has just been opened by light is an example of it.*/
private data class Linked(val idea: Idea, val promo: Promo?)

@Composable
private fun LinkedIdea(linked: Linked?, reduceMotion: Boolean, onPick: (Linked) -> Unit) {
    val c = MikaTheme.colors
    AnimatedContent(
        linked,
        transitionSpec = {
            if (reduceMotion) EnterTransition.None togetherWith ExitTransition.None
            else (fadeIn(tween(320, delayMillis = 140)) + slideInVertically(tween(320, delayMillis = 140)) { it / 4 }) togetherWith fadeOut(tween(180))
        },
        contentAlignment = Alignment.Center,
        label = "linked-idea",
    ) { item ->
        if (item == null) return@AnimatedContent
        val shape = RoundedCornerShape(20.dp)
        Row(
            Modifier.widthIn(max = 340.dp).clip(shape)
                .background(c.fill)
                .clickable(role = Role.Button) { onPick(item) }
                .padding(start = 7.dp, end = 10.dp, top = 7.dp, bottom = 7.dp)
                .testTag("empty-linked-idea"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppMark(item.idea, 26.dp)
            Spacer(Modifier.width(8.dp))
            Text(item.idea.task.title, Modifier.weight(1f, fill = false), style = MikaType.Hint, color = c.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Icon(MikaIcons.Chevron, null, Modifier.padding(start = 4.dp).size(12.dp), tint = c.ink3)
        }
    }
}

/** App icon; when the app is not on the phone, a line icon on a light grey background. */
@Composable
private fun AppMark(idea: Idea, size: androidx.compose.ui.unit.Dp, tile: Color = MikaTheme.colors.fill) {
    val c = MikaTheme.colors
    val shape = RoundedCornerShape(size * 0.26f)
    val app = idea.app
    if (app != null) {
        Image(app, null, Modifier.size(size).clip(shape))
    } else {
        val site = idea.site
        Box(Modifier.size(size).clip(shape).background(tile), contentAlignment = Alignment.Center) {
            // Website marks are monochrome and follow the text color, turning white automatically in dark mode
            if (site != null) Icon(painterResource(site), null, Modifier.size(size * 0.58f), tint = c.ink)
            else Icon(idea.fallback, null, Modifier.size(size * 0.5f), tint = c.ink2)
        }
    }
}

/** An example: App icon + one sentence.*/
@Composable
private fun Pill(idea: Idea, onPick: (RecommendedTask) -> Unit) {
    val c = MikaTheme.colors
    Row(
        Modifier.height(40.dp).clip(CircleShape).background(c.fill)
            .clickable(role = Role.Button) { onPick(idea.task) }
            .padding(start = 7.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppMark(idea, 26.dp)
        Spacer(Modifier.width(8.dp))
        Text(idea.task.title, style = MikaType.Hint, color = c.ink, maxLines = 1)
    }
}

// ---------- Question and answer ----------
