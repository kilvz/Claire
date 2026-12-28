package com.wangzan101.mika.capsule

import androidx.annotation.StringRes
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.i18n.trPlural
import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.settings.TaskTemplate

/**
 * After clicking on the capsule, four fixed entrances can be placed in the sector; [Saved] is a common task, and [MiniApp] is a small application (the numbers are all in [LaunchSlot.taskId])。
 *Only add later: the saved writing method is recognized by name, and the old writing method can still be read back。
 */
enum class LaunchEntry { AskScreen, Talk, Type, Favorites, NewChat, VoiceCall, Teach, OpenMika, Saved, MiniApp;
    /** This slot should be numbered ([LaunchSlot.taskId]): commonly used tasks and small applications.*/
    val hasId: Boolean get() = this == Saved || this == MiniApp
}

/** Click on a common task: [Send] to send it directly, [Fill] to fill in the blanks in the card before sending.*/
enum class SavedAction { Send, Fill }

/**
 * Fill in the blank of a common task in the card. The rules are the same as the TaskFillDialog on the dialogue page: [fields] is the item to be filled in the prompt word, up to
 *[TaskTemplate.MAX_FIELDS] (nothing is allowed when [tooMany] is used); [values] and [fields] one-to-one should。
 *Only when every item is filled in (only spaces are not counted) will there be [text], which is the filled-in prompt word and will not be sent with `{{…}}`; otherwise it will be null and the key will not be sent.。
 */
data class SavedFill(val task: RecommendedTask, val values: List<String> = List(shownFields(task).size) { "" }) {
    val fields: List<String> get() = shownFields(task)
    val tooMany: Boolean get() = TaskTemplate.fields(task.prompt).size > TaskTemplate.MAX_FIELDS
    val text: String? get() = TaskTemplate.render(task.prompt, fields.zip(values).toMap())

    fun with(index: Int, value: String): SavedFill = copy(values = values.toMutableList().also { it[index] = value })
}

private fun shownFields(task: RecommendedTask) = TaskTemplate.fields(task.prompt).take(TaskTemplate.MAX_FIELDS)

/** Fixed one of the four cells: when [entry] is [LaunchEntry.Saved], [taskId] is the number of the commonly used task, when it is [LaunchEntry.MiniApp], it is the number of the mini application, and the rest are null.*/
data class LaunchSlot(val entry: LaunchEntry, val taskId: String? = null)

/** What to do by long pressing the capsule: [Talk] press and hold to speak; [Ignore] do nothing (turn off "long press the capsule to speak directly"); [Tap] still treat it as a click (when you can't speak in the first place).*/
enum class CapsuleLongPress { Talk, Ignore, Tap }

/** A button in the fan shape, from top to bottom: status entrance (only available when something happens), unseen results, fixed four grids, and hidden.*/
sealed interface ArcItem {
    /** The thing that the capsule is talking about at the moment: [title] is the title of that thing, and [count] is only available when [CapsuleKind.Notice] (the number of reminders that have not been read yet). See [CapsuleLauncher.statusLabel] for the text.*/
    data class Status(val kind: CapsuleKind, val title: String?, val count: Int = 0) : ArcItem

    /**
   * The one that has been completed and has not been seen yet (see [CapsuleModel.unseen]): the capsule has returned to another state (idle, running a new one) and is still there,
   * Click to open the conversation card of [conversationId]. [kind] is done / not done / stopped, the words and icons are the same as the status entry "See the results」。
     */
    data class Result(val kind: CapsuleKind, val title: String?, val conversationId: String) : ArcItem {
        val status: Status get() = Status(kind, title)
    }

    /** One of the four fixed cells; [label] is the word next to the button that people can see (use its title for common tasks).*/
    data class Slot(val slot: LaunchSlot, val label: String) : ArcItem

    /** Is it the "Ask this screen" box: Only by long pressing this box can you enter the area to take a screenshot, and there are no other entrances.*/
    fun isAskScreen(): Boolean = this is Slot && slot.entry == LaunchEntry.AskScreen

    /** Put away the capsule. It cannot be changed or deleted.*/
    data object Hide : ArcItem
}

/**
 *The pure logic of the fan-shaped entrance: how to save the fixed four spaces, which buttons to spell at this moment, and which dialogue the fixed four spaces are sent to. Don't read disk。
 */
object CapsuleLauncher {
    /** The four boxes when it has not been set up or cannot be read: ask this screen, speak, type, and commonly used tasks.*/
    val DEFAULT: List<LaunchSlot> = listOf(LaunchEntry.AskScreen, LaunchEntry.Talk, LaunchEntry.Type, LaunchEntry.Favorites).map { LaunchSlot(it) }

