package com.wangzan101.mika.voice.ui

import androidx.compose.foundation.layout.Column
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
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.Ability
import com.wangzan101.mika.settings.ui.models.MediaAddProvider
import com.wangzan101.mika.settings.ui.models.MediaTest
import com.wangzan101.mika.settings.ui.models.MediaTryPill
import com.wangzan101.mika.settings.ui.models.ModelIdStyle
import com.wangzan101.mika.settings.ui.models.ModelSetupUi
import com.wangzan101.mika.settings.ui.models.Page
import com.wangzan101.mika.settings.ui.models.VendorDirectoryRequest
import com.wangzan101.mika.settings.ui.models.VendorFilter
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.PageIntro
import com.wangzan101.mika.ui.components.PillTone
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.components.RowChevron
import com.wangzan101.mika.ui.components.RowValue
import com.wangzan101.mika.ui.components.StatusPill
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.voice.SpeechChoice
import com.wangzan101.mika.voice.model.SttSelection
import com.wangzan101.mika.voice.model.SttSelectionController
import com.wangzan101.mika.voice.model.VoiceCapability
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import com.wangzan101.mika.voice.ondevice.VoicePackStatus

/**
 * Settings › Models › Speech input (after the voice catalog migration): looks the same as the image and video model pages.
 * Top is "Off"; the "This phone" group is system recognition and downloaded voice packs, the last row "Voice packs" opens download and delete;
 * Connected providers' speech-to-text models, one group per provider; the selected row has "Try saying something" on the right, the result is written on the button, the heard words below that row;
 * Bottom "Add provider" opens the catalog filtered by voice. Fallback on error (fallback chain) is in Models › Advanced settings › Fallback models.
 */
@Composable
internal fun SpeechInputPage(
    ui: ModelSetupUi, actions: SpeechPickActions, onBack: () -> Unit,
    onOpenVoicePacks: (() -> Unit)?, onAsk: (VendorDirectoryRequest.Ask) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val environment = remember { VoiceModelEnvironment.get(context) }
    val voiceVm = rememberVoiceCatalogViewModel(environment)
    val packsVm = remember { VoicePacksViewModel.forApp(context, scope) }
    val packCards by packsVm.cards.collectAsState()
    // Voice packs may have just been downloaded or deleted on the voice packs page: re-check when returning to this page
    val resumed = rememberResumeCount()
    LaunchedEffect(resumed) { packsVm.refresh() }
    val catalog = requireNotNull(ui.sttCatalog)
    val system = ui.systemSpeech
    val selection = catalog.selections.stt
    val selectedRef = (selection as? SttSelection.Model)?.ref
    val systemSelected = system.usable &&
        (selection == SttSelection.Model(SttSelectionController.SYSTEM_STT_REF) || selection == SttSelection.Auto)
    val all = voiceOptions(VoiceCapability.STT, catalog, ui.providers)
    val systemOption = all.firstOrNull { it.source == VoiceSource.Device }
    val badge = voicePackBadge(environment, catalog, resumed)
    // Only list downloaded voice packs; keep the selected one even if its file is gone (restored from backup, deleted), marked "Needs download"
    val packs = all.filter { it.source == VoiceSource.OnDevice && (badge(it) == null || it.ref == selectedRef) }
    val online = all.filter { it.source is VoiceSource.ChatAccount || it.source is VoiceSource.Service }
        .groupBy { (it.source as? VoiceSource.ChatAccount)?.name ?: (it.source as VoiceSource.Service).name }
    val entries = packCards.associateBy { it.entry.id }

    Page(tr(R.string.voice_hub_stt), onBack) {
        PageIntro(tr(R.string.speech_hint))
        GroupCard {
            RadioRow(
                tr(R.string.models_off), selected = selection == SttSelection.Off, first = true,
                onClick = { actions.pick(SpeechChoice.Off) }, subtitle = tr(R.string.speech_off_note),
                modifier = Modifier.testTag("speech-off"),
            )
        }
        GroupLabel(tr(R.string.voice_this_phone))
        GroupCard {
            val systemNote = when {
                !system.available -> tr(R.string.speech_system_none_note)
                !system.responsive -> tr(R.string.speech_system_silent_note)
                else -> listOf(
                    tr(R.string.voice_trait_live),
                    tr(if (system.onDevice) R.string.speech_system_offline else R.string.speech_system_online),
                    tr(R.string.voice_trait_free),
                ).joinToString(" · ")
            }
            SttRow(
                tr(R.string.voice_system_stt), systemNote, systemSelected, first = true, enabled = system.available,
                option = systemOption?.takeIf { system.usable }, viewModel = voiceVm, mono = false, tag = "speech-system",
                onPick = { actions.pick(SpeechChoice.System) },
            )
            packs.forEach { option ->
                val entry = entries[option.ref.modelId]?.entry
                val note = listOf(tr(R.string.voice_trait_after), tr(R.string.voice_trait_offline), tr(R.string.voice_trait_free)).joinToString(" · ") +
                    (entry?.let { "\n" + languagesText(it) } ?: "")
                SttRow(
                    voiceModelDisplayName(option.model), note, option.ref == selectedRef, option = option, viewModel = voiceVm,
                    badge = badge(option),
                    onPick = { actions.pickRef(voiceVm.ensureInCatalog(option)) },
                )
            }
            if (packsVm.visible && onOpenVoicePacks != null) {
                val installed = packCards.count { it.status != VoicePackStatus.NotInstalled }
                val left = packCards.size - installed
                ListRow(
                    MikaIcons.Download, tr(R.string.voice_packs_title),
                    subtitle = when {
                        installed == 0 -> tr(R.string.voice_packs_entry_sub)
                        left == 0 -> tr(R.string.voice_packs_entry_manage)
                        else -> tr(R.string.voice_packs_entry_more, left)
                    },
                    onClick = onOpenVoicePacks, modifier = Modifier.testTag("speech-voice-packs"),
                ) {
                    RowValue(if (installed == 0) tr(R.string.voice_pack_status_not_installed) else tr(R.string.voice_packs_installed, installed))
                    RowChevron()
                }
            }
        }
        online.forEach { (name, options) ->
            GroupLabel(name)
            GroupCard {
                options.forEachIndexed { i, option ->
                    val note = (option.traits.mapNotNull { traitText(it) } + tr(R.string.voice_trait_paid)).joinToString(" · ")
                    SttRow(
                        voiceModelDisplayName(option.model), note, option.ref == selectedRef, first = i == 0,
                        option = option, viewModel = voiceVm,
                        onPick = { actions.pickRef(voiceVm.ensureInCatalog(option)) },
                    )
                }
            }
        }
        MediaAddProvider(Ability.Listen, VendorFilter.Voice, ui.providers, noneConnected = false, onAsk = onAsk)
    }
}

