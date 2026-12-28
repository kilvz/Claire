package com.wangzan101.mika.settings.ui.models

import androidx.compose.foundation.layout.Arrangement
import com.wangzan101.mika.ui.components.pressScale
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Alignment
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.settings.Ability
import com.wangzan101.mika.settings.Provider
import com.wangzan101.mika.settings.Vendor
import com.wangzan101.mika.settings.Vendors
import com.wangzan101.mika.settings.WebSearchConfig
import com.wangzan101.mika.settings.canGenerateImages
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.PillTone
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.SearchField
import com.wangzan101.mika.ui.components.SelectChip
import com.wangzan101.mika.ui.components.StatusPill
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.voice.model.SttSelectionController
import com.wangzan101.mika.voice.model.VoiceAccount
import com.wangzan101.mika.voice.model.VoiceCatalogSnapshot
import com.wangzan101.mika.voice.model.VoiceVendors
import kotlinx.coroutines.flow.MutableStateFlow

private val VOICE = setOf(Ability.Listen, Ability.Speak, Ability.Realtime)

@Composable
internal fun abilityName(a: Ability): String = stringResource(
    when (a) {
        Ability.Chat -> R.string.vendor_ability_chat
        Ability.Image -> R.string.vendor_ability_image
        Ability.Video -> R.string.vendor_ability_video
        Ability.Listen -> R.string.vendor_ability_listen
        Ability.Speak -> R.string.vendor_ability_speak
        Ability.Realtime -> R.string.vendor_ability_realtime
        Ability.Search -> R.string.vendor_ability_search
    },
)

/** "Can be used for: chat · image · listen · speak". */
@Composable
internal fun abilityLine(list: List<Ability>): String =
    stringResource(R.string.vendor_can, list.map { abilityName(it) }.joinToString(" · "))

/** What this key of an added chat provider can be used for: the entries in the table that share the chat key; unrecognized vendors count as chat only (image generation counted separately). */
internal fun Provider.keyAbilities(): List<Ability> = Vendors.of(this)?.let { v -> v.abilities.filter(v::sharesKey) }
    ?: listOfNotNull(Ability.Chat, Ability.Image.takeIf { canGenerateImages() })

/**
 * Request from another page (the "more providers that can do this" on the image and video pages) to open the model page's provider directory, pre-filtered by this ability.
 * The model page takes this item when it appears.
 */
object VendorDirectoryRequest {
    /** When [vendor] is non-null, open that vendor's key form directly; otherwise open the directory filtered by [ability]. */
    data class Ask(val ability: Ability, val vendor: String? = null)

    val pending = MutableStateFlow<Ask?>(null)
}

/**
 * The "can do it, not connected yet" section under a use-case page: the vendors in the table that can do [ability] and haven't been added; tapping one goes straight to the key form.
 */
@Composable
internal fun UnconnectedVendors(
    ability: Ability, providers: List<Provider>, onAsk: (VendorDirectoryRequest.Ask) -> Unit,
    /** Vendors not connected through a chat provider (Kling, video only): whether they can be connected on this page and whether they already are. */
    ownKeyPage: (Vendor) -> Boolean = { false }, added: (Vendor) -> Boolean = { false },
) {
    val missing = Vendors.offering(ability).filter { v ->
        (v.presets.isNotEmpty() || ownKeyPage(v)) && providers.none { Vendors.of(it) == v } && !added(v)
    }
    GroupLabel(stringResource(R.string.vendor_unconnected))
    GroupCard {
        missing.forEachIndexed { i, v ->
            ListRow(null, v.name, abilityLine(v.abilities), first = i == 0,
                onClick = { onAsk(VendorDirectoryRequest.Ask(ability, v.id)) }, modifier = Modifier.testTag("unconnected-${v.id}")) { RowChevron() }
        }
    }
}

/** Connected providers: chat providers, separately connected voice accounts, search services with a key filled in. */
internal class AddedVendors(val providers: List<Provider>, val voice: VoiceCatalogSnapshot?, val search: WebSearchConfig?) {
    /** Separately connected voice accounts (excluding this phone's own and those borrowing a chat provider's key). */
    val voiceServices = voice?.services.orEmpty().filter {
        it.account is VoiceAccount.VoiceOwned && it.id != SttSelectionController.SYSTEM_STT_SERVICE.id
    }

    /** Search services with credentials filled in (those already represented by a chat row are not listed separately). */
    val searches = search?.entries.orEmpty().filter { (p, e) ->
        (e.apiKey.isNotBlank() || (p.needsEndpoint && e.endpoint.isNotBlank())) &&
            Vendors.bySearch(p).let { v -> v == null || providers.none { Vendors.of(it) == v } }
    }.keys.toList()

