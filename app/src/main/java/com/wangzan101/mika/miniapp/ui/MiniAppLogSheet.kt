package com.wangzan101.mika.miniapp.ui

import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.R
import com.wangzan101.mika.core.miniapp.ActionResult
import com.wangzan101.mika.core.miniapp.UNDO_REMOVED_EDITS
import com.wangzan101.mika.core.miniapp.LogLine
import com.wangzan101.mika.miniapp.MiniApps
import com.wangzan101.mika.ui.components.ButtonKind
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.RowValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZoneId

/**Result of revocation: withdrawn, withdrawn but later modified, partially withdrawn (skipped and then revised), already withdrawn before, nothing left to withdraw, failed to withdraw.*/
enum class UndoOutcome(@StringRes val message: Int) {
    Done(R.string.miniapp_ui_undone),
    EditsRemoved(R.string.miniapp_log_undo_removed_edits),
    Partial(R.string.miniapp_log_undo_partial),
    AlreadyUndone(R.string.miniapp_log_undo_already),
    NothingLeft(R.string.miniapp_log_undo_nothing),
    Failed(R.string.miniapp_chat_undo_failed),
}

/**
 *Tell the truth about the result of the revocation: when the engine writes in the note what to skip, it only withdraws part of it and does not say "revoked"；
 *When there is only "the line that was modified when the insertion was undoed" ([UNDO_REMOVED_EDITS]) in the note, it is removed, but the changes are gone.。
 */
internal fun undoOutcome(r: ActionResult?): UndoOutcome = when {
    r is ActionResult.Wrote -> when {
        r.note.isNullOrBlank() -> UndoOutcome.Done
        r.note.orEmpty().split("; ").all { it.startsWith("$UNDO_REMOVED_EDITS:") } -> UndoOutcome.EditsRemoved
        else -> UndoOutcome.Partial
    }
    r is ActionResult.Rejected && r.code == "already_undone" -> UndoOutcome.AlreadyUndone
    r is ActionResult.Rejected && r.code == "nothing_to_undo" -> UndoOutcome.NothingLeft
    else -> UndoOutcome.Failed
}

/**The type of writing source (`user`, `mika:…`, `mcp`, `feed:…`, `script:…`, `import`) is written as a name visible to others in the panel.*/
enum class LogSource(@StringRes val label: Int?) {
    You(R.string.miniapp_log_by_you),
    Mika(R.string.miniapp_log_by_mika),
    Computer(R.string.miniapp_log_by_computer),
    Feed(R.string.miniapp_log_by_feed),
    Script(R.string.miniapp_log_by_script),
    Import(R.string.miniapp_log_by_import),
    Other(null),
}

internal fun logSource(source: String): LogSource = when {
    source == "user" -> LogSource.You
    source.startsWith("mika:") -> LogSource.Mika
    source == "mcp" -> LogSource.Computer
    source.startsWith("feed:") -> LogSource.Feed
    source.startsWith("script:") -> LogSource.Script
    source == "import" -> LogSource.Import
    else -> LogSource.Other
}

/**A row in the panel: a batch of writing, [actions] and [summaries] are each action in this batch and "table + number of rows"; [undoable] means "undo".*/
internal data class LogBatch(
    val batch: Long,
    val atMs: Long,
    val source: String,
    val actions: List<String>,
    val summaries: List<String>,
    val undoable: Boolean,
)

/**Several lines in the same batch are combined into one line, and the order remains unchanged; only those lines that were not written by the user themselves and have not been canceled can be undone (Design Draft §7.3).*/
internal fun logBatches(lines: List<LogLine>, undone: Set<Long>): List<LogBatch> =
    lines.groupBy { it.batch }.map { (batch, ls) ->
        val first = ls.first()
        LogBatch(
            batch, ls.maxOf { it.atMs }, first.source, ls.map { it.action }.distinct(), ls.map { it.summary },
            undoable = first.source != "user" && batch !in undone,
        )
    }

/**There can be at most this many changes listed in the panel.*/
private const val LOG_LINES = 100

/**
 *"Change Record" panel (Design Draft §7.3): The last 100 changes, one batch per row: action and summary, time and source。
 *Claire, data source, script, computer, import the written batch to "undo": withdraw once in the name of the user in the background, but the button cannot be clicked when withdrawing；
 *The results are told truthfully (partial withdrawals, already withdrawn, and nothing left to withdraw are not regarded as "withdrawn"). Automatically reread when data changes (written elsewhere, just revoked)。
 */
@Composable
fun MiniAppLogSheet(appId: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val mini = remember { MiniApps.get(context) }
    val scope = rememberCoroutineScope()
    val version = mini.changes.collectAsState().value[appId]
    val batches by produceState<List<LogBatch>?>(null, version) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val engine = mini.store.engine(appId, ZoneId.systemDefault())
                logBatches(engine.recent(LOG_LINES), engine.undone())
            }.getOrDefault(emptyList())
        }
    }
    var undoing by remember { mutableStateOf<Long?>(null) }

    fun undo(batch: Long) {
        if (undoing != null) return
        undoing = batch
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { mini.port.undo(appId, batch, "user") }.getOrNull() }
            undoing = null
            Toast.makeText(context, undoOutcome(r).message, Toast.LENGTH_SHORT).show()
        }
    }

    MiniAppSheet(stringResource(R.string.miniapp_menu_log), "miniapp-log", onDismiss) {
        val list = batches ?: return@MiniAppSheet
        if (list.isEmpty()) {
            EmptyNote(stringResource(R.string.miniapp_log_empty))
            return@MiniAppSheet
        }
        list.forEachIndexed { i, b ->
            val source = logSource(b.source).label?.let { stringResource(it) } ?: b.source
            ListRow(
                null, b.summaries.joinToString(" · "),
                subtitle = "${shortTime(b.atMs)} · $source · ${b.actions.joinToString(", ")}",
                first = i == 0, titleMaxLines = 2, modifier = Modifier.testTag("miniapp-log-${b.batch}"),
            ) {
                when {
                    b.undoable -> MikaButton(
                        stringResource(R.string.miniapp_chat_undo), { undo(b.batch) },
                        Modifier.testTag("miniapp-log-undo-${b.batch}"), kind = ButtonKind.Tonal, size = ButtonSize.Small,
                        enabled = undoing == null,
                    )
                    b.source != "user" -> RowValue(stringResource(R.string.miniapp_ui_undone))
                }
            }
        }
        FooterNote(stringResource(R.string.miniapp_log_note))
    }
}