/** The few words in a provider model's subtitle: live transcription / transcribe after speaking (usage billing is added separately). */
@Composable
private fun traitText(trait: VoiceTrait): String? = when (trait) {
    VoiceTrait.Live -> tr(R.string.voice_trait_live)
    VoiceTrait.AfterSpeech -> tr(R.string.voice_trait_after)
    else -> null
}

/**
 * A selectable recognition row: name, how it transcribes (subtitle), and "Try saying something" on the right when selected.
 * While trying, the waveform and heard words appear below; transcribe-after-speaking has "Done"; on success the button says "Works" and the heard words are below, on failure the reason.
 */
@Composable
private fun SttRow(
    title: String, subtitle: String, selected: Boolean, onPick: () -> Unit,
    option: VoiceOption?, viewModel: VoiceCatalogViewModel,
    first: Boolean = false, enabled: Boolean = true, mono: Boolean = true,
    badge: String? = null, tag: String? = null,
) {
    val c = MikaTheme.colors
    val probes by viewModel.probes.collectAsState()
    val transcripts by viewModel.transcripts.collectAsState()
    val fp = option?.takeIf { it.offer == null }?.let { viewModel.probeFingerprint(it.ref) }
    val probe = fp?.let { probes[it] } ?: VoiceProbeUi.Idle
    val heard = fp?.let { transcripts[it] }.orEmpty()
    val rowTag = tag ?: option?.let { "voice-choice-${it.ref.serviceId}-${it.ref.modelId}" } ?: "speech-row"
    RadioRow(
        title, selected = selected, onClick = onPick, subtitle = subtitle, first = first, enabled = enabled,
        titleStyle = if (mono) ModelIdStyle else com.wangzan101.mika.ui.theme.MikaType.Body,
        modifier = Modifier.testTag(rowTag),
        below = if (badge == null && !(selected && probe != VoiceProbeUi.Idle)) null else {
            {
                Column {
                    badge?.let { StatusPill(it, PillTone.Warn, Modifier.padding(top = 4.dp).testTag("voice-badge-${option?.ref?.modelId}")) }
                    if (selected) when (probe) {
                        is VoiceProbeUi.Listening -> SttListeningPanel(probe) { option?.let { viewModel.finishStt(it.ref) } }
                        is VoiceProbeUi.Failed -> Text(voiceErrorText(probe.error), Modifier.padding(top = 4.dp), fontSize = 13.sp, lineHeight = 18.sp, color = c.bad)
                        VoiceProbeUi.Verified -> if (heard.isNotBlank()) {
                            Text(tr(R.string.voice_heard, heard), Modifier.padding(top = 4.dp).testTag("speech-heard"), fontSize = 13.sp, lineHeight = 18.sp, color = c.ink2)
                        }
                        else -> Unit
                    }
                }
            }
        },
    ) {
        if (selected && option != null) {
            val test = when (probe) {
                VoiceProbeUi.Idle -> MediaTest.Idle
                VoiceProbeUi.Verified -> MediaTest.Ok
                is VoiceProbeUi.Failed -> MediaTest.Failed("")
                else -> MediaTest.Running
            }
            MediaTryPill(
                test, tr(R.string.voice_try_stt), tr(R.string.voice_try_listening),
                onTest = { if (probe.isActive) viewModel.stopProbe(option.ref) else viewModel.tryChoice(option, "") },
                stoppable = true, tag = "speech-try",
            )
        }
    }
}

