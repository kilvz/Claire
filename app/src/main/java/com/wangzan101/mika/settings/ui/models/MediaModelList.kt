package com.wangzan101.mika.settings.ui.models

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.model.ListFailure
import com.wangzan101.mika.core.model.ListedModel
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.ModelListResult
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.Ability
import com.wangzan101.mika.settings.MediaModelCandidates
import com.wangzan101.mika.settings.MediaModelOptions
import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.accountSession
import com.wangzan101.mika.settings.chatGptSession
import com.wangzan101.mika.settings.hasKey
import com.wangzan101.mika.settings.listModels
import com.wangzan101.mika.settings.rememberModels
import com.wangzan101.mika.ui.components.BarIconButton
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.InputRow
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.SearchField
import com.wangzan101.mika.ui.components.TileTone
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shared list for the image and video model pages: among connected providers that can do this, one group per provider; prefer listing built-in and already-fetched selectable models for direct single selection,
 * when there are many models, support search or expanding the full catalog per group; when selectable models exist, collapse manual input into a fallback entry; when there is no selectable list, expand manual input directly.
 * To the right of the selected row is "Try draw / Try generate"; the result is written on this button, and the failure reason is written below that row.
 */
internal class MediaGroup(
    val id: String,
    val name: String,
    /** Candidate models after merging built-in presets with the provider catalog. */
    val candidates: MediaModelCandidates,
    /** Example for the manual input row. */
    val example: String,
    /** Refresh this provider's model list; null when listing models is unsupported (e.g. Kling). */
    val onRefresh: (() -> Unit)? = null,
    /** State of listing models in progress or the last refresh failure. */
    val listState: ListState? = null,
    /** Explanation when the list is empty (e.g. the provider offers no model list, or the test was skipped and nothing has been fetched yet). */
    val emptyHint: String? = null,
    /** Services added separately on the image / video page before: keep a delete row under the group. */
    val onDelete: (() -> Unit)? = null,
)

/** Button labels: when idle and when running. */
internal class MediaTryCopy(val idle: String, val running: String, val deleteService: String)

/**
 * Shared provider model list fetcher for the image and video pages:
 * - When a connected provider has not listed models yet ([Provider.models] is null), fetch once automatically and write back via [ProviderStore.rememberModels];
 * - Tapping refresh re-fetches the model list for connected providers or legacy standalone services; concurrent calls are deduplicated, and failure reasons are collected into [ListState.Failed].
 */
