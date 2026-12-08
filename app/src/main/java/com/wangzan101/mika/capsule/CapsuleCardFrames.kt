package com.wangzan101.mika.capsule

import kotlinx.coroutines.delay

import androidx.compose.runtime.produceState

import com.wangzan101.mika.chat.ui.KeptPageCopy

import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.task.ConfirmationCopy
import com.wangzan101.mika.task.jumpTarget
import com.wangzan101.mika.chat.ui.ScreenCopy
import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.settings.TaskTemplate
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.MikaLogo
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme

/** The card's base: exactly [height] tall when [fixed] (conversation card), otherwise sized to content up to [height] (task card). */
@Composable
internal fun CardFrame(height: Dp, fixed: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val c = MikaTheme.colors
    Column(
        Modifier.testTag("capsule-card").width(cardWidth()).then(if (fixed) Modifier.height(height) else Modifier.heightIn(max = height))
            .glass(c, CardShape, need = false).padding(12.dp),
        content = content,
    )
}

/** Title bar (holding it drags the card, see [CapsuleCard]'s onHandle): Claire logo on the left, title and state in the middle, collapse on the right. */
@Composable
internal fun Header(title: String, sub: String, actions: CardActions, handle: Modifier) {
    val c = MikaTheme.colors
    Row(handle.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MikaLogo(28.dp, corner = 14.dp)
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(title, style = Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = Sub, color = c.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(MikaIcons.Power, tr(R.string.quit_title), actions::askQuit)
        IconButton(MikaIcons.Close, CardCopy.COLLAPSE, actions::collapse)
    }
}

/** The words used as the title in the title bar: remove quotes, web page descriptions, etc., and cut off [TITLE_MAX] units if it is too long, without cutting a character in half.*/
internal fun cardTitle(raw: String?): String = ScreenCopy.plain(raw.orEmpty()).let { if (it.length > TITLE_MAX) it.takeWhole(TITLE_MAX) + "…" else it }

/** The title bar of the idle card: "Chat with "..." · New conversation" or "New conversation · Continue with the last chat"; when there is no conversation, there is only "New conversation".*/
@Composable
internal fun IdleHeader(card: CardView.Chat, actions: CardActions, handle: Modifier) {
    val c = MikaTheme.colors
    val continuing = !card.fresh && card.conversationId != null
    Row(handle.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        MikaLogo(28.dp, corner = 14.dp)
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (continuing) tr(R.string.card_continuing, cardTitle(card.title)) else CardCopy.NEW_CHAT,
                Modifier.weight(1f, fill = false), style = Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (card.conversationId != null) {
                Text(" · ", style = Sub, color = c.ink3)
                TextLink(if (continuing) CardCopy.NEW_CHAT else CardCopy.CONTINUE_LAST) { actions.freshChat(continuing) }
            }
        }
        IconButton(MikaIcons.Power, tr(R.string.quit_title), actions::askQuit)
        IconButton(MikaIcons.Close, CardCopy.COLLAPSE, actions::collapse)
    }
}

@Composable
private fun IconButton(icon: ImageVector, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(32.dp).clip(MikaShapes.Pill).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = MikaTheme.colors.ink3)
    }
}

/**
 * The "quit completely" confirmation: after the power button in the title bar is tapped it replaces the card content. It spells out what will happen: background tasks stop, the capsule and the notification go away,
 * and Claire comes back the next time it is opened. "Cancel" returns to the previous card, "Quit" is handed to [CardActions.quit].
 * The card is sized to content: at least as tall as a task card and no taller than [height].
 */
