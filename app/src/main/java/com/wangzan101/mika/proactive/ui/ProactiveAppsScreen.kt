package com.wangzan101.mika.proactive.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.proactive.LazyPage
import com.wangzan101.mika.proactive.card
import com.wangzan101.mika.ui.components.AppIcon
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.SearchField
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaSize
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/**
 * Read notifications › which apps to read: search on top, two groups below — "Reading" and "Other apps"; each row has the app icon, name and a circle checkbox.
 * Grouping is fixed by the list when entering this page: tapping a row only toggles its check, the row stays put (tap back right away if you mis-tapped); it regroups only on the next visit.
 * To the right of the "Reading" group title is "Clear all", which only affects this group (when searching, only the search results); clearing a whole group at once deletes what was learned from them, so ask first.
 * "Other apps" has no select-all: checking every app at once would send all notifications to the model, which nobody really wants.
 * [apps] are the selectable apps (package name → name); it is null before loading, so don't draw the list yet to avoid flashing a screen of package names.
 */
@Composable
internal fun ProactiveAppsScreen(
    apps: List<Pair<String, String>>?,
    allowed: Set<String>,
    /** Auto-selected on open and not yet changed by the user: show a note under "Reading". */
    auto: Boolean,
    /** The list couldn't be read / changes weren't saved: show a note at the top of the page. */
    unreadable: Boolean,
    unsaved: Boolean,
    onReading: (String, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    var search by rememberSaveable { mutableStateOf("") }
    // Grouping follows the list at entry; later checks and unchecks don't move rows
    val reading = rememberSaveable { ArrayList(allowed) }.toSet()
    var confirmOff by remember { mutableStateOf<List<String>?>(null) }
    val state = rememberLazyListState()

    val shown = apps.orEmpty().filter { (pkg, name) -> search.isBlank() || name.contains(search, true) || pkg.contains(search, true) }
        .sortedBy { it.second.lowercase() }
    val inReading = shown.filter { it.first in reading }
    val others = shown.filter { it.first !in reading }
    val readingTitle = stringResource(R.string.proactive_apps_reading, inReading.size)
    val othersTitle = stringResource(R.string.proactive_apps_others, others.size)
    val noneLabel = stringResource(R.string.proactive_apps_none)
    val searchHint = stringResource(R.string.proactive_apps_search)
    val unreadableNote = stringResource(R.string.proactive_apps_unreadable)
    val unsavedNote = stringResource(R.string.proactive_apps_unsaved)
    val autoNote = stringResource(R.string.proactive_apps_auto_note)

    LazyPage(stringResource(R.string.proactive_apps_title), onBack, state) {
        item(key = "search", contentType = 3) {
            SearchField(search, { search = it }, searchHint, Modifier.padding(bottom = 4.dp).testTag("proactive-search"))
        }
        if (unreadable) item(key = "unreadable") { FooterNote(unreadableNote) }
        if (unsaved) item(key = "unsaved") { FooterNote(unsavedNote) }
        if (apps == null) return@LazyPage
        section("reading", readingTitle, inReading,
            action = noneLabel.takeIf { inReading.any { it.first in allowed } },
            onAction = { confirmOff = inReading.map { it.first }.filter { it in allowed } },
            allowed = allowed, onReading = onReading,
        )
        if (auto && inReading.isNotEmpty() && search.isBlank()) item(key = "auto") { FooterNote(autoNote) }
        section("others", othersTitle, others, action = null, onAction = {}, allowed = allowed, onReading = onReading)
    }

    confirmOff?.let { pkgs ->
        MikaDialog(
            onDismissRequest = { confirmOff = null },
            title = { Text(pluralStringResource(R.plurals.proactive_apps_none_q, pkgs.size, pkgs.size)) },
            text = { Text(stringResource(R.string.proactive_apps_none_body)) },
            confirmButton = {
                TextButton({ pkgs.forEach { onReading(it, false) }; confirmOff = null }, Modifier.testTag("proactive-apps-none-confirm")) {
                    Text(stringResource(R.string.proactive_apps_none), color = MikaTheme.colors.bad)
                }
            },
            dismissButton = { TextButton({ confirmOff = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** One group: the group title (with this group's action on the right) and the apps in one card; hidden entirely if empty. */
private fun androidx.compose.foundation.lazy.LazyListScope.section(
    id: String, title: String, rows: List<Pair<String, String>>,
    action: String?, onAction: () -> Unit,
    allowed: Set<String>, onReading: (String, Boolean) -> Unit,
) {
    if (rows.isEmpty()) return
    item(key = "label:$id", contentType = 2) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f).padding(vertical = 8.dp), style = MikaType.Label, color = MikaTheme.colors.ink3)
            if (action != null) {
                Text(
                    action,
                    Modifier.clickable(role = Role.Button, onClick = onAction).padding(horizontal = 4.dp, vertical = 8.dp).testTag("proactive-apps-$id-action"),
                    style = MikaType.Label, color = MikaTheme.colors.ink,
                )
            }
        }
    }
    card(id) {
        rows.forEach { (pkg, name) ->
            row(pkg) { first -> AppPickRow(pkg, name, pkg in allowed, first) { onReading(pkg, it) } }
        }
    }
}

/** One app: icon, name, circle checkbox; tapping the whole row toggles it. */
@Composable
private fun AppPickRow(pkg: String, name: String, on: Boolean, first: Boolean, onChange: (Boolean) -> Unit) {
    val c = MikaTheme.colors
    val hairStart = with(LocalDensity.current) { 60.dp.toPx() }
    Row(
        Modifier.fillMaxWidth()
            .drawBehind { if (!first) drawLine(c.hair, Offset(hairStart, 0f), Offset(size.width, 0f), strokeWidth = 1f) }
            .clickable(role = Role.Checkbox) { onChange(!on) }
            .semantics { selected = on }
            .heightIn(min = MikaSize.RowMin)
            .padding(horizontal = 16.dp)
            .testTag("proactive-app-$pkg"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppIcon(pkg)
        Spacer(Modifier.width(14.dp))
        Text(name, Modifier.weight(1f).padding(vertical = 11.dp), style = MikaType.Body, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.width(12.dp))
        CheckCircle(on)
    }
}

/** Multi-select circle: checked is solid black with a white check, unchecked is a hollow circle. */
@Composable
private fun CheckCircle(on: Boolean) {
    val c = MikaTheme.colors
    if (on) {
        Box(Modifier.size(24.dp).background(c.ink, CircleShape), contentAlignment = Alignment.Center) {
            Icon(MikaIcons.Check, null, Modifier.size(15.dp), tint = c.surface)
        }
    } else {
        Box(Modifier.size(24.dp).border(1.8.dp, c.ink3.copy(alpha = 0.5f), CircleShape))
    }
}
