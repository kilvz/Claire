package com.wangzan101.mika.discord

import com.wangzan101.mika.channel.PendingChannelMessage
import com.wangzan101.mika.core.cap.discord.DiscordApi
import com.wangzan101.mika.core.cap.discord.DiscordAttachment
import com.wangzan101.mika.core.cap.discord.DiscordMessage
import com.wangzan101.mika.core.cap.discord.DiscordReferencedMessage
import com.wangzan101.mika.core.cap.discord.DiscordUser
import com.wangzan101.mika.core.run.ChannelInput
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.RunDeliveryIds
import com.wangzan101.mika.core.run.SendOutcome
import com.wangzan101.mika.channel.ChannelGroupPolicy
import com.wangzan101.mika.channel.groupPeer
import com.wangzan101.mika.settings.KeyCipher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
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

class DiscordStoreAndChannelTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val texts = com.wangzan101.mika.i18n.ChineseTexts()

    private val passthroughCipher = object : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(data: ByteArray) = data
    }

    private val owner = DiscordUser("owner1", "alice")
    private val peer = ChannelPeer(DiscordChannel.ID, "owner1", "dm1")

    private fun sampleAccount() = DiscordAccount(
        botToken = "token",
        botUserId = "bot1",
        botUsername = "mika_bot",
        botDisplayName = "Claire",
        applicationId = "app1",
        ownerUserId = "owner1",
        ownerUsername = "alice",
        dmChannelId = "dm1",
        enabled = true,
    )

    private fun images(fail: Boolean) = object : DiscordImages {
        override suspend fun saveIncoming(message: DiscordMessage, peer: ChannelPeer, maxBytes: Long): List<SavedDiscordImage> =
            if (fail) throw IOException("too large") else listOf(SavedDiscordImage("/workspace/inbox/discord_${message.id}.png", 10L))
        override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = false
        override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = ByteArray(0)
    }

    private class Harness(val store: DiscordStore, val channel: DiscordChannel) {
        val received = mutableListOf<ChannelInput>()
        val notices = mutableListOf<Delivery.Notice>()
    }

    /** Each image attachment is saved as its own file (the fake implementation above saves only one regardless of how many there are). */
    private fun everyImageSaved() = object : DiscordImages {
        override suspend fun saveIncoming(message: DiscordMessage, peer: ChannelPeer, maxBytes: Long): List<SavedDiscordImage> =
            message.imageAttachments().mapIndexed { index, _ -> SavedDiscordImage("/workspace/inbox/discord_${message.id}_$index.png", 10L) }
        override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = false
        override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = ByteArray(0)
    }

    private fun harness(
        ask: Delivery.Ask? = null,
        failImages: Boolean = false,
        save: DiscordImages = images(failImages),
        asks: (String) -> Delivery.Ask? = { ask },
    ): Harness {
        val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
        lateinit var h: Harness
        val channel = DiscordChannel(
            DiscordApi(OkHttpClient()), store, save, { 1024L }, { "images failed" },
            activeAsk = asks,
            reportImageFailure = { _, notice -> h.notices += notice },
        )
        h = Harness(store, channel)
        channel.start(ChannelInputSink { h.received += it })
        return h
    }

    private fun dm(id: String, text: String, quote: String? = null, image: Boolean = false) = DiscordMessage(
        id = id,
        channelId = "dm1",
        author = owner,
        content = text,
        attachments = if (image) listOf(DiscordAttachment("a$id", "photo.png", 10L, "https://cdn.example/photo.png", contentType = "image/png")) else emptyList(),
        referencedMessage = quote?.let { DiscordReferencedMessage("q$id", it) },
    )

    @Test fun storePersistsAccountUnlockChecksAndDeduplicatesMessages() {
        val dir = tmp.newFolder()
        val store = DiscordStore(dir, passthroughCipher)
        assertNull(store.current())
        assertFalse(store.canUnlock(peer))

        store.saveAccount(sampleAccount())
        assertTrue(store.isOwner("owner1", "dm1"))
        assertFalse(store.isOwner("other", "dm1"))
        assertFalse(store.isOwner("owner1", "other_dm"))

        assertTrue(store.canUnlock(peer))
        assertFalse(store.canUnlock(null))
        assertFalse(store.canUnlock(ChannelPeer(DiscordChannel.ID, "owner1", "other_dm")))
        // Messages in groups cannot unlock, not even those sent by the owner
        assertFalse(store.canUnlock(ChannelPeer(DiscordChannel.ID, "owner1", "dm1", group = "G1")))
        assertFalse(store.canUnlock(ChannelPeer(DiscordChannel.ID, "other", "dm1")))
        assertFalse(store.canUnlock(ChannelPeer("wechat", "owner1", "dm1")))

        assertTrue(store.journal(PendingChannelMessage("m1", peer, "hello")))
        assertFalse(store.journal(PendingChannelMessage("m1", peer, "hello")))
        store.acknowledge("m1")
        assertTrue(store.hasMessage("m1"))

        val reloaded = DiscordStore(dir, passthroughCipher)
        assertNotNull(reloaded.current())
        assertTrue(reloaded.canUnlock(peer))
        assertTrue(reloaded.hasMessage("m1"))

        // After receiving is disabled, it no longer unlocks
        reloaded.setEnabled(false)
        assertFalse(reloaded.canUnlock(peer))

        reloaded.clear()
        assertFalse(reloaded.canUnlock(peer))
    }

    @Test fun leftoverPerChannelGrantFileIsRemovedOnOpen() {
        val dir = tmp.newFolder()
        val grantFile = File(dir, "unlock.json").apply { writeText("""{"allowed":true}""") }
        DiscordStore(dir, passthroughCipher)
        assertFalse(grantFile.exists())
    }

    @Test fun channelFiltersNonOwnerAndRoutesQuotedAndStopMessages() = runTest {
        val h = harness()
        h.channel.handleIncoming(DiscordMessage("m1", "dm1", null, DiscordUser("stranger", "bob"), "hello"))
        h.channel.handleIncoming(DiscordMessage("m2", "dm1", "guild1", owner, "hello"))
        h.channel.handleIncoming(dm("m3", "!pair ABC123"))
        assertTrue(h.received.isEmpty())

        h.channel.handleIncoming(dm("m4", "summarize this", quote = "old text"))
        h.channel.handleIncoming(dm("m4", "summarize this"))
        h.channel.handleIncoming(dm("m5", "/stop"))

        assertEquals(2, h.received.size)
        assertEquals("> old text\n\nsummarize this", (h.received[0] as ChannelInput.Text).text)
        assertEquals("/stop", (h.received[1] as ChannelInput.Text).text)
    }

    /** While a task is waiting for an answer, replies in DM must carry the ask id so the gateway treats them as answers; an unquoted "Stop" carries none and stops the whole line. */
    @Test fun replyWhileAskIsOpenCarriesAskIdExceptBareStop() = runTest {
        val h = harness(ask = Delivery.Ask("d1", "dm1", "ask-1", Delivery.Ask.Kind.Input, "Which one?"))
        h.channel.handleIncoming(dm("m1", "the blue one"))
        h.channel.handleIncoming(dm("m2", "stop"))
        h.channel.handleIncoming(dm("m3", "stop", quote = "Which one?"))
        h.channel.handleIncoming(dm("m4", "this", image = true))

        val texts = h.received.map { it as ChannelInput.Text }
        assertEquals(listOf("ask-1", null, "ask-1", "ask-1"), texts.map { it.replyToAskId })
        assertEquals(listOf(false, false, false, true), texts.map { it.requireMatchingAsk })
    }

    @Test fun confirmAskIsNotAnsweredByChat() = runTest {
        val h = harness(ask = Delivery.Ask("d1", "dm1", "ask-1", Delivery.Ask.Kind.Confirm, "Pay?"))
        h.channel.handleIncoming(dm("m1", "yes"))
        assertNull((h.received.single() as ChannelInput.Text).replyToAskId)
    }

    /** Image can't be fetched: only send a notice and acknowledge it, never treat the notice as user input to start a task. */
    @Test fun imageFailureSendsNoticeAndNeverStartsTask() = runTest {
        val h = harness(failImages = true)
        h.channel.handleIncoming(dm("m1", "look at this", image = true))

        assertTrue(h.received.isEmpty())
        assertEquals("images failed", h.notices.single().text)
        assertTrue(h.store.hasMessage("m1"))
        assertTrue(h.store.pending().isEmpty())
    }

    /** Messages we can't accept, like files and voice: reply once that it's unsupported and don't start a task; same even when text is attached (must not drop the attachment and run). */
    @Test fun unsupportedAttachmentSendsNoticeAndNeverStartsTask() = runTest {
        val h = harness()
        val file = DiscordAttachment("f1", "report.pdf", 10L, "https://cdn.example/report.pdf", contentType = "application/pdf")
        h.channel.handleIncoming(dm("m1", "summarize this").copy(attachments = listOf(file)))

        assertTrue(h.received.isEmpty())
        assertEquals("这类消息暂不支持，请发文字或图片。", h.notices.single().text)
        assertTrue(h.store.pending().isEmpty())
    }

    /** Images and files mixed in one message: images start the task as usual, the unsupported file gets its own notice, and the whole message isn't rejected as unsupported (same as a Telegram album mixing in a video). */
    @Test fun imagesMixedWithAnotherFileStillStartTheTaskAndNoticeTheFile() = runTest {
        val h = harness(save = everyImageSaved())
        val photo = DiscordAttachment("p1", "photo.png", 10L, "https://cdn.example/photo.png", contentType = "image/png")
        val shot = DiscordAttachment("p2", "shot.png", 10L, "https://cdn.example/shot.png", contentType = "image/png")
        val pdf = DiscordAttachment("f1", "report.pdf", 10L, "https://cdn.example/report.pdf", contentType = "application/pdf")
        val message = dm("m1", "look at these").copy(attachments = listOf(photo, shot, pdf))

        h.channel.handleIncoming(message)

        val task = h.received.single() as ChannelInput.Text
        assertEquals("look at these\nAttachment:/workspace/inbox/discord_m1_0.png(10 B)\nAttachment:/workspace/inbox/discord_m1_1.png(10 B)", task.text)
        assertEquals("这类消息暂不支持，请发文字或图片。", h.notices.single().text)
        assertEquals("m1", h.store.catchUpCursor())

        h.channel.acknowledge("m1")
        h.channel.handleIncoming(message)
        assertEquals(1, h.received.size)
        assertEquals(1, h.notices.size)
    }

    /**
     * Replying to a message that carries a file or voice message with an extra line of text: the quoted attachment cannot go into the task, so just as when this message itself carries a file, reply with a notice instead of starting a task from that text while dropping the attachment;
     * when this message itself carries an image, the image is the content, so start the task as usual.
     */
    @Test fun quotedFileWithATextReplyGetsTheNoticeInsteadOfATaskWithoutTheFile() = runTest {
        val h = harness(save = everyImageSaved())
        val pdf = DiscordAttachment("f1", "report.pdf", 10L, "https://cdn.example/report.pdf", contentType = "application/pdf")
        val quoted = DiscordReferencedMessage("q", "the report", attachments = listOf(pdf))
        val photo = DiscordAttachment("p1", "photo.png", 10L, "https://cdn.example/photo.png", contentType = "image/png")

        h.channel.handleIncoming(dm("m1", "summarize this").copy(referencedMessage = quoted))
        assertTrue(h.received.isEmpty())
        assertEquals("这类消息暂不支持，请发文字或图片。", h.notices.single().text)

        h.channel.handleIncoming(dm("m2", "and this one").copy(attachments = listOf(photo), referencedMessage = quoted))
        val task = h.received.single() as ChannelInput.Text
        assertEquals("> the report\n\nand this one\nAttachment:/workspace/inbox/discord_m2_0.png(10 B)", task.text)
        assertEquals(1, h.notices.size)
    }

    /** That notice is persisted together with this message's record: if it is redelivered before the task center confirms, the notice and the task are submitted again together. */
    @Test fun mixedMessageIsReplayedTogetherWithItsNotice() = runTest {
        val h = harness()
        val photo = DiscordAttachment("p1", "photo.png", 10L, "https://cdn.example/photo.png", contentType = "image/png")
        val pdf = DiscordAttachment("f1", "report.pdf", 10L, "https://cdn.example/report.pdf", contentType = "application/pdf")
        h.channel.handleIncoming(dm("m1", "look at this").copy(attachments = listOf(photo, pdf)))
        h.channel.replayPending()
        assertEquals(2, h.received.size)
        assertEquals(2, h.notices.size)

        h.channel.acknowledge("m1")
        h.channel.replayPending()
        assertEquals(2, h.received.size)
        assertEquals(2, h.notices.size)
    }

    /**
     * Whether a task can start depends only on whether this message itself carries an image: replying to a message with an image while sending only a file yields just a hint,
     * the quoted image is not used to start a task (that would drop the file and do something the user did not ask for); when only text is sent, the quoted image still joins the task as before.
     */
    @Test fun quotedImagesDoNotExcuseAnUnsupportedFileButStillJoinATextReply() = runTest {
        val h = harness(save = everyImageSaved())
        val quotedPhoto = DiscordAttachment("q1", "old.png", 10L, "https://cdn.example/old.png", contentType = "image/png")
        val quote = DiscordReferencedMessage("q", "", attachments = listOf(quotedPhoto))
        val pdf = DiscordAttachment("f1", "report.pdf", 10L, "https://cdn.example/report.pdf", contentType = "application/pdf")

        h.channel.handleIncoming(dm("m1", "summarize this file").copy(attachments = listOf(pdf), referencedMessage = quote))
        assertTrue(h.received.isEmpty())
        assertEquals("这类消息暂不支持，请发文字或图片。", h.notices.single().text)

        h.channel.handleIncoming(dm("m2", "what is in it").copy(referencedMessage = quote))
        val task = h.received.single() as ChannelInput.Text
        assertEquals("what is in it\nAttachment:/workspace/inbox/discord_m2_0.png(10 B)", task.text)
        assertEquals(1, h.notices.size)
    }

    @Test fun unacknowledgedMessagesAreReplayedAfterReconnect() = runTest {
        val h = harness()
        h.channel.handleIncoming(dm("m1", "first"))
        h.channel.replayPending()
        assertEquals(listOf("m1", "m1"), h.received.map { (it as ChannelInput.Text).messageId })

        h.channel.acknowledge("m1")
        h.channel.replayPending()
        assertEquals(2, h.received.size)
    }

    @Test fun resultGoesOutAsNewMessageAndDeletesItsRunsPlaceholder() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            server.enqueue(MockResponse().setBody("""{"id":"m1","channel_id":"dm1"}"""))
            server.enqueue(MockResponse().setBody("""{"id":"m2","channel_id":"dm1"}"""))
            channel.send(peer, Delivery.Notice(RunDeliveryIds.accepted("run-1"), peer.threadId, "Claire is thinking…"))
            channel.send(peer, Delivery.Notice(RunDeliveryIds.accepted("run-2"), peer.threadId, "Claire is thinking…"))
            server.takeRequest(); server.takeRequest()

            server.enqueue(MockResponse().setBody("""{"id":"m3","channel_id":"dm1"}"""))
            server.enqueue(MockResponse().setResponseCode(204))
            assertEquals(SendOutcome.Delivered, channel.send(peer, Delivery.Result(RunDeliveryIds.result("run-1"), peer.threadId, "All done")))

            val result = server.takeRequest()
            assertEquals("POST", result.method)
            assertTrue(result.body.readUtf8().contains("All done"))
            val delete = server.takeRequest()
            assertEquals("DELETE", delete.method)
            assertEquals("/api/v10/channels/dm1/messages/m1", delete.path)
        } finally {
            server.shutdown()
        }
    }

    @Test fun historyFailureAndNewLiveMessageDoNotSkipOfflineMessagesAfterRestart() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val dir = tmp.newFolder()
            val store = DiscordStore(dir, passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput>()
            val api = DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/'))
            fun connect(box: DiscordStore) = DiscordChannel(api, box, images(false), { 1024L }, { "images failed" })
                .also { it.start(ChannelInputSink { input -> received += input }) }
            val channel = connect(store)
            channel.handleIncoming(dm("1000", "seen live"))
            channel.acknowledge("1000")
            received.clear()
            server.enqueue(MockResponse().setResponseCode(503))
            assertTrue(runCatching { channel.catchUp() }.isFailure)
            server.takeRequest()
            channel.handleIncoming(dm("1002", "new live"))
            channel.acknowledge("1002")

            val reopened = DiscordStore(dir, passthroughCipher)
            assertEquals("1000", reopened.catchUpCursor())
            server.enqueue(MockResponse().setBody(historyPage(listOf(1002, 1001))))
            connect(reopened).catchUp()
            assertEquals("1000", server.takeRequest().requestUrl!!.queryParameter("after"))
            assertEquals(listOf("1002", "1001"), received.map { (it as ChannelInput.Text).messageId })
            assertEquals("1002", DiscordStore(dir, passthroughCipher).catchUpCursor())
        } finally {
            server.shutdown()
        }
    }

    @Test fun reconnectCatchesUpOwnerMessagesAfterTheLastOneSeen() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput>()
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { received += it })
            channel.handleIncoming(dm("1000", "seen live"))
            channel.acknowledge("1000")
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
            channel.handleIncoming(guild("1004", owner, "<@bot1> another task"))
            channel.acknowledge("1004")
            received.clear()
            // The API returns newest first; skip the bot's own messages and other users' messages
            server.enqueue(MockResponse().setBody("""[
                {"id":"1003","channel_id":"dm1","author":{"id":"bot1","username":"mika","bot":true},"content":"reply"},
                {"id":"1002","channel_id":"dm1","author":{"id":"owner1","username":"alice"},"content":"second"},
                {"id":"999","channel_id":"dm1","author":{"id":"owner1","username":"alice"},"content":"old"},
                {"id":"1001","channel_id":"dm1","author":{"id":"owner1","username":"alice"},"content":"first"}
            ]"""))

            channel.catchUp()

            assertTrue(server.takeRequest().path!!.startsWith("/api/v10/channels/dm1/messages?after=1000"))
            assertEquals(listOf("1001", "1002"), received.map { (it as ChannelInput.Text).messageId })
        } finally {
            server.shutdown()
        }
    }

    // More than one page accumulated while offline (at most 100 per request): keep paging back until the last message already received, and still take older ones oldest-first
    @Test fun reconnectCatchesUpABacklogLongerThanOnePage() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val received = mutableListOf<ChannelInput>()
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            channel.start(ChannelInputSink { received += it })
            channel.handleIncoming(dm("1000", "seen live"))
            channel.acknowledge("1000")
            received.clear()
            // With after, the API returns the page right after that message (newest to oldest): if the first page is full, keep paging from the newest message on this page; a second page that isn't full means we're done
            server.enqueue(MockResponse().setBody(historyPage((1100 downTo 1001).toList())))
            server.enqueue(MockResponse().setBody(historyPage(listOf(1102, 1101))))

            channel.catchUp()

            assertEquals((1001..1102).map(Int::toString), received.map { (it as ChannelInput.Text).messageId })
            assertEquals("1102", store.catchUpCursor())
            val first = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))
            assertEquals("/api/v10/channels/dm1/messages?after=1000&limit=100", first.path)
            val second = checkNotNull(server.takeRequest(10, TimeUnit.SECONDS))
            assertEquals("/api/v10/channels/dm1/messages?after=1100&limit=100", second.path)
        } finally {
            server.shutdown()
        }
    }

    /** One page of DM history from the API (newest to oldest): [ids] are the owner's message ids in order. */
    private fun historyPage(ids: List<Int>) = ids.joinToString(",", "[", "]") {
        """{"id":"$it","channel_id":"dm1","author":{"id":"owner1","username":"alice"},"content":"task $it"}"""
    }

    @Test fun freshBindingDoesNotReplayHistory() = runTest {
        val h = harness()
        h.channel.catchUp()
        assertTrue(h.received.isEmpty())
    }

    private val stranger = DiscordUser("stranger", "bob")

    private fun guild(id: String, author: DiscordUser, text: String, image: Boolean = false, stickers: Boolean = false) =
        dm(id, text, image = image).copy(channelId = "chan1", guildId = "guild1", author = author,
            stickers = if (stickers) listOf(JsonPrimitive("sticker1")) else emptyList())

    @Test fun guildMessagesAreIgnoredAndNotSavedWhileTogglesAreOff() = runTest {
        val h = harness()
        h.channel.handleIncoming(guild("g1", owner, "<@bot1> check battery"))
        assertTrue(h.received.isEmpty())
        assertFalse(h.store.hasMessage("g1"))

        // Once enabled, group messages without an @ mention are not recorded either
        h.store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        h.channel.handleIncoming(guild("g2", owner, "just chatting"))
        assertTrue(h.received.isEmpty())
        assertFalse(h.store.hasMessage("g2"))
    }

    /** One conversation thread per person in a group: while the owner's task is waiting for an answer, other people's messages are not treated as the answer, and when someone else says "stop" it only stops their own thread. */
    @Test fun guildMentionsAreKeyedPerSenderSoStrangersCannotAnswerOrStopOwnersTask() = runTest {
        val ownerThread = groupPeer(DiscordChannel.ID, "owner1", "chan1").threadId
        val ask = Delivery.Ask("d1", ownerThread, "ask-1", Delivery.Ask.Kind.Input, "Which one?")
        val h = harness(asks = { thread -> ask.takeIf { thread == ownerThread } })
        h.store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))

        h.channel.handleIncoming(guild("g1", stranger, "<@bot1> the second one"))
        h.channel.handleIncoming(guild("g2", stranger, "<@!bot1> /stop"))
        h.channel.handleIncoming(guild("g3", owner, "<@bot1> the first one"))

        val (a, b, c) = h.received.map { it as ChannelInput.Text }
        assertEquals("the second one", a.text)
        assertNull(a.replyToAskId)
        assertEquals("/stop", b.text)
        assertTrue(a.peer.threadId == b.peer.threadId && a.peer.threadId != ownerThread)
        assertEquals(ownerThread, c.peer.threadId)
        assertEquals("ask-1", c.replyToAskId)
        assertTrue(h.received.all { it.peer.group == "chan1" })
    }

    @Test fun ownerOnlyModeIgnoresOthersAndImageOnlyMentionStillCounts() = runTest {
        val h = harness()
        h.store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        h.channel.handleIncoming(guild("g1", stranger, "<@bot1> hi"))
        h.channel.handleIncoming(guild("g2", owner, "<@bot1>"))
        assertTrue(h.received.isEmpty())

        h.channel.handleIncoming(guild("g3", owner, "<@bot1>", image = true))
        assertEquals(1, h.received.size)
        assertTrue((h.received[0] as ChannelInput.Text).text.contains("/workspace/inbox/discord_g3.png"))
    }

    /** In the group, "@Claire + a sticker": the sticker isn't in attachments, so it must not be ignored as a bare @ mention — like Telegram, reply "not supported yet"; a bare @ mention is still ignored. */
    @Test fun aStickerMentionInTheGroupGetsTheUnsupportedNotice() = runTest {
        val h = harness()
        h.store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        h.channel.handleIncoming(guild("g1", owner, "<@bot1>", stickers = true))
        assertTrue(h.received.isEmpty())
        assertEquals("这类消息暂不支持，请发文字或图片。", h.notices.single().text)
        h.channel.handleIncoming(guild("g2", owner, "<@bot1>"))
        assertEquals(1, h.notices.size)
    }

    @Test fun guildStickerItemsInGatewayPayloadAreNotBareMentions() = runTest {
        val h = harness()
        h.store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        val payload = """
            {
                "id":"g1", "channel_id":"chan1", "guild_id":"guild1",
                "author":{"id":"owner1","username":"alice"}, "content":"<@bot1>",
                "sticker_items":[{"id":"s1","name":"wave","format_type":1}]
            }
        """.trimIndent()
        val json = Json { ignoreUnknownKeys = true }
        val message = json.decodeFromString(DiscordMessage.serializer(), payload)
        h.channel.handleIncoming(message)
        assertTrue(h.received.isEmpty())
        assertEquals("这类消息暂不支持，请发文字或图片。", h.notices.single().text)
    }

    @Test fun groupRepliesGoToTheGuildChannel() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, images(false), { 1024L }, { "images failed" },
            )
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))
            val peer = groupPeer(DiscordChannel.ID, "stranger", "chan1")
            server.enqueue(MockResponse().setBody("""{"id":"m1","channel_id":"chan1"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(peer, Delivery.Result(RunDeliveryIds.result("run-1"), peer.threadId, "Hello")))
            assertEquals("/api/v10/channels/chan1/messages", server.takeRequest().path)
        } finally {
            server.shutdown()
        }
    }

    /** In a channel, that round's image result quotes the same @Claire message as the text; in a DM there is no source to quote, so it is not included. */
    @Test fun anotherMentionDoesNotRetargetEarlierTextOrImage() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val store = DiscordStore(tmp.newFolder(), passthroughCipher).apply { saveAccount(sampleAccount()) }
            store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
            val sent = object : DiscordImages {
                override suspend fun saveIncoming(message: DiscordMessage, peer: ChannelPeer, maxBytes: Long): List<SavedDiscordImage> = emptyList()
                override suspend fun verify(peer: ChannelPeer, image: Delivery.Image) = true
                override suspend fun read(peer: ChannelPeer, image: Delivery.Image) = byteArrayOf(1, 2, 3)
            }
            val channel = DiscordChannel(
                DiscordApi(OkHttpClient(), baseUrl = server.url("/api/v10").toString().trimEnd('/')),
                store, sent, { 1024L }, { "images failed" },
            )
            val received = mutableListOf<ChannelInput>()
            channel.start(ChannelInputSink { received += it })
            channel.handleIncoming(guild("g9", owner, "<@bot1> 画只猫"))
            val inGuild = received.single().peer
            channel.handleIncoming(guild("g10", owner, "<@bot1> another task"))
            assertEquals(inGuild.threadId, received.last().peer.threadId)
            server.enqueue(MockResponse().setBody("""{"id":"m1","channel_id":"chan1"}"""))
            assertEquals(SendOutcome.Delivered, channel.send(inGuild, Delivery.Result("result:first", inGuild.threadId, "First result")))
            val reply = server.takeRequest().body.readUtf8()
            assertTrue(reply, reply.contains("\"message_id\":\"g9\""))
            val image = Delivery.Image(RunDeliveryIds.result("run-1"), inGuild.threadId, "/workspace/out/cat.png", "cat.png", 3)
            repeat(2) { server.enqueue(MockResponse().setBody("""{"id":"m2","channel_id":"chan1"}""")) }

            assertEquals(SendOutcome.Delivered, channel.send(inGuild, image))
            val quoted = server.takeRequest().body.readUtf8()
            assertTrue(quoted, quoted.contains("\"message_reference\":{\"message_id\":\"g9\",\"fail_if_not_exists\":false}"))
            assertEquals(SendOutcome.Delivered, channel.send(peer, image.copy(threadId = peer.threadId)))
            assertFalse(server.takeRequest().body.readUtf8().contains("message_reference"))
        } finally {
            server.shutdown()
        }
    }
}