@Composable
internal fun QuitCard(actions: CardActions, height: Dp = Dp.Unspecified) {
    val c = MikaTheme.colors
    val quitLabel = tr(R.string.quit_title)
    CardFrame(height, fixed = false) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MikaLogo(28.dp, corner = 14.dp)
            Text(tr(R.string.quit_title), Modifier.weight(1f), style = Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(MikaIcons.Close, CardCopy.COLLAPSE, actions::collapse)
        }
        Text(tr(R.string.quit_confirm_body), Modifier.padding(top = 10.dp), style = Body, color = c.ink2)
        Row(Modifier.padding(top = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.weight(1f).height(40.dp).testTag("capsule-quit-cancel").clip(MikaShapes.Pill).background(c.fill)
                    .clickable(role = Role.Button, onClickLabel = tr(R.string.cancel)) { actions.cancelQuit() },
                contentAlignment = Alignment.Center,
            ) { Text(tr(R.string.cancel), style = Strong, color = c.ink) }
            // Same as "Close page": pale red background with red text, kept apart from the other actions
            Box(
                Modifier.weight(1f).height(40.dp).testTag("capsule-quit").clip(MikaShapes.Pill).background(c.badSoft)
                    .clickable(role = Role.Button, onClickLabel = quitLabel) { actions.quit() },
                contentAlignment = Alignment.Center,
            ) { Text(tr(R.string.quit_confirm_action), style = Strong, color = c.bad) }
        }
    }
}

/**
 *A small list of frequently used tasks (click "Common Tasks" in the fan): replace the card content like [QuitCard], according to the content height and highest [height], if it cannot be placed, the list will be itself scroll。
 * Each line is the task title. What will happen if you write a dot on the right ("Send directly" or "Fill in first and then send", see [CapsuleLauncher.savedAction]), click on a line and give it to [onPick];
 *If there is no one, say something and provide an entry ([onManage]) to add in Mika. Each line under the reading screen is a button, read the title and the one on the right sentence。
 */
@Composable
internal fun SavedCard(
    tasks: List<RecommendedTask>, onPick: (RecommendedTask) -> Unit, onManage: () -> Unit, onClose: () -> Unit, height: Dp = Dp.Unspecified,
) {
    val c = MikaTheme.colors
    CardFrame(height, fixed = false) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MikaLogo(28.dp, corner = 14.dp)
            Text(tr(R.string.recommendations_title), Modifier.weight(1f), style = Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(MikaIcons.Close, CardCopy.COLLAPSE, onClose)
        }
        if (tasks.isEmpty()) {
            Text(tr(R.string.capsule_arc_saved_empty), Modifier.padding(top = 10.dp), style = Body, color = c.ink2)
            Box(Modifier.padding(top = 12.dp).testTag("capsule-saved-add")) { Action(tr(R.string.capsule_arc_saved_add), ButtonKind.Tonal, onManage) }
        } else Column(Modifier.testTag("capsule-saved").padding(top = 6.dp).weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            tasks.forEachIndexed { i, task ->
                if (i > 0) Box(Modifier.fillMaxWidth().height(1.dp).background(c.hair))
                val fill = CapsuleLauncher.savedAction(task) == SavedAction.Fill
                Row(
                    // clickable combines a line of words into a button
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(MikaShapes.Chip).clickable(role = Role.Button) { onPick(task) }
                        .padding(horizontal = 4.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(task.title, Modifier.weight(1f), style = Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        tr(if (fill) R.string.capsule_arc_saved_fill else R.string.capsule_arc_saved_send),
                        style = Sub, color = if (fill) c.accent else c.ink3, maxLines = 1,
                    )
                }
            }
        }
    }
}

/**
 *Fill in the blank of a common task (click the "Fill first and then send" row in the list, or change to the fixed four-slot one): replace the card with [SavedCard].。
 *Each item to be filled in has an input box with a name. The rules are the same as the filling box on the dialog page ([SavedFill]): each item must be filled in before the send button can be clicked, and a completed prompt will be sent.Words。
 *[focusable] means that the card window can take focus at the moment (see [CapsuleController.openInput]): when it can take it, the first frame takes the focus and the keyboard plays;
 *When a certain frame gets focus [onFocus] allows the window to get focus。
 */
