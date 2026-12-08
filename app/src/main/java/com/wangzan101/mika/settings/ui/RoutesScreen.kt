package com.wangzan101.mika.settings.ui

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.learn.replay.Route
import com.wangzan101.mika.core.learn.replay.RouteImport
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.i18n.trPlural
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.ui.components.ActionSheet
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.SheetAction
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/**
 *Settings › Remembered operation routes: [routes] is empty to indicate that it has not been read yet. You can clear them all (confirm first), share them one by one, or delete them (confirm first).、
 *Reactivate automatically deactivated routes and import routes shared by others (accept via [onImport] after preview confirmation; the second parameter is true to overwrite the same route on this machine)。
 */
@Composable
fun RoutesScreen(
    routes: List<Route>?,
    onClear: () -> Unit,
    onBack: () -> Unit,
    onImport: (Route, Boolean) -> Unit = { _, _ -> },
    onDelete: (Route) -> Unit = {},
    onRestore: (Route) -> Unit = {},
) {
    var confirmClear by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Route?>(null) }
    var acting by remember { mutableStateOf<Route?>(null) }
    var importing by rememberSaveable { mutableStateOf(false) }
    if (importing) {
        RouteImportScreen(routes.orEmpty(), onSave = onImport, onBack = { importing = false })
        return
    }
    val context = LocalContext.current
    val count = routes?.size
    PageScaffold(stringResource(R.string.settings_routes), onBack) {
        GroupCard {
            ListRow(
                MikaIcons.Route, stringResource(R.string.routes_saved),
                if (count == null) stringResource(R.string.loading) else trPlural(R.plurals.routes_count, count), first = true,
            ) {
                if (count != null && count > 0) Text(
                    stringResource(R.string.routes_clear_all), Modifier.clickable { confirmClear = true }.padding(4.dp),
                    style = MikaType.Value, color = MikaTheme.colors.bad,
                )
            }
            ListRow(MikaIcons.Download, stringResource(R.string.routes_import), onClick = { importing = true },
                modifier = Modifier.testTag("routes-import")) { RowChevron() }
        }
        if (!routes.isNullOrEmpty()) {
            GroupLabel(stringResource(R.string.routes_list))
            GroupCard {
                routes.sortedByDescending { it.lastUsedMs }.forEachIndexed { i, r ->
                    val name = RouteImport.displayName(r)
                    ListRow(
                        null, name, routeSubtitle(context, r), first = i == 0, titleMaxLines = 2,
                        titleColor = if (r.disabled) MikaTheme.colors.ink3 else Color.Unspecified,
                        detail = if (r.disabled) stringResource(R.string.routes_disabled_note) else null,
                        detailColor = if (r.disabled) MikaTheme.colors.warn else Color.Unspecified,
                        onClick = { acting = r },
                    ) {
                        BarIconButton(MikaIcons.Share, stringResource(R.string.routes_share), { shareRoute(context, r) })
                    }
                }
            }
        }
    }
    acting?.let { r ->
        ActionSheet(
            RouteImport.displayName(r),
            listOfNotNull(
                if (r.disabled) SheetAction(stringResource(R.string.routes_enable), icon = MikaIcons.Refresh) { onRestore(r) } else null,
                SheetAction(stringResource(R.string.confirm_delete), icon = MikaIcons.Trash, destructive = true) { deleting = r },
            ),
            onDismiss = { acting = null },
        )
    }
    if (confirmClear) {
        MikaDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.routes_clear_title)) },
            text = { Text(stringResource(R.string.routes_clear_body)) },
            confirmButton = { TextButton({ confirmClear = false; onClear() }) { Text(stringResource(R.string.clear)) } },
            dismissButton = { TextButton({ confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    deleting?.let { r ->
        MikaDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.routes_delete_title)) },
            text = { Text(stringResource(R.string.routes_delete_body, RouteImport.displayName(r))) },
            confirmButton = {
                TextButton({
                    deleting = null
                    onDelete(r)
                }) { Text(stringResource(R.string.confirm_delete), color = MikaTheme.colors.bad) }
            },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/**A description of a route in the list: Apps involved and number of steps.*/
internal fun routeSubtitle(context: Context, r: Route): String =
    (r.packages.map { appName(context, it) } + tr(R.string.routes_step_count, r.steps.size)).joinToString(" · ")

/**The display name of the App; when not installed, it is the package name.*/
internal fun appName(context: Context, pkg: String): String = ConfirmationNotifier.appLabel(context, pkg)

/**Share it through the system: the content is the JSON text of [RouteImport.export], which can be imported by the other party by pasting it or saving it as a file.*/
private fun shareRoute(context: Context, r: Route) {
    val name = RouteImport.displayName(r)
    runCatching {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, name)
            .putExtra(Intent.EXTRA_TEXT, RouteImport.export(r).encode())
        context.startActivity(Intent.createChooser(send, tr(R.string.routes_share)))
    }.onFailure { Toast.makeText(context, tr(R.string.routes_share_failed), Toast.LENGTH_SHORT).show() }
}
