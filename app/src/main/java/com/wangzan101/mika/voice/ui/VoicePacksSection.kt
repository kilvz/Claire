package com.wangzan101.mika.voice.ui

import android.content.Context
import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.wangzan101.mika.R
import com.wangzan101.mika.about.DownloadPhase
import com.wangzan101.mika.download.DownloadProgress
import com.wangzan101.mika.settings.ui.models.Page
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaDialog
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PillTone
import com.wangzan101.mika.ui.components.StatusPill
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.voice.model.VoiceCatalogSnapshot
import com.wangzan101.mika.voice.model.VoiceModelEnvironment
import com.wangzan101.mika.voice.ondevice.OnDeviceCatalog
import com.wangzan101.mika.voice.ondevice.VoicePackEntry
import com.wangzan101.mika.voice.ondevice.VoicePackStatus
import java.util.Locale

/**
 * Settings › Models › Voice input › Voice packs: one row per pack (name, which languages it can hear, size or downloaded), a button on the right (download / cancel / delete / update / re-download),
 * The bottom row is "Download via mirror". Reached from the voice input page and from "Download offline voice packs" in "Voice input not available yet".
 * When the device can't run any pack, the whole page shows only an explanation (the entry isn't shown anyway).
 */
@Composable
fun VoicePacksScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val viewModel = remember { VoicePacksViewModel.forApp(context, scope) }
    Page(stringResource(R.string.voice_packs_title), onBack) {
        VoicePacksSection(viewModel)
    }
}

/** Voice packs section: a one-line explanation, the latest result message, one row per pack, the mirror switch, and confirmation dialogs for data usage and deletion. */
@Composable
fun VoicePacksSection(viewModel: VoicePacksViewModel) {
    if (!viewModel.visible) return
    val context = LocalContext.current
    val cards by viewModel.cards.collectAsState()
    val prompt by viewModel.prompt.collectAsState()
    val notice by viewModel.notice.collectAsState()
    val mirrorEnabled by viewModel.mirrorEnabled.collectAsState()
    var deleting by remember { mutableStateOf<VoicePackEntry?>(null) }
    // Re-check files when returning to the foreground: they may have been deleted or installed elsewhere
    LifecycleResumeEffect(viewModel) {
        viewModel.refresh()
        onPauseOrDispose {}
    }

    Column(Modifier.testTag("voice-packs")) {
        Text(
            stringResource(R.string.voice_packs_lead), Modifier.padding(top = 4.dp, bottom = 12.dp),
            style = MikaType.Body, color = MikaTheme.colors.ink2,
        )
        notice?.let { n ->
            FooterNote(noticeText(n), Modifier.padding(bottom = 8.dp).testTag("voice-pack-notice"), color = MikaTheme.colors.bad)
        }
        GroupCard {
            cards.forEachIndexed { i, card ->
                VoicePackRow(
                    card, first = i == 0, mirrorEnabled = mirrorEnabled,
                    onDownload = { viewModel.download(card.entry) },
                    onCancel = { viewModel.cancel(card.entry) },
                    onDelete = { deleting = card.entry },
                )
            }
        }
        // Same switch as "Use mirror for downloads" on the About page: GitHub is often slow from mainland China
        GroupCard(Modifier.padding(top = 12.dp)) {
            ListRow(
                null, stringResource(R.string.voice_pack_mirror), subtitle = stringResource(R.string.voice_pack_mirror_note), first = true,
            ) {
                MikaSwitch(mirrorEnabled, viewModel::setMirrorEnabled, Modifier.testTag("voice-pack-mirror-switch"))
            }
        }
    }

    (prompt as? VoicePackPrompt.Metered)?.let { p ->
        MikaDialog(
            onDismissRequest = viewModel::dismissPrompt,
            title = { Text(stringResource(R.string.voice_pack_metered_title)) },
            text = { Text(stringResource(R.string.voice_pack_metered_body, size(context, p.bytes))) },
            dismissButton = { TextButton(onClick = viewModel::dismissPrompt) { Text(stringResource(R.string.cancel)) } },
            confirmButton = {
                TextButton(onClick = viewModel::confirmMetered, modifier = Modifier.testTag("voice-pack-metered-confirm")) {
                    Text(stringResource(R.string.voice_pack_metered_confirm))
                }
            },
        )
    }

    deleting?.let { entry ->
        MikaDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.voice_pack_delete_title)) },
            text = { Text(stringResource(R.string.voice_pack_delete_body, entry.displayName)) },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = null
                        viewModel.delete(entry)
                    },
                    modifier = Modifier.testTag("voice-pack-delete-confirm"),
                ) { Text(stringResource(R.string.voice_pack_delete), color = MikaTheme.colors.bad) }
            },
        )
    }
}

