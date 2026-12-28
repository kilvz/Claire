package com.wangzan101.mika.chat.ui


import androidx.compose.foundation.layout.Spacer
import com.wangzan101.mika.ui.components.SquircleShape
import com.wangzan101.mika.R
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import com.wangzan101.mika.chat.DeleteBatch
import com.wangzan101.mika.chat.Project
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape

import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.chat.ConversationSearch
import com.wangzan101.mika.settings.Prerequisites
import androidx.compose.ui.geometry.Rect
import com.wangzan101.mika.ui.components.MikaLogo
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.ui.theme.WordmarkWeight

/**
 * Side drawer: slides out from the start edge together with the chat card. Top left is the logo, right is settings (with a small red dot when there are issues to handle or a new version);
 * Below is the feature list (long-press and drag to reorder; the "More" row is the divider), then in-progress, projects, pinned and recent conversations;
 * At the very bottom float two glass pieces, the search field and new conversation; conversations scroll underneath them. Tapping the search field enters search: the feature list collapses, only results are listed, and the search bar moves up with the keyboard.
 * Opening and closing are managed by the drawer outside; this only lays out content and hands taps to callbacks.
 */
@Composable
fun ChatDrawer(
    check: Prerequisites.Check,
    sections: DrawerSections,
    /** Text in the search field; when non-blank the drawer switches to search results and the entry area gives way to them. */
    query: String = "",
    onQueryChange: (String) -> Unit = {},
    /** Results for the current query; [DrawerSearch.searching] is true while the search is still running. */
    search: DrawerSearch? = null,
    /** Show the search field when there is a search index; it stays visible even with no conversations. */
    canSearch: Boolean = false,
    /** Archive filter for search results: all / only unarchived / only archived. */
    searchFilter: SearchArchiveFilter = SearchArchiveFilter.All,
    onSearchFilterChange: (SearchArchiveFilter) -> Unit = {},
    onNew: () -> Unit,
    /** What each feature in the feature list does when tapped. */
    onPlans: () -> Unit = {},
    onMiniApps: () -> Unit = {},
    onFiles: () -> Unit = {},
    onSavedTasks: () -> Unit = {},
    onBrowser: () -> Unit = {},
    onTeach: () -> Unit = {},
    onCalls: () -> Unit = {},
    /** Let AI use Claire, messaging channels: the same page as entering from settings. */
    onConnectAi: () -> Unit = {},
    onChannels: () -> Unit = {},
    onSettings: () -> Unit,
    onOpen: (DrawerConversation) -> Unit,
    onAbout: () -> Unit = {},
    /** New version available: an "Update" button appears left of settings; tapping it opens the release notes. */
    onUpdate: (() -> Unit)? = null,
    /** Long-press on a saved conversation: pop up the action menu (pin, rename, delete) in place; carries that row's position and size in the window. */
    onActions: (DrawerConversation, Rect) -> Unit = { _, _ -> },
    /** Selection mode: a checkbox appears on the left of each row and tapping a row toggles it; the bottom becomes "N selected / Select all / Delete". */
    selecting: Boolean = false,
    selected: Set<String> = emptySet(),
    onExitSelect: () -> Unit = {},
    onToggleSelect: (DrawerConversation) -> Unit = {},
    onSelectAll: () -> Unit = {},
    onDeleteSelected: () -> Unit = {},
    /** Batch unarchive. */
    onUnarchiveSelected: () -> Unit = {},
    /** Batch archive. */
    onArchiveSelected: () -> Unit = {},
    /** Progress and results of a batch delete; shown at the bottom and cleared from outside a few seconds after it finishes. */
    deleteBatch: DeleteBatch? = null,
    /** Result of a batch archive; shown at the bottom and cleared from outside a few seconds later. */
    archiveBatch: ArchiveBatch? = null,
    /** The item just archived; the bottom shows "Undo" and it is cleared from outside a few seconds later. */
    archiveUndo: ArchiveUndo? = null,
    onUndoArchive: () -> Unit = {},
    /** Conversations listed in the archive view; newest archived first. */
    archived: List<DrawerConversation> = emptyList(),
    /** The archive view is showing: the list becomes archived conversations and the search field and navigation entries are collapsed. */
    archivedView: Boolean = false,
    onOpenArchive: () -> Unit = {},
    onExitArchive: () -> Unit = {},
    showProjectsSection: Boolean = false,
    collapsedProjects: Set<String> = emptySet(),
    onToggleProject: (String) -> Unit = {},
    onNewProject: () -> Unit = {},
    onNewInProject: (String) -> Unit = {},
    onProjectActions: (Project, Rect) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    containerColor: Color = MikaTheme.colors.bg,
    permanent: Boolean = false,
    open: Boolean = true,
    onShowScreen: (() -> Unit)? = null,
) {
    val c = MikaTheme.colors
    val searchActive = canSearch && !archivedView && query.isNotBlank()
    val searchResults = search.takeIf { searchActive }
    val selectableIds = remember(sections, archived, archivedView, searchResults) {
        drawerSelectableIds(sections, archived, archivedView, searchResults)
    }
    val selectedCount = selected.count { it in selectableIds }
    val allSelected = selectableIds.isNotEmpty() && selectedCount == selectableIds.size
    // Tapping into the search field enters search: the feature list collapses, the bottom bar becomes a light gray search field plus "Cancel"; with text, the list becomes results (results stay when entering multi-select from search)
    var searchFocused by remember { mutableStateOf(false) }
    val searchMode = canSearch && !selecting && !archivedView && (searchFocused || query.isNotBlank())
    val focusManager = LocalFocusManager.current
    val haze = remember { HazeState() }
    val barShown = !selecting && !archivedView
    Column(
        modifier.fillMaxHeight().then(if (permanent) Modifier else Modifier.widthIn(max = DrawerWidth)).fillMaxWidth()
            .background(containerColor)
            .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.navigationBars))
            .testTag("drawer"),
    ) {
        // Masthead: the logo and "Claire" are for looking at, no background, with space below to separate from the feature list; settings is for tapping, made a glass circle, directly above "New conversation" at the bottom
        Row(
            Modifier.fillMaxWidth().height(68.dp).padding(start = DrawerEdge, end = DrawerRowOuter),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MikaLogo(28.dp, shape = SquircleShape)
            Spacer(Modifier.width(10.dp))
            // System font, medium weight: "Claire" is just a signature, not competing with the features below
            Text("Claire", style = MikaType.Title.copy(fontSize = 20.sp, fontWeight = WordmarkWeight), color = c.ink)
            Spacer(Modifier.weight(1f))
            // Multi-select is entered from the long-press menu; once inside, this becomes "Cancel", and back also exits
            if (selecting) HeaderAction(stringResource(R.string.cancel), "drawer-select-cancel", c.ink2, onExitSelect)
            else {
                onUpdate?.let { UpdateButton(haze, it); Spacer(Modifier.width(10.dp)) }
                NewChatButton(haze, onClick = onNew)
            }
        }
        Spacer(Modifier.height(10.dp))
        // The user's own things and common features; settings only holds configuration
        val entries = listOf(
            // Reaching Claire from outside the phone: other AIs use it, tasks sent from chat apps; the globe is for the browser, so use a link and chat bubbles here
            DrawerEntry("connect", MikaIcons.Link, stringResource(R.string.mcp_title), "drawer-connect-ai", onConnectAi),
            DrawerEntry("channels", MikaIcons.Chats, stringResource(R.string.messaging_channels_title), "drawer-channels", onChannels),
            DrawerEntry("saved", MikaIcons.Star, stringResource(R.string.recommendations_title), "drawer-saved-tasks", onSavedTasks),
            DrawerEntry("plans", MikaIcons.Clock, stringResource(R.string.drawer_plans), "drawer-plans", onPlans),
            // The folder is for projects; the file library uses a document icon
            DrawerEntry("files", MikaIcons.Doc, stringResource(R.string.file_library_title), "drawer-files", onFiles),
            DrawerEntry("browser", MikaIcons.Globe, stringResource(R.string.drawer_browser), "drawer-browser", onBrowser),
            DrawerEntry("mini", MikaIcons.Cube, stringResource(R.string.miniapp_flag_title), "drawer-miniapps", onMiniApps),
            DrawerEntry("calls", MikaIcons.Handset, stringResource(R.string.drawer_calls), "drawer-calls", onCalls),
            DrawerEntry("teach", MikaIcons.Hand, stringResource(R.string.teach_title), "drawer-teach", onTeach),
            // Projects are an advanced feature: with no projects yet, the new-project entry sits here (collapsed under "More" by default); once projects exist there is a "Projects" section below and the "+" next to its title is the entry, so it is not repeated here
            DrawerEntry("project", MikaIcons.FolderPlus, stringResource(R.string.drawer_new_project), "drawer-new-project", onNewProject),
        ).filter { it.key != "project" || !showProjectsSection }
        // While searching, the row below the field filters by archive state; the archive view has no search, so naturally no such row either
        if (searchActive && !selecting) SearchArchiveFilterRow(searchFilter, onSearchFilterChange)
        // The normal list's scroll position is preserved while the drawer collapses and while switching into search/archive; when collapsed the LazyColumn is not mounted, so an empty list doesn't clamp the position back to the top
        val normalList = rememberLazyListState()
        val normalFirst = drawerNormalFirstKey(sections, showProjectsSection, hasArchiveEntry = !selecting && archived.isNotEmpty())
        var lastNormalFirst by remember { mutableStateOf<String?>(null) }
        val mode = when {
            searchActive -> DrawerListMode.Search
            archivedView -> DrawerListMode.Archive
            else -> DrawerListMode.Normal
        }
        val terms = remember(query) { ConversationSearch.termsOf(query) }
        // The archive view groups by this week / this month / earlier; groups live in the same list
        val archiveGrouping = remember(archived) { archiveGroups(archived, System.currentTimeMillis()) }
        Box(Modifier.fillMaxWidth().weight(1f).imePadding()) {
        if (open) {
            key(mode) {
                val list = when (mode) {
                    DrawerListMode.Normal -> normalList
                    DrawerListMode.Search, DrawerListMode.Archive -> rememberLazyListState()
                }
                if (mode == DrawerListMode.Normal) {
                    LaunchedEffect(normalFirst) {
                        val firstVisibleKey = normalList.layoutInfo.visibleItemsInfo.firstOrNull()?.key
                        if (shouldResetDrawerScrollToTop(lastNormalFirst, normalFirst, firstVisibleKey, normalList.firstVisibleItemScrollOffset)) {
                            normalList.requestScrollToItem(0)
                        }
                        lastNormalFirst = normalFirst
                    }
                } else if (mode == DrawerListMode.Search) {
                    LaunchedEffect(query, searchFilter) {
                        list.requestScrollToItem(0)
                    }
                }
                LazyColumn(
                    Modifier.fillMaxSize().hazeSource(haze), state = list,
                    // Leave room for the glass bottom bar so the last item can scroll up into view
                    contentPadding = PaddingValues(bottom = if (barShown) 84.dp else 12.dp),
                ) {
                    if (searchActive) {
                        item("h-search") { SectionLabel(stringResource(R.string.drawer_search_results)) }
                        // Keep showing the hint while the body is being scanned; also show it when title hits are already listed, meaning results will still be filled in
                        if (search?.searching != false) item("searching") { SearchHint(stringResource(R.string.drawer_searching)) }
                        items(search?.hits.orEmpty(), key = { "s-${it.id}" }) {
                            // With "archived only" every row is archived, so no need to mark it; for other filters use the small archive icon to mark conversations that were put away
                            ConversationEntry(
                                it, onOpen, onActions, terms,
                                selecting = selecting, selected = it.id in selected, onToggleSelect = onToggleSelect,
                                showArchivedMark = searchFilter != SearchArchiveFilter.Archived, showProjectMark = true,
                            )
                        }
                        if (search != null && !search.searching && search.hits.isEmpty()) {
                            item("search-empty") { SearchEmpty(query) }
                        }
                        if (search?.truncated == true) {
                            item("search-more") { SearchHint(stringResource(R.string.drawer_search_truncated, ConversationSearch.MAX_HITS)) }
                        }
                    } else if (archivedView) {
                        item("h-archive") { ArchiveHeader(archived.size, onExitArchive) }
                        if (archived.isEmpty()) item("archive-empty") { ArchiveEmpty() }
                        archiveGrouping.forEach { group ->
                            item("h-archive-${group.period.name}") { SectionLabel(archivePeriodLabel(group.period)) }
                            items(group.rows, key = { "a-${it.id}" }) {
                                ConversationEntry(
                                    it, onOpen, onActions, showArchivedMark = false, showProjectMark = true,
                                    selecting = selecting, selected = it.id in selected, onToggleSelect = onToggleSelect,
                                )
                            }
                        }
                    } else {
                        // The nav list always occupies the first item and is merely not drawn during search or multi-select: removing the whole item and putting it back would make the list anchor on the next item, and on return the nav list would be scrolled off the top out of sight
                        item("nav") {
                            if (!searchMode && !selecting) {
                                Column {
                                    DrawerNavList(entries, Modifier.padding(top = 2.dp, bottom = 4.dp))
                                    if (permanent) onShowScreen?.let {
                                        Column(Modifier.padding(horizontal = 12.dp)) { NavEntry(MikaIcons.Screens, stringResource(R.string.screens_preview), onClick = it) }
                                    }
                                }
                            }
                        }
                        if (sections.running.isNotEmpty()) {
                            item("h-running") { SectionLabel(stringResource(R.string.drawer_running)) }
                            items(sections.running, key = { "r-${it.id}" }) {
                                ConversationEntry(it, onOpen, onActions, selecting = selecting, selected = it.id in selected, onToggleSelect = onToggleSelect, showProjectMark = true)
                            }
                        }
                        if (showProjectsSection) {
                            item("h-projects") { ProjectsHeader(onNewProject = onNewProject) }
                            sections.projects.forEach { group ->
                                val collapsed = group.project.id in collapsedProjects
                                item("proj-h-${group.project.id}") {
                                    ProjectGroupHeader(
                                        project = group.project,
                                        count = group.rows.size,
                                        collapsed = collapsed,
                                        onToggle = { onToggleProject(group.project.id) },
                                        onNewChat = { onNewInProject(group.project.id) },
                                        onActions = { bounds -> onProjectActions(group.project, bounds) },
                                    )
                                }
                                if (!collapsed) {
                                    if (group.rows.isEmpty()) {
                                        item("proj-empty-${group.project.id}") {
                                            Text(
                                                stringResource(R.string.drawer_project_empty),
                                                Modifier.padding(start = ProjectContentStart, end = 20.dp, top = 2.dp, bottom = 6.dp),
                                                style = MikaType.Hint, color = c.ink3,
                                            )
                                        }
                                    } else {
                                        items(group.rows, key = { "proj-${group.project.id}-${it.id}" }) {
                                            ConversationEntry(
                                                it, onOpen, onActions, selecting = selecting, selected = it.id in selected,
                                                onToggleSelect = onToggleSelect, indent = ProjectRowIndent,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (sections.pinned.isNotEmpty()) {
                            item("h-pinned") { SectionLabel(stringResource(R.string.drawer_pinned)) }
                            items(sections.pinned, key = { "p-${it.id}" }) {
                                ConversationEntry(
                                    it, onOpen, onActions, selecting = selecting, selected = it.id in selected,
                                    onToggleSelect = onToggleSelect,
                                )
                            }
                        }
                        if (sections.recent.isNotEmpty()) {
                            item("h-recent") { SectionLabel(stringResource(R.string.drawer_recent)) }
                            items(sections.recent, key = { "c-${it.id}" }) {
                                ConversationEntry(
                                    it, onOpen, onActions, selecting = selecting, selected = it.id in selected,
                                    onToggleSelect = onToggleSelect,
                                )
                            }
                        }
                    }
                    if (!searchActive && !selecting && !archivedView && archived.isNotEmpty()) {
                        item("archive-entry") { ArchiveEntry(archived.size, onOpenArchive) }
                    }
                    item(DRAWER_END_KEY) { Box(Modifier.height(1.dp)) }
                }
            }
        }
        if (barShown) {
            // A faint gradient at the very bottom layer of the screen; the conversation fades out gradually as it scrolls near the glass, not cut off abruptly
            if (!searchMode) {
                Box(
                    Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(72.dp)
                        .background(Brush.verticalGradient(listOf(Color.Transparent, c.bg.copy(alpha = 0.75f)))),
                )
            }
            DrawerBottomBar(
                haze, searching = searchMode, canSearch = canSearch,
                query = query, onQueryChange = onQueryChange,
                onFocusChange = { searchFocused = it },
                onCancel = {
                    onQueryChange("")
                    focusManager.clearFocus()
                },
                settingsDot = !readiness(check).second,
                onSettings = onSettings,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        }
        // Batch delete progress / results linger at the bottom for a few seconds
        deleteBatch?.let { DeleteStatusBar(it) }
        archiveBatch?.let { ArchiveStatusBar(it) }
        if (!selecting) archiveUndo?.let { ArchiveUndoBar(it, onUndoArchive) }
        if (selecting) {
            val archivedSelection = if (searchResults == null) archivedView else searchResults.selectedArchiveState(selected, searchFilter)
            SelectBar(selectedCount, allSelected, onSelectAll, archivedSelection, onArchiveSelected, onUnarchiveSelected, onDeleteSelected)
        }
    }
}

private enum class DrawerListMode { Normal, Search, Archive }