internal class MediaCatalogLoader(
    private val store: ProviderStore,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val formatFailure: (ModelListResult.Failed) -> String = ModelsCopy::listFailure,
) {
    private val _listing = MutableStateFlow<Map<String, ListState>>(emptyMap())
    val listing: StateFlow<Map<String, ListState>> = _listing.asStateFlow()

    private val _serviceModels = MutableStateFlow<Map<String, List<ListedModel>>>(emptyMap())
    val serviceModels: StateFlow<Map<String, List<ListedModel>>> = _serviceModels.asStateFlow()

    private val jobs = mutableMapOf<String, Job>()

    fun canList(p: Provider): Boolean = if (p.signIn != null) store.hasKey(p.id) else when (p.kind) {
        ProviderConfig.Kind.ChatGpt -> store.chatGptSession(p.id)?.signedIn == true
        ProviderConfig.Kind.Xai -> store.accountSession(p.id)?.signedIn == true
        else -> true
    }

    fun ensureListed(providers: List<Provider>) {
        providers.filter { it.models == null && _listing.value[it.id] == null && canList(it) }
            .forEach(::refreshProvider)
    }

    fun refreshProvider(p: Provider) {
        if (jobs[p.id]?.isActive == true) return
        _listing.update { it + (p.id to ListState.Running) }
        jobs[p.id] = scope.launch {
            val result = listSafely { store.listModels(p) }
            val models: List<ListedModel>? = when (result) {
                is ModelListResult.Ok -> result.models
                is ModelListResult.Failed -> if (result.reason == ListFailure.NotSupported) emptyList() else null
            }
            if (models != null) withContext(io) { store.rememberModels(p.id, models) }
            val after = if (result is ModelListResult.Failed && models == null) {
                ListState.Failed(formatFailure(result))
            } else {
                ListState.Idle
            }
            _listing.update { it + (p.id to after) }
        }
    }

    fun refreshService(serviceId: String, kind: ProviderConfig.Kind, baseUrl: String, apiKey: String?) {
        if (jobs[serviceId]?.isActive == true) return
        _listing.update { it + (serviceId to ListState.Running) }
        jobs[serviceId] = scope.launch {
            val result = listSafely { store.listModels(kind, baseUrl, apiKey) }
            val models: List<ListedModel>? = when (result) {
                is ModelListResult.Ok -> result.models
                is ModelListResult.Failed -> if (result.reason == ListFailure.NotSupported) emptyList() else null
            }
            if (models != null) _serviceModels.update { it + (serviceId to models) }
            val after = if (result is ModelListResult.Failed && models == null) {
                ListState.Failed(formatFailure(result))
            } else {
                ListState.Idle
            }
            _listing.update { it + (serviceId to after) }
        }
    }

    private suspend fun listSafely(block: suspend () -> ModelListResult): ModelListResult = try {
        withContext(io) { block() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        when (e) {
            is ModelError.IllegalHeader, is IllegalArgumentException -> ModelListResult.Failed(ListFailure.IllegalKey)
            else -> ModelListResult.Failed(ListFailure.of(e), e.message.orEmpty())
        }
    }
}

@Composable
internal fun MediaModelGroups(
    groups: List<MediaGroup>,
    selectedGroup: String?,
    selectedModel: String?,
    onPick: (MediaGroup, String) -> Unit,
    test: MediaTest,
    onTest: () -> Unit,
    copy: MediaTryCopy,
    /** One line shown below the selected row when not tried yet (video: billed, takes a few minutes). */
    idleNote: String? = null,
) {
    val c = MikaTheme.colors
    var filter by rememberSaveable { mutableStateOf("") }
    val q = filter.trim()
    val totalSearchable = groups.sumOf { it.candidates.allCount }
    if (MediaModelOptions.showFilter(totalSearchable, filter)) {
        GroupLabel(ModelsCopy.PICK_FROM, Modifier.padding(top = 8.dp))
        Box(Modifier.padding(bottom = 4.dp)) {
            SearchField(
                filter, { filter = it }, ModelsCopy.FILTER_HINT,
                Modifier.testTag("media-model-filter"),
                onClear = { filter = "" },
                clearTag = "media-model-filter-clear",
            )
        }
    }
    var anyShown = false
    groups.forEach { g ->
        key(g.id) {
            var showAll by rememberSaveable(g.id) { mutableStateOf(false) }
            var manualOpen by rememberSaveable(g.id) { mutableStateOf(false) }
            var name by rememberSaveable(g.id) { mutableStateOf("") }
            val activeModel = selectedModel?.takeIf { g.id == selectedGroup }
            val view = MediaModelOptions.visible(g.candidates, q, showAll, activeModel)
            if (q.isEmpty() || view.shown.isNotEmpty()) {
                anyShown = true

                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    GroupLabel(g.name, Modifier.weight(1f))
                    g.onRefresh?.let { refresh ->
                        BarIconButton(
                            MikaIcons.Refresh, ModelsCopy.REFRESH, refresh,
                            enabled = g.listState != ListState.Running,
                            modifier = Modifier.testTag("media-refresh-${g.id}"),
                        )
                    }
                }
                GroupCard {
                    view.shown.forEachIndexed { i, m ->
                        val on = g.id == selectedGroup && m == selectedModel
                        val below = when {
                            !on -> null
                            test is MediaTest.Failed -> test.reason to true
                            test == MediaTest.Idle && idleNote != null -> idleNote to false
                            else -> null
                        }
                        RadioRow(
                            m, selected = on, first = i == 0, onClick = { onPick(g, m) },
                            titleStyle = ModelIdStyle,
                            below = below?.let { (text, bad) ->
                                { Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = if (bad) c.bad else c.ink3) }
                            },
                            modifier = Modifier.testTag("media-model-$m"),
                        ) { if (on) MediaTryPill(test, copy.idle, copy.running, onTest) }
                    }
                    if (q.isEmpty() && view.canShowAll) {
                        ListRow(
                            null, ModelsCopy.viewAll(g.candidates.allCount),
                            first = view.shown.isEmpty(),
                            titleColor = c.ink,
                            onClick = { showAll = true },
                            modifier = Modifier.testTag("media-show-all-${g.id}"),
                        ) { RowChevron() }
                    }
                    if (q.isEmpty()) {
                        val hasSelectable = !g.candidates.isEmpty
                        if (hasSelectable && !manualOpen) {
                            ListRow(
                                null, ModelSetupCopy.MANUAL_ON,
                                first = false,
                                titleColor = c.ink2,
                                onClick = { manualOpen = true },
                                modifier = Modifier.testTag("media-manual-toggle-${g.id}"),
                            ) { RowChevron() }
                        } else {
                            InputRow(
                                ModelsCopy.MODEL_NAME, name, { name = it }, g.example,
                                first = view.shown.isEmpty() && !view.canShowAll,
                                onClear = { name = "" },
                                clearDescription = tr(R.string.clear),
                                modifier = Modifier.testTag("media-manual-${g.id}"),
                            ) {
                                Text(
                                    ModelsCopy.USE,
                                    Modifier.clickable(enabled = name.isNotBlank()) {
                                        onPick(g, name.trim())
                                        name = ""
                                        manualOpen = false
                                    }.testTag("media-manual-use-${g.id}"),
                                    style = MikaType.Label,
                                    color = if (name.isNotBlank()) c.accent else c.ink3,
                                )
                            }
                        }
                        g.onDelete?.let { delete ->
                            ListRow(MikaIcons.Trash, copy.deleteService, titleColor = c.bad, tone = TileTone.Bad, onClick = delete)
                        }
                    }
                }
                when {
                    g.listState == ListState.Running -> FooterNote(ModelsCopy.LISTING, Modifier.testTag("media-listing-${g.id}"))
                    g.listState is ListState.Failed -> FooterNote(ModelSetupCopy.failed(g.listState.message), Modifier.testTag("media-list-failed-${g.id}"), color = c.bad)
                    view.hiddenCount > 0 -> FooterNote(ModelsCopy.more(view.hiddenCount))
                    q.isEmpty() && g.candidates.isEmpty && g.emptyHint != null -> FooterNote(g.emptyHint)
                }
            }
        }
    }
    if (q.isNotEmpty() && !anyShown) {
        FooterNote(ModelsCopy.NO_MATCH, Modifier.testTag("media-no-match"))
    }
}