@Composable
internal fun FillCard(
    fill: SavedFill, focusable: Boolean, onValue: (Int, String) -> Unit, onFocus: () -> Unit, onSend: () -> Unit, onClose: () -> Unit,
    height: Dp = Dp.Unspecified,
) {
    val c = MikaTheme.colors
    val first = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    CardFrame(height, fixed = false) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            MikaLogo(28.dp, corner = 14.dp)
            Text(fill.task.title, Modifier.weight(1f), style = Title, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            IconButton(MikaIcons.Close, CardCopy.COLLAPSE, onClose)
        }
        Column(Modifier.testTag("capsule-fill").padding(top = 8.dp).weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            val last = fill.fields.lastIndex
            fill.fields.forEachIndexed { i, field ->
                MikaTextField(
                    fill.values[i], { onValue(i, it) },
                    Modifier.fillMaxWidth().padding(top = if (i == 0) 0.dp else 8.dp).testTag("capsule-fill-$i")
                        .then(if (i == 0) Modifier.focusRequester(first) else Modifier)
                        .onFocusChanged { if (it.isFocused) onFocus() },
                    label = { Text(field) }, maxLines = 4,
                    keyboardOptions = KeyboardOptions(imeAction = if (i == last) ImeAction.Send else ImeAction.Next),
                    keyboardActions = KeyboardActions(onSend = { if (fill.text != null) onSend() }),
                )
            }
            if (fill.tooMany) Text(
                tr(R.string.task_fields_too_many, TaskTemplate.MAX_FIELDS), Modifier.padding(top = 8.dp), style = Sub, color = c.bad,
            )
        }
        MikaButton(
            CardCopy.SEND, onSend, Modifier.padding(top = 12.dp).fillMaxWidth().testTag("capsule-fill-send"),
            kind = ButtonKind.Primary, size = ButtonSize.Medium, enabled = fill.text != null,
        )
    }
    LaunchedEffect(focusable) {
        if (focusable && fill.fields.isNotEmpty()) {
            first.requestFocus()
            keyboard?.show()
        }
    }
}

/** Task card: What you are currently operating on the app or web page; according to the height of the content, the middle section takes the one with the height of the small screen on the left and the text on the right (the step is at most as high as the small screen).*/
@Composable
internal fun Detail(
    card: CardView.Detail, preview: Bitmap?, actions: CardActions, elapsed: @Composable (Long?) -> String?,
    height: Dp, handle: Modifier, input: @Composable () -> Unit, queuedCount: Int = 0, onQueued: (() -> Unit)? = null,
) {
    val c = MikaTheme.colors
    val r = card.run
    val sub = listOfNotNull(CapsuleCards.status(r.kind), elapsed(r.startedAt)).joinToString(" · ")
    CardFrame(height, fixed = false) {
        Header(ScreenCopy.plain(r.run.goal).ifBlank { "Claire" }, sub, actions, handle)
        val screen = preview?.takeIf { CapsuleCards.showsScreen(card.content) }
        // The maximum height of the steps section = the small screen's height; with no screen yet, derive the same height from the main screen's aspect ratio so nothing jumps when the screen arrives
        val config = LocalConfiguration.current
        val stepsMax = ScreenWidth / (screen?.let(::ratio) ?: ratio(config.screenWidthDp, config.screenHeightDp))
        Row(Modifier.padding(top = 10.dp).weight(1f, fill = false).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (screen != null) MiniScreen(screen) { actions.zoom(true) }
            Column(Modifier.weight(1f)) {
                val content = card.content
                // Steps while working are laid out separately (they scroll on their own, at most as tall as the small screen) and have no buttons for you to tap
                if (content is CardContent.Working) Steps(content.steps, stepsMax) else {
                    // If the text does not fit it scrolls within this section; the buttons you tap sit below and do not scroll away
                    Column(
                        Modifier.testTag("capsule-scroll").weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when (content) {
                            // Working steps are laid out separately above
                            is CardContent.Working -> Unit
                            is CardContent.Takeover -> {
                                Text(content.need, style = Strong, color = c.warn)
                                if (content.body.isNotEmpty()) Text(content.body, style = Body, color = c.ink2)
                                content.queueLine?.let { Text(it, style = Sub, color = c.ink3) }
                            }
                            is CardContent.Confirm -> {
                                Text(content.title, style = Strong, color = c.warn)
                                Text(content.body, style = Body, color = c.ink2)
                                Text(ConfirmationCopy.NOTE, style = Sub, color = c.ink3)
                            }
                            is CardContent.Question -> Text(content.prompt, style = Body, color = c.ink)
                            is CardContent.Held -> Text(content.why, style = Body, color = c.ink2)
                            // Finished results are conversation cards and do not appear here
                            is CardContent.Result -> Unit
                        }
                    }
                    Pinned(content, r.run.key, actions)
                }
            }
        }
        QueuedLine(queuedCount, onQueued)
        input()
        FooterLinks(actions, CardCopy.SEE_PROCESS to { actions.openMika(r.run.state.jumpTarget(r.run.conversationId)) })
    }
}

