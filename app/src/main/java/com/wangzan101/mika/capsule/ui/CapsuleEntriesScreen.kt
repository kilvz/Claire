package com.wangzan101.mika.capsule.ui

import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.capsule.CapsuleLauncher
import com.wangzan101.mika.capsule.LaunchEntry
import com.wangzan101.mika.capsule.LaunchSlot
import com.wangzan101.mika.capsule.launchIcon
import com.wangzan101.mika.chat.ui.ChatCopy
import com.wangzan101.mika.miniapp.MiniApps
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.settings.ui.SettingsFocusKey
import com.wangzan101.mika.ui.components.ActionSheet
import com.wangzan101.mika.ui.components.FooterNote
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.ReorderableRow
import com.wangzan101.mika.ui.components.SheetAction
import com.wangzan101.mika.ui.components.focusHighlightTarget
import com.wangzan101.mika.ui.components.rememberReorderableRowsState
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.voice.SpeechChoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/**
 *Settings › Suspension Capsule › Access after clicking on the capsule:
 * Above is the status entry and hiding of "auto-appear" (gray text, cannot be clicked); in the middle are four fixed grids, click on a row to change one from the candidates, hold down the handle and drag to sort.
 *(Each line under the reading screen has "move up" and "move down"); below is "long press the capsule to speak directly". Changed and saved on the spot, followed by the capsule changed。
 */
@Composable
fun CapsuleEntriesScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val flags = remember { FeatureFlags.get(context) }
    // Common tasks are the same as the conversation page; read it first if you haven’t read it yet (same as Settings › Common tasks)
    val store = remember {
        (context.applicationContext as? MikaApp)?.recommendedTasks?.apply {
            ensureLoaded(seed = { ChatCopy.recommendationSeeds() }, retired = { ChatCopy.retiredRecommendationSeeds(context.applicationContext) })
        }
    }
    val saved by remember(store) { store?.tasks ?: MutableStateFlow(emptyList()) }.collectAsState()
    val slots by remember(flags) { flags.capsuleSlotsChanges() }.collectAsState(flags.capsuleSlots())
    val holdToTalk by remember(flags) { flags.capsuleHoldToTalkChanges() }.collectAsState(flags.capsuleHoldToTalk())
    // When voice is not turned on, there is no "speak" in the sector, and the deleted cell will not be replaced with it (the same set as the sector, see CapsuleLauncher.resolve)
    val speech by remember { (context.applicationContext as? MikaApp)?.speech?.choice ?: MutableStateFlow(SpeechChoice.Off) }.collectAsState()
    // The name of the small application pinned in the four grids: only when there is such a grid, the registration will be read once in the background; when it is not read (null), the box will be labeled as "small application", which does not mean that it has been deleted.
    val hasMiniApp = slots.any { it.entry == LaunchEntry.MiniApp }
    val miniApps by produceState<Map<String, String>?>(null, hasMiniApp) {
        value = if (!hasMiniApp) null else withContext(Dispatchers.IO) {
            runCatching { MiniApps.get(context).store.list().associate { it.id to it.name } }.getOrNull()
        }
    }
    val shown = CapsuleLauncher.resolve(slots, saved, canTalk = speech != SpeechChoice.Off, miniApps = miniApps)
    var swapping by remember { mutableStateOf<Int?>(null) }
    val scroll = rememberScrollState()
    val reorder = rememberReorderableRowsState(
        ids = slots.map(CapsuleLauncher::key), scroll = scroll,
        onStart = {},
        onSave = { order ->
            // The order after dragging is changed back to four cells; if it is not an arrangement of these four cells, reorder returns the same and will not save it as a duplicate or missing cell.
            flags.setCapsuleSlots(CapsuleLauncher.reorder(slots, order))
            true
        },
    )
    val c = MikaTheme.colors

    PageScaffold(stringResource(R.string.capsule_entries_title), onBack, scrollState = scroll,
        viewportModifier = Modifier.onGloballyPositioned { reorder.viewport = it.boundsInWindow() }) {
        GroupLabel(stringResource(R.string.capsule_entries_auto))
        GroupCard(note = stringResource(R.string.capsule_entries_auto_foot)) {
            ListRow(
                MikaIcons.Spark, stringResource(R.string.capsule_entries_status), stringResource(R.string.capsule_entries_status_detail),
                first = true, titleColor = c.ink3,
            )
            ListRow(MikaIcons.EyeOff, stringResource(R.string.capsule_arc_hide), stringResource(R.string.capsule_entries_hide_detail), titleColor = c.ink3)
        }

        GroupLabel(stringResource(R.string.capsule_entries_fixed))
        GroupCard(note = stringResource(R.string.capsule_entries_fixed_foot)) {
            slots.forEachIndexed { index, slot ->
                val id = CapsuleLauncher.key(slot)
                key(id) {
                    ReorderableRow(reorder, id, index, "capsule-entry-drag-$index") { first, dragHandle ->
                        val task = savedTask(slot, saved)
                        ListRow(
                            launchIcon(slot.entry), slotLabel(slot, task, miniApps),
                            // The deleted item (common tasks, small applications): indicate which entry in the sector is to be replaced at this time
                            subtitle = shown.getOrNull(index)?.takeIf { slot.entry.hasId && it != slot }
                                ?.let { stringResource(R.string.capsule_entries_deleted_detail, slotLabel(it, savedTask(it, saved), miniApps)) },
                            first = first, titleMaxLines = 1,
                            onClick = { if (!reorder.busy) swapping = index },
                            modifier = Modifier.testTag("capsule-entry-$index"),
                        ) { dragHandle() }
                    }
                }
            }
        }

        GroupCard(note = stringResource(R.string.capsule_entries_hold_to_talk_foot)) {
            ListRow(
                MikaIcons.Mic, stringResource(R.string.capsule_entries_hold_to_talk), first = true,
                onClick = { flags.setCapsuleHoldToTalk(!holdToTalk) },
                modifier = Modifier.focusHighlightTarget(SettingsFocusKey.CAPSULE_HOLD_TO_TALK),
            ) {
                MikaSwitch(holdToTalk, flags::setCapsuleHoldToTalk, Modifier.testTag("capsule-hold-to-talk"))
            }
        }
    }

    val index = swapping
    val current = index?.let(slots::getOrNull)
    if (index != null && current != null) {
        val title = stringResource(R.string.capsule_entries_swap, slotLabel(current, savedTask(current, saved), miniApps))
        val actions = CapsuleLauncher.candidates(slots, saved).map { candidate ->
            SheetAction(slotLabel(candidate, savedTask(candidate, saved)), launchIcon(candidate.entry)) {
                // If there are no candidates already in the four cells, there will always be four non-duplicate ones when replaced (replace and keep another one)
                flags.setCapsuleSlots(CapsuleLauncher.replace(slots, index, candidate))
            }
        }
        ActionSheet(title, actions, onDismiss = { swapping = null })
    }
}