/** The "Try it" on the right of the selected row: the result is written on the button. When [stoppable], it can still be tapped while testing (stop). */
@Composable
internal fun MediaTryPill(test: MediaTest, idle: String, running: String, onTest: () -> Unit, stoppable: Boolean = false, tag: String = "media-try") {
    val c = MikaTheme.colors
    val (bg, fg) = when (test) {
        MediaTest.Ok -> c.ok.copy(alpha = 0.12f) to c.ok
        is MediaTest.Failed -> c.bad.copy(alpha = 0.12f) to c.bad
        else -> c.fill to c.ink
    }
    Row(
        Modifier.clip(RoundedCornerShape(15.dp)).background(bg)
            .clickable(enabled = stoppable || test != MediaTest.Running, onClick = onTest)
            .padding(horizontal = 12.dp, vertical = 6.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (test == MediaTest.Running) CircularProgressIndicator(Modifier.size(12.dp), color = c.ink2, strokeWidth = 1.5.dp)
        Text(
            when (test) {
                MediaTest.Idle -> idle
                MediaTest.Running -> running
                MediaTest.Ok -> tr(R.string.media_test_ok)
                is MediaTest.Failed -> tr(R.string.media_test_failed)
            },
            fontSize = 13.5.sp, color = fg, maxLines = 1,
        )
    }
}

/**
 * Page bottom: when none of the capable ones are connected, first list the "can do it, not yet connected" providers, and always end with a row "Add provider" (opens the catalog, filtered for this).
 */
@Composable
internal fun MediaAddProvider(
    ability: Ability, filter: VendorFilter, providers: List<Provider>, noneConnected: Boolean, onAsk: (VendorDirectoryRequest.Ask) -> Unit,
    ownKeyPage: (com.wangzan101.mika.settings.Vendor) -> Boolean = { false },
) {
    if (noneConnected) {
        FooterNote(tr(if (ability == Ability.Image) R.string.image_none_connected else R.string.video_none_connected), Modifier.padding(top = 8.dp))
        UnconnectedVendors(ability, providers, onAsk, ownKeyPage)
    }
    GroupCard(Modifier.padding(top = 12.dp)) {
        ListRow(
            MikaIcons.Plus, tr(R.string.models_add_provider), subtitle = tr(R.string.media_add_provider_sub, filterName(filter)), first = true,
            onClick = { onAsk(VendorDirectoryRequest.Ask(ability)) }, modifier = Modifier.testTag("media-add-provider"),
        ) { RowChevron() }
    }
}
