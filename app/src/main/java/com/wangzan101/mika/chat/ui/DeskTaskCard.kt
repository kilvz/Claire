package com.wangzan101.mika.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.frontdesk.DeskStep
import com.wangzan101.mika.core.frontdesk.DeskTaskPhase
import com.wangzan101.mika.core.frontdesk.DeskTaskView
import com.wangzan101.mika.core.frontdesk.deskLine
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.ui.components.cardSurface
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaShapes
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/** When the card is expanded, list at most this many recent steps; earlier ones collapse into one "N more steps before" line; see "View process" for the full run. */
private const val CARD_STEPS_SHOWN = 6

/**
 * Each thing the front desk dispatches gets a card under the turn that started it (row key see [deskCardKey]); rendering see [TaskCard], [TaskDoneRow].
 * Cards are drawn from [DeskTaskView]: steps are what the task actually did (see [deskActionSteps]); when it needs you, the question and buttons are in the card ([DeskNeedCard] embedded).
 */
internal fun LazyListScope.deskTaskCards(
    cards: List<DeskTaskView>, highlightKey: String?, reduceMotion: Boolean, vm: ChatViewModel, onDetail: (String) -> Unit,
) {
    cards.forEach { view ->
        val key = deskCardKey(view.taskId)
        item(key) {
            JumpHighlight(highlightKey == key, reduceMotion) {
                if (view.inProgress) DeskTaskCard(view, key, reduceMotion, vm, onDetail)
                else TaskDoneRow(view.title, view.state, key) { onDetail(view.taskId) }
            }
        }
    }
}

@Composable
private fun DeskTaskCard(view: DeskTaskView, key: String, reduceMotion: Boolean, vm: ChatViewModel, onDetail: (String) -> Unit) {
    val style = deskPhaseStyle(view)
    val needsYou = view.state == DeskTaskPhase.NeedsYou && view.need != null
    // The second line states only the moment: needs-you shows what it waits for, queued shows its place in line, running shows the latest thing done, nothing done yet shows "Preparing".
    // Never fall back to the original words (the bubble above is that). While waiting for the phone slot, tapping this line jumps to the conversation holding the phone
    val line = when (view.state) {
        DeskTaskPhase.NeedsYou -> view.line ?: style.label
        DeskTaskPhase.Queued -> style.label
        else -> view.line
    }
    TaskCard(
        key, view.taskId, view.title, view.state, line, view.jumpTo?.let { to -> { vm.openConversation(to) } }, view.startedAt, view.actions,
        reduceMotion, onStop = { vm.cancelDeskTask(view.taskId) }, onDetail = { onDetail(view.taskId) },
        need = if (needsYou) ({ DeskNeedCard(view, needCardKey(view.taskId), { vm.answerDeskTask(view.taskId, it) }, { vm.cancelDeskTask(view.taskId) }, vm) }) else null,
    )
}

/**
 * The card for an in-progress task (both front-desk dispatches and runs started directly without the front desk): while running or queued it shows a status dot, the name, this moment's line and elapsed time,
 * With steps, tapping the header expands the recent steps. When [line] is null it shows the latest step done, or "Preparing" if nothing has been done yet; when [onLine] is given this line is tappable.
 * Only needs-you carries color: orange dot, orange border, orange text; [need] is the question and buttons embedded in the card. At the bottom "Stop" and "View process"; when [onDetail] is null "View process" is omitted.
 */