    private const val SLOTS = 4

    /** Read back the saved four cells (see [format] for the format); if it cannot be read, it is not four cells, or there are duplicates, it will be returned to [DEFAULT] instead of half.*/
    fun parse(raw: String?): List<LaunchSlot> {
        val slots = raw?.split(',')?.map { slot(it) ?: return DEFAULT } ?: return DEFAULT
        return if (slots.size == SLOTS && slots.distinct().size == SLOTS) slots else DEFAULT
    }

    /**Save as `AskScreen,Talk,Type,Saved:<number>`; the mini-application box is `MiniApp:<number>`.*/
    fun format(slots: List<LaunchSlot>): String =
        slots.joinToString(",") { if (it.entry.hasId) "${it.entry.name}:${it.taskId}" else it.entry.name }

    private fun slot(token: String): LaunchSlot? {
        val name = token.substringBefore(':')
        val id = token.substringAfter(':', missingDelimiterValue = "")
        val entry = LaunchEntry.entries.firstOrNull { it.name == name } ?: return null
        return when {
            entry.hasId -> if (id.isBlank()) null else LaunchSlot(entry, id)
            ':' in token -> null
            else -> LaunchSlot(entry)
        }
    }

    /**
     * "What does clicking on the capsule do" read on the screen: there is a sentence flashing on the capsule, when you click it to open Claire, it means opening Claire; the fan-shaped shape ([opensArc]) is the expansion entrance;
   * When an urgent matter is handed over to you, I will still unfold it and look at it.。
     */
    fun tapLabel(kind: CapsuleKind, noteOpensMika: Boolean): String = when {
        noteOpensMika -> tr(R.string.capsule_voice_open)
        opensArc(kind) -> tr(R.string.capsule_arc_open_shortcuts)
        else -> tr(R.string.capsule_expand)
    }

    /** Can't get out of the sector when clicking the capsule: If there is an emergency and the app has been handed over to you, you can still expand the card directly as usual.*/
    fun opensArc(kind: CapsuleKind): Boolean = !kind.needsYou && kind != CapsuleKind.HandedOver

    /**
   * Buttons in the sector at this moment: status entry ([CapsuleKind.Idle] is absent; [CapsuleKind.Notice] is accompanied by the number of unseen items) + unseen results ([unseen],
   * Capsule does not repeat when it refers to the item at the moment) + four grids ([resolve]) + hidden。
   * "Speak" when [canTalk] is false (voice is not turned on)。
   * [miniApps] is the current mini-application (number → name); if it is null, it means it has not been read yet. Leave the mini-application box and use "mini-application".。
     */
    fun items(view: CapsuleView.Shown, statusTitle: String?, slots: List<LaunchSlot>, saved: List<RecommendedTask>, canTalk: Boolean,
              miniApps: Map<String, String>? = null, unseen: List<CardRun> = emptyList()): List<ArcItem> {
        val status = if (view.kind == CapsuleKind.Idle) null
        else ArcItem.Status(view.kind, statusTitle, if (view.kind == CapsuleKind.Notice) view.count else 0)
        val results = unseen.filter { it.run.key != view.runKey }
            .map { ArcItem.Result(it.kind, oneLineTitle(it.run.goal), it.run.conversationId) }
        val four = resolve(slots, saved, canTalk, miniApps).mapNotNull { slot ->
            when (slot.entry) {
                LaunchEntry.Saved -> saved.firstOrNull { it.id == slot.taskId }?.let { ArcItem.Slot(slot, it.title) }
                LaunchEntry.MiniApp -> ArcItem.Slot(slot, miniApps?.get(slot.taskId)?.takeIf { it.isNotBlank() } ?: label(slot.entry))
                else -> ArcItem.Slot(slot, label(slot.entry))
            }
        }.filter { canTalk || it.slot.entry != LaunchEntry.Talk }
        return listOfNotNull(status) + results + four + ArcItem.Hide
    }

    /** The task target is pressed into one line as the title on the entrance; blank is null.*/
    fun oneLineTitle(goal: String): String? = goal.replace(Regex("\\s+"), " ").trim().takeIf { it.isNotEmpty() }

