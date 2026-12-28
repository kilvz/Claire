package com.wangzan101.mika.settings.ui.models

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.model.KlingVideo
import com.wangzan101.mika.core.model.VideoBackends
import com.wangzan101.mika.core.model.VideoRequest
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.Ability
import com.wangzan101.mika.settings.MediaKind
import com.wangzan101.mika.settings.MediaModelOptions
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.Vendor
import com.wangzan101.mika.settings.Vendors
import com.wangzan101.mika.settings.VideoChoice
import com.wangzan101.mika.settings.VideoProviders
import com.wangzan101.mika.settings.VideoSelection
import com.wangzan101.mika.settings.VideoSettings
import com.wangzan101.mika.settings.videoModel
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.InputRow
import com.wangzan101.mika.ui.components.MikaButton
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.openInBrowser
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import kotlinx.coroutines.CancellationException

/**
 * Settings › Models › Video model: same as the image model page. Among connected providers, those that can generate video ([VideoProviders.compatible]) get one group each,
 * merging built-in models ([com.wangzan101.mika.core.model.VideoBackend.models]) with the provider's fetched/refreshable catalog for direct single selection,
 * the selected row has "Try generating" on the right; video services added separately on this page before are still listed as a group, selectable and deletable.
 * Duration, aspect ratio and resolution are decided by Claire each time from the user's words, not set here. When the stored choice doesn't match the current provider, the reason is shown and tasks won't use it.
 * Like speech transcription and voice models, it is not in [com.wangzan101.mika.core.model.ModelRole].
 */
@Composable
fun VideoModelScreen(store: ProviderStore, onBack: () -> Unit, onAsk: (VendorDirectoryRequest.Ask) -> Unit = {}) {
    val context = LocalContext.current
    val settings = remember { VideoSettings.get(context) }
    // The video-only provider's (Kling) own key entry page: opened from the catalog, or from "can do it, not connected yet" on this page
    var keyFor by rememberSaveable { mutableStateOf<String?>(null) }
    val asked by VideoVendorRequest.pending.collectAsState()
    LaunchedEffect(asked) {
        val id = asked ?: return@LaunchedEffect
        VideoVendorRequest.pending.value = null
        // If this provider is already connected, just show the list and don't open the key entry page
        val backends = Vendors.all.firstOrNull { it.id == id }?.video.orEmpty()
        if (settings.state.value.services.none { it.backendId in backends }) keyFor = id
    }
    val vendor = keyFor?.let { id -> Vendors.all.firstOrNull { it.id == id } }
    if (vendor != null) {
        BackHandler { keyFor = null }
        VideoVendorKeyPage(vendor, settings, onDone = { keyFor = null })
        return
    }
    VideoModelPage(store, settings, onBack, onAsk = { ask ->
        if (ask.vendor != null && Vendors.all.firstOrNull { it.id == ask.vendor }?.let(::ownVideoKeyPage) == true) keyFor = ask.vendor
        else onAsk(ask)
    })
}

