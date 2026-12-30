package com.wangzan101.mika.slack

import com.wangzan101.mika.channel.ChannelGroupPolicy
import com.wangzan101.mika.channel.groupPeer
import com.wangzan101.mika.core.cap.slack.SLACK_MENTION
import com.wangzan101.mika.core.cap.slack.SlackApi
import com.wangzan101.mika.core.cap.slack.SlackFile
import com.wangzan101.mika.core.cap.slack.SlackMessage
import com.wangzan101.mika.core.run.ChannelInput
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.RunDeliveryIds
import com.wangzan101.mika.core.run.SendOutcome
import com.wangzan101.mika.settings.KeyCipher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class SlackStoreAndChannelTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val texts = com.wangzan101.mika.i18n.ChineseTexts()

    private val passthroughCipher = object : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(data: ByteArray) = data
    }

    private val peer = ChannelPeer(SlackChannel.ID, "U_OWNER", "D_DM")

    private fun sampleAccount() = SlackAccount(
        botToken = "xoxb-test",
        appToken = "xapp-test",
        botUserId = "U_BOT",
        botName = "Claire",
        teamId = "T1",
        teamName = "Acme",
        ownerUserId = "U_OWNER",
        dmChannelId = "D_DM",
        enabled = true,
    )

    private fun images(fail: Boolean) = object : SlackImages {
        override suspend fun saveIncoming(botToken: String, message: SlackMessage, peer: ChannelPeer, maxBytes: Long): List<SavedSlackImage> =
            if (fail) throw IOException("too large") else listOf(SavedSlackImage("/workspace/inbox/slack_${message.eventId}.png", 10L))
        override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = false
        override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = ByteArray(0)
    }

    private class Harness(val store: SlackStore, val channel: SlackChannel) {
        val received = mutableListOf<ChannelInput>()
        val notices = mutableListOf<Delivery.Notice>()
    }

    private fun harness(
        ask: Delivery.Ask? = null,
        failImages: Boolean = false,
        store: SlackStore = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) },
    ): Harness {
        lateinit var h: Harness
        val channel = SlackChannel(
            SlackApi(OkHttpClient()), store, images(failImages), { 1024L }, { "images failed" },
            activeAsk = { ask },
            reportImageFailure = { _, notice -> h.notices += notice },
        )
        h = Harness(store, channel)
        channel.start(ChannelInputSink { h.received += it })
        return h
    }

    private suspend fun Harness.receive(message: SlackMessage) {
        val account = checkNotNull(store.current())
        channel.stageIncoming(message, account)
        channel.drainIncoming(account)
    }

    private fun dm(id: String, text: String, threadTs: String? = null, image: Boolean = false) = SlackMessage(
        eventId = id,
        channelId = "D_DM",
        channelType = "im",
        userId = "U_OWNER",
        teamId = "T1",
        text = text,
        threadTs = threadTs,
        files = if (image) listOf(SlackFile("F$id", "photo.png", "image/png", 10L, "https://files.slack.com/photo.png")) else emptyList(),
    )

    @Test fun storePersistsAccountUnlockChecksAndDeduplicatesMessages() {
        val dir = tmp.newFolder()
        val store = SlackStore(dir, passthroughCipher)
        assertNull(store.current())
        assertFalse(store.canUnlock(peer))

        store.saveAccount(sampleAccount())
        assertTrue(store.isOwner("U_OWNER", "D_DM"))
        assertFalse(store.isOwner("U_OTHER", "D_DM"))

        assertTrue(store.canUnlock(peer))
        assertFalse(store.canUnlock(null))
        assertFalse(store.canUnlock(ChannelPeer(SlackChannel.ID, "U_OWNER", "other_dm")))
        // Messages in groups cannot unlock, even those sent by the owner
        assertFalse(store.canUnlock(ChannelPeer(SlackChannel.ID, "U_OWNER", "D_DM", group = "G1")))
        assertFalse(store.canUnlock(ChannelPeer(SlackChannel.ID, "U_OTHER", "D_DM")))
        assertFalse(store.canUnlock(ChannelPeer("wechat", "U_OWNER", "D_DM")))

        val event = SlackIncoming(dm("Ev1", "hello"), null)
        val account = checkNotNull(store.current())
        assertTrue(store.stage(event, peer, account))
        assertFalse(store.stage(event, peer, account))
        store.acknowledge("Ev1")
        assertTrue(store.hasMessage("Ev1"))

        val reloaded = SlackStore(dir, passthroughCipher)
        assertNotNull(reloaded.current())
        assertTrue(reloaded.canUnlock(peer))
        assertTrue(reloaded.hasMessage("Ev1"))

        // After receiving is disabled, it no longer unlocks
        reloaded.setEnabled(false)
        assertFalse(reloaded.canUnlock(peer))

        reloaded.clear()
        assertFalse(reloaded.canUnlock(peer))
    }

    @Test fun leftoverPerChannelGrantFileIsRemovedOnOpen() {
        val dir = tmp.newFolder()
        val grantFile = File(dir, "unlock.json").apply { writeText("""{"allowed":true}""") }
        SlackStore(dir, passthroughCipher)
        assertFalse(grantFile.exists())
    }

    @Test fun channelFiltersNonOwnerAndRoutesStopAndText() = runTest {
        val h = harness()
        h.receive(dm("e1", "hi").copy(userId = "U_OTHER"))
        h.receive(dm("e2", "hi").copy(channelId = "C_CHAN", channelType = "channel"))
        h.receive(dm("e3", "!pair ABC123"))
        assertTrue(h.received.isEmpty())

        h.receive(dm("e4", "check status"))
        h.receive(dm("e4", "check status"))
        h.receive(dm("e5", "/stop"))

        assertEquals(listOf("check status", "/stop"), h.received.map { (it as ChannelInput.Text).text })
    }

    /** While a task is waiting for an answer, replies in the DM must carry the ask ID; a bare "Stop" that isn't in the message list carries none and stops the whole thread. */
    @Test fun replyWhileAskIsOpenCarriesAskIdExceptBareStop() = runTest {
        val h = harness(ask = Delivery.Ask("d1", "D_DM", "ask-1", Delivery.Ask.Kind.Input, "Which one?"))
        h.receive(dm("e1", "the blue one"))
        h.receive(dm("e2", "stop"))
        h.receive(dm("e3", "stop", threadTs = "100.1"))
        h.receive(dm("e4", "this", image = true))

        val texts = h.received.map { it as ChannelInput.Text }
        assertEquals(listOf("ask-1", null, "ask-1", "ask-1"), texts.map { it.replyToAskId })
        assertEquals(listOf(false, false, false, true), texts.map { it.requireMatchingAsk })
    }

    /** Image can't be fetched: reply with just a notice and acknowledge it, and never treat the notice as the user's message to start a task. */
    @Test fun imageFailureSendsNoticeAndNeverStartsTask() = runTest {
        val h = harness(failImages = true)
        h.receive(dm("e1", "look at this", image = true))

        assertTrue(h.received.isEmpty())
        assertEquals("images failed", h.notices.single().text)
        assertTrue(h.store.hasMessage("e1"))
        assertTrue(h.store.pending().isEmpty())
    }

    /** Images and files mixed in one message: images start the task as usual, files that can't be received get a separate notice reply, instead of marking the whole message as unsupported (same as a Telegram album with a video mixed in). */
    @Test fun imagesMixedWithAnotherFileStillStartTheTaskAndNoticeTheFile() = runTest {
        val h = harness()
        val photo = SlackFile("F1", "photo.png", "image/png", 10L, "https://files.slack.com/photo.png")
        val shot = SlackFile("F2", "shot.png", "image/png", 10L, "https://files.slack.com/shot.png")
        val pdf = SlackFile("F3", "report.pdf", "application/pdf", 10L, "https://files.slack.com/report.pdf")
        val message = dm("e1", "look at these").copy(files = listOf(photo, shot, pdf))

        h.receive(message)

        val task = h.received.single() as ChannelInput.Text
        assertEquals("look at these\nAttachment:/workspace/inbox/slack_e1.png(10 B)", task.text)
        assertEquals("这类消息暂不支持，请发文字或图片。", h.notices.single().text)

        h.channel.acknowledge("e1")
        h.receive(message)
        assertEquals(1, h.received.size)
        assertEquals(1, h.notices.size)
    }

    /** That notice is persisted together with this message's record: if redelivered before the task center confirms, the notice and the task are delivered again together. */
    @Test fun mixedMessageIsReplayedTogetherWithItsNotice() = runTest {
        val h = harness()
        val photo = SlackFile("F1", "photo.png", "image/png", 10L, "https://files.slack.com/photo.png")
        val pdf = SlackFile("F2", "report.pdf", "application/pdf", 10L, "https://files.slack.com/report.pdf")
        val account = checkNotNull(h.store.current())
        h.receive(dm("e1", "look at this").copy(files = listOf(photo, pdf)))
        h.channel.drainIncoming(account, replayPending = true)
        assertEquals(2, h.received.size)
        assertEquals(2, h.notices.size)

        h.channel.acknowledge("e1")
        h.channel.drainIncoming(account, replayPending = true)
        assertEquals(2, h.received.size)
        assertEquals(2, h.notices.size)
    }

    /** Text and files but no images: still reply with a single notice for the whole message and never start a task (must not start running while dropping attachments). */
    @Test fun fileWithoutImagesSendsNoticeAndNeverStartsTask() = runTest {
        val h = harness()
        val pdf = SlackFile("F1", "report.pdf", "application/pdf", 10L, "https://files.slack.com/report.pdf")
        h.receive(dm("e1", "summarize this").copy(files = listOf(pdf)))

        assertTrue(h.received.isEmpty())
        assertEquals("这类消息暂不支持，请发文字或图片。", h.notices.single().text)
        assertTrue(h.store.pending().isEmpty())
    }

    @Test fun unacknowledgedMessagesAreReplayedAfterReconnect() = runTest {
        val h = harness()
        val account = checkNotNull(h.store.current())
        h.receive(dm("e1", "first"))
        h.channel.drainIncoming(account, replayPending = true)
        assertEquals(listOf("e1", "e1"), h.received.map { (it as ChannelInput.Text).messageId })

        h.channel.acknowledge("e1")
        h.channel.drainIncoming(account, replayPending = true)
        assertEquals(2, h.received.size)
    }

    @Test fun stagedImageSurvivesRestartBeforeDownload() = runTest {
        val dir = tmp.newFolder()
        val store = SlackStore(dir, passthroughCipher).apply { saveAccount(sampleAccount()) }
        val h = harness(store = store)
        val message = dm("e1", "look at this", threadTs = "100.1", image = true)
        h.channel.stageIncoming(message, checkNotNull(store.current()))
        assertTrue(h.received.isEmpty())
        assertTrue(store.pending().isEmpty())

        val reopened = SlackStore(dir, passthroughCipher)
        val resumed = harness(store = reopened)
        resumed.channel.drainIncoming(checkNotNull(reopened.current()), replayPending = true)

        val delivery = resumed.received.single() as ChannelInput.Text
        assertEquals("e1", delivery.messageId)
        assertTrue("/workspace/inbox/slack_e1.png" in delivery.text)
        assertEquals("100.1", reopened.lastThread(peer))
        assertTrue(reopened.incoming().isEmpty())
        assertEquals("e1", reopened.pending().single().messageId)

        resumed.channel.acknowledge("e1")
        resumed.receive(message)
        assertEquals(1, resumed.received.size)
    }

    @Test fun askGoesOutAsNewMessageAndDeletesItsRunsPlaceholder() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"200.1"}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"200.2"}"""))
            channel.send(peer, Delivery.Notice(RunDeliveryIds.accepted("run-1"), peer.threadId, "Claire is thinking…"))
            channel.send(peer, Delivery.Notice(RunDeliveryIds.accepted("run-2"), peer.threadId, "Claire is thinking…"))
            server.takeRequest(); server.takeRequest()

            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"200.3"}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true}"""))
            assertEquals(SendOutcome.Delivered, channel.send(peer,
                Delivery.Ask(RunDeliveryIds.ask("run-2", "a1"), peer.threadId, "ask-1", Delivery.Ask.Kind.Input, "Which one?")))

            val ask = server.takeRequest()
            assertEquals("/api/chat.postMessage", ask.path)
            assertTrue(ask.body.readUtf8().contains("Which one?"))
            val delete = server.takeRequest()
            assertEquals("/api/chat.delete", delete.path)
            assertTrue(delete.body.readUtf8().contains("\"ts\":\"200.2\""))
        } finally {
            server.shutdown()
        }
    }

    @Test fun liveStopArrivingDuringCatchUpFollowsTheOfflineTask() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput>()
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(dm("Ev1", "seen live").copy(ts = "1700000000.000100"), account)
            channel.drainIncoming(account)
            store.acknowledge("Ev1")
            received.clear()
            val saved = store.catchUpState(account)
            channel.stageIncoming(dm("EvLive", "/stop").copy(ts = "1700000002.000100"), account)
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"/stop","ts":"1700000002.000100"},
                {"type":"message","user":"U_OWNER","text":"start task","ts":"1700000001.000100"}
            ]}"""))
            channel.catchUp(account, saved)
            channel.drainIncoming(account, replayPending = true)
            assertEquals(listOf("start task", "/stop"), received.map { (it as ChannelInput.Text).text })
        } finally {
            server.shutdown()
        }
    }

    @Test fun reconnectCatchesUpOwnerMessagesAfterTheLastOneSeenAndDedupesByTs() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput>()
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(dm("Ev1", "seen live").copy(ts = "1700000000.000100"), account)
            channel.drainIncoming(account)
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
            channel.stageIncoming(mention("EvGroup", "U_OWNER", "<@U_BOT> another task", "1700000003.001000"), account)
            channel.drainIncoming(account)
            received.clear()
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_BOT","bot_id":"B1","text":"reply","ts":"1700000002.000100"},
                {"type":"message","user":"U_OWNER","text":"second","ts":"1700000001.000200"},
                {"type":"message","user":"U_OWNER","text":"first","ts":"1700000001.000100"},
                {"type":"message","subtype":"message_changed","ts":"1700000001.000300"}
            ]}"""))

            channel.catchUp(account)
            channel.drainIncoming(account)
            // The same message later arrives again via Socket (different event id); not accepted again since ts matches
            channel.stageIncoming(dm("Ev9", "first").copy(ts = "1700000001.000100"), account)
            channel.drainIncoming(account)

            val request = server.takeRequest()
            assertTrue(request.path!!.startsWith("/api/conversations.history?channel=D_DM&oldest=1700000000.000100"))
            assertEquals(1, server.requestCount)
            assertEquals(listOf("first", "second"), received.map { (it as ChannelInput.Text).text })
        } finally {
            server.shutdown()
        }
    }

    /** During disconnection the user replies in the DM thread to follow up: reconnect catch-up pulls the thread reply back, merges it with top-level DMs by time, carries the question id, and dedupes by ts so the thread is not scanned twice. */
    @Test fun reconnectCatchesUpOfflineThreadReplyToAskInOrderAndDedupes() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput.Text>()
            val ask = Delivery.Ask(RunDeliveryIds.ask("run-1", "a1"), peer.threadId, "ask-1", Delivery.Ask.Kind.Input, "Which one?")
            var openAsk: Delivery.Ask? = ask
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
                activeAsk = { openAsk },
            )
            channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(dm("Ev1", "start task").copy(ts = "1700000000.000100"), account)
            channel.drainIncoming(account)
            received.clear()

            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"1700000001.000100"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(peer, ask))
            assertEquals("/api/chat.postMessage", server.takeRequest().path)

            // During the disconnect, the user first replied in the thread of the follow-up message, then sent a top-level DM
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"afterward","ts":"1700000003.000100"},
                {"type":"message","user":"U_BOT","bot_id":"B1","text":"Which one?","ts":"1700000001.000100","thread_ts":"1700000001.000100","reply_count":1,"latest_reply":"1700000002.000100"}
            ]}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_BOT","bot_id":"B1","text":"Which one?","ts":"1700000001.000100","thread_ts":"1700000001.000100"},
                {"type":"message","user":"U_OWNER","text":"the blue one","ts":"1700000002.000100","thread_ts":"1700000001.000100"}
            ]}"""))

            channel.catchUp(account)
            channel.drainIncoming(account)
            // The same thread reply then arrives again from the Socket (different eventId); deduplicated by ts so it is not delivered twice
            channel.stageIncoming(dm("EvDup", "the blue one", threadTs = "1700000001.000100").copy(ts = "1700000002.000100"), account)
            channel.drainIncoming(account)

            assertEquals(listOf("the blue one", "afterward"), received.map { it.text })
            assertEquals("ask-1", received.first().replyToAskId)
            assertEquals(
                "/api/conversations.history?channel=D_DM&oldest=1700000000.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(
                "/api/conversations.replies?channel=D_DM&ts=1700000001.000100&oldest=1700000001.000100&limit=100",
                server.takeRequest().path,
            )

            // After the follow-up ends, reconnecting with no new messages only queries history and no longer re-fetches the message list
            openAsk = null
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[]}"""))
            channel.catchUp(account)
            channel.drainIncoming(account)
            assertEquals(2, received.size)
            assertEquals(
                "/api/conversations.history?channel=D_DM&oldest=1700000003.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(4, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    /** When the follow-up is posted in an existing message list older than the top-level cursor, history returns empty; reconnect still catches up the missed reply via the list cursor without advancing the top-level cursor. */
    @Test fun reconnectCatchesUpReplyInOlderActiveAskThreadNotInHistory() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput.Text>()
            val ask = Delivery.Ask(RunDeliveryIds.ask("run-2", "a2"), peer.threadId, "ask-2", Delivery.Ask.Kind.Input, "Confirm?")
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
                activeAsk = { ask },
            )
            channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(dm("EvTop", "recent top").copy(ts = "1700000010.000100"), account)
            channel.stageIncoming(dm("EvThread", "follow up", threadTs = "1700000001.000100").copy(ts = "1700000011.000100"), account)
            channel.drainIncoming(account)
            received.clear()

            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"1700000012.000100"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(peer, ask))
            val sentAsk = server.takeRequest()
            assertTrue(sentAsk.body.readUtf8().contains("\"thread_ts\":\"1700000001.000100\""))

            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[]}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"old root","ts":"1700000001.000100","thread_ts":"1700000001.000100"},
                {"type":"message","user":"U_BOT","bot_id":"B1","text":"Confirm?","ts":"1700000012.000100","thread_ts":"1700000001.000100"},
                {"type":"message","user":"U_OWNER","text":"yes please","ts":"1700000013.000100","thread_ts":"1700000001.000100"}
            ]}"""))

            channel.catchUp(account)
            channel.drainIncoming(account)

            assertEquals(listOf("yes please"), received.map { it.text })
            assertEquals("ask-2", received.single().replyToAskId)
            assertEquals("1700000010.000100", store.catchUpCursor())
            assertEquals(
                "/api/conversations.history?channel=D_DM&oldest=1700000010.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(
                "/api/conversations.replies?channel=D_DM&ts=1700000001.000100&oldest=1700000011.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    /** When a tracked old message thread has been deleted (thread_not_found), do not let it break top-level DM catch-up, and clear the stale reference to avoid repeated requests later. */
    @Test fun reconnectSkipsDeletedThreadWithoutDroppingTopLevelDm() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput.Text>()
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(dm("EvTop", "recent top").copy(ts = "1700000010.000100"), account)
            channel.stageIncoming(dm("EvThread", "in deleted thread", threadTs = "1700000001.000100").copy(ts = "1700000011.000100"), account)
            channel.drainIncoming(account)
            received.clear()

            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"normal dm","ts":"1700000012.000100"}
            ]}"""))
            server.enqueue(MockResponse().setBody("""{"ok":false,"error":"thread_not_found"}"""))

            channel.catchUp(account)
            assertNull(store.lastThread(peer))
            assertNull(store.catchUpState(account).threadCursor("1700000001.000100"))
            channel.drainIncoming(account)

            assertEquals(listOf("normal dm"), received.map { it.text })
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    /** When a confirm-type ask (Kind.Confirm) is attached to an old message thread, reconnect catch-up still retrieves that thread's reply and keeps replyToAskId empty so it routes as a confirmation. */
    @Test fun reconnectCatchesUpConfirmAskThreadReplyWithoutBindingInputAskId() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput.Text>()
            val confirmAsk = Delivery.Ask(
                RunDeliveryIds.ask("run-3", "c1"),
                peer.threadId,
                "ask-confirm-1",
                Delivery.Ask.Kind.Confirm,
                "要拨打电话吗？回 1 确认",
            )
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
                activeAsk = { confirmAsk },
            )
            channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
            val account = checkNotNull(store.current())
            // First receive a message in an old message thread, then send a confirm-type ask (which lands in that old thread), and afterwards a newer top-level DM advances the cursor
            channel.stageIncoming(dm("EvThread", "call mom", threadTs = "1700000001.000100").copy(ts = "1700000002.000100"), account)
            channel.drainIncoming(account)
            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"1700000003.000100"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(peer, confirmAsk))
            assertTrue(server.takeRequest().body.readUtf8().contains("\"thread_ts\":\"1700000001.000100\""))

            // Clear recentThreads' pointer to the old column (e.g. another top-level DM arrives), so this test verifies the tracking column of the active Confirm question
            channel.stageIncoming(dm("EvTop", "ping").copy(ts = "1700000010.000100"), account)
            channel.drainIncoming(account)
            received.clear()
            assertNull(store.lastThread(peer))

            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[]}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"old root","ts":"1700000001.000100","thread_ts":"1700000001.000100"},
                {"type":"message","user":"U_OWNER","text":"1","ts":"1700000011.000100","thread_ts":"1700000001.000100"}
            ]}"""))

            channel.catchUp(account)
            channel.drainIncoming(account)

            val reply = received.single()
            assertEquals("1", reply.text)
            assertNull(reply.replyToAskId)
            assertEquals(
                "/api/conversations.history?channel=D_DM&oldest=1700000010.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(
                "/api/conversations.replies?channel=D_DM&ts=1700000001.000100&oldest=1700000002.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    /** When ask is open, the user opens a thread reply under their own previous top-level DM and also sends a new top-level DM in the meantime: even if top-level messages have been collected, still check that parent thread and merge by time. */
    @Test fun reconnectChecksPreviousTopLevelThreadWhenAskOpenEvenWithNewTopLevelDm() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput.Text>()
            val ask = Delivery.Ask(RunDeliveryIds.ask("run-4", "a4"), peer.threadId, "ask-4", Delivery.Ask.Kind.Input, "Which city?")
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
                activeAsk = { ask },
            )
            channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(dm("Ev1", "check weather").copy(ts = "1700000000.000100"), account)
            channel.drainIncoming(account)
            received.clear()

            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"1700000001.000100"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(peer, ask))
            server.takeRequest()

            // During disconnect: the follow-up message itself has no reply; the user posted a thread reply under their own previous top-level DM (1700000000.000100), then sent another new top-level DM
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"also set alarm","ts":"1700000003.000100"},
                {"type":"message","user":"U_BOT","bot_id":"B1","text":"Which city?","ts":"1700000001.000100"}
            ]}"""))
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"check weather","ts":"1700000000.000100","thread_ts":"1700000000.000100"},
                {"type":"message","user":"U_OWNER","text":"Shanghai","ts":"1700000002.000100","thread_ts":"1700000000.000100"}
            ]}"""))

            channel.catchUp(account)
            channel.drainIncoming(account)

            assertEquals(listOf("Shanghai", "also set alarm"), received.map { it.text })
            assertEquals(listOf("ask-4", "ask-4"), received.map { it.replyToAskId })
            assertEquals(
                "/api/conversations.history?channel=D_DM&oldest=1700000000.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(
                "/api/conversations.replies?channel=D_DM&ts=1700000000.000100&oldest=1700000000.000100&limit=100",
                server.takeRequest().path,
            )
            assertEquals(3, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test fun failedHistoryKeepsTheOriginalCursorAcrossLiveMessagesAndRestart() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val dir = tmp.newFolder()
            val store = SlackStore(dir, passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput>()
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(dm("Ev1", "seen live").copy(ts = "1700000000.000100"), account)
            channel.drainIncoming(account)
            store.acknowledge("Ev1")
            received.clear()
            val saved = store.beginCatchUp(account)
            channel.stageIncoming(dm("EvLive", "new live").copy(ts = "1700000002.000100"), account)
            server.enqueue(MockResponse().setResponseCode(503))
            assertTrue(runCatching { channel.catchUp(account, saved) }.isFailure)
            channel.drainIncoming(account, replayPending = true)
            store.acknowledge("EvLive")
            server.takeRequest()

            val reopened = SlackStore(dir, passthroughCipher)
            assertEquals("1700000000.000100", reopened.catchUpCursor())
            val reconnected = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                reopened, images(false), { 1024L }, { "images failed" },
            )
            reconnected.start(ChannelInputSink { received += it })
            server.enqueue(MockResponse().setBody("""{"ok":true,"messages":[
                {"type":"message","user":"U_OWNER","text":"new live","ts":"1700000002.000100"},
                {"type":"message","user":"U_OWNER","text":"missed","ts":"1700000001.000100"}
            ]}"""))
            reconnected.catchUp(account)
            reconnected.drainIncoming(account, replayPending = true)
            assertEquals("1700000000.000100", server.takeRequest().requestUrl!!.queryParameter("oldest"))
            assertEquals(listOf("new live", "missed"), received.map { (it as ChannelInput.Text).text })
            assertEquals("1700000002.000100", SlackStore(dir, passthroughCipher).catchUpCursor())
        } finally {
            server.shutdown()
        }
    }

    // More than one page accumulated while offline (has_more is true): use the oldest ts on this page as latest to keep paging back, and older messages are still collected oldest-to-newest
    @Test fun reconnectCatchesUpABacklogLongerThanOnePage() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput>()
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(dm("Ev1", "seen live").copy(ts = "1700000000.000100"), account)
            channel.drainIncoming(account)
            received.clear()
            // The API returns messages newest-to-oldest; the ts of message n is 1700000000+n seconds
            fun historyPage(numbers: List<Int>, more: Boolean) =
                """{"ok":true,"has_more":$more,"messages":[""" + numbers.joinToString(",") { n ->
                    """{"type":"message","user":"U_OWNER","text":"task $n","ts":"${1700000000L + n}.000000"}"""
                } + "]}"
            server.enqueue(MockResponse().setBody(historyPage((102 downTo 3).toList(), more = true)))
            server.enqueue(MockResponse().setBody(historyPage(listOf(2, 1), more = false)))

            channel.catchUp(account)
            channel.drainIncoming(account)

            assertEquals((1..102).map { "task $it" }, received.map { (it as ChannelInput.Text).text })
            assertEquals("1700000102.000000", store.catchUpCursor())
            val first = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))
            assertEquals("/api/conversations.history?channel=D_DM&oldest=1700000000.000100&limit=100", first.path)
            val second = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))
            assertEquals(
                "/api/conversations.history?channel=D_DM&oldest=1700000000.000100&limit=100&latest=1700000003.000000",
                second.path,
            )
        } finally {
            server.shutdown()
        }
    }

    private fun mention(id: String, user: String, text: String, ts: String) =
        dm(id, text).copy(channelId = "C_TEAM", channelType = SLACK_MENTION, userId = user, ts = ts)

    @Test fun channelMentionsAreIgnoredAndNotSavedWhileTogglesAreOff() = runTest {
        val h = harness()
        h.receive(mention("Ev1", "U_OWNER", "<@U_BOT> check battery", "300.1"))
        assertTrue(h.received.isEmpty())
        assertTrue(h.store.pending().isEmpty())
    }

    /** In a channel, each person has their own conversation thread (others cannot answer or stop the owner's task); replies go back to the channel and are attached under that message. */
    @Test fun channelMentionsAreKeyedPerSenderAndRepliesGoBackToTheChannelThread() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))
            val received = mutableListOf<ChannelInput.Text>()
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(mention("Ev1", "U_OWNER", "<@U_BOT> check battery", "300.1"), account)
            channel.stageIncoming(mention("Ev2", "U_BOB", "<@U_BOT> /stop", "300.2"), account)
            channel.stageIncoming(mention("Ev3", "U_BOB", "<@U_BOT>", "300.3"), account)
            channel.drainIncoming(account)

            assertEquals(listOf("check battery", "/stop"), received.map { it.text })
            val (owner, bob) = received.map { it.peer }
            assertTrue(owner.group == "C_TEAM" && bob.group == "C_TEAM" && owner.threadId != bob.threadId)

            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"301.1"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(owner, Delivery.Result(RunDeliveryIds.result("run-1"), owner.threadId, "All good")))
            val post = server.takeRequest().body.readUtf8()
            assertTrue(post, post.contains("\"channel\":\"C_TEAM\"") && post.contains("\"thread_ts\":\"300.1\""))
        } finally {
            server.shutdown()
        }
    }

    /** In a channel, that turn's image result is attached to the message list just like the text; in a DM there is no message list, so it is not included. */
    @Test fun anotherMentionDoesNotRetargetEarlierTextOrImage() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = SlackStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
            val sent = object : SlackImages {
                override suspend fun saveIncoming(botToken: String, message: SlackMessage, peer: ChannelPeer, maxBytes: Long): List<SavedSlackImage> =
                    emptyList()
                override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = true
                override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = byteArrayOf(1, 2, 3)
            }
            val channel = SlackChannel(
                SlackApi(OkHttpClient(), baseUrl = server.url("/api").toString().trimEnd('/')),
                store, sent, { 1024L }, { "images failed" },
            )
            val received = mutableListOf<ChannelInput>()
            channel.start(ChannelInputSink { received += it })
            val account = checkNotNull(store.current())
            channel.stageIncoming(mention("Ev1", "U_OWNER", "<@U_BOT> 画只猫", "300.1").copy(threadTs = "299.1"), account)
            channel.drainIncoming(account)
            val owner = received.single().peer
            channel.stageIncoming(mention("Ev2", "U_OWNER", "<@U_BOT> another task", "300.2"), account)
            channel.drainIncoming(account)
            assertEquals(owner.threadId, received.last().peer.threadId)
            server.enqueue(MockResponse().setBody("""{"ok":true,"ts":"301.1"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(owner, Delivery.Result("result:first", owner.threadId, "First result")))
            val reply = server.takeRequest().body.readUtf8()
            assertTrue(reply, reply.contains("\"thread_ts\":\"299.1\""))
            val image = Delivery.Image(RunDeliveryIds.result("run-1"), owner.threadId, "/workspace/out/cat.png", "cat.png", 3)

            // Two image sends, three steps each: get upload URL, upload binary, confirm
            repeat(2) {
                server.enqueue(MockResponse().setBody("""{"ok":true,"upload_url":"${server.url("/upload")}","file_id":"F1"}"""))
                server.enqueue(MockResponse().setResponseCode(200))
                server.enqueue(MockResponse().setBody("""{"ok":true}"""))
            }
            assertEquals(SendOutcome.Delivered, channel.send(owner, image))
            assertEquals(SendOutcome.Delivered, channel.send(peer, image.copy(threadId = peer.threadId)))

            assertEquals("/api/files.getUploadURLExternal", server.takeRequest().path)
            assertEquals("/upload", server.takeRequest().path)
            val inThread = server.takeRequest()
            assertEquals("/api/files.completeUploadExternal", inThread.path)
            val inThreadBody = inThread.body.readUtf8()
            assertTrue(inThreadBody, inThreadBody.contains("\"thread_ts\":\"299.1\""))
            repeat(2) { server.takeRequest() }
            val inDm = server.takeRequest()
            assertEquals("/api/files.completeUploadExternal", inDm.path)
            assertFalse(inDm.body.readUtf8().contains("thread_ts"))
        } finally {
            server.shutdown()
        }
    }
}
