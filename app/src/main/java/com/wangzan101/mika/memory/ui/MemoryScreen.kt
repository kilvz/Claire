package com.wangzan101.mika.memory.ui

import androidx.compose.ui.platform.LocalContext
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.ui.components.keepsKeyboard
import com.wangzan101.mika.ui.components.KeyboardDismissArea
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaNoticeDialog
import com.wangzan101.mika.ui.components.MikaTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.core.learn.knowledge.GuideCatalog
import com.wangzan101.mika.core.learn.memory.MemoryKind
import com.wangzan101.mika.core.learn.memory.MemoryStore
import com.wangzan101.mika.memory.MemoryRuntime
import com.wangzan101.mika.ui.components.ActionSheet
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.EmptyNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.SearchField
import com.wangzan101.mika.ui.components.SegmentedControl
import com.wangzan101.mika.ui.components.SheetAction
import com.wangzan101.mika.ui.components.SubPage
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wangzan101.mika.skills.ui.SkillImportRequest
import com.wangzan101.mika.skills.ui.SkillImportScreen
import com.wangzan101.mika.skills.ui.SkillsSection


/** Order and headings of the memory page's category groups: About you, Preferences. "How to do something" lives on the skills page. */
// Procedures (user asks "do it this way from now on") are also memory, placed under preferences
private val MEMORY_KINDS get() = listOf(MemoryKind.fact to tr(R.string.memory_about_you), MemoryKind.preference to tr(R.string.memory_preferences),
    MemoryKind.procedure to tr(R.string.memory_procedures))


/** The memory page and skills page VMs are constructed only here (shared by both pages). First load of memory and personal skills reads disk and decrypts. */
@Composable
internal fun rememberMemoryViewModel(runtime: MemoryRuntime): State<MemoryViewModel?> {
    val scope = rememberCoroutineScope()
    val app = LocalContext.current.applicationContext as MikaApp
    return produceState<MemoryViewModel?>(null, runtime) {
        value = withContext(Dispatchers.IO) {
            val bundled = GuideCatalog.loadBundled()
            MemoryViewModel(
                runtime.store(), runtime.skills(), scope, runtime.file().brokenNotice,
                onForgotten = { id -> runtime.scope.launch(Dispatchers.IO) { runtime.stripMemory(setOf(id)) } },
                runnableScripts = bundled.runnableScripts(),
                builtinSkillNames = bundled.items.map { it.name }.toSet(),
                onSkillRetired = { app.teach.forget(it) },
            )
        }
    }
}

/** Two pages in settings: Memory (what Claire knows about you), Skills (what Claire can do). Same VM, each shows its own part. */
enum class MemoryPart { Memory, Skills }

/** Memory page or skills page. */
@Composable
fun MemoryDataScreen(
    vm: MemoryViewModel,
    onBack: () -> Unit,
    part: MemoryPart = MemoryPart.Memory,
    importRequest: SkillImportRequest? = null,
    onTeach: (() -> Unit)? = null,
) {
    when (part) {
        MemoryPart.Memory -> MemoryScreen(vm, onBack)
        MemoryPart.Skills -> SkillsScreen(vm, onBack, importRequest = importRequest, onTeach = onTeach)
    }
}

/**
 * Settings › Data & privacy › Memory: what Claire remembers about you. About you, preferences, procedures, with a handwritten entry on the last row; tap one to edit, pin, delete.
 * No toggle, no clear all; tasks already done are looked up by Claire itself and are not listed here.
 */
@Composable
fun MemoryScreen(vm: MemoryViewModel, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ui by vm.ui.collectAsState()
    var searching by rememberSaveable { mutableStateOf(false) }
    SubPage(
        stringResource(R.string.memory_memory), onBack,
        right = { BarIconButton(MikaIcons.Search, stringResource(R.string.search), { searching = !searching; if (!searching) vm.search("") }) },
    ) {
        ui.brokenNotice?.let {
            GroupCard { Text(stringResource(R.string.memory_unreadable), Modifier.padding(16.dp), style = MikaType.Caption, color = MikaTheme.colors.warn) }
        }
        if (searching || ui.query.isNotEmpty()) {
            SearchField(ui.query, vm::search, stringResource(R.string.search), Modifier.testTag("memory-search"))
        }
        MemoryEntries(vm, ui, MEMORY_KINDS)
    }
    MemoryMessage(vm, ui.message)
}

/**
 * Settings › Skills: what Claire can do. Only my skills (import skill on the last row); skills Claire drafts itself come straight in for trial.
 * Procedures are on the memory page; app knowledge and operation routes are Claire's own experience, recorded and used by itself, and don't appear here.
 */
@Composable
fun SkillsScreen(
    vm: MemoryViewModel,
    onBack: () -> Unit,
    /** Skill file shared from the system: opens the import page to preview it on entry. */
    importRequest: SkillImportRequest? = null,
    onTeach: (() -> Unit)? = null,
) {
    var importing by rememberSaveable(importRequest) { mutableStateOf(importRequest != null) }
    // When the import page is open, back first returns to the skills page (the import page has its own preview layer that handles back itself)
    BackHandler { if (importing) importing = false else onBack() }
    if (importing) {
        SkillImportScreen(vm, onBack = { importing = false }, request = importRequest)
        return
    }
    val ui by vm.ui.collectAsState()
    SubPage(stringResource(R.string.memory_skills), onBack) {
        SkillsSection(vm, ui.skills, onImport = { importing = true }, onTeach = onTeach)
    }
    MemoryMessage(vm, ui.message)
}