    /**
   * What is the actual four grids at the moment (same length as [slots]): the slot in which the commonly used tasks have been deleted is replaced with the first default entry that is not in the four grids ([DEFAULT]),
   * The default ones are all there and then use other entrances ([EXTRA]), which will not conflict with other grids, and there will be more than one grid; when [canTalk] is false, it will not be replaced by the unused "Talk"」。
   * The line on the settings page states what it has been replaced with, and this will be used as the calculation. The same applies to small applications: [miniApps] is read (not null) and is deleted if it is not in it.;
   * Don’t move when you haven’t read it yet。
     */
    fun resolve(slots: List<LaunchSlot>, saved: List<RecommendedTask>, canTalk: Boolean, miniApps: Map<String, String>? = null): List<LaunchSlot> {
        fun gone(slot: LaunchSlot) = when (slot.entry) {
            LaunchEntry.Saved -> saved.none { it.id == slot.taskId }
            LaunchEntry.MiniApp -> miniApps != null && slot.taskId !in miniApps
            else -> false
        }
        val taken = slots.filterNot(::gone).toMutableSet()
        return slots.map { slot ->
            if (!gone(slot)) slot
            else (DEFAULT + EXTRA).firstOrNull { it !in taken && (canTalk || it.entry != LaunchEntry.Talk) }?.also { taken += it } ?: slot
        }
    }

    /**
   * The four grids saved when the small application [appId] is deleted: the grid with it is replaced by [resolve]. The deleted grid will be replaced by the entrance (it is not the default entrance of the four grids, then use other entrances));
   * The other grids will not move and will return as they are if they are not nailed.Back。
     */
    fun unpin(slots: List<LaunchSlot>, appId: String, canTalk: Boolean): List<LaunchSlot> {
        val mine = LaunchSlot(LaunchEntry.MiniApp, appId)
        if (mine !in slots) return slots
        val taken = slots.filter { it != mine }.toMutableSet()
        return slots.map { slot ->
            if (slot != mine) slot
            else (DEFAULT + EXTRA).firstOrNull { it !in taken && (canTalk || it.entry != LaunchEntry.Talk) }?.also { taken += it } ?: slot
        }
    }

    /** The words next to the status entry: Check the progress, check the results (completed/not completed/stopped), check the background web page, and check the reminders. If you can't get the task name (blank), don't include that paragraph.*/
    fun statusLabel(item: ArcItem.Status): String {
        val title = item.title?.takeIf { it.isNotBlank() }
        fun progress() = if (title == null) tr(R.string.capsule_arc_progress_untitled) else tr(R.string.capsule_arc_progress, title)
        fun result(@StringRes state: Int) = if (title == null) tr(R.string.capsule_arc_result_untitled, tr(state))
            else tr(R.string.capsule_arc_result, title, tr(state))
        return when (item.kind) {
            CapsuleKind.Running, CapsuleKind.Held -> progress()
            CapsuleKind.Done -> result(R.string.capsule_done)
            CapsuleKind.Failed -> result(R.string.capsule_failed)
            CapsuleKind.Cancelled -> result(R.string.capsule_stopped)
            CapsuleKind.KeptPage -> tr(R.string.capsule_arc_kept_page)
            CapsuleKind.Notice -> trPlural(R.plurals.capsule_arc_notices, item.count)
            // Urgent matter, no sector will appear when it is handed over to you ([opensArc]), and there will be no status entry ([items]) when idle: If you can't get here, just watch the progress.
            CapsuleKind.HandedOver, CapsuleKind.NeedTakeover, CapsuleKind.NeedConfirm, CapsuleKind.NeedAnswer,
            CapsuleKind.NeedStep, CapsuleKind.Idle -> progress()
        }
    }

    /** When the fan shape is open, the capsule becomes like a point where it is about to unfold the card directly (urgent matter, hand it to you): the fan shape is folded, not covering that matter.*/
    fun closesOnChange(open: Boolean, kind: CapsuleKind): Boolean = open && !opensArc(kind)

    /** Fixed four boxes are sent to which dialogue: open a new dialogue when there is a task that has not yet ended, and do not insert that thing; otherwise, it is the one followed by the idle card ([idle]).*/
    fun target(runs: List<CardRun>, idle: CardView.Chat): CardView.Chat = busyTarget(runs) ?: idle

    /** You don't need to read the disk to know who to send it to: if there is a task that has not yet ended, it is a new conversation (see [target]); otherwise it is null, and the one following the free card must be read first.*/
    fun busyTarget(runs: List<CardRun>): CardView.Chat? =
        if (runs.any { it.kind.active }) CardView.Chat(null, fresh = true) else null