/** One row per voice pack: name (recommended ones tagged), languages and size, a button on the right; progress bar and failure reason below while downloading. */
@Composable
private fun VoicePackRow(
    card: VoicePackCard,
    first: Boolean,
    mirrorEnabled: Boolean,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
) {
    val c = MikaTheme.colors
    val context = LocalContext.current
    val entry = card.entry
    val id = entry.id
    val progress = card.progress
    val downloading = progress != null && progress.phase != DownloadPhase.Failed
    val failed = progress?.phase == DownloadPhase.Failed
    val fraction = progress?.fraction()
    val languages = languagesText(entry)
    val meta = when (card.status) {
        VoicePackStatus.Installed -> stringResource(R.string.voice_pack_row_installed, languages)
        VoicePackStatus.UpdateAvailable -> stringResource(R.string.voice_pack_row_update, languages)
        VoicePackStatus.Corrupt -> languages
        VoicePackStatus.NotInstalled -> stringResource(R.string.voice_pack_meta, languages, size(context, entry.totalBytes))
    }
    Column(
        Modifier.fillMaxWidth().testTag("voice-pack-$id")
            .then(if (first) Modifier else Modifier.topDivider(c.hair))
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(entry.displayName, style = MikaType.Body, color = c.ink)
                    if (card.recommended) StatusPill(stringResource(R.string.voice_pack_recommended), PillTone.Accent, Modifier.testTag("voice-pack-recommended-$id"))
                }
                Text(meta, Modifier.padding(top = 2.dp).testTag("voice-pack-status-$id"), fontSize = 13.sp, lineHeight = 18.sp, color = c.ink3)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when {
                    downloading -> PackPill(
                        fraction?.let { stringResource(R.string.voice_pack_cancel_percent, (it * 100).toInt()) } ?: stringResource(R.string.voice_pack_cancel),
                        "voice-pack-cancel-$id", onCancel,
                    )
                    card.status == VoicePackStatus.Installed -> PackPill(stringResource(R.string.voice_pack_delete), "voice-pack-delete-$id", onDelete, c.bad)
                    card.status == VoicePackStatus.UpdateAvailable -> {
                        PackPill(stringResource(R.string.voice_pack_update), "voice-pack-download-$id", onDownload)
                        PackPill(stringResource(R.string.voice_pack_delete), "voice-pack-delete-$id", onDelete, c.bad)
                    }
                    card.status == VoicePackStatus.Corrupt -> PackPill(stringResource(R.string.voice_pack_redownload), "voice-pack-download-$id", onDownload)
                    failed -> PackPill(stringResource(R.string.voice_pack_retry), "voice-pack-download-$id", onDownload)
                    else -> PackPill(stringResource(R.string.voice_pack_download), "voice-pack-download-$id", onDownload)
                }
            }
        }
        if (downloading) {
            val name = entry.displayName
            val state = fraction?.let { stringResource(R.string.voice_pack_status_downloading_percent, (it * 100).toInt()) }
                ?: stringResource(R.string.voice_pack_status_downloading)
            val bar = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("voice-pack-progress-$id")
                .semantics {
                    contentDescription = name
                    stateDescription = state
                }
            if (fraction != null) LinearProgressIndicator(progress = { fraction }, modifier = bar)
            else LinearProgressIndicator(modifier = bar)
        }
        val problem = when {
            card.status == VoicePackStatus.Corrupt -> stringResource(R.string.voice_pack_status_corrupt)
            // When the mirror is off, point the user to the mirror switch below; failing to reach GitHub is usually the cause
            failed -> stringResource(if (mirrorEnabled) R.string.voice_pack_download_failed else R.string.voice_pack_download_failed_mirror_off)
            else -> null
        }
        problem?.let {
            Text(it, Modifier.padding(top = 6.dp).testTag("voice-pack-failed-$id"), fontSize = 13.sp, lineHeight = 18.sp, color = c.bad)
        }
    }
}