@Composable
internal fun MemoryEntries(
    vm: MemoryViewModel, ui: MemoryUi, kinds: List<Pair<MemoryKind, String>>, allowAdd: Boolean = true, showEmpty: Boolean = true,
) {
    var editing by remember { mutableStateOf<Row?>(null) }
    var acting by remember { mutableStateOf<Row?>(null) }
    var adding by remember { mutableStateOf(false) }

    val shown = ui.rows.filter { r -> kinds.any { it.first == r.kind } }
    if (allowAdd) {
        // An empty group name would leave a big blank gap; here we only leave the distance of one card
        GroupCard(Modifier.padding(top = 8.dp)) {
            ListRow(MikaIcons.Plus, stringResource(R.string.memory_add), first = true, titleColor = MikaTheme.colors.ink, tone = TileTone.Accent, onClick = { adding = true })
        }
    }
    if (showEmpty && shown.isEmpty()) {
        GroupLabel("")
        EmptyNote(if (ui.query.isBlank()) stringResource(R.string.memory_empty) else stringResource(R.string.not_found))
    }
    kinds.forEach { (kind, label) ->
        val rows = shown.filter { it.kind == kind }
        if (rows.isNotEmpty()) {
            GroupLabel(label)
            GroupCard {
                rows.forEachIndexed { i, r ->
                    MemoryRow(r, first = i == 0, onClick = { acting = r })
                }
            }
        }
    }

    acting?.let { r ->
        ActionSheet(
            r.content,
            listOf(
                SheetAction(stringResource(R.string.edit_it)) { editing = r },
                SheetAction(if (r.pinned) stringResource(R.string.unpin) else stringResource(R.string.pin)) { vm.setPinned(r.id, !r.pinned) },
                SheetAction(stringResource(R.string.confirm_delete), destructive = true) { vm.delete(r.id) },
            ),
            onDismiss = { acting = null },
        )
    }
    editing?.let { r ->
        // Keywords aren't shown for the user to fill in: when editing, the existing ones are kept as-is
        EditDialog(stringResource(R.string.edit_it), r.content, onDismiss = { editing = null }) { content, kind -> vm.save(r.id, kind, content, r.keywords) }
    }
    if (adding) {
        EditDialog(stringResource(R.string.memory_add), "", onDismiss = { adding = false }, kinds = kinds) { content, kind -> vm.save(null, kind, content, emptyList()) }
    }
}

@Composable
internal fun MemoryMessage(vm: MemoryViewModel, message: String?) {
    message?.let { m ->
        MikaNoticeDialog(m, onDismiss = vm::dismissMessage)
    }
}

@Composable
private fun MemoryRow(r: Row, first: Boolean, onClick: (() -> Unit)?) {
    val subtitle = listOfNotNull(
        (if (r.pinned) stringResource(R.string.memory_pinned_prefix) else "") + r.source,
        r.replaces?.let { stringResource(R.string.memory_was, it) },
    ).joinToString("\n")
    androidx.compose.foundation.layout.Box(Modifier.testTag("memory-row")) {
        ListRow(null, r.content, subtitle, first = first, onClick = onClick)
    }
}

@Composable
internal fun Link(text: String, onClick: () -> Unit) {
    Text(text, Modifier.clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 2.dp), style = MikaType.Hint, fontWeight = FontWeight.Medium, color = MikaTheme.colors.ink)
}

/**
 *Add/modify a memory. [onSave] If it can be saved, it returns null (the box is turned off). If it cannot be saved, it returns the reason: the reason is displayed in the box, and the typed words and search terms are retained. After modification, save。
 *When the content is too long, just report the number of words below the input box. You don’t have to wait until you click Save to know how many words you need to delete. Less。
 */
@Composable
private fun EditDialog(
    title: String, content: String, onDismiss: () -> Unit,
    /** Categories selectable when adding manually; hidden when there is only one or none given. */
    kinds: List<Pair<MemoryKind, String>> = emptyList(), onSave: (String, MemoryKind) -> String?,
) {
    var kind by remember { mutableIntStateOf(0) }
    var text by remember { mutableStateOf(content) }
    var problem by remember { mutableStateOf<String?>(null) }
    val length = MemoryStore.storedLength(text)
    val overLength = length > MemoryStore.MAX_CONTENT
    MikaDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            KeyboardDismissArea { Column {
                if (kinds.size > 1) SegmentedControl(kinds.map { it.second }, kind, { kind = it }, Modifier.padding(bottom = 8.dp), tags = kinds.map { "memory-kind-${it.first.name}" })
                MikaTextField(
                    text, { text = it; problem = null }, Modifier.fillMaxWidth().keepsKeyboard().testTag("memory-content"),
                    label = { Text(stringResource(R.string.memory_content)) },
                    isError = overLength,
                    supportingText = {
                        Text(stringResource(R.string.memory_length, length, MemoryStore.MAX_CONTENT), Modifier.testTag("memory-length"))
                    },
                )
                problem?.let { Text(it, Modifier.padding(top = 6.dp).testTag("memory-problem"), style = MikaType.Hint, color = MikaTheme.colors.bad) }
            } }
        },
        confirmButton = {
            TextButton({
                val reason = onSave(text, kinds.getOrNull(kind)?.first ?: MemoryKind.fact)
                problem = reason
                // Only close the dialog if it saved; otherwise keep it open, show the reason inside, and leave the typed text untouched
                if (reason == null) onDismiss()
            }, Modifier.testTag("memory-save")) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
