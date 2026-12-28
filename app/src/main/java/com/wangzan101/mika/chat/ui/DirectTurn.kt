package com.wangzan101.mika.chat.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.frontdesk.DeskNeed
import com.wangzan101.mika.core.frontdesk.DeskTaskPhase
import com.wangzan101.mika.core.frontdesk.DeskTaskView
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.run.RunOrigin
import com.wangzan101.mika.takeover.Takeover
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/**
 * How a turn handed straight to the task service without going through the front desk (from the computer, a channel, a scheduled task, the capsule, a browser page question, a mini app...) is drawn in the conversation,
 * same as things dispatched by the front desk: the incoming message is a bubble on the right (with a source line above when it wasn't typed on this page), below it a task card ([TaskCard]),
 * what needs your attention is in the card; once done it collapses to one row ([TaskDoneRow]), and the reply, the reason it failed, or the note on stopping is in the grey block below ([TurnReply]).
 * Row keys match [chatItemKeys]: bubble `u`, interjection `m<i>-<id>`, card `s`, reply being written `d`, reply `r`.
 */
internal fun LazyListScope.directTurnHead(
    index: Int, ex: Exchange, conversationId: String?, title: String, vm: ChatViewModel, stage: Takeover.Stage,
    reduceMotion: Boolean, highlightKey: String?, openRun: (String) -> Unit,
) {
    if (ex.goal.isNotEmpty()) item("u$index") {
        JumpHighlight(highlightKey == "u$index", reduceMotion) {
            Column {
                val runId = ex.recordedRun
                // The run record only writes the origin after the run is prepared: if it can't be read while active, retry after a while, and read once more when done
                val active = ex.status.isActive()
                val origin by produceState<String?>(null, runId, active) {
                    val id = runId ?: return@produceState
                    repeat(if (active) ORIGIN_READS else 1) { attempt ->
                        vm.runOrigin(id)?.let { value = it; return@produceState }
                        if (attempt < ORIGIN_READS - 1) kotlinx.coroutines.delay(ORIGIN_RETRY_MS)
                    }
                }
                UserBubble(ex.goal, conversationId, key = "u$index", edited = ex.edited, editHistory = ex.editHistory, turnIndex = index,
                    source = sourceLabel(origin)?.let { stringResource(it) })
            }
        }
    }
    ex.steers.filterNot { it.state == com.wangzan101.mika.task.SteerState.Withdrawn }.forEach { n ->
        item("m$index-${n.id}") {
            JumpHighlight(highlightKey == "m$index-${n.id}", reduceMotion) { SteerSupplement(n.text) }
        }
    }
    if (directCardShown(ex)) item("s$index") {
        val detail = ex.recordedRun?.let { id -> { openRun(id) } }
        val phase = directPhase(ex.status)
        if (ex.status.isActive()) DirectTaskCard(ex, "s$index", conversationId, title, phase, vm, stage, reduceMotion, detail)
        else TaskDoneRow(title, phase, "s$index", detail)
    }
}

/** How many times and how often to read the origin from the run record while active (it's written only after the run preparation stage, which can take a dozen seconds). */
private const val ORIGIN_READS = 60
private const val ORIGIN_RETRY_MS = 1_000L

/** In the title of the question block in the card, the name of this item carries at most this many characters. */
private const val NEED_TITLE_CHARS = 14

/** Whether this turn draws the card row: active ones always do; finished ones collapse to a row only if they actually ran and have a run record to view (notification turns and the like don't). */
internal fun directCardShown(ex: Exchange): Boolean = ex.status.isActive() || ex.recordedRun != null

/** The origin recorded in the run record (lowercase `RunOrigin` name) maps to the small source line in the bubble; ones started on the phone (capsule, browser, typing on this page) have none. */
internal fun sourceLabel(origin: String?): Int? = when (origin) {
    RunOrigin.Mcp.name.lowercase() -> R.string.chat_source_mcp
    RunOrigin.Channel.name.lowercase() -> R.string.chat_source_channel
    RunOrigin.Trigger.name.lowercase() -> R.string.chat_source_trigger
    else -> null
}

/** Which phase this turn counts as on the task card right now (same set as front desk items). */
internal fun directPhase(status: ExchangeStatus): DeskTaskPhase = when (status) {
    ExchangeStatus.Working -> DeskTaskPhase.Running
    is ExchangeStatus.Queued -> DeskTaskPhase.Queued
    is ExchangeStatus.Done -> DeskTaskPhase.Done
    is ExchangeStatus.Failed -> DeskTaskPhase.Failed
    is ExchangeStatus.Cancelled -> DeskTaskPhase.Cancelled
    ExchangeStatus.WaitingUnlock, is ExchangeStatus.NeedsInput, is ExchangeStatus.NeedsConfirmation,
    is ExchangeStatus.NeedsTakeover, is ExchangeStatus.Paused -> DeskTaskPhase.NeedsYou
}

