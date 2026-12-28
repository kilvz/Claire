package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.GeneratedAudio
import com.wangzan101.mika.core.agent.GeneratedPhoto
import com.wangzan101.mika.core.agent.GeneratedVideo
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.miniapp.MiniAppMark
import com.wangzan101.mika.core.frontdesk.ActionKind
import com.wangzan101.mika.core.frontdesk.DeskEvent
import com.wangzan101.mika.core.frontdesk.DeskReport
import com.wangzan101.mika.i18n.ChineseTexts
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DeskNotifierTest {
    @get:Rule val tmp = TemporaryFolder()
    @get:Rule val texts = ChineseTexts()

    @Test fun sinkAppendsTurnAndNotifies() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        store.append("p", Turn("帮我订票", "好的", "desk", deskTasks = listOf("c1")))
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }

        notifier.record("p", DeskReport(DeskEvent.Succeeded("c1", "订好了明早 8 点的票"), "订票"))

        val last = store.turns("p").last()
        assertEquals(DeskNotifier.STATUS, last.status)
        assertEquals("", last.userText)
        assertEquals(listOf("c1"), last.deskTasks)
        // On success, the raw result the backend gave is written: no task name added, no truncation
        assertEquals("订好了明早 8 点的票", last.outcome)
        val notice = notices.single()
        assertEquals("p", notice.conversationId)
        assertEquals("订票", notice.title)
        assertFalse(notice.needsYou)
    }

    // Needs an answer, confirmation, or takeover: the task itself sends a "needs you" notification with buttons; the front-desk fallback writes no line (the chat page shows a problem card at the end of the conversation) and sends no second one.
    @Test fun needsYouWritesNoRowAndNoSecondNotification() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }
        notifier.record("p", DeskReport(DeskEvent.NeedsAnswer("c1", "要几点的车?", null), "订票"))
        notifier.record("p", DeskReport(DeskEvent.NeedsAction("c1", ActionKind.Confirm), "订票"))
        notifier.record("p", DeskReport(DeskEvent.NeedsAction("c1", ActionKind.Takeover), "订票"))
        assertTrue(store.turns("p").isEmpty())
        assertTrue(notices.isEmpty())
    }

    // Prerequisites unmet: the task sends no separate reminder, and this front-desk line is the "needs you".
    @Test fun prerequisiteStillNotifiesAsNeedsYou() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        DeskNotifier(store) { notices += it }.record("p", DeskReport(DeskEvent.NeedsAction("c1", ActionKind.Prerequisite), "订票"))
        assertTrue(notices.single().needsYou)
    }

    // Every event has a non-empty line (including queue position).
    @Test fun everyEventHasCopy() {
        val events = listOf(
            DeskEvent.Started("c"), DeskEvent.Queued("c", 2), DeskEvent.Progress("c", "打开日历"),
            DeskEvent.NeedsAnswer("c", "哪天?", listOf("今天", "明天")),
            DeskEvent.NeedsAction("c", ActionKind.Confirm),
            DeskEvent.NeedsAction("c", ActionKind.Takeover),
            DeskEvent.NeedsAction("c", ActionKind.Prerequisite),
            DeskEvent.Succeeded("c", "好了"), DeskEvent.Failed("c", "没网"), DeskEvent.Cancelled("c"),
        )
        val lines = events.map(DeskNotifier::line)
        lines.forEach { assertTrue(it.isNotBlank()) }
        assertTrue(lines[1].contains("2"))
        assertEquals(events.size, lines.toSet().size)
    }

    // When the page is not present, queued, started, and progress write no line and send no notification (the chat page's progress bar reads the task's live state).
    @Test fun queueStartAndProgressWriteNothing() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }
        notifier.record("p", DeskReport(DeskEvent.Queued("c1", 1), "查天气"))
        notifier.record("p", DeskReport(DeskEvent.Started("c1"), "查天气"))
        notifier.record("p", DeskReport(DeskEvent.Progress("c1", "打开天气"), "查天气"))
        assertTrue(store.turns("p").isEmpty())
        assertTrue(notices.isEmpty())
    }

    // From start to finish only the closing row remains in the conversation: success is the raw text, failure is a "this item: ..." sentence.
    @Test fun onlyTheEndingIsWritten() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notifier = DeskNotifier(store) { }
        notifier.record("p", DeskReport(DeskEvent.Started("c1"), "订票"))
        notifier.record("p", DeskReport(DeskEvent.NeedsAnswer("c1", "要几点的车?", null), "订票"))
        notifier.record("p", DeskReport(DeskEvent.Progress("c1", "填乘车人"), "订票"))
        notifier.record("p", DeskReport(DeskEvent.Succeeded("c1", "订好了"), "订票"))
        notifier.record("p", DeskReport(DeskEvent.Failed("c2", "没网"), "查汇率"))
        val rows = store.turns("p").map { it.outcome }
        assertEquals(2, rows.size)
        assertEquals("订好了", rows[0])
        assertTrue(rows[1], rows[1].contains("查汇率") && rows[1].contains("没网"))
    }

    // When the page is not present, the stopped item also carries its note back to the conversation (original text, no notification); the unfinished sentence is followed by the progress already done
    @Test fun closingNotesAreWrittenBack() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        val notifier = DeskNotifier(store) { notices += it }
        notifier.record("p", DeskReport(DeskEvent.Cancelled("c1", "搜到了 3 家,还没比价"), "比价"))
        notifier.record("p", DeskReport(DeskEvent.Failed("c2", "没网", "已经登录"), "订票"))
        val rows = store.turns("p").map { it.outcome }
        assertEquals("搜到了 3 家,还没比价", rows[0])
        assertTrue(rows[1], rows[1].contains("没网") && rows[1].endsWith("\n已经登录"))
        assertEquals(listOf("订票"), notices.map { it.title })
    }

    // Notification text is plain: Markdown markers in the task answer do not appear verbatim in the notification; the row written back to the conversation keeps them (the chat page renders it).
    @Test fun notificationTextHasNoMarkdown() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val notices = mutableListOf<DeskNotice>()
        DeskNotifier(store) { notices += it }
            .record("p", DeskReport(DeskEvent.Succeeded("c1", "安卓版本号是 **14**,见 `关于手机`"), "查看安卓版本号"))
        val text = notices.single().text
        assertTrue(text, text.contains("安卓版本号是 14,见 关于手机"))
        assertFalse(text, text.contains("*") || text.contains("`"))
        assertTrue(store.turns("p").last().outcome.contains("**14**"))
    }

    // The report row written back when the page is absent also carries the files exported in this task's latest turn (file cards); included whether it succeeded or failed, and only this task's own.
    @Test fun reportRowCarriesTheTasksLatestFiles() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        store.append("p", Turn("导出账单和发票", "好的", "desk", deskTasks = listOf("c1", "c2")),
            listOf(SharedFile("p.txt", 3, "Download/Claire/p.txt", "content://p")))
        store.append("c1", Turn("导出账单", "导出好了", "succeeded"), listOf(SharedFile("a.xlsx", 1, "Download/Claire/a.xlsx", "content://x")))
        store.append("c2", Turn("导出发票", "没网", "failed"), listOf(SharedFile("b.pdf", 2, "Download/Claire/b.pdf", "content://y")))
        val notifier = DeskNotifier(store) { }

        notifier.record("p", DeskReport(DeskEvent.Succeeded("c1", "导出好了"), "导出账单"))
        assertEquals(listOf("a.xlsx"), store.records("p").last().second.map { it.name })
        assertEquals(store.records("c1").last().second, store.records("p").last().second)

        notifier.record("p", DeskReport(DeskEvent.Failed("c2", "没网"), "导出发票"))
        assertEquals(store.records("c2").last().second, store.records("p").last().second)
    }

    // When the task's latest turn exported no files, the report row carries no files: files exported in an earlier turn don't count.
    @Test fun reportRowHasNoFilesWhenTheLatestTurnExportedNone() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        store.append("c1", Turn("导出账单", "导出好了", "succeeded"), listOf(SharedFile("a.xlsx", 1, "Download/Claire/a.xlsx", "content://x")))
        store.append("c1", Turn("账单一共几笔?", "12 笔", "succeeded"))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "12 笔"), "数账单"))
        val (turn, files) = store.records("p").last()
        assertEquals("12 笔", turn.outcome)
        assertTrue(files.toString(), files.isEmpty())
    }

    // The report row written back when the page is absent also carries the mini apps saved in this task's latest round and the batches written into those mini apps (the mini app cards and the "Recorded in…" row)
    @Test fun reportRowCarriesTheTasksMiniApps() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val marks = listOf(MiniAppMark("ledger-3f9a", "账本"), MiniAppMark("ledger-3f9a", "账本", 3L))
        store.append("c1", Turn("帮我做个记账的小应用", "做好了", "succeeded", miniapps = marks))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "做好了"), "做记账小应用"))
        assertEquals(marks, store.turns("p").last().miniapps)
    }

    @Test fun reportKeepsWorkspaceAudioForExternalRead() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val audio = GeneratedAudio("/workspace/out/audio/line.wav", 1200, "你好", 42)
        store.append("c1", Turn("生成语音", "做好了", "succeeded", audios = listOf(audio)))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "做好了"), "生成语音"))
        val records = store.records("p")
        assertEquals(listOf(audio), records.single().first.audios)
        val file = ExternalDeskEntry.Located.items("p", records).single()
        assertEquals("audio", file.item.kind)
        assertEquals("line.wav", file.item.name)
        assertTrue(file.item.id.isNotBlank())
        assertEquals(audio.path, file.path)
        assertEquals(listOf("c1"), file.workspaces)
    }

    // The report row carries the photos and videos (photo grid, video cards) generated by this task in this round, recorded in the reporting round: if the task is later continued and generates new photos, the old report stays unchanged
    @Test fun reportRowCarriesTheTasksPhotosAndVideos() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val photos = listOf(GeneratedPhoto("/workspace/out/image/poster.png", 1024, 1536))
        val videos = listOf(GeneratedVideo("/workspace/out/video/clip.mp4", 5000))
        store.append("c1", Turn("画张海报再做段视频", "做好了", "succeeded", photos = photos, videos = videos))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "做好了"), "做海报"))
        store.append("c1", Turn("再画一张", "又画了一张", "succeeded", photos = listOf(GeneratedPhoto("/workspace/out/image/new.png"))))
        val report = store.turns("p").last()
        assertEquals(photos, report.photos)
        assertEquals(videos, report.videos)
    }

    // The desktop AI reads photos and videos in the report row: like audio, it only looks in the task sub-session's workspace (the main session may hold an old photo with the same name, and the chat page also reads only from the task workspace);
    // A plain round that only dispatched an order is not a report row; its photos were generated by this conversation, so both this conversation and the task are still checked
    @Test fun reportKeepsWorkspacePhotosAndVideosForExternalRead() = runBlocking {
        val store = ConversationStore(tmp.newFolder())
        val photo = GeneratedPhoto("/workspace/out/image/sunset.png", 1024, 1024)
        val video = GeneratedVideo("/workspace/out/video/sunset.mp4", 5000)
        store.append("c1", Turn("画一张日落", "做好了", "succeeded", photos = listOf(photo), videos = listOf(video)))
        DeskNotifier(store) { }.record("p", DeskReport(DeskEvent.Succeeded("c1", "做好了"), "画日落"))
        val report = ExternalDeskEntry.Located.items("p", store.records("p"))
        assertEquals(listOf("image", "video"), report.map { it.item.kind })
        assertEquals(listOf(photo.path, video.path), report.map { it.path })
        assertEquals(listOf(listOf("c1"), listOf("c1")), report.map { it.workspaces })

        val plain = ExternalDeskEntry.Located.items(
            "p", listOf(Turn("画一张日落", "画好了", DeskTurn.STATUS, deskTasks = listOf("c1"), photos = listOf(photo)) to emptyList<SharedFile>()),
        )
        assertEquals(listOf("p", "c1"), plain.single().workspaces)
    }
}
