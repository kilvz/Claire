package com.wangzan101.mika.chat.ui

import org.junit.Rule
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.chat.BranchOrigin
import com.wangzan101.mika.chat.ConversationSummary
import com.wangzan101.mika.core.model.usage.TaskCost
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import com.wangzan101.mika.settings.ui.SandboxCopy
import com.wangzan101.mika.settings.ui.models.Page

class ChatCopyTest {
    @get:Rule val texts = ChineseTexts()

    /** Recommended tasks are seeded only with alarm and schedule; the promo entries are hardcoded in the top card and are not part of recommended tasks. */
    @Test fun recommendationSeedsAreAlarmsAndSchedule() {
        assertEquals(listOf(ChatCopy.ExampleKind.Alarm, ChatCopy.ExampleKind.Schedule), ChatCopy.examples.map { it.kind })
        assertEquals(ChatCopy.examples.map { it.title to it.prompt }, ChatCopy.recommendationSeeds())
    }

    /** Promos for an empty conversation: three entries, the first is GitHub star, and each has a title and a prompt. */
    @Test fun promosStartWithGithubStar() {
        val promos = ChatCopy.promos
        assertEquals(3, promos.size)
        assertEquals(ChatCopy.ExampleKind.Web, promos.first().kind)
        assertTrue(promos.first().prompt.contains("https://github.com/kilvz/Claire"))
        promos.forEach { assertTrue(it.title.isNotBlank() && it.prompt.isNotBlank()) }
    }

    @Test fun taskCostShowsTwoDecimalPlaces() {
        assertEquals("约 ¥1.20", ChatTokensCopy.cost(TaskCost("1.2", "1.2")))
        assertEquals("约 ¥0.00", ChatTokensCopy.cost(TaskCost("0.001", "0.004")))
        assertEquals("约 ¥0.01–¥0.02", ChatTokensCopy.cost(TaskCost("0.005", "0.015")))
    }

    /** Branch title: a suffix is appended to the source title, total length at most 24 chars; truncation applies to the source title, the suffix is kept, and emoji are never cut in half. */
    @Test fun branchTitleKeepsTheSuffixWhenTruncating() {
        val suffix = " · 分支"
        val long = "一二三四五六七八九十一二三四五六七八九十一二三四五"
        val title = ChatCopy.branchTitle(long, suffix)
        assertTrue(title.endsWith(suffix))
        assertEquals(24, title.length)
        assertEquals("短标题$suffix", ChatCopy.branchTitle("短标题", suffix))
        val emoji = ChatCopy.branchTitle("😀".repeat(21), suffix)
        assertTrue(emoji.endsWith(suffix))
        assertFalse(emoji.dropLast(suffix.length).lastOrNull()?.isHighSurrogate() ?: false)
    }

    @Test fun titleIsTheFirstLineOfTheFirstMessage() {
        val first = Exchange("查车次\n附件:/workspace/inbox/a.pdf(1 KB)", emptyList(), ExchangeStatus.Working, live = true)
        assertEquals("查车次", ChatCopy.title(listOf(first, first.copy(goal = "再查"))))
        assertEquals("", ChatCopy.title(emptyList()))
        // Only attachments sent: don't use the path as the title
        assertEquals("照片", ChatCopy.title(listOf(first.copy(goal = "附件:/workspace/inbox/a.jpg(1 KB)"))))
        assertEquals("a.pdf", ChatCopy.plainTitle("附件:/workspace/inbox/a.pdf(1 KB)"))
        assertEquals(ScreenCopy.TAG, ChatCopy.plainTitle("[[screen:s1]]"))
        // Asked about a page in the browser: the page description isn't used as the title
        val paged = com.wangzan101.mika.core.agent.AttachedPage.compose(com.wangzan101.mika.core.agent.AttachedPage.Page("https://a.example/", "页"), "挑一个\n第二行")
        assertEquals("挑一个", ChatCopy.plainTitle(paged))
        // Task dispatched from a mini-app page: values filled in by the page are the raw text; the invisible marker pair around them is kept out of the title and the list entry
        val asked = "查 " + com.wangzan101.mika.core.miniapp.PageValues.mark("牛奶") + " 的价格"
        assertEquals("查 牛奶 的价格", ChatCopy.plainTitle(asked))
        assertEquals("查 牛奶 的价格", ScreenCopy.plain(asked))
    }

    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(y: Int, mo: Int, d: Int, h: Int = 12, mi: Int = 0) =
        LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    @Test fun drawerListsRunningThenRecent() {
        val now = at(2026, 10, 27, 15)
        val all = listOf(
            ConversationSummary("a", "附近的川菜", at(2026, 10, 27, 14)),
            ConversationSummary("b", "明天的高铁票", at(2026, 10, 26)),
            ConversationSummary("c", "PDF 要点整理", at(2026, 10, 26)),
        )
        val current = CurrentConversation("a", running = true, title = "附近的川菜", subtitle = "正在操作外卖")
        val s = drawerSections(
            all, current, others = listOf("c", "d"), otherTitle = { if (it == "d") "第二个任务" else null },
            now = now, zone = zone,
        )
        assertEquals(listOf("a", "c", "d"), s.running.map { it.id })
        assertEquals(listOf("附近的川菜", "PDF 要点整理", "第二个任务"), s.running.map { it.title })
        assertEquals("正在操作外卖", s.running.first().subtitle)
        assertTrue(s.running.first().current)
        assertEquals(listOf("b"), s.recent.map { it.id })
        assertEquals("", s.recent.single().subtitle)
    }