/**
 * Card for an active turn: the steps are what this turn actually did ([deskActionSteps]); when it needs you, the card holds the same block as the front desk question card
 * (answer, approve once, takeover, tap continue, unlock), and the buttons act on the running task in this conversation.
 */
@Composable
private fun DirectTaskCard(
    ex: Exchange, key: String, conversationId: String?, title: String, phase: DeskTaskPhase, vm: ChatViewModel,
    stage: Takeover.Stage, reduceMotion: Boolean, onDetail: (() -> Unit)?,
) {
    val steps = remember(ex.activities) { deskActionSteps(ex.activities, vm.toolLabels::label, vm.appLabel) }
    val status = ex.status
    val line = when {
        ex.seatHolder != null && ex.line.isNotBlank() -> ex.line
        status is ExchangeStatus.Queued -> deskPhaseStyle(phase).label
        status is ExchangeStatus.NeedsInput -> status.prompt.lineSequence().firstOrNull { it.isNotBlank() }?.trim()
        status is ExchangeStatus.NeedsConfirmation -> status.title
        status is ExchangeStatus.NeedsTakeover -> status.message.ifBlank { null }
        status is ExchangeStatus.Paused -> status.why.ifBlank { null }
        status == ExchangeStatus.WaitingUnlock -> stringResource(R.string.chat_wait_unlock)
        else -> null
    } ?: if (phase == DeskTaskPhase.NeedsYou) deskPhaseStyle(phase).label else null
    TaskCard(
        key, "$conversationId/${ex.runId ?: key}", title, phase, line, ex.seatHolder?.let { to -> { vm.openConversation(to) } },
        ex.startedAt.takeIf { it > 0L && phase != DeskTaskPhase.Queued }, steps, reduceMotion,
        onStop = vm::cancel, onDetail = onDetail,
        need = if (phase == DeskTaskPhase.NeedsYou) ({ DirectNeed(status, title, conversationId, stage, vm) }) else null,
    )
}

/** The block in the card that needs you: questions use the front desk question card's phrasing ([DeskNeedCard]); takeover, approve and pause use the same kind of button ([NeedStatusCard]). */
@Composable
private fun DirectNeed(status: ExchangeStatus, fullTitle: String, conversationId: String?, stage: Takeover.Stage, vm: ChatViewModel) {
    val ops = NeedOps.of(vm)
    // The name is already on the card header; the question block's title carries only a short name (later items' names are whole sentences, writing them in full would push the question out)
    val title = if (fullTitle.length > NEED_TITLE_CHARS) fullTitle.takeWhole(NEED_TITLE_CHARS - 1).trimEnd() + "…" else fullTitle
    when (status) {
        is ExchangeStatus.NeedsInput -> {
            val view = DeskTaskView(
                conversationId.orEmpty(), title, DeskTaskPhase.NeedsYou, null, null,
                need = DeskNeed(status.prompt.trim().ifBlank { null }, status.options?.takeIf { it.isNotEmpty() }),
            )
            DeskNeedCard(view, "need-direct", onAnswer = vm::answer, onCancel = vm::cancel, vm = vm)
        }
        ExchangeStatus.WaitingUnlock -> NeedCard(stringResource(R.string.chat_wait_unlock), stringResource(R.string.chat_unlock_body))
        is ExchangeStatus.NeedsTakeover -> NeedStatusCard(status, stage, ops, stringResource(R.string.desk_need_takeover, title))
        is ExchangeStatus.NeedsConfirmation -> NeedStatusCard(status, stage, ops)
        is ExchangeStatus.Paused -> NeedStatusCard(status, stage, ops, stringResource(R.string.desk_need_handle, title))
        else -> Unit
    }
}

/** The name on the card: the first item in this conversation uses the conversation title (if one is set), later items use the first line of their own sentence. */
internal fun directTitle(exchanges: List<Exchange>, index: Int, conversationTitle: String?): String {
    val ex = exchanges[index]
    val first = exchanges.indexOfFirst { it.deskReply == null && it.goal.isNotBlank() }
    return (if (index == first) conversationTitle?.takeIf { it.isNotBlank() } else null) ?: ChatCopy.plainTitle(ex.goal)
}
