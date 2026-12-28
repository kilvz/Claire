package com.wangzan101.mika.capsule

import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.settings.RecommendedTask
import com.wangzan101.mika.settings.TaskTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Fan-shaped entry after opening the capsule: how the fixed four slots are stored, how to fall back when reading fails, which buttons to assemble right now, and which conversation the fixed four slots are sent to. Pure logic, no disk reads.
 */
class CapsuleLauncherTest {
    @get:Rule val texts = ChineseTexts()

    private val idle = CapsuleView.Shown(CapsuleKind.Idle, "")
    private val lastChat = CardView.Chat("c-old", title = "订票")

    private fun slots(items: List<ArcItem>) = items.filterIsInstance<ArcItem.Slot>().map { it.slot }

    @Test fun defaultsAreTheFixedFour() {
        val four = listOf(LaunchEntry.AskScreen, LaunchEntry.Talk, LaunchEntry.Type, LaunchEntry.Favorites).map { LaunchSlot(it) }
        assertEquals(four, CapsuleLauncher.DEFAULT)
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse(null))
    }

    @Test fun formatRoundTrips() {
        val mine = listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.OpenMika))
        assertEquals("NewChat,Talk,Saved:t1,OpenMika", CapsuleLauncher.format(mine))
        assertEquals(mine, CapsuleLauncher.parse(CapsuleLauncher.format(mine)))
    }

    @Test fun miniAppSlotRoundTrips() {
        // The mini-app slot carries an id like frequent tasks: `MiniApp:<id>`
        val mine = listOf(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Type))
        assertEquals("MiniApp:ledger-3f9a,Talk,Saved:t1,Type", CapsuleLauncher.format(mine))
        assertEquals(mine, CapsuleLauncher.parse(CapsuleLauncher.format(mine)))
        assertEquals("MiniApp:ledger-3f9a", CapsuleLauncher.key(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a")))
        // Without an id it isn't recognized; the old form still parses as before
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk,Type,MiniApp:"))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk,Type,MiniApp"))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk,Type,Ledger:x"))
        val old = listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.OpenMika))
        assertEquals(old, CapsuleLauncher.parse("NewChat,Talk,Saved:t1,OpenMika"))
    }

    @Test fun miniAppSlotShowsItsName() {
        val mine = listOf(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites))
        // Name resolved: use the mini-app's name
        val named = CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = true, miniApps = mapOf("ledger-3f9a" to "记账"))
        assertEquals(ArcItem.Slot(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), "记账"), named[0])
        // Not loaded yet (null): keep the slot, fall back to the "MiniApp" label, don't treat it as deleted
        val unknown = CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = true)
        assertEquals(ArcItem.Slot(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), "小应用"), unknown[0])
        // Loaded but this mini-app is missing (deleted): like a deleted frequent task, swap in a default entry not yet among the four slots
        val gone = CapsuleLauncher.resolve(mine, emptyList(), canTalk = true, miniApps = emptyMap())
        assertEquals(LaunchSlot(LaunchEntry.AskScreen), gone[0])
    }

    @Test fun brokenStringFallsBackToDefault() {
        // Not four items, duplicates, or unrecognized: fall back to the default entirely, don't assemble a partial set
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk"))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("Talk,Talk,Type,Favorites"))
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("x,y,z,w"))
        // Common tasks without a number are also unrecognized
        assertEquals(CapsuleLauncher.DEFAULT, CapsuleLauncher.parse("AskScreen,Talk,Type,Saved:"))
    }

    @Test fun urgentDoesNotOpenTheArc() {
        listOf(CapsuleKind.NeedConfirm, CapsuleKind.NeedTakeover, CapsuleKind.NeedAnswer, CapsuleKind.NeedStep, CapsuleKind.HandedOver)
            .forEach { assertFalse(it.name, CapsuleLauncher.opensArc(it)) }
        listOf(CapsuleKind.Running, CapsuleKind.Done, CapsuleKind.Notice, CapsuleKind.KeptPage, CapsuleKind.Idle)
            .forEach { assertTrue(it.name, CapsuleLauncher.opensArc(it)) }
    }

    @Test fun urgentClosesTheArc() {
        // Becomes urgent while the arc is open: collapse; not urgent, or the arc wasn't open to begin with: do nothing
        assertTrue(CapsuleLauncher.closesOnChange(true, CapsuleKind.NeedConfirm))
        assertFalse(CapsuleLauncher.closesOnChange(true, CapsuleKind.Running))
        assertFalse(CapsuleLauncher.closesOnChange(false, CapsuleKind.NeedConfirm))
    }

    @Test fun idleHasNoStatusItem() {
        val items = CapsuleLauncher.items(idle, null, CapsuleLauncher.DEFAULT, emptyList(), canTalk = true)
        assertEquals(5, items.size)
        assertEquals(CapsuleLauncher.DEFAULT, slots(items))
        assertEquals(ArcItem.Hide, items.last())
        // Labels are human-readable text
        assertEquals(listOf("问这一屏", "说话", "打字", "常用任务"), items.filterIsInstance<ArcItem.Slot>().map { it.label })
    }

    @Test fun runningAddsStatusOnTop() {
        val view = CapsuleView.Shown(CapsuleKind.Running, "正在做", count = 1)
        val items = CapsuleLauncher.items(view, "订周六的票", CapsuleLauncher.DEFAULT, emptyList(), canTalk = true)
        assertEquals(ArcItem.Status(CapsuleKind.Running, "订周六的票"), items[0])
        assertEquals(6, items.size)
        assertEquals(ArcItem.Hide, items.last())
    }

    @Test fun unseenResultStaysInTheArcAfterIdle() {
        val done = CardRun(CapsuleRun("a", "c-a", TaskState.Succeeded("好了"), goal = "订周六的票\n两张"), CapsuleKind.Done, "")
        val items = CapsuleLauncher.items(idle, null, CapsuleLauncher.DEFAULT, emptyList(), canTalk = true, unseen = listOf(done))
        assertEquals(ArcItem.Result(CapsuleKind.Done, "订周六的票 两张", "c-a"), items[0])
        assertEquals("看结果 · 订周六的票 两张 · 办好了", CapsuleLauncher.statusLabel((items[0] as ArcItem.Result).status))
        assertEquals(CapsuleLauncher.DEFAULT, slots(items))
        // A new item is running: progress on top, result follows
        val running = CapsuleView.Shown(CapsuleKind.Running, "正在做", count = 1, runKey = "b")
        val busy = CapsuleLauncher.items(running, "买牙膏", CapsuleLauncher.DEFAULT, emptyList(), canTalk = true, unseen = listOf(done))
        assertEquals(listOf(ArcItem.Status(CapsuleKind.Running, "买牙膏"), ArcItem.Result(CapsuleKind.Done, "订周六的票 两张", "c-a")), busy.take(2))
        // The capsule is currently showing that very item (not yet finished): only the status entry, no duplicate
        val lingering = CapsuleView.Shown(CapsuleKind.Done, "办好了", runKey = "a")
        val once = CapsuleLauncher.items(lingering, "订周六的票", CapsuleLauncher.DEFAULT, emptyList(), canTalk = true, unseen = listOf(done))
        assertTrue(once.none { it is ArcItem.Result })
    }

    @Test fun noticeStatusCarriesCount() {
        val view = CapsuleView.Shown(CapsuleKind.Notice, "", count = 3)
        val items = CapsuleLauncher.items(view, null, CapsuleLauncher.DEFAULT, emptyList(), canTalk = true)
        assertEquals(ArcItem.Status(CapsuleKind.Notice, null, 3), items[0])
    }

    @Test fun deletedSavedTaskFallsBackToDefault() {
        val mine = listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.OpenMika))
        val saved = listOf(RecommendedTask("t1", "查快递", "帮我查快递"))
        val items = CapsuleLauncher.items(idle, null, mine, saved, canTalk = true)
        val got = items.filterIsInstance<ArcItem.Slot>()
        // The deleted slot: the first default entry not yet among the four slots
        assertEquals(LaunchSlot(LaunchEntry.AskScreen), got[2].slot)
        // The one still present uses the task title
        assertEquals(ArcItem.Slot(LaunchSlot(LaunchEntry.Saved, "t1"), "查快递"), got[1])
        assertEquals(4, got.size)
    }

    @Test fun deletedSavedTaskNeverDropsAnEntry() {
        // The default entry for this slot (Type) is already in another slot: no collision, no missing slot; swap in an unused one — AskScreen
        val mine = listOf(LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.Favorites))
        assertEquals(
            listOf(LaunchEntry.Type, LaunchEntry.Talk, LaunchEntry.AskScreen, LaunchEntry.Favorites),
            slots(CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = true)).map { it.entry },
        )
        // Two deleted: each gets its own replacement, and they don't collide with each other
        val two = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Saved, "a"), LaunchSlot(LaunchEntry.Saved, "b"), LaunchSlot(LaunchEntry.Type))
        assertEquals(
            listOf(LaunchEntry.AskScreen, LaunchEntry.Talk, LaunchEntry.Favorites, LaunchEntry.Type),
            slots(CapsuleLauncher.items(idle, null, two, emptyList(), canTalk = true)).map { it.entry },
        )
    }

    @Test fun deletedSavedTaskUsesAnExtraOnceEveryDefaultIsTaken() {
        // With voice off, Talk is unavailable: the other three default entries are all in other slots, so swap in the first unused other entry (NewChat)
        val mine = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites), LaunchSlot(LaunchEntry.Saved, "gone"))
        assertEquals(listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites), LaunchSlot(LaunchEntry.NewChat)),
            CapsuleLauncher.resolve(mine, emptyList(), canTalk = false))
        assertEquals(4, slots(CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = false)).size)
        // All default entries are taken and NewChat is in another slot too: keep looking further (Talk)
        val more = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Saved, "gone"))
        val noTalk = listOf(LaunchSlot(LaunchEntry.Favorites)) + more.drop(1)
        assertEquals(LaunchSlot(LaunchEntry.Talk), CapsuleLauncher.resolve(more, emptyList(), canTalk = true)[3])
        assertEquals(LaunchSlot(LaunchEntry.Favorites), CapsuleLauncher.resolve(more, emptyList(), canTalk = false)[3])
        assertEquals(LaunchSlot(LaunchEntry.AskScreen), CapsuleLauncher.resolve(noTalk, emptyList(), canTalk = false)[3])
        val full = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Favorites), LaunchSlot(LaunchEntry.Saved, "gone"))
        assertEquals(LaunchSlot(LaunchEntry.Type), CapsuleLauncher.resolve(full, emptyList(), canTalk = false)[3])
        val extras = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites), LaunchSlot(LaunchEntry.Saved, "gone"))
        val withNewChat = listOf(LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites))
        assertEquals(LaunchSlot(LaunchEntry.NewChat), CapsuleLauncher.resolve(extras, emptyList(), canTalk = false)[3])
        assertEquals(LaunchSlot(LaunchEntry.NewChat), CapsuleLauncher.resolve(withNewChat, emptyList(), canTalk = false)[0])
    }

    @Test fun talkIsDroppedWhenVoiceIsOff() {
        val items = CapsuleLauncher.items(idle, null, CapsuleLauncher.DEFAULT, emptyList(), canTalk = false)
        assertTrue(slots(items).none { it.entry == LaunchEntry.Talk })
        assertEquals(4, items.size)
        // A deleted slot isn't replaced with Talk when Talk is unavailable
        val mine = listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.OpenMika))
        val swapped = CapsuleLauncher.items(idle, null, mine, emptyList(), canTalk = false)
        assertEquals(listOf(LaunchEntry.NewChat, LaunchEntry.AskScreen, LaunchEntry.Type, LaunchEntry.OpenMika), slots(swapped).map { it.entry })
        val noAsk = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Saved, "gone"), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.OpenMika))
        assertEquals(listOf(LaunchEntry.AskScreen, LaunchEntry.Favorites, LaunchEntry.Type, LaunchEntry.OpenMika),
            slots(CapsuleLauncher.items(idle, null, noAsk, emptyList(), canTalk = false)).map { it.entry })
    }

    @Test fun unpinningADeletedMiniAppFillsTheSlotWithAFreeEntry() {
        val mine = listOf(LaunchSlot(LaunchEntry.MiniApp, "ledger-3f9a"), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites))
        // When a mini app is deleted, that slot stores the default entry not already among the four slots, matching what the settings page and fan menu compute for a deleted entry
        assertEquals(CapsuleLauncher.resolve(mine, emptyList(), canTalk = true, miniApps = emptyMap()), CapsuleLauncher.unpin(mine, "ledger-3f9a", canTalk = true))
        assertEquals(LaunchSlot(LaunchEntry.AskScreen), CapsuleLauncher.unpin(mine, "ledger-3f9a", canTalk = true)[0])
        // Other mini apps and the saved-task slot stay untouched; returns unchanged when not pinned
        val two = listOf(LaunchSlot(LaunchEntry.MiniApp, "a-0001"), LaunchSlot(LaunchEntry.MiniApp, "b-0002"), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Type))
        assertEquals(listOf(LaunchSlot(LaunchEntry.MiniApp, "a-0001"), LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Type)),
            CapsuleLauncher.unpin(two, "b-0002", canTalk = true))
        assertEquals(two, CapsuleLauncher.unpin(two, "c-0003", canTalk = true))
        // When voice is off, don't swap in Talk
        val noAsk = listOf(LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.MiniApp, "a-0001"), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.OpenMika))
        assertEquals(LaunchSlot(LaunchEntry.Favorites), CapsuleLauncher.unpin(noAsk, "a-0001", canTalk = false)[1])
    }

    @Test fun tapLabelSaysTheCapsuleOpensShortcuts() {
        // Tapping shows the fan: screen reader says "Expand entry", not "Expand to view this"
        for (kind in listOf(CapsuleKind.Idle, CapsuleKind.Running, CapsuleKind.Held, CapsuleKind.Done, CapsuleKind.Failed, CapsuleKind.KeptPage, CapsuleKind.Notice)) {
            assertEquals(kind.name, "展开入口", CapsuleLauncher.tapLabel(kind, noteOpensMika = false))
        }
        // For urgent items or things handed to you, the card still expands directly; wording unchanged
        for (kind in listOf(CapsuleKind.NeedConfirm, CapsuleKind.NeedAnswer, CapsuleKind.NeedTakeover, CapsuleKind.NeedStep, CapsuleKind.HandedOver)) {
            assertEquals(kind.name, "展开看这件事", CapsuleLauncher.tapLabel(kind, noteOpensMika = false))
        }
        // When a line flashes on the capsule and tapping it opens Claire, unchanged
        assertEquals("打开 Claire", CapsuleLauncher.tapLabel(CapsuleKind.Idle, noteOpensMika = true))
    }

    @Test fun statusLabelReadsTheState() {
        assertEquals("看进度 · 订周六的票", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Running, "订周六的票")))
        assertEquals("看结果 · 订周六的票 · 办好了", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Done, "订周六的票")))
        assertEquals("看后台网页", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.KeptPage, null)))
        assertEquals("看提醒 · 3 条", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Notice, null, 3)))
        assertEquals("看结果 · 订周六的票 · 没办成", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Failed, "订周六的票")))
        assertEquals("看结果 · 订周六的票 · 已停止", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Cancelled, "订周六的票")))
        assertEquals("看进度 · 订周六的票", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Held, "订周六的票")))
    }

    @Test fun statusLabelWithoutTitleDropsTheTitle() {
        // When the task name is unavailable (or only whitespace), don't leave an empty " · " behind
        assertEquals("看进度", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Running, null)))
        assertEquals("看进度", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Held, "  ")))
        assertEquals("看结果 · 办好了", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Done, null)))
        assertEquals("看结果 · 没办成", CapsuleLauncher.statusLabel(ArcItem.Status(CapsuleKind.Failed, "")))
    }

    @Test fun targetIsFreshWhileATaskIsActive() {
        val run = CapsuleRun(key = "r1", conversationId = "c1", state = TaskState.Idle)
        val running = CardRun(run, CapsuleKind.Running, "正在做")
        val done = CardRun(run, CapsuleKind.Done, "办好了")
        assertEquals(CardView.Chat(null, fresh = true), CapsuleLauncher.target(listOf(done, running), lastChat))
        assertEquals(lastChat, CapsuleLauncher.target(listOf(done), lastChat))
        assertEquals(lastChat, CapsuleLauncher.target(emptyList(), lastChat))
    }

    @Test fun savedTaskWithoutBlanksIsSentStraightAway() {
        assertEquals(SavedAction.Send, CapsuleLauncher.savedAction(RecommendedTask("t", "查快递", "查快递", fillIn = false)))
        // Marked as fill-in, but the prompt has no blank to fill: nothing to fill, so send straight away (same as the chat page)
        assertEquals(SavedAction.Send, CapsuleLauncher.savedAction(RecommendedTask("t", "查快递", "查快递", fillIn = true)))
    }

    @Test fun savedTaskWithBlanksOpensTheCardToFill() {
        assertEquals(SavedAction.Fill, CapsuleLauncher.savedAction(RecommendedTask("t", "查快递", "查快递 {{单号}}", fillIn = true)))
    }

    @Test fun aRunningTaskSkipsTheIdleLoad() {
        val running = CardRun(CapsuleRun(key = "r1", conversationId = "c1", state = TaskState.Idle), CapsuleKind.Running, "正在做")
        val done = CardRun(CapsuleRun(key = "r2", conversationId = "c2", state = TaskState.Idle), CapsuleKind.Done, "办好了")
        // A task is running: no need to read disk to know it's a new conversation; tapping starts right away
        assertEquals(CardView.Chat(null, fresh = true), CapsuleLauncher.busyTarget(listOf(done, running)))
        // Nothing running: must first read the one the idle card continues from
        assertEquals(null, CapsuleLauncher.busyTarget(listOf(done)))
        assertEquals(null, CapsuleLauncher.busyTarget(emptyList()))
    }

    @Test fun launchIsDroppedWhenTheCapsuleTurnsUrgentOrGoes() {
        // If the capsule turns urgent, is handed to you, or disappears during the disk read: this launch doesn't count
        listOf(CapsuleKind.NeedConfirm, CapsuleKind.NeedAnswer, CapsuleKind.NeedStep, CapsuleKind.NeedTakeover, CapsuleKind.HandedOver)
            .forEach { assertFalse(it.name, CapsuleLauncher.keepsLaunch(it)) }
        assertFalse(CapsuleLauncher.keepsLaunch(null))
        listOf(CapsuleKind.Idle, CapsuleKind.Running, CapsuleKind.Done, CapsuleKind.Notice, CapsuleKind.KeptPage)
            .forEach { assertTrue(it.name, CapsuleLauncher.keepsLaunch(it)) }
    }

    @Test fun savedFillCannotSendUntilEveryBlankIsFilled() {
        val fill = SavedFill(RecommendedTask("t", "寄东西", "把 {{物品}} 寄到 {{地址}}", fillIn = true))
        assertEquals(listOf("物品", "地址"), fill.fields)
        assertEquals(null, fill.text)
        assertEquals(null, fill.with(0, "书").text)
        // Whitespace only doesn't count as filled
        assertEquals(null, fill.with(0, "书").with(1, "  ").text)
        val text = fill.with(0, "书").with(1, "北京").text
        assertEquals("把 书 寄到 北京", text)
        assertFalse(text!!.contains("{{"))
    }

    @Test fun savedFillWithTooManyBlanksNeverSends() {
        val prompt = (1..TaskTemplate.MAX_FIELDS + 1).joinToString(" ") { "{{项$it}}" }
        var fill = SavedFill(RecommendedTask("t", "太多", prompt, fillIn = true))
        assertTrue(fill.tooMany)
        assertEquals(TaskTemplate.MAX_FIELDS, fill.fields.size)
        fill.fields.indices.forEach { fill = fill.with(it, "x") }
        assertEquals(null, fill.text)
    }

    @Test fun candidatesSkipWhatIsAlreadyInTheFour() {
        val saved = listOf(RecommendedTask("t1", "查快递", "查快递"), RecommendedTask("t2", "订外卖", "订外卖"))
        val mine = listOf(LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Saved, "t2"), LaunchSlot(LaunchEntry.Favorites))
        // New chat, voice call, teach Claire, open Claire, each saved task, and the default four that aren't in the four slots; anything already in the four slots is not listed
        assertEquals(
            listOf(
                LaunchSlot(LaunchEntry.VoiceCall), LaunchSlot(LaunchEntry.Teach), LaunchSlot(LaunchEntry.OpenMika),
                LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.AskScreen), LaunchSlot(LaunchEntry.Talk),
            ),
            CapsuleLauncher.candidates(mine, saved),
        )
    }

    @Test fun replacingASlotNeverMakesADuplicate() {
        val four = CapsuleLauncher.DEFAULT
        assertEquals(
            listOf(LaunchSlot(LaunchEntry.NewChat), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Favorites)),
            CapsuleLauncher.replace(four, 0, LaunchSlot(LaunchEntry.NewChat)),
        )
        // Replacing with one already in another slot, or out of range: left unchanged; what's saved is always four distinct entries
        assertEquals(four, CapsuleLauncher.replace(four, 0, LaunchSlot(LaunchEntry.Talk)))
        assertEquals(four, CapsuleLauncher.replace(four, 4, LaunchSlot(LaunchEntry.NewChat)))
        assertEquals(four, CapsuleLauncher.replace(four, -1, LaunchSlot(LaunchEntry.NewChat)))
    }

    @Test fun reorderFollowsTheDraggedKeys() {
        val four = listOf(LaunchSlot(LaunchEntry.Type), LaunchSlot(LaunchEntry.Saved, "t1"), LaunchSlot(LaunchEntry.Talk), LaunchSlot(LaunchEntry.Favorites))
        val keys = four.map(CapsuleLauncher::key)
        assertEquals(listOf("Type", "Saved:t1", "Talk", "Favorites"), keys)
        assertEquals(listOf(four[1], four[0], four[2], four[3]), CapsuleLauncher.reorder(four, listOf(keys[1], keys[0], keys[2], keys[3])))
        // Not a permutation of these four slots (missing, extra, unrecognized): leave unchanged
        assertEquals(four, CapsuleLauncher.reorder(four, keys.take(3)))
        assertEquals(four, CapsuleLauncher.reorder(four, listOf(keys[0], keys[0], keys[2], keys[3])))
        assertEquals(four, CapsuleLauncher.reorder(four, listOf("NewChat", keys[1], keys[2], keys[3])))
    }

    @Test fun holdToTalkOffMakesLongPressDoNothing() {
        assertEquals(CapsuleLongPress.Talk, CapsuleLauncher.longPress(canTalk = true, holdToTalk = true))
        // With "hold capsule to talk" turned off: long press does nothing (no talking, and not treated as a tap to expand the fan)
        assertEquals(CapsuleLongPress.Ignore, CapsuleLauncher.longPress(canTalk = true, holdToTalk = false))
        // Can't talk in the first place (voice input disabled, that item, hidden at the edge): still a tap as before
        assertEquals(CapsuleLongPress.Tap, CapsuleLauncher.longPress(canTalk = false, holdToTalk = true))
        assertEquals(CapsuleLongPress.Tap, CapsuleLauncher.longPress(canTalk = false, holdToTalk = false))
    }
}