/** The frequently used task that is replaced in this cell; it is null when it is not the frequently used task, or the column has been deleted.*/
private fun savedTask(slot: LaunchSlot, saved: List<RecommendedTask>): RecommendedTask? =
    if (slot.entry == LaunchEntry.Saved) saved.firstOrNull { it.id == slot.taskId } else null

/**
 * One-box name: common tasks use its title, deleted ones indicate "Deleted Common Tasks"; small applications use their names ([miniApps], use "mini Apps" when you haven't read it yet)),
 * When you read it but don't have it, write "deleted applet"」。
 */
@Composable
private fun slotLabel(slot: LaunchSlot, task: RecommendedTask?, miniApps: Map<String, String>? = null): String = when (slot.entry) {
    LaunchEntry.MiniApp -> when (val name = miniAppSlotName(slot.taskId, miniApps)) {
        MiniAppSlotName.Loading -> CapsuleLauncher.label(slot.entry)
        is MiniAppSlotName.Named -> name.name
        MiniAppSlotName.Deleted -> stringResource(R.string.miniapp_capsule_deleted)
    }
    LaunchEntry.Saved -> task?.title ?: stringResource(R.string.capsule_entries_deleted)
    else -> CapsuleLauncher.label(slot.entry)
}

/** What is the name of the box that pinned the small application: the registration has not been read, its name has been read, and it has been read but not (deleted).*/
internal sealed interface MiniAppSlotName {
    data object Loading : MiniAppSlotName
    data class Named(val name: String) : MiniAppSlotName
    data object Deleted : MiniAppSlotName
}

/** [miniApps] is the id → name in the registration, and is null before it is read.*/
internal fun miniAppSlotName(appId: String?, miniApps: Map<String, String>?): MiniAppSlotName = when {
    miniApps == null -> MiniAppSlotName.Loading
    else -> miniApps[appId]?.let(MiniAppSlotName::Named) ?: MiniAppSlotName.Deleted
}