@Composable
internal fun TaskCard(
    key: String, stateKey: String, title: String, phase: DeskTaskPhase, line: String?, onLine: (() -> Unit)?,
    startedAt: Long?, steps: List<DeskStep>, reduceMotion: Boolean,
    onStop: () -> Unit, onDetail: (() -> Unit)?, need: (@Composable () -> Unit)?,
) {
    val c = MikaTheme.colors
    val waiting = phase == DeskTaskPhase.NeedsYou
    var expanded by rememberSaveable(stateKey) { mutableStateOf(true) }
    val now = rememberNow(startedAt != null)
    val shape = MikaShapes.Card
    Column(
        Modifier.fillMaxWidth().padding(bottom = ReplyGap).testTag(key)
            .cardSurface(c, shape)
            .then(if (need != null) Modifier.border(1.dp, c.warnSolid, shape) else Modifier)
            .clip(shape),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .clickable(
                    enabled = steps.isNotEmpty(),
                    role = Role.Button,
                    onClickLabel = stringResource(if (expanded) R.string.desk_tray_collapse else R.string.desk_tray_expand),
                ) { expanded = !expanded }
                .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatusDot(phase, reduceMotion)
            Column(Modifier.weight(1f)) {
                Text(
                    title, style = MikaType.BodyStrong.copy(fontSize = 15.sp, lineHeight = 20.sp),
                    color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    line ?: steps.lastOrNull()?.text ?: stringResource(R.string.desk_card_preparing),
                    Modifier.padding(top = 1.dp).then(onLine?.let { Modifier.clickable(role = Role.Button, onClick = it) } ?: Modifier),
                    // This moment's step is the task's own words (app name, title included); wrap at most two lines
                    style = TrayText, color = if (waiting) c.warn else c.ink2,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            startedAt?.let { Text(ChatCopy.clock((now - it).coerceAtLeast(0L)), style = ClockText, color = c.ink3, maxLines = 1) }
            // Only with steps is there anything to expand
            if (steps.isNotEmpty()) Icon(MikaIcons.Chevron, null, Modifier.size(16.dp).rotate(if (expanded) 90f else -90f), tint = c.ink3)
        }
        if (need != null) {
            Box(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 10.dp)) {
                CompositionLocalProvider(LocalNeedInline provides true) { need() }
            }
        }
        if (expanded && steps.isNotEmpty()) {
            val earlier = (steps.size - CARD_STEPS_SHOWN).coerceAtLeast(0)
            Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 6.dp)) {
                if (earlier > 0) {
                    Text(
                        stringResource(R.string.desk_card_earlier, earlier), Modifier.padding(start = 18.dp, bottom = 2.dp),
                        style = MikaType.Hint, color = c.ink3,
                    )
                }
                val shown = steps.takeLast(CARD_STEPS_SHOWN)
                shown.forEachIndexed { i, step ->
                    DeskStepRow(step, startedAt, first = i == 0, last = i == shown.lastIndex, waiting = waiting)
                }
            }
        }
        HorizontalDivider(thickness = 0.5.dp, color = c.hair)
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                stringResource(R.string.desk_tray_stop),
                Modifier.clip(MikaShapes.Pill).clickable(role = Role.Button, onClick = onStop).padding(vertical = 9.dp),
                style = TrayText, fontWeight = FontWeight.Medium, color = c.ink2,
            )
            if (onDetail != null) Text(
                stringResource(R.string.desk_card_detail),
                Modifier.clip(MikaShapes.Pill).clickable(role = Role.Button, onClick = onDetail).padding(vertical = 9.dp),
                style = TrayText, fontWeight = FontWeight.Medium, color = c.ink2,
            )
        }
    }
}

/** A finished item collapses into one gray row: ✓/✕ name · outcome, with "View process" on the right; step count and elapsed time live in the process page, so long names never squeeze out the outcome. */
@Composable
internal fun TaskDoneRow(title: String, phase: DeskTaskPhase, key: String, onDetail: (() -> Unit)?) {
    val c = MikaTheme.colors
    val style = deskPhaseStyle(phase)
    val ok = phase == DeskTaskPhase.Done
    Row(
        Modifier.fillMaxWidth().padding(start = 2.dp, bottom = ReplyGap - 4.dp).testTag(key)
            .clip(MikaShapes.Chip).then(onDetail?.let { Modifier.clickable(role = Role.Button, onClick = it) } ?: Modifier)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.size(18.dp).background(c.fill, CircleShape), contentAlignment = Alignment.Center) {
            Icon(if (ok) MikaIcons.Check else MikaIcons.Close, null, Modifier.size(11.dp), tint = c.ink2)
        }
        // When the name is too long only the name is clipped; " · outcome" always stays
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f, fill = false), style = TrayText, color = c.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(" · ${style.label}", style = TrayText, color = c.ink2, maxLines = 1)
        }
        if (onDetail != null) Text(stringResource(R.string.desk_card_detail), style = TrayText, color = c.ink2, maxLines = 1)
    }
}

/**
 * Lists what the task actually did as a few steps on the card: using the same wording as the chat page's Q&A ([ChatReduce.rows], also the tool wording on the run process page),
 * Each step carries the time that step started. Empty if nothing was done.
 */
internal fun deskActionSteps(
    activities: List<RunEvent.Activity>, toolLabel: (String) -> String, appLabel: (String) -> String,
): List<DeskStep> {
    if (activities.isEmpty()) return emptyList()
    val startedAt = activities.groupBy { it.step }.mapValues { (_, list) -> list.first().atMs }
    val ex = Exchange("", emptyList(), ExchangeStatus.Working, live = true, activities = activities)
    // Tools unknown to ToolLabels return their internal name as-is.
    val rows = ChatReduce.rows(ex, { name -> toolLabel(name).takeUnless { it == name } ?: tr(R.string.confirm_other) }, appLabel)
    return rows.mapNotNull { row ->
        val failed = row.subtitle.isNotBlank()
        val text = if (failed) "${row.title} · ${row.subtitle}" else row.title
        deskLine(text)?.let { DeskStep(it, startedAt[row.step] ?: 0L, failed, row.step) }
    }
}