    /** Pinned conversations appear in the "Pinned" section, most recently pinned first, and are not duplicated in "Recent"; ones with a running task are listed only under in-progress (with a pin icon). */
    @Test fun drawerListsPinnedAboveRecent() {
        val all = listOf(
            ConversationSummary("a", "一", 40L),
            ConversationSummary("b", "二", 30L, pinnedAt = 100L),
            ConversationSummary("c", "三", 20L),
            ConversationSummary("d", "四", 10L, pinnedAt = 200L),
            ConversationSummary("e", "五", 5L, pinnedAt = 300L),
        )
        val s = drawerSections(all, CurrentConversation("a", false, "一", ""), others = listOf("e"), { null }, now = 0L, zone = zone)
        assertEquals(listOf("e"), s.running.map { it.id })
        assertTrue(s.running.single().pinned)
        assertEquals(listOf("d", "b"), s.pinned.map { it.id })
        assertTrue(s.pinned.all { it.pinned })
        assertEquals(listOf("a", "c"), s.recent.map { it.id })
        assertTrue(s.recent.none { it.pinned })
        // Unpinning: returns to its position in "Recent" ordered by modification time
        val unpinned = drawerSections(all.map { if (it.id == "b") it.copy(pinnedAt = null) else it }, CurrentConversation("a", false, "一", ""), emptyList(), { null }, 0L, zone)
        assertEquals(listOf("e", "d"), unpinned.pinned.map { it.id })
        assertEquals(listOf("a", "b", "c"), unpinned.recent.map { it.id })
    }

    /** A conversation started from a page in the browser: the drawer row carries the site (drawn as a "Web page" chip plus the site name), in both the running and recent sections. */
    @Test fun drawerMarksConversationsStartedFromAPage() {
        val page = com.wangzan101.mika.chat.PageOrigin("https://shop.example.com/s?k=1", "shop.example.com", "搜索")
        val all = listOf(ConversationSummary("a", "一", 0L, page = page), ConversationSummary("b", "二", 0L), ConversationSummary("c", "三", 0L, page = page))
        val s = drawerSections(all, CurrentConversation("x", false, "", ""), others = listOf("c"), { null }, now = 0L, zone = zone)
        assertEquals(listOf("shop.example.com", null), s.recent.map { it.site })
        assertEquals("shop.example.com", s.running.single().site)
    }

    /** Branched conversations carry a branch marker in the drawer; ordinary ones do not. */
    @Test fun drawerMarksBranchedConversations() {
        val origin = BranchOrigin("parent", 1, afterTurn = true, at = 5L)
        val all = listOf(ConversationSummary("a", "一", 0L, branchOf = origin), ConversationSummary("b", "二", 0L))
        val s = drawerSections(all, CurrentConversation("x", false, "", ""), emptyList(), { null }, now = 0L, zone = zone)
        assertEquals(listOf(true, false), s.recent.map { it.branch })
    }

    /** When the current conversation is not yet saved in the list (just sent the first message), it is still listed as running and can be tapped. */
    @Test fun drawerListsUnsavedCurrentConversationAsRunning() {
        val fresh = drawerSections(emptyList(), CurrentConversation(null, true, "", "正在处理"), emptyList(), { null }, 0L, zone)
        assertEquals("新对话", fresh.running.single().title)
        assertTrue(fresh.running.single().enabled)
    }