@Composable
private fun VideoModelPage(store: ProviderStore, settings: VideoSettings, onBack: () -> Unit, onAsk: (VendorDirectoryRequest.Ask) -> Unit) {
    val state by settings.state.collectAsState()
    val providers by store.providers.collectAsState()
    val scope = rememberCoroutineScope()
    val c = MikaTheme.colors
    val trials = remember(scope) { MediaTrials<VideoChoice>(scope) }
    val tests by trials.states.collectAsState()
    val loader = remember(store, scope) { MediaCatalogLoader(store, scope) }
    val listing by loader.listing.collectAsState()
    val serviceModels by loader.serviceModels.collectAsState()
    val compatible = VideoProviders.compatible(providers)
    LaunchedEffect(compatible) { loader.ensureListed(compatible.map { it.provider }) }
    val selection = VideoProviders.resolve(state.choice, providers, state.services)
    val target = when (selection) {
        is VideoSelection.Ready -> selection.target
        is VideoSelection.NoModel -> selection.target
        else -> null
    }
    val choice = state.choice
    val activeModel = choice?.model?.takeIf { target != null }
    val backends = compatible.associate { (p, b) -> p.id to b } +
        state.services.mapNotNull { s -> VideoBackends.of(s.backendId)?.let { s.id to it } }
    val groups = compatible.map { (p, b) ->
        val selected = activeModel?.takeIf { target?.id == p.id }
        val candidates = MediaModelOptions.resolve(MediaKind.Video, b.models, p.models.orEmpty(), selected)
        val emptyHint = when {
            p.savedUntested && p.models.isNullOrEmpty() -> ModelsCopy.UNTESTED_NOTE
            p.models?.isEmpty() == true -> ModelsCopy.NO_LIST_NOTE
            else -> null
        }
        MediaGroup(
            id = p.id,
            name = ModelsCopy.providerName(p),
            candidates = candidates,
            example = b.modelHint,
            onRefresh = if (loader.canList(p)) ({ loader.refreshProvider(p) }) else null,
            listState = listing[p.id],
            emptyHint = emptyHint,
        )
    } + state.services.map { s ->
        val b = VideoBackends.of(s.backendId)
        val selected = activeModel?.takeIf { target?.id == s.id }
        val candidates = MediaModelOptions.resolve(MediaKind.Video, b?.models.orEmpty(), serviceModels[s.id].orEmpty(), selected)
        MediaGroup(
            id = s.id,
            name = s.name,
            candidates = candidates,
            example = b?.modelHint ?: "",
            onRefresh = if (s.backendId != KlingVideo.id) {
                { loader.refreshService(s.id, ProviderConfig.Kind.OpenAiCompat, s.baseUrl, settings.serviceKey(s.id)) }
            } else null,
            listState = listing[s.id],
            emptyHint = if (serviceModels[s.id]?.isEmpty() == true) ModelsCopy.NO_LIST_NOTE else null,
            onDelete = { settings.removeService(s.id) },
        )
    }

    Page(tr(R.string.role_video), onBack) {
        Text(tr(R.string.video_hint), Modifier.padding(top = 4.dp, bottom = 12.dp), fontSize = 14.5.sp, lineHeight = 22.sp, color = c.ink2)
        if (selection is VideoSelection.Stale) FooterNote(tr(R.string.video_choice_stale), Modifier.padding(bottom = 8.dp))
        GroupCard {
            RadioRow(
                tr(R.string.video_none), selected = choice == null, first = true, subtitle = tr(R.string.video_none_sub),
                onClick = { settings.setChoice(null) },
                modifier = Modifier.testTag("video-none"),
            )
        }
        MediaModelGroups(
            groups, target?.id, activeModel,
            onPick = { g, m ->
                val b = backends[g.id] ?: return@MediaModelGroups
                settings.setChoice(VideoChoice(g.id, m, b.id))
            },
            test = choice?.let { tests[it] } ?: MediaTest.Idle,
            onTest = {
                val current = choice?.takeIf { it == settings.state.value.choice } ?: return@MediaModelGroups
                val ready = VideoProviders.resolve(current, store.providers.value, settings.state.value.services) as? VideoSelection.Ready
                    ?: return@MediaModelGroups
                val port = store.videoModel(current, settings)
                val caps = ready.capabilities
                trials.start(current) {
                    if (port == null) return@start MediaTest.Failed(tr(R.string.video_test_failed, tr(R.string.video_test_no_key)))
                    try {
                        val out = port.generate(
                            VideoRequest(
                                "A red apple slowly rotating on a white table",
                                caps.durations.first, caps.aspects.first(),
                                caps.resolutions.minBy { r -> r.filter(Char::isDigit).toIntOrNull() ?: Int.MAX_VALUE },
                            ),
                        )
                        if (out.url == null && out.bytes == null) MediaTest.Failed(tr(R.string.video_test_failed, "no video")) else MediaTest.Ok
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MediaTest.Failed(tr(R.string.video_test_failed, e.message ?: e.javaClass.simpleName))
                    }
                }
            },
            copy = MediaTryCopy(tr(R.string.video_try), tr(R.string.video_trying), tr(R.string.video_service_delete)),
            idleNote = tr(R.string.video_test_note),
        )
        MediaAddProvider(Ability.Video, VendorFilter.Video, providers, noneConnected = groups.isEmpty(), onAsk = onAsk, ownKeyPage = ::ownVideoKeyPage)
    }
}

/** A video-only vendor clicked in the catalog: the video page opens its key entry page. */
object VideoVendorRequest {
    val pending = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}

/** The video-only vendors with no chat API, connected separately on the video page (Kling). */
internal fun ownVideoKeyPage(v: Vendor): Boolean =
    v.presets.isEmpty() && v.video.any { VideoBackends.of(it)?.defaultBaseUrl != null }

/** Key entry page for a video-only vendor: the URL is the vendor's official one, enter and save the key, select its first model once saved, then return to the video models page. */
@Composable
private fun VideoVendorKeyPage(vendor: Vendor, settings: VideoSettings, onDone: () -> Unit) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val backend = vendor.video.firstNotNullOfOrNull { VideoBackends.of(it) } ?: return
    val url = backend.defaultBaseUrl ?: return
    var key by rememberSaveable { mutableStateOf("") }
    Page(vendor.name, onDone) {
        GroupCard(Modifier.padding(top = 8.dp)) {
            // The URL is the vendor's official one, shown read-only
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(tr(R.string.models_url), style = MikaType.Body, color = c.ink)
                Text(url, Modifier.padding(top = 4.dp), fontSize = 13.5.sp, fontFamily = FontFamily.Monospace, color = c.ink2)
            }
            InputRow("API Key", key, onChange = { key = it }, placeholder = "sk-…", secret = true, first = false, modifier = Modifier.testTag("video-vendor-key"))
        }
        vendor.keyUrl?.let { site ->
            Text(
                ModelSetupCopy.KEY_WEBSITE + " ↗",
                Modifier.padding(start = 16.dp, top = 8.dp).clickable { openInBrowser(context, site) },
                style = MikaType.Caption, color = c.ink,
            )
        }
        FooterNote(tr(R.string.models_key_note))
        MikaButton(
            tr(R.string.save),
            onClick = { settings.addService(vendor.name, url, key.trim(), backend.id, backend.models.first()); onDone() },
            enabled = key.isNotBlank(),
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp).testTag("video-vendor-save"),
        )
    }
}