    fun has(v: Vendor): Boolean = providers.any { Vendors.of(it) == v } ||
        voiceServices.any { s -> VoiceVendors.forService(s.id)?.id == v.voice && v.voice != null } ||
        (v.search != null && searches.contains(v.search))
}

/**
 * The "Providers" page: lists all connected providers at the top, each stating what its key can be used for and which use cases it serves;
 * below, the "Add provider" directory is laid out directly, with no extra page to enter.
 * This phone's built-in listen and speak come first; chat providers, separately connected voice accounts and search services with a key follow in that order.
 */
@Composable
internal fun VendorProvidersSection(
    ui: ModelSetupUi, actions: ModelSetupActions, added: AddedVendors,
    directory: VendorDirectoryActions, initialFilter: VendorFilter = VendorFilter.All,
) {
    GroupCard {
        // No chat provider at all: first say why to connect one, then the "Add provider" directory below
        if (ui.providers.isEmpty()) {
            ListRow(null, stringResource(R.string.vendor_empty), ModelSetupCopy.LEAD, first = true, modifier = Modifier.testTag("vendor-empty"))
        } else ListRow(MikaIcons.Phone, stringResource(R.string.vendor_device), abilityLine(listOf(Ability.Listen, Ability.Speak)),
            first = true, onClick = actions.openVoiceCatalog, modifier = Modifier.testTag("vendor-row-device")) {
            if (actions.openVoiceCatalog != null) RowChevron()
        }
        ui.providers.forEach { p ->
            val line = if (ui.signedOut(p)) ModelsCopy.CHATGPT_SIGNED_OUT else ModelsCopy.providerLine(p, ui)
            val warning = ModelsCopy.UNVERIFIED.takeIf {
                ui.unverified(p).isNotEmpty() || (ui.untested(p) && ui.rolesOf(p).isNotEmpty())
            }
            ProviderRow(p, abilityLine(p.keyAbilities()) + "\n" + line, first = false, warning = warning) { actions.openProvider(p.id) }
        }
        added.voiceServices.forEach { s ->
            val vendor = VoiceVendors.forService(s.id)?.let { Vendors.byVoice(it.id) }
            val abilities = vendor?.abilities?.filter { it in VOICE } ?: listOf(Ability.Listen, Ability.Speak)
            ListRow(MikaIcons.Sound, s.name, abilityLine(abilities), onClick = actions.openVoiceCatalog,
                modifier = Modifier.testTag("vendor-row-voice-${s.id}")) { RowChevron() }
        }
        added.searches.forEach { p ->
            ListRow(MikaIcons.Search, Vendors.bySearch(p)?.name ?: p.wire, abilityLine(listOf(Ability.Search)),
                onClick = actions.openWebSearch, modifier = Modifier.testTag("vendor-row-search-${p.wire}")) { RowChevron() }
        }
    }
    ProbeNote(ui, actions)
    GroupLabel(ModelsCopy.ADD_PROVIDER)
    VendorDirectoryContent(added, initialFilter, directory)
    com.wangzan101.mika.ui.components.FooterNote(ModelsCopy.KEY_NOTE)
}

/** Directory filter: all, chat, image, video, voice (real-time listen/speak), search. */
enum class VendorFilter(val abilities: Set<Ability>) {
    All(Ability.entries.toSet()), Chat(setOf(Ability.Chat)), Image(setOf(Ability.Image)), Video(setOf(Ability.Video)),
    Voice(VOICE), Search(setOf(Ability.Search));

    companion object {
        fun of(a: Ability?): VendorFilter = when (a) {
            null -> All
            Ability.Chat -> Chat
            Ability.Image -> Image
            Ability.Video -> Video
            Ability.Search -> Search
            else -> Voice
        }
    }
}

@Composable
internal fun filterName(f: VendorFilter): String = when (f) {
    VendorFilter.All -> stringResource(R.string.vendor_filter_all)
    VendorFilter.Voice -> stringResource(R.string.vendor_filter_voice)
    VendorFilter.Chat -> abilityName(Ability.Chat)
    VendorFilter.Image -> abilityName(Ability.Image)
    VendorFilter.Video -> abilityName(Ability.Video)
    VendorFilter.Search -> abilityName(Ability.Search)
}

/** Where tapping a vendor in the directory goes: chat presets to the key form, voice-only to voice accounts, search-only to web search. */
class VendorDirectoryActions(
    val pick: (Vendor) -> Unit,
    val signIn: () -> Unit,
    val local: () -> Unit,
    val custom: () -> Unit,
)

