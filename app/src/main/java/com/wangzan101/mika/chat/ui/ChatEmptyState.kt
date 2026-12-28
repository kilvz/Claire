package com.wangzan101.mika.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.R
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaType
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.ui.theme.MikaMotion
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalTime

/**
 * Empty conversation: centered horizontally and vertically between the top bar and the input field, two lines of greeting (time-based "Good morning" and "What would you like Claire to do?"), three examples below.
 * Examples are thin-outlined capsules with small gray line icons, no color on the whole page; the promo comes first, and once tapped it gives way to the case library.
 * When the keyboard rises the examples collapse, leaving only the greeting above the input field. Tapping an example fills the prompt into the input field.
 * When [onSkydive] is present, a little below the examples sits a fixed solid capsule with white text on black, "Use ChatGPT's Skydive in Claire":
 * visually distinct at a glance from the thin-outlined examples; tapping it does not fill the input field but goes straight to the Skydive page; before the first tap it carries a small "New" label.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmptyState(
    conversation: String?,
    modifier: Modifier = Modifier,
    reduceMotion: Boolean = false,
    /** The input field currently has focus: the examples return the moment focus is lost, without waiting for the keyboard-hide animation to finish. */
    fieldFocused: Boolean = false,
    onSkydive: (() -> Unit)? = null,
    onPick: (RecommendedTask) -> Unit,
) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val hour = remember(conversation) { LocalTime.now().hour }
    // A new set each time an empty conversation is opened
    val seed = remember(conversation) { System.nanoTime() }
    val ideas by produceState(emptyList<Idea>(), seed) {
        value = withContext(Dispatchers.IO) { loadEmptyIdeas(context, kotlin.random.Random(seed)) }
    }
    // Target height of the keyboard animation: when it starts hiding it drops to 0 first (focus still held), and the examples return at that moment, animating in together with the keyboard hiding
    val keyboardStaying = WindowInsets.imeAnimationTarget.getBottom(LocalDensity.current) > 0
    val typing = fieldFocused && keyboardStaying
    Column(
        modifier.fillMaxSize().padding(horizontal = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(ChatCopy.greeting(hour), style = EmptyGreeting, color = c.ink, textAlign = TextAlign.Center)
        Text(ChatCopy.EMPTY_PROMPT, style = EmptyGreeting, color = c.ink, textAlign = TextAlign.Center)
        AnimatedVisibility(
            visible = !typing && ideas.isNotEmpty(),
            enter = if (reduceMotion) EnterTransition.None else fadeIn(tween(240, easing = MikaMotion.Decelerate)) + expandVertically(tween(320, easing = MikaMotion.Decelerate)),
            exit = if (reduceMotion) ExitTransition.None else fadeOut(tween(160)) + shrinkVertically(tween(320, easing = MikaMotion.Decelerate)),
        ) {
            Column(
                Modifier.padding(top = 26.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ideas.forEach { idea ->
                    IdeaChip(idea) {
                        idea.promoId?.let { PromoSeen.mark(context, it) }
                        onPick(idea.task)
                    }
                }
                if (onSkydive != null) {
                    val fresh = remember(conversation) { SKYDIVE_PROMO !in PromoSeen.all(context) }
                    Spacer(Modifier.height(8.dp))
                    SkydiveChip(fresh) {
                        PromoSeen.mark(context, SKYDIVE_PROMO)
                        onSkydive()
                    }
                }
            }
        }
    }
}

/** One example: a thin-outlined capsule with a small gray line icon on the left, ellipsized if it doesn't fit on one line. */
@Composable
private fun IdeaChip(idea: Idea, onClick: () -> Unit) {
    val c = MikaTheme.colors
    val shape = RoundedCornerShape(19.dp)
    Row(
        Modifier.widthIn(max = 340.dp).heightIn(min = 38.dp).clip(shape)
            .border(1.dp, c.hair, shape)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 12.dp, end = 15.dp, top = 8.dp, bottom = 8.dp)
            .testTag("empty-idea"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(idea.icon, null, Modifier.size(16.dp), tint = c.ink3)
        Spacer(Modifier.width(8.dp))
        Text(idea.task.title, style = EmptyIdeaText, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private const val SKYDIVE_PROMO = "skydive-entry"

/** Skydive entry: a solid capsule with white text on black, a finger icon on the left, and a small "New" label at the end until tapped. */
@Composable
private fun SkydiveChip(fresh: Boolean, onClick: () -> Unit) {
    val c = MikaTheme.colors
    val shape = RoundedCornerShape(20.dp)
    Row(
        Modifier.widthIn(max = 340.dp).heightIn(min = 40.dp)
            .shadow(8.dp, shape, ambientColor = Color.Black.copy(alpha = 0.10f), spotColor = Color.Black.copy(alpha = 0.14f))
            .clip(shape).background(c.ink)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 13.dp, end = 16.dp, top = 9.dp, bottom = 9.dp)
            .testTag("empty-skydive"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(MikaIcons.TouchControl, null, Modifier.size(17.dp), tint = c.bg)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.skydive_entry), style = EmptyIdeaText.copy(fontWeight = FontWeight.Medium), color = c.bg,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        if (fresh) {
            Spacer(Modifier.width(7.dp))
            Text(stringResource(R.string.skydive_entry_new), style = MikaType.Hint.copy(fontSize = 10.sp, lineHeight = 13.sp, fontWeight = FontWeight.SemiBold),
                color = c.ink, modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(c.bg).padding(horizontal = 5.dp, vertical = 1.dp))
        }
    }
}

// ---------- Question and answer ----------