    /** Archived conversations don't go into pinned or recent; the one currently being viewed stays (with its archived marker), and those still running tasks remain listed as in progress. */
    @Test fun drawerHidesArchivedExceptCurrentAndRunning() {
        val all = listOf(
            ConversationSummary("a", "一", 30L),
            ConversationSummary("b", "二", 20L, archivedAt = 5L),
            ConversationSummary("c", "三", 10L, archivedAt = 6L),
            ConversationSummary("d", "四", 5L, archivedAt = 7L),
        )
        val s = drawerSections(all, CurrentConversation("a", false, "一", ""), others = listOf("d"), { null }, now = 0L, zone = zone)
        assertEquals(listOf("d"), s.running.map { it.id })
        assertTrue(s.running.single().archived)
        assertEquals(listOf("a"), s.recent.map { it.id })
        assertTrue(s.recent.none { it.archived })
        // The one currently viewed is the archived one: keep it, otherwise you lose track of where you are
        val cur = drawerSections(all, CurrentConversation("b", false, "二", ""), emptyList(), { null }, now = 0L, zone = zone)
        assertEquals(listOf("a", "b"), cur.recent.map { it.id })
        assertTrue(cur.recent.last().archived)
        assertTrue(cur.recent.last().current)
        // When nothing is archived, not a single one is missing
        val plain = drawerSections(all.map { it.copy(archivedAt = null) }, CurrentConversation("a", false, "一", ""), emptyList(), { null }, 0L, zone)
        assertEquals(listOf("a", "b", "c", "d"), plain.recent.map { it.id })
    }

    /** The multi-select checkbox range follows the view: in the normal sidebar it's the listed conversations, in the archive view it's the archived ones; drafts have no ID and can't be checked. */
    @Test fun drawerSelectableIdsFollowTheView() {
        val sections = DrawerSections(
            running = listOf(DrawerConversation("a", "一", "", running = true, current = true, enabled = true)),
            recent = listOf(
                DrawerConversation("b", "二", "", running = false, current = false, enabled = true),
                DrawerConversation(null, "新对话", "", running = false, current = false, enabled = true),
            ),
        )
        val archived = listOf(DrawerConversation("c", "三", "", running = false, current = false, enabled = true, archived = true))
        assertEquals(setOf("a", "b"), drawerSelectableIds(sections, archived, archivedView = false))
        assertEquals(setOf("c"), drawerSelectableIds(sections, archived, archivedView = true))
    }

    @Test fun searchSelectionUsesOnlyHitsAndOffersTheMatchingArchiveAction() {
        val current = CurrentConversation("recent-1", false, "当前对话", "")
        val recent = (1..51).map { ConversationSummary("recent-$it", "历史 $it", 100L - it) }
        val archived = ConversationSummary("archived", "旧归档", 1L, archivedAt = 2L)
        val sections = drawerSections(recent + archived, current, emptyList(), { null }, now = 100L)
        val archivedRow = drawerEntry(archived, current.id, running = false, time = "")
        val oldest = drawerEntry(recent.last(), current.id, running = false, time = "")
        val results = DrawerSearch(listOf(archivedRow, oldest), searching = false)

        val normalIds = drawerSelectableIds(sections, listOf(archivedRow), archivedView = false)
        assertTrue(current.id in normalIds)
        assertFalse(archived.id in normalIds)
        assertFalse(recent.last().id in normalIds)
        assertEquals(setOf(archived.id), drawerSelectableIds(sections, listOf(archivedRow), archivedView = true))
        val searchIds = drawerSelectableIds(sections, listOf(archivedRow), archivedView = false, search = results)
        assertEquals(setOf(archived.id, recent.last().id), searchIds)
        assertEquals(true, results.selectedArchiveState(setOf(archived.id), SearchArchiveFilter.All))
        assertEquals(false, results.selectedArchiveState(setOf(recent.last().id), SearchArchiveFilter.All))
        assertNull(results.selectedArchiveState(searchIds, SearchArchiveFilter.All))
        assertTrue(drawerSelectableIds(sections, listOf(archivedRow), false, results.copy(hits = emptyList())).isEmpty())
    }

