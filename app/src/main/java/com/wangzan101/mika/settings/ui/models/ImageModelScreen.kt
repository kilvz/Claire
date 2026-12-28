package com.wangzan101.mika.settings.ui.models

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.model.ImageAspect
import com.wangzan101.mika.core.model.ImageRequest
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.Ability
import com.wangzan101.mika.settings.ImageChoice
import com.wangzan101.mika.settings.ImageModelSettings
import com.wangzan101.mika.settings.ImageProtocol
import com.wangzan101.mika.settings.MediaKind
import com.wangzan101.mika.settings.MediaModelOptions
import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.settings.ProviderConfig
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.Vendors
import com.wangzan101.mika.settings.canGenerateImages
import com.wangzan101.mika.settings.imageModel
import com.wangzan101.mika.settings.imageProtocol
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.CancellationException

/**
 * Settings › Models › Image models: among connected providers, those that can generate images, one group per provider, merging built-in recommendations with the provider's fetched/refreshable model catalog for direct single selection;
 * the selected row has "Test draw" on the right. Image services added separately on this page before are still listed as a group, can refresh models, be selected and deleted, but can no longer be added (relay stations are connected under "Custom endpoint" in the catalog).
 * When no provider that can generate images is connected, list the ones that "can do it, not yet connected"; at the very bottom is always "Add provider".
 * Not part of [com.wangzan101.mika.core.model.ModelRole]: image models take no part in chat, tool calls or context.
 */
@Composable
fun ImageModelScreen(store: ProviderStore, onBack: () -> Unit, onAsk: (VendorDirectoryRequest.Ask) -> Unit = {}) {
    val context = LocalContext.current
    val settings = remember { ImageModelSettings.get(context) }
    val state by settings.state.collectAsState()
    val providers by store.providers.collectAsState()
    val scope = rememberCoroutineScope()
    val c = MikaTheme.colors
    val trials = remember(scope) { MediaTrials<ImageChoice>(scope) }
    val tests by trials.states.collectAsState()
    val loader = remember(store, scope) { MediaCatalogLoader(store, scope) }
    val listing by loader.listing.collectAsState()
    val serviceModels by loader.serviceModels.collectAsState()
    val eligible = providers.filter(Provider::canGenerateImages)
    LaunchedEffect(eligible) { loader.ensureListed(eligible) }
    val choice = state.choice?.takeIf { selected ->
        eligible.any { it.id == selected.providerId } || state.services.any { it.id == selected.providerId }
    }
    val groups = eligible.map { p ->
        val offered = Vendors.of(p)?.imageFor(p)?.models.orEmpty()
        val selected = choice?.model?.takeIf { choice.providerId == p.id }
        val candidates = MediaModelOptions.resolve(MediaKind.Image, offered, p.models.orEmpty(), selected)
        val example = candidates.primary.firstOrNull()
            ?: if (p.kind == ProviderConfig.Kind.Gemini) "gemini-2.5-flash-image" else "gpt-image-1"
        val emptyHint = when {
            p.savedUntested && p.models.isNullOrEmpty() -> ModelsCopy.UNTESTED_NOTE
            p.models?.isEmpty() == true -> ModelsCopy.NO_LIST_NOTE
            else -> null
        }
        MediaGroup(
            id = p.id,
            name = ModelsCopy.providerName(p),
            candidates = candidates,
            example = example,
            onRefresh = if (loader.canList(p)) ({ loader.refreshProvider(p) }) else null,
            listState = listing[p.id],
            emptyHint = emptyHint,
        )
    } + state.services.map { s ->
        val preset = MediaModelOptions.presetImageModels(s.protocol, s.baseUrl)
        val listed = serviceModels[s.id].orEmpty()
        val selected = choice?.model?.takeIf { choice.providerId == s.id }
        val candidates = MediaModelOptions.resolve(MediaKind.Image, preset, listed, selected)
        val example = candidates.primary.firstOrNull()
            ?: if (s.protocol == ImageProtocol.GeminiImage) "gemini-2.5-flash-image" else "gpt-image-1"
        val listKind = if (s.protocol == ImageProtocol.GeminiImage) ProviderConfig.Kind.Gemini else ProviderConfig.Kind.OpenAiCompat
        MediaGroup(
            id = s.id,
            name = s.name,
            candidates = candidates,
            example = example,
            onRefresh = { loader.refreshService(s.id, listKind, s.baseUrl, settings.serviceKey(s.id)) },
            listState = listing[s.id],
            emptyHint = if (serviceModels[s.id]?.isEmpty() == true) ModelsCopy.NO_LIST_NOTE else null,
            onDelete = { settings.removeService(s.id) },
        )
    }

    Page(tr(R.string.role_image), onBack) {
        Text(tr(R.string.image_hint), Modifier.padding(top = 4.dp, bottom = 12.dp), fontSize = 14.5.sp, lineHeight = 22.sp, color = c.ink2)
        GroupCard {
            RadioRow(
                tr(R.string.image_none), selected = choice == null, first = true, subtitle = tr(R.string.image_none_sub),
                onClick = { settings.setChoice(null) },
                modifier = Modifier.testTag("image-none"),
            )
        }
        MediaModelGroups(
            groups, choice?.providerId, choice?.model,
            onPick = { g, m ->
                val protocol = eligible.firstOrNull { it.id == g.id }?.imageProtocol() ?: settings.service(g.id)?.protocol ?: return@MediaModelGroups
                settings.setChoice(ImageChoice(g.id, m, protocol))
            },
            test = choice?.let { tests[it] } ?: MediaTest.Idle,
            onTest = {
                val selected = choice?.takeIf { it == settings.state.value.choice } ?: return@MediaModelGroups
                val caps = settings.capabilities() ?: return@MediaModelGroups
                val port = store.imageModel(selected, caps, settings) ?: return@MediaModelGroups
                trials.start(selected) {
                    try {
                        val response = port.generate(ImageRequest("A small red apple on a white table", ImageAspect.Square, 1))
                        if (response.images.isEmpty()) MediaTest.Failed(tr(R.string.image_test_failed, "no image")) else MediaTest.Ok
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        MediaTest.Failed(tr(R.string.image_test_failed, e.message ?: e.javaClass.simpleName))
                    }
                }
            },
            copy = MediaTryCopy(tr(R.string.image_try), tr(R.string.image_trying), tr(R.string.image_service_delete)),
        )
        MediaAddProvider(Ability.Image, VendorFilter.Image, providers, noneConnected = groups.isEmpty(), onAsk = onAsk)
    }
}