/**
 * Card for the page left running in the background: title "Background page · 1 hour 52 minutes left", a live view (the latest frame shown in its area; tap to enlarge),
 * the site and which conversation it came from, and below that "Open conversation" and "Close page". Sized to content. The remaining time advances once per minute.
 */
@Composable
internal fun KeptCard(card: CardView.Kept, preview: Bitmap?, actions: CardActions, height: Dp, handle: Modifier) {
    val c = MikaTheme.colors
    val p = card.page
    val now by produceState(System.currentTimeMillis(), p.id) {
        while (true) {
            delay(KEPT_TICK_MS)
            value = System.currentTimeMillis()
        }
    }
    CardFrame(height, fixed = false) {
        Header(tr(R.string.kept_card_title), tr(R.string.kept_card_left, KeptPageCopy.duration(p.closesAt - now)), actions, handle)
        Column(Modifier.padding(top = 10.dp).weight(1f, fill = false).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (preview != null) {
                val image = remember(preview) { preview.asImageBitmap() }
                Box(
                    Modifier.testTag("kept-live").fillMaxWidth().aspectRatio(ratio(preview)).clip(ScreenShape)
                        .border(1.dp, c.glassEdge, ScreenShape).background(Color.Black)
                        .clickable(role = Role.Image, onClickLabel = CardCopy.SCREEN) { actions.zoom(true) }
                        .semantics { contentDescription = tr(R.string.kept_card_live) },
                ) {
                    Image(image, null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
                }
            }
            Text(p.host, style = Strong, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(tr(R.string.kept_card_from, cardTitle(p.goal)), tr(R.string.kept_card_live))
                    .joinToString(" · "),
                style = Sub, color = c.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Row(Modifier.padding(top = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f).testTag("kept-open")) { Action(tr(R.string.kept_open_chat), ButtonKind.Tonal) { actions.openMika(p.conversationId) } }
            // Close is a pale red button with red text, kept apart from the other buttons
            Box(
                Modifier.weight(1f).height(40.dp).testTag("kept-close").clip(MikaShapes.Pill).background(c.badSoft)
                    .clickable(role = Role.Button, onClick = actions::closeKeptPage),
                contentAlignment = Alignment.Center,
            ) { Text(tr(R.string.kept_close), style = Strong, color = c.bad) }
        }
    }
}

private const val KEPT_TICK_MS = 30_000L

/** The buttons you tap (takeover, approve, options, resume), pinned below the card's middle section and not scrolling with it. */
@Composable
internal fun Pinned(content: CardContent?, key: String, actions: CardActions) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when (content) {
            is CardContent.Takeover -> {
                Spacer(Modifier.height(0.dp))
                if (content.canTakeOver) Action(CardCopy.TAKE_OVER, ButtonKind.Primary) { actions.takeOver(key) }
                Action(CardCopy.STOP, ButtonKind.Tonal) { actions.stop(key) }
            }
            is CardContent.Confirm -> {
                Spacer(Modifier.height(0.dp))
                Action(CardCopy.APPROVE_ONCE_ONLY, ButtonKind.Primary) { actions.approve(key, content.key) }
                Action(CardCopy.DECLINE, ButtonKind.Tonal) { actions.decline(key, content.key) }
            }
            is CardContent.Question -> if (content.options.isNotEmpty()) {
                Spacer(Modifier.height(0.dp))
                content.options.forEach { o -> Action(o, ButtonKind.Tonal) { actions.answer(key, o) } }
            }
            is CardContent.Held -> if (content.resumable) {
                Spacer(Modifier.height(0.dp))
                Action(CardCopy.RESUME, ButtonKind.Primary) { actions.resume(key) }
            }
            else -> Unit
        }
    }
}
