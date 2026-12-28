package com.wangzan101.mika.backup.ui

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.backup.StorageEntry
import com.wangzan101.mika.backup.StorageItem
import com.wangzan101.mika.backup.StorageUsage
import com.wangzan101.mika.browser.UserBrowser
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SandboxUsageReader
import com.wangzan101.mika.cap.sandbox.WorkspaceConversation
import com.wangzan101.mika.cap.sandbox.WorkspaceProject
import com.wangzan101.mika.chat.WorkspaceResolver
import com.wangzan101.mika.settings.ui.SandboxCopy
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.record.DetailedTraces
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Storage usage: summed per directory, measured once on the IO thread when entering the page. Items with an existing clear action (conversation workspaces, run screenshots, web data)
 * can be cleared directly and re-measured afterwards; the rest only show their size.
 */
@Composable
fun StorageSection() {
    val context = LocalContext.current
    val app = context.applicationContext as MikaApp
    val scope = rememberCoroutineScope()
    val workspaces = remember {
        SandboxUsageReader(
            SandboxDirs(context),
            { app.conversations.list(includeArchived = true).map { WorkspaceConversation(it.id, it.title, it.projectId) } },
            { app.taskState.activeConversations.value },
            { app.projects.projects.value.map { WorkspaceProject(it.id, it.name) } },
            WorkspaceResolver.resolver(context),
        )
    }
    var entries by remember { mutableStateOf<List<StorageEntry>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var confirm by remember { mutableStateOf<StorageItem?>(null) }
    LaunchedEffect(reload) {
        entries = withContext(Dispatchers.IO) { StorageUsage.measure(StorageUsage.dirs(context), StorageUsage.roots(context)) }
    }

    fun clear(item: StorageItem) {
        scope.launch {
            entries = null
            runCatching {
                when (item) {
                    StorageItem.WORKSPACES -> workspaces.clearAll()
                    StorageItem.RUNS -> withContext(Dispatchers.IO) { (context.applicationContext as com.wangzan101.mika.MikaApp).runRecords.clearScreens() }
                    StorageItem.WEBVIEW -> UserBrowser.of(context).clearBrowsingData(history = false, siteData = true, cache = true)
                    else -> Unit
                }
            }
            reload++
        }
    }

    GroupLabel(stringResource(R.string.storage_label))
    val list = entries
    // The total is all usage; only the items with content that make sense are listed (see StorageUsage.shown)
    GroupCard(note = list?.let { stringResource(R.string.storage_total, SandboxCopy.size(it.sumOf { e -> e.bytes })) }) {
        if (list == null) {
            ListRow(null, stringResource(R.string.storage_measuring), first = true) { }
        } else {
            StorageUsage.shown(list, showTraces = DetailedTraces.supportedBuild).forEachIndexed { i, e ->
                val action = clearAction(e.item)
                ListRow(null, stringResource(titleOf(e.item)), first = i == 0) {
                    // Size is written on the right, like other settings pages; clearable items get a button after the size
                    RowValue(SandboxCopy.size(e.bytes))
                    if (action != null) {
                        TextButton({ confirm = e.item }) { Text(stringResource(action), style = MikaType.Caption, color = MikaTheme.colors.ink) }
                    }
                }
            }
        }
    }

    confirm?.let { item ->
        val (title, body) = confirmCopy(item)
        MikaDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(title)) },
            text = { Text(stringResource(body)) },
            confirmButton = {
                TextButton({ confirm = null; clear(item) }) { Text(stringResource(R.string.sandbox_usage_clear), color = MikaTheme.colors.bad) }
            },
            dismissButton = { TextButton({ confirm = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private fun titleOf(item: StorageItem): Int = when (item) {
    StorageItem.CONVERSATIONS -> R.string.storage_conversations
    StorageItem.RUNS -> R.string.storage_runs
    StorageItem.WORKSPACES -> R.string.storage_workspaces
    StorageItem.SANDBOX -> R.string.storage_sandbox
    StorageItem.VOICE_PACKS -> R.string.storage_voice_packs
    StorageItem.MINI_APPS -> R.string.storage_mini_apps
    StorageItem.WEBVIEW -> R.string.storage_webview
    StorageItem.TRACES -> R.string.storage_traces
    StorageItem.CACHE, StorageItem.OTHER -> R.string.storage_other
}

/** Button text for items with a ready-made clear action; returns null for the rest, which only show their size. */
private fun clearAction(item: StorageItem): Int? = when (item) {
    StorageItem.WORKSPACES, StorageItem.WEBVIEW -> R.string.sandbox_usage_clear
    StorageItem.RUNS -> R.string.storage_clear_screens
    else -> null
}

private fun confirmCopy(item: StorageItem): Pair<Int, Int> = when (item) {
    StorageItem.WORKSPACES -> R.string.sandbox_usage_clear_all_title to R.string.sandbox_usage_clear_all_body
    StorageItem.RUNS -> R.string.storage_clear_screens_title to R.string.storage_clear_screens_body
    else -> R.string.storage_clear_web_title to R.string.storage_clear_web_body
}
