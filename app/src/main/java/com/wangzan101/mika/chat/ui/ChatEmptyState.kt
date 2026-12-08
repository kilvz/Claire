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
 * 空对话:上面是 App 星云,下面是问候、一句价值主张和一条跟着星云换的示例(推广按顺序最先出)。
 * 键盘弹起时星云停下变淡,输入框还空着就在它上方出一排示例。点示例或星云里的图标,把提示词填进输入框。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EmptyState(
    conversation: String?,
    modifier: Modifier = Modifier,
    reduceMotion: Boolean = false,
    inputEmpty: Boolean = true,
    /** 输入框此刻有焦点:失焦的那一刻建议栏就开始退,不等收键盘的动画放完。 */
    fieldFocused: Boolean = false,
    onPick: (RecommendedTask) -> Unit,
) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val hour = remember(conversation) { LocalTime.now().hour }
    // 每次打开一个空对话换一种排法
    val seed = remember(conversation) { System.nanoTime() }
    val ideas by produceState<EmptyIdeas?>(null, seed) {
        value = withContext(Dispatchers.IO) { loadEmptyIdeas(context, kotlin.random.Random(seed)) }
    }
    val density = LocalDensity.current
    // 键盘动画的目标高度:开始收起时它先变 0(焦点还在),建议栏跟着这一刻退,和收键盘的动画一起放
    val keyboardStaying = WindowInsets.imeAnimationTarget.getBottom(density) > 0
    // 正在输入:有焦点且键盘没在收。星云变暗和建议栏用同一个信号,退出聚焦时一起动,不等键盘收完
    val active = fieldFocused && keyboardStaying
    val dim by animateFloatAsState(if (active) 0.32f else 1f, if (reduceMotion) snap() else tween(360, easing = MikaMotion.Decelerate), label = "nebula-dim")
    var linked by remember(conversation) { mutableStateOf<Linked?>(null) }
    Column(modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth().graphicsLayer { alpha = dim }) {
            ideas?.takeIf { it.apps.isNotEmpty() }?.let { all ->
                // 图标读完才有星云:淡入并微微放大,不一帧蹦出来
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
                // 建议栏是输入的一部分:在上面滑动、点选都不收起键盘
                Modifier.fillMaxWidth().keepsKeyboard().horizontalScroll(rememberScrollState()).padding(horizontal = ComposerInset).padding(bottom = 8.dp).testTag("empty-suggestions"),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) { suggestions.forEach { Pill(it, onPick) } }
        }
    }
}

/** 问候下面那条:哪个 App 刚被光线打开,就是它的示例。 */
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

/** 一颗示例:App 图标 + 一句话。 */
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