/**
 * "Add provider" directory: search by name at top, filter by capability below; each entry states what it can do, and already-connected ones are marked "Connected".
 * Account sign-in, local model and custom endpoint are a row of small buttons below the filters, listing only those usable for the capability being filtered:
 * Chat has all three; image generation only has custom endpoint (OpenAI-compatible relays can generate images too); video, voice and search have none.
 * While searching this row collapses; if nothing is found, show a "Custom endpoint" row.
 */
@Composable
internal fun VendorDirectoryContent(added: AddedVendors, initial: VendorFilter, actions: VendorDirectoryActions) {
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(initial) }
    // Entering from another page with a filter (e.g. image page → image generation): switch to this filter even if the directory is already open
    androidx.compose.runtime.LaunchedEffect(initial) {
        filter = initial
        query = ""
    }
    SearchField(query, { query = it }, stringResource(R.string.vendor_search_hint), Modifier.padding(top = 4.dp, bottom = 10.dp),
        onClear = { query = "" })
    // Filters laid out in one row; scroll horizontally when they don't fit
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        VendorFilter.entries.forEach { f ->
            SelectChip(filterName(f), filter == f, { filter = f }, Modifier.testTag("vendor-filter-${f.name}"))
        }
    }
    val q = query.trim()
    val ways = OtherWay.entries.filter { w -> w.abilities.any { it in filter.abilities } }
    if (q.isEmpty() && ways.isNotEmpty()) OtherWaysRow(ways, actions, Modifier.padding(bottom = 14.dp))
    val shown = Vendors.all.filter { v ->
        v.abilities.any { it in filter.abilities } && (q.isEmpty() || v.name.contains(q, ignoreCase = true) ||
            v.presets.any { it.contains(q, ignoreCase = true) })
    }
    if (shown.isEmpty()) {
        com.wangzan101.mika.ui.components.FooterNote(stringResource(R.string.vendor_none))
        if (OtherWay.Custom in ways) GroupCard(Modifier.padding(top = 12.dp)) {
            ListRow(MikaIcons.Link, stringResource(R.string.vendor_custom), stringResource(R.string.vendor_custom_sub), first = true,
                onClick = actions.custom, modifier = Modifier.testTag("vendor-custom")) { RowChevron() }
        }
    } else {
        GroupCard {
            shown.forEachIndexed { i, v ->
                val separate = v.abilities.filter { it in v.separate }
                val sub = abilityLine(v.abilities) + if (separate.isNotEmpty()) {
                    "\n" + stringResource(R.string.vendor_separate, separate.map { abilityName(it) }.joinToString(" · "))
                } else ""
                ListRow(null, v.name, sub, first = i == 0, onClick = { actions.pick(v) },
                    modifier = Modifier.testTag("vendor-${v.id}")) {
                    if (added.has(v)) StatusPill(stringResource(R.string.vendor_added), PillTone.Neutral)
                    RowChevron()
                }
            }
        }
    }
}

/** The three ways other than providers in the directory; [abilities] are what they can do once connected, deciding under which filter they appear. */
private enum class OtherWay(val abilities: Set<Ability>) {
    SignIn(setOf(Ability.Chat)), Local(setOf(Ability.Chat)), Custom(setOf(Ability.Chat, Ability.Image))
}

/** Small buttons, three per row: icon plus name; with fewer than three they still take a third of the width each, not filling the row. */
@Composable
private fun OtherWaysRow(ways: List<OtherWay>, actions: VendorDirectoryActions, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ways.forEach { w ->
            when (w) {
                OtherWay.SignIn -> WayButton(MikaIcons.Person, stringResource(R.string.vendor_signin), actions.signIn, "vendor-signin")
                OtherWay.Local -> WayButton(MikaIcons.Phone, stringResource(R.string.vendor_local), actions.local, "vendor-local")
                OtherWay.Custom -> WayButton(MikaIcons.Link, stringResource(R.string.vendor_custom), actions.custom, "vendor-custom")
            }
        }
        repeat(OtherWay.entries.size - ways.size) { Spacer(Modifier.weight(1f)) }
    }
}

@Composable
private fun RowScope.WayButton(icon: ImageVector, label: String, onClick: () -> Unit, tag: String) {
    val c = MikaTheme.colors
    Row(
        Modifier.weight(1f).height(40.dp).pressScale().clip(RoundedCornerShape(12.dp)).background(c.surface)
            .clickable(onClick = onClick).padding(horizontal = 6.dp).testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(16.dp), tint = c.ink2)
        Text(label, fontSize = 13.5.sp, color = c.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