    /** Search filter: All includes archived; Active/Archived each take one side; deleted ones are not searched. */
    @Test fun drawerSearchCandidatesFilterByArchiveState() {
        val all = listOf(
            ConversationSummary("a", "附件:/workspace/inbox/a.pdf(1 KB)", 3L),
            ConversationSummary("b", "二", 2L, archivedAt = 1L),
            ConversationSummary("c", "三", 1L),
        )
        val deleted = setOf("c")
        assertEquals(listOf("a", "b"), drawerSearchCandidates(all, deleted, SearchArchiveFilter.All).map { it.id })
        assertEquals(listOf("a"), drawerSearchCandidates(all, deleted, SearchArchiveFilter.Active).map { it.id })
        assertEquals(listOf("b"), drawerSearchCandidates(all, deleted, SearchArchiveFilter.Archived).map { it.id })
        // Title is still as displayed in the sidebar (attachment lines removed)
        assertEquals("a.pdf", drawerSearchCandidates(all, deleted, SearchArchiveFilter.All).first().title)
    }

    private fun archivedRow(id: String, archivedAt: Long) =
        DrawerConversation(id, id, "", running = false, current = false, enabled = true, archived = true, archivedAt = archivedAt)

    /** Archive view groups by archive time: this week (starting Monday), this month, older; rows without an archive time go to older, so none are missed. */
    @Test fun archiveViewGroupsByWeekMonthAndOlder() {
        val now = at(2026, 11, 12, 15) // Thursday
        val rows = listOf(
            archivedRow("a", at(2026, 11, 12, 9)),
            archivedRow("b", at(2026, 11, 9, 20)),
            archivedRow("c", at(2026, 11, 2)),
            archivedRow("d", at(2026, 9, 30)),
        )
        val groups = archiveGroups(rows, now, zone)
        assertEquals(listOf(ArchivePeriod.ThisWeek, ArchivePeriod.ThisMonth, ArchivePeriod.Earlier), groups.map { it.period })
        assertEquals(listOf("a", "b"), groups[0].rows.map { it.id })
        assertEquals(listOf("c"), groups[1].rows.map { it.id })
        assertEquals(listOf("d"), groups[2].rows.map { it.id })
        val unknown = archiveGroups(
            listOf(DrawerConversation("e", "五", "", running = false, current = false, enabled = true, archived = true)),
            now, zone,
        )
        assertEquals(listOf(ArchivePeriod.Earlier), unknown.map { it.period })
    }

    /** States in one line how long ago it was archived: "Archived today" for the same day, otherwise "Archived N days ago". */
    @Test fun archivedAgoSaysTodayOrDays() {
        val now = at(2026, 11, 12, 15)
        assertEquals("今天归档", archivedAgo(at(2026, 11, 12, 9), now, zone))
        assertEquals("归档于 3 天前", archivedAgo(at(2026, 11, 9, 15), now, zone))
        assertEquals("归档于 40 天前", archivedAgo(at(2026, 10, 3, 15), now, zone))
        assertEquals("本周", archivePeriodLabel(ArchivePeriod.ThisWeek))
        assertEquals("本月", archivePeriodLabel(ArchivePeriod.ThisMonth))
        assertEquals("更早", archivePeriodLabel(ArchivePeriod.Earlier))
    }

    @Test fun greetingFollowsTheTimeOfDay() {
        assertEquals("早上好", ChatCopy.greeting(7))
        assertEquals("中午好", ChatCopy.greeting(12))
        assertEquals("下午好", ChatCopy.greeting(15))
        assertEquals("晚上好", ChatCopy.greeting(20))
        assertEquals("夜深了", ChatCopy.greeting(2))
        assertEquals("夜深了", ChatCopy.greeting(23))
        // one wording: every turn shows it
        assertEquals("夜深了", ChatCopy.greeting(23, turn = -7))
    }

    @Test fun greetingVariantsRotateByTurn() {
        assertEquals("A", ChatCopy.greetingVariant("A|B", 0))
        assertEquals("B", ChatCopy.greetingVariant("A|B", 1))
        assertEquals("A", ChatCopy.greetingVariant("A|B", 2))
        assertEquals("B", ChatCopy.greetingVariant("A|B", -1))
        assertEquals("A", ChatCopy.greetingVariant("A", 3))
        assertEquals("B", ChatCopy.greetingVariant("|B|", 0))
        assertEquals("", ChatCopy.greetingVariant("", 0))
    }