    /** It doesn’t matter when you click the entry and wait for the disk to be read: the capsule is gone ([kind] is null), it becomes an emergency, or it is handed over to you (no fan-shaped appearance).*/
    fun keepsLaunch(kind: CapsuleKind?): Boolean = kind != null && opensArc(kind)

    /** What to do when a common task is clicked: Mark it to be filled in ([RecommendedTask.fillIn]), and if there are really gaps to be filled in the prompt word, fill it in first, otherwise it will be sent directly (the same as the selection method on the dialogue page).*/
    fun savedAction(task: RecommendedTask): SavedAction =
        if (task.fillIn && TaskTemplate.fields(task.prompt).isNotEmpty()) SavedAction.Fill else SavedAction.Send

    /** Entrances that can be changed into a fixed four grids but are not among the default four (common tasks are not counted, see [candidates]).*/
    private val EXTRA = listOf(LaunchEntry.NewChat, LaunchEntry.VoiceCall, LaunchEntry.Teach, LaunchEntry.OpenMika).map { LaunchSlot(it) }

    /**
   * What can be changed when clicking on a grid in the settings: new conversation, voice call, teaching Claire, opening Claire, each common task ([saved]), the default four is not in the fourth grid at the moment。
   * Those already in the four cells (including the dotted cell) will not be listed, and they will not be compared with other cells if they are replaced.。
     */
    fun candidates(slots: List<LaunchSlot>, saved: List<RecommendedTask>): List<LaunchSlot> =
        (EXTRA + saved.map { LaunchSlot(LaunchEntry.Saved, it.id) } + DEFAULT).filter { it !in slots }.distinct()

    /** Replace [index] cell with [slot]. When [slot] is already in a special cell and [index] is not in four cells, it will be returned as it is: the four saved ones will always be unique (otherwise [parse] will return to the default).*/
    fun replace(slots: List<LaunchSlot>, index: Int, slot: LaunchSlot): List<LaunchSlot> {
        if (index !in slots.indices || slots.withIndex().any { (i, s) -> i != index && s == slot }) return slots
        return slots.toMutableList().also { it[index] = slot }
    }

    /**The number of a cell in the setting list (for drag sorting) is written in the same way as the saved one, such as `Type`, `Saved:<number>`, `MiniApp:<number>`; the four cells are not repeated, and the numbers are not repeated.*/
    fun key(slot: LaunchSlot): String = format(listOf(slot))

    /** Rearrange the four cells in the order of dragging [keys](see [key]); if [keys] is not an arrangement of these four cells, return it as it is. */
    fun reorder(slots: List<LaunchSlot>, keys: List<String>): List<LaunchSlot> {
        val byKey = slots.associateBy(::key)
        if (keys.size != slots.size || keys.toSet() != byKey.keys) return slots
        return keys.map(byKey::getValue)
    }

    /** What to do by long pressing the capsule: When you can't speak ([canTalk] is false), you still click it; when you can talk, see whether "long press the capsule to speak directly" is turned on ([holdToTalk]), and it does nothing if it is turned off.*/
    fun longPress(canTalk: Boolean, holdToTalk: Boolean): CapsuleLongPress = when {
        !canTalk -> CapsuleLongPress.Tap
        holdToTalk -> CapsuleLongPress.Talk
        else -> CapsuleLongPress.Ignore
    }

    /** Fixed the name of an entry in the four grids (common to setting pages and sectors); [LaunchEntry.Saved] If you want to use the title of that common task, here is just a brief introduction.*/
    fun label(entry: LaunchEntry): String = when (entry) {
        LaunchEntry.AskScreen -> tr(R.string.capsule_arc_ask_screen)
        LaunchEntry.Talk -> tr(R.string.capsule_arc_talk)
        LaunchEntry.Type -> tr(R.string.capsule_arc_type)
        LaunchEntry.Favorites -> tr(R.string.recommendations_title)
        LaunchEntry.NewChat -> tr(R.string.capsule_arc_new_chat)
        LaunchEntry.VoiceCall -> tr(R.string.capsule_arc_voice_call)
        LaunchEntry.Teach -> tr(R.string.capsule_arc_teach)
        LaunchEntry.OpenMika -> tr(R.string.capsule_arc_open_mika)
        // Use the task title in the commonly used task box, see [items]; reaching this point means that the caller did not bring a title.
        LaunchEntry.Saved -> tr(R.string.recommendations_title)
        // Use its name in the small application box, see [items]; use this when the name has not been read yet
        LaunchEntry.MiniApp -> tr(R.string.miniapp_flag_title)
    }
}
