package com.wangzan101.mika.miniapp.ui

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.R
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.miniapp.MarketApp
import com.wangzan101.mika.miniapp.MiniAppImportActivity
import com.wangzan101.mika.miniapp.MiniAppMarket
import com.wangzan101.mika.miniapp.MiniAppTransfer
import com.wangzan101.mika.ui.components.ButtonSize
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaTextField
import com.wangzan101.mika.ui.components.RowActions
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.SubPage
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 *Mini application page in the main interface: list page ([MiniAppsScreen]) plus "Import" (select a .mikaapp file) and "Directory" ([MiniAppMarketScreen])，
 *In both cases, the import page is first introduced for people to see.。
 */
@Composable
fun MiniAppsPage(onBack: () -> Unit, onNew: () -> Unit) {
    val context = LocalContext.current
    var market by rememberSaveable { mutableStateOf(false) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { MiniAppImportActivity.openUri(context, it) }
    }
    if (market) {
        BackHandler { market = false }
        MiniAppMarketScreen(onBack = { market = false })
        return
    }
    MiniAppsScreen(
        onBack = onBack,
        onNew = onNew,
        extraActions = listOf(
            //The file manager gives various types of .mikaapp (zip, octet-stream, empty), so it does not filter by type.
            MiniAppsAction(stringResource(R.string.miniapp_import), MikaIcons.Download, "miniapps-import") { pick.launch("*/*") },
            MiniAppsAction(stringResource(R.string.miniapp_directory), MikaIcons.Globe, "miniapps-directory") { market = true },
        ),
    )
}

/**
 * Mini application directory (design draft §12.3): the mini applications listed in miniapps/index.json under the public GitHub repository filled in the settings。
 * "Get" only downloads and checks the size and summary, then hands it to the import page, never installs it directly. When this warehouse is not filled, hire someone first to fill it。
 */
@Composable
internal fun MiniAppMarketScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val market = remember { MiniAppMarket() }
    //null: The setting has not been read yet
    var repo by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { repo = withContext(Dispatchers.IO) { MiniAppMarket.repo(context) } }
    var editing by rememberSaveable { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var fetching by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }

    SubPage(stringResource(R.string.miniapp_market_title), onBack) {
        val current = repo
        GroupLabel(stringResource(R.string.miniapp_market_repo))
        GroupCard {
            ListRow(null, current?.ifEmpty { stringResource(R.string.miniapp_market_repo_none) } ?: "", first = true, onClick = { editing = true }) {
                RowChevron()
            }
        }
        when {
            current == null -> EmptyNote(stringResource(R.string.loading))
            current.isEmpty() -> {
                EmptyNote(stringResource(R.string.miniapp_market_no_repo))
                RowActions { MikaButton(stringResource(R.string.miniapp_market_set_repo), { editing = true }, size = ButtonSize.Small) }
            }
            else -> {
                val index = key(current, refresh) { load { market.list(current) } }
                GroupLabel(stringResource(R.string.miniapp_market_apps))
                GroupCard {
                    when {
                        index.error != null -> {
                            EmptyNote(stringResource(R.string.miniapp_market_failed))
                            RowActions { MikaButton(stringResource(R.string.retry), { refresh++ }, size = ButtonSize.Small) }
                        }
                        index.value == null -> EmptyNote(stringResource(R.string.loading))
                        index.value.isEmpty() -> EmptyNote(stringResource(R.string.miniapp_market_empty))
                        else -> index.value.forEachIndexed { i, app ->
                            ListRow(
                                null, app.title, app.description.ifBlank { null }, first = i == 0,
                                detail = Formatter.formatShortFileSize(context, app.bytes),
                            ) {
                                MikaButton(
                                    stringResource(R.string.miniapp_market_get),
                                    {
                                        fetching = app.name
                                        problem = null
                                        scope.launch {
                                            get(context, market, current, app)?.let { problem = it }
                                            fetching = null
                                        }
                                    },
                                    Modifier.testTag("miniapp-market-get-${app.name}"),
                                    size = ButtonSize.Small,
                                    enabled = fetching == null,
                                )
                            }
                        }
                    }
                }
                problem?.let { FooterNote(it, color = MikaTheme.colors.bad) }
                FooterNote(stringResource(R.string.miniapp_market_note))
            }
        }
    }
    if (editing) {
        MiniAppRepoDialog(repo.orEmpty(), onDismiss = { editing = false }) { value ->
            editing = false
            repo = value
            scope.launch(Dispatchers.IO) { MiniAppMarket.setRepo(context, value) }
        }
    }
}

/**After downloading and checking, hand it over to the import page; if it fails, it will be returned to the reason for viewing.*/
private suspend fun get(context: android.content.Context, market: MiniAppMarket, repo: String, app: MarketApp): String? = try {
    val bytes = withContext(Dispatchers.IO) { market.download(repo, app) }
    MiniAppImportActivity.openHanded(context, MiniAppTransfer.handoff(bytes, AppOrigin.Directory))
    null
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    context.getString(R.string.miniapp_market_download_failed)
}

private class Load<T>(val value: T? = null, val error: Exception? = null)

@Composable
private fun <T> load(fetch: () -> T): Load<T> = produceState(Load<T>()) {
    value = try {
        Load(value = withContext(Dispatchers.IO) { fetch() })
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        //Other people's warehouses may give you anything (OkHttp, various exceptions thrown by decoding). They should always be treated as unread and cannot be allowed to crash out of produceState.
        Load(error = e)
    }
}.value

/**The "Mini Application Directory Warehouse" line in the settings: Read and write settings are in the background, click to change.*/
@Composable
fun MiniAppRepoRow() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var repo by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { repo = withContext(Dispatchers.IO) { MiniAppMarket.repo(context) } }
    var editing by rememberSaveable { mutableStateOf(false) }
    ListRow(MikaIcons.Globe, stringResource(R.string.miniapp_market_repo), onClick = { editing = true }, modifier = Modifier.testTag("settings-miniapp-repo")) {
        repo?.let { RowValue(it.ifEmpty { stringResource(R.string.miniapp_market_repo_none) }) }
        RowChevron()
    }
    if (editing) {
        MiniAppRepoDialog(repo.orEmpty(), onDismiss = { editing = false }) { value ->
            editing = false
            repo = value
            scope.launch(Dispatchers.IO) { MiniAppMarket.setRepo(context, value) }
        }
    }
}

/**Fill in the directory repository: owner/repository. If it is not compliant, it cannot be saved; clearing it means the directory is not used.*/
@Composable
private fun MiniAppRepoDialog(initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var value by rememberSaveable { mutableStateOf(initial) }
    val trimmed = value.trim()
    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.miniapp_market_repo)) },
        text = {
            MikaTextField(
                value, { value = it }, Modifier.fillMaxWidth().testTag("miniapp-repo-field"), singleLine = true,
                label = { Text("GitHub") }, placeholder = { Text("owner/repository") },
                supportingText = { Text(stringResource(R.string.miniapp_market_repo_hint)) },
            )
        },
        confirmButton = {
            TextButton({ onSave(trimmed) }, enabled = trimmed.isEmpty() || MiniAppMarket.validRepo(trimmed)) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