/** Small button on the right of the row, same as "Try drawing" and "Say something to try" on the model page. */
@Composable
private fun PackPill(label: String, tag: String, onClick: () -> Unit, color: Color = MikaTheme.colors.ink) {
    Text(
        label,
        Modifier.clip(RoundedCornerShape(15.dp)).background(MikaTheme.colors.fill).clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp).testTag(tag),
        fontSize = 13.5.sp, color = color, maxLines = 1,
    )
}

/** Thin line between two rows, starting 16dp from the left like other cards. */
private fun Modifier.topDivider(color: Color): Modifier = drawBehind {
    drawLine(color, Offset(16.dp.toPx(), 0f), Offset(this.size.width, 0f), 0.5.dp.toPx())
}

/** With few languages, list their names (in the UI language); with many, just the count. */
@Composable
internal fun languagesText(entry: VoicePackEntry): String {
    val locale = LocalConfiguration.current.locales[0] ?: Locale.getDefault()
    return if (entry.languages.size <= MAX_NAMED_LANGUAGES) {
        // Chinese and Japanese use 、, other languages use comma
        entry.languages.joinToString(if (locale.language == "zh" || locale.language == "ja") "、" else ", ") { code ->
            Locale.forLanguageTag(code).getDisplayLanguage(locale).ifBlank { code }
        }
    } else stringResource(R.string.voice_pack_languages_count, entry.languages.size)
}

private const val MAX_NAMED_LANGUAGES = 5

/** Result notices are all problems the user needs to handle (red text). */
@Composable
private fun noticeText(n: VoicePackNotice): String {
    val context = LocalContext.current
    return when (n) {
        is VoicePackNotice.NoSpace -> stringResource(R.string.voice_pack_no_space, size(context, n.needed), size(context, n.free))
        VoicePackNotice.Unsupported -> stringResource(R.string.voice_pack_unsupported)
        VoicePackNotice.NotStarted -> stringResource(R.string.voice_pack_not_started)
        VoicePackNotice.DeleteFailed -> stringResource(R.string.voice_pack_delete_failed)
        VoicePackNotice.MirrorSaveFailed -> stringResource(R.string.about_mirrors_save_failed)
    }
}

/** Increments each time the page returns to the foreground; used as a remember key to re-check files on return. */
@Composable
internal fun rememberResumeCount(): Int {
    var count by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        count++
        onPauseOrDispose {}
    }
    return count
}

/**
 * The "download required" badge on an on-device pack in the selection list: the model and selection exist but the files do not (restored from backup, deleted).
 * Files are re-checked only when [resumed] changes (returning to this page) or the catalog changes.
 */
@Composable
internal fun voicePackBadge(environment: VoiceModelEnvironment, snapshot: VoiceCatalogSnapshot, resumed: Int): (VoiceOption) -> String? {
    val label = stringResource(R.string.voice_pack_needs_download)
    val missing = remember(snapshot, resumed) {
        snapshot.models.filter { it.serviceId == OnDeviceCatalog.SERVICE_ID }
            .filter { environment.voicePackNeedsDownload(OnDeviceCatalog.ref(it.id)) }
            .mapTo(HashSet()) { it.id }
    }
    return { option -> label.takeIf { OnDeviceCatalog.isOnDevice(option.ref) && option.ref.modelId in missing } }
}

private fun DownloadProgress.fraction(): Float? =
    if (totalBytes > 0) (doneBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f) else null

private fun size(context: Context, bytes: Long): String = Formatter.formatShortFileSize(context, bytes)