    @Test fun clockLabel() {
        assertEquals("0:00", ChatCopy.clock(0))
        assertEquals("0:24", ChatCopy.clock(24_900))
        assertEquals("12:05", ChatCopy.clock(725_000))
        assertEquals("1:02:03", ChatCopy.clock(3_723_000))
        assertEquals("0:00", ChatCopy.clock(-5))
    }

    @Test fun subtitleSaysWhatIsGoingOn() {
        val working = Exchange("x", emptyList(), ExchangeStatus.Working, live = true)
        assertEquals("正在处理" to ChatCopy.Tone.Accent, ChatCopy.subtitle(working, null))
        assertEquals("正在操作设置" to ChatCopy.Tone.Accent, ChatCopy.subtitle(working, "设置"))
        assertEquals("等你处理" to ChatCopy.Tone.Warn, ChatCopy.subtitle(working.copy(status = ExchangeStatus.NeedsInput("?", null)), null))
        assertEquals("等你处理" to ChatCopy.Tone.Warn, ChatCopy.subtitle(working.copy(status = ExchangeStatus.Paused("why")), null))
        assertEquals("等你解锁手机" to ChatCopy.Tone.Warn, ChatCopy.subtitle(working.copy(status = ExchangeStatus.WaitingUnlock), null))
        assertNull(ChatCopy.subtitle(working.copy(status = ExchangeStatus.Done("好", null)), "设置"))
        assertNull(ChatCopy.subtitle(null, null))
    }


    @Test fun placeholderFollowsTheComposer() {
        assertEquals(ChatCopy.EMPTY_PROMPT, ChatCopy.placeholder(ComposerMode.Idle, hasHistory = false))
        assertEquals("继续说点什么…", ChatCopy.placeholder(ComposerMode.Idle, hasHistory = true))
        assertEquals("回答 Claire 的问题", ChatCopy.placeholder(ComposerMode.Answer, hasHistory = true))
        assertEquals("补充或改要求…", ChatCopy.placeholder(ComposerMode.Busy, hasHistory = true))
    }

    @Test fun drawerSectionsGroupsProjectChatsAndIncludesThemInSelectableIds() {
        val p1 = com.wangzan101.mika.chat.Project(id = "p1", name = "科研")
        val p2 = com.wangzan101.mika.chat.Project(id = "p2", name = "空项目")
        val all = listOf(
            ConversationSummary("c-p1-recent", "普通成员", 10L, projectId = p1.id),
            ConversationSummary("c-p1-pinned", "置顶成员", 5L, pinnedAt = 99L, projectId = p1.id),
            ConversationSummary("c-solo", "独立对话", 20L),
            ConversationSummary("c-orphan", "已删项目的对话", 15L, projectId = "missing"),
        )
        val s = drawerSections(
            all,
            CurrentConversation(null, false, "", ""),
            emptyList(),
            { null },
            now = 0L,
            zone = zone,
            projects = listOf(p1, p2),
        )
        assertEquals(2, s.projects.size)
        assertEquals(listOf("c-p1-pinned", "c-p1-recent"), s.projects[0].rows.map { it.id })
        assertEquals(listOf("科研", "科研"), s.projects[0].rows.map { it.projectName })
        assertEquals(emptyList<String>(), s.projects[1].rows.map { it.id })
        assertEquals(listOf("c-solo", "c-orphan"), s.recent.map { it.id })
        assertEquals(setOf("c-p1-pinned", "c-p1-recent", "c-solo", "c-orphan"), drawerSelectableIds(s, emptyList(), archivedView = false))
    }

    @Test fun sandboxCopyMarksProjectWorkspacesDistinctly() {
        val projectWs = com.wangzan101.mika.cap.sandbox.WorkspaceUsage(
            dirName = "p-proj1", conversationId = null, title = "Claire 开发", bytes = 1024L, busy = false, projectId = "proj1",
        )
        val chatWs = com.wangzan101.mika.cap.sandbox.WorkspaceUsage(
            dirName = "c-chat1", conversationId = "chat1", title = "闲聊", bytes = 512L, busy = false, projectId = null,
        )
        assertEquals("项目 · Claire 开发", SandboxCopy.workspaceTitle(projectWs))
        assertEquals("闲聊", SandboxCopy.workspaceTitle(chatWs))
    }
}
