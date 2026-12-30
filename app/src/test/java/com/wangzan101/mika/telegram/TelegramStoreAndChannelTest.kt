package com.wangzan101.mika.telegram

import com.wangzan101.mika.core.cap.telegram.TelegramAccount
import com.wangzan101.mika.core.cap.telegram.TelegramApi
import com.wangzan101.mika.core.run.ChannelInput
import com.wangzan101.mika.core.run.ChannelInputSink
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.RunDeliveryIds
import com.wangzan101.mika.core.run.SendOutcome
import com.wangzan101.mika.channel.ChannelGroupPolicy
import com.wangzan101.mika.settings.KeyCipher
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TelegramStoreAndChannelTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @get:Rule
    val texts = com.wangzan101.mika.i18n.ChineseTexts()

    private lateinit var server: MockWebServer
    private lateinit var store: TelegramStore
    private lateinit var channel: TelegramChannel

    private val passThroughCipher = object : KeyCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain
        override fun decrypt(cipher: ByteArray): ByteArray = cipher
    }

    private val testAccount = TelegramAccount(
        botToken = "123456:ABCdefGHIjklMNOpqrsTUVwxyz",
        botId = 123456L,
        botUsername = "mika_test_bot",
        botName = "Claire",
        ownerUserId = 777L,
        ownerChatId = 777L,
        ownerUsername = "owner",
        ownerDisplayName = "Owner",
    )

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        store = TelegramStore(tmp.newFolder("tg"), passThroughCipher)
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        channel = TelegramChannel(store, api, log = {})
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `only the bound owner in the private thread can unlock`() {
        assertFalse(store.canUnlock(ChannelPeer(TelegramChannel.ID, "1", "t")))
        store.saveAccount(testAccount)
        assertFalse(store.canUnlock(ChannelPeer(TelegramChannel.ID, testAccount.ownerUserId.toString(), "t")))
        store.setEnabled(true)
        val peer = store.messagePeer(testAccount)!!
        assertTrue(store.canUnlock(peer))
        assertFalse(store.canUnlock(null))
        assertFalse(store.canUnlock(peer.copy(peerId = "999")))
        assertFalse(store.canUnlock(peer.copy(threadId = "other-thread")))
        assertFalse(store.canUnlock(peer.copy(channelId = "wechat")))
        // Messages in groups cannot unlock, not even those sent by the owner
        assertFalse(store.canUnlock(peer.copy(group = "-100")))

        // Turning off receiving immediately stops unlocking
        store.setEnabled(false)
        assertFalse(store.canUnlock(peer))

        // After the owner changes, the old thread can no longer unlock
        store.setEnabled(true)
        assertTrue(store.canUnlock(peer))
        store.saveAccount(testAccount.copy(ownerUserId = 888L, ownerChatId = 888L))
        assertFalse(store.canUnlock(peer))

        store.clear()
        assertFalse(store.canUnlock(peer))
    }

    @Test
    fun `leftover per-channel grant file is removed on open`() {
        val dir = tmp.newFolder("tg-legacy")
        val grantFile = java.io.File(dir, "unlock.json").apply { writeText("""{"allowed":true}""") }
        TelegramStore(dir, passThroughCipher)
        assertFalse(grantFile.exists())
    }

    @Test
    fun `channel accepts private owner messages and ignores strangers and groups`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)

        val received = mutableListOf<ChannelInput.Text>()
        val reg = channel.start(object : ChannelInputSink {
            override suspend fun receive(input: ChannelInput) {
                if (input is ChannelInput.Text) received += input
            }
        })

        server.enqueue(
            MockResponse().setBody(
                """{
                    "ok": true,
                    "result": [
                        {"update_id": 10, "message": {"message_id": 1, "from": {"id": 999, "is_bot": false}, "chat": {"id": 999, "type": "private"}, "text": "stranger"}},
                        {"update_id": 11, "message": {"message_id": 2, "from": {"id": 777, "is_bot": false}, "chat": {"id": -100, "type": "group"}, "text": "group msg"}},
                        {"update_id": 12, "message": {"message_id": 3, "from": {"id": 777, "is_bot": false}, "chat": {"id": 777, "type": "private"}, "text": "/start PAIR123"}},
                        {"update_id": 13, "message": {"message_id": 4, "from": {"id": 777, "is_bot": false}, "chat": {"id": 777, "type": "private"}, "text": "check my schedule"}}
                    ]
                }""",
            ),
        )

        channel.pollOnce()
        assertEquals(1, received.size)
        assertEquals("check my schedule", received[0].text)
        assertEquals(14L, store.offset())

        server.enqueue(MockResponse().setBody("""{"ok":true,"result":{"message_id":5,"chat":{"id":777,"type":"private"}}}"""))
        val outcome = channel.send(received[0].peer, Delivery.Result("r1", received[0].peer.threadId, "All clear"))
        assertEquals(SendOutcome.Delivered, outcome)
        reg.close()
    }

    @Test
    fun `owner's voice and file get one unsupported notice while strangers stay ignored`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val received = mutableListOf<ChannelInput>()
        val notices = mutableListOf<Delivery.Notice>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, reportImageFailure = { _, n -> notices += n })
        val reg = channel.start(ChannelInputSink { received += it })
        server.enqueue(
            MockResponse().setBody(
                """{
                    "ok": true,
                    "result": [
                        {"update_id": 20, "message": {"message_id": 1, "from": {"id": 999, "is_bot": false}, "chat": {"id": 999, "type": "private"}, "voice": {"file_id": "v0"}}},
                        {"update_id": 21, "message": {"message_id": 2, "from": {"id": 777, "is_bot": false}, "chat": {"id": 777, "type": "private"}, "voice": {"file_id": "v1"}}},
                        {"update_id": 22, "message": {"message_id": 3, "from": {"id": 777, "is_bot": false}, "chat": {"id": 777, "type": "private"}, "caption": "summarize", "document": {"file_id": "d1", "mime_type": "application/pdf"}}}
                    ]
                }""",
            ),
        )
        channel.pollOnce()
        assertTrue(received.isEmpty())
        assertEquals(listOf("这类消息暂不支持，请发文字或图片。", "这类消息暂不支持，请发文字或图片。"), notices.map { it.text })
        assertTrue(store.pending().isEmpty())
        reg.close()
    }

    @Test
    fun `result and ask go out as new messages and delete their own run's placeholder`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val peer = store.messagePeer(testAccount)!!
        fun sent(id: Int) = MockResponse().setBody("""{"ok":true,"result":{"message_id":$id,"chat":{"id":777,"type":"private"}}}""")

        // Two tasks registered one after another in the same chat, each with its own placeholder
        server.enqueue(sent(101)); server.enqueue(sent(102))
        channel.send(peer, Delivery.Notice(RunDeliveryIds.accepted("run-1"), peer.threadId, "Claire is thinking…"))
        channel.send(peer, Delivery.Notice(RunDeliveryIds.accepted("run-2"), peer.threadId, "Claire is thinking…"))
        server.takeRequest(); server.takeRequest()

        // Result of the first task: send a new message, then delete the first task's own placeholder (101), not the later-registered 102
        server.enqueue(sent(103)); server.enqueue(MockResponse().setBody("""{"ok":true,"result":true}"""))
        assertEquals(SendOutcome.Delivered, channel.send(peer, Delivery.Result(RunDeliveryIds.result("run-1"), peer.threadId, "Done!")))
        val result = server.takeRequest()
        assertTrue(result.path!!.endsWith("/sendMessage"))
        assertTrue(result.body.readUtf8().contains("Done!"))
        val delete = server.takeRequest()
        assertTrue(delete.path!!.endsWith("/deleteMessage"))
        assertTrue(delete.body.readUtf8().contains("\"message_id\":101"))

        // The second task's question is likewise sent as a new message and deletes 102; a failed delete still counts as delivered
        server.enqueue(sent(104))
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"ok":false,"error_code":400,"description":"message can't be deleted"}"""))
        assertEquals(SendOutcome.Delivered, channel.send(peer,
            Delivery.Ask(RunDeliveryIds.ask("run-2", "a1"), peer.threadId, "ask-1", Delivery.Ask.Kind.Input, "Which one?")))
        assertTrue(server.takeRequest().path!!.endsWith("/sendMessage"))
        val askDelete = server.takeRequest()
        assertTrue(askDelete.path!!.endsWith("/deleteMessage"))
        assertTrue(askDelete.body.readUtf8().contains("\"message_id\":102"))

        // Placeholder already consumed: later results for the same task only send new messages, no longer delete
        server.enqueue(sent(105))
        channel.send(peer, Delivery.Result(RunDeliveryIds.result("run-2"), peer.threadId, "Final"))
        assertTrue(server.takeRequest().path!!.endsWith("/sendMessage"))
        assertEquals(7, server.requestCount)
    }

    /** Hands the images of one album to the task as one line per attachment, without actually downloading or touching the workspace. */
    private class RecordingImageFiles : TelegramImageFiles {
        val batches = mutableListOf<List<TelegramImageSource>>()

        override suspend fun receive(
            botToken: String,
            peer: ChannelPeer,
            images: List<TelegramImageSource>,
            accept: (List<SavedTelegramImage>) -> Boolean,
        ): Boolean {
            batches += images
            return accept(images.mapIndexed { index, _ ->
                SavedTelegramImage("/workspace/inbox/telegram-${index + 1}.jpg", 1024, "sha$index")
            })
        }

        override suspend fun read(image: Delivery.Image): ByteArray = ByteArray(0)
    }

    private fun albumUpdate(updateId: Long, messageId: Long, fileId: String, caption: String? = null): String {
        val captionPart = if (caption == null) "" else ",\"caption\":\"$caption\""
        return """{"update_id":$updateId,"message":{"message_id":$messageId,"from":{"id":777,"is_bot":false},"chat":{"id":777,"type":"private"}$captionPart,"media_group_id":"13657445564091206","photo":[{"file_id":"$fileId","width":100,"height":100}]}}"""
    }

    /** A video in the album (same media_group_id as [albumUpdate]); [caption] may be attached to it when it carries the caption for the whole group. */
    private fun videoUpdate(updateId: Long, messageId: Long, caption: String? = null): String {
        val captionPart = if (caption == null) "" else ",\"caption\":\"$caption\""
        return """{"update_id":$updateId,"message":{"message_id":$messageId,"from":{"id":777,"is_bot":false},"chat":{"id":777,"type":"private"}$captionPart,"media_group_id":"13657445564091206","video":{"file_id":"v1","width":640,"height":480,"duration":5}}}"""
    }

    private fun updatesBody(vararg updates: String): String =
        "{\"ok\":true,\"result\":[${updates.joinToString(",")}]}"

    @Test
    fun `an album sent at once becomes one task with every image`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val images = RecordingImageFiles()
        val received = mutableListOf<ChannelInput.Text>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, imageFiles = images)
        val reg = channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })

        val album = updatesBody(
            albumUpdate(90, 1, "p1", caption = "compare these three"),
            albumUpdate(91, 2, "p2"),
            albumUpdate(92, 3, "p3"),
        )
        server.enqueue(MockResponse().setBody(album))
        // After the last photo in the album, it checks once more for any remaining ones
        server.enqueue(MockResponse().setBody(album))

        channel.pollOnce()

        // Three images count as one request: one message with three attachment lines, not three tasks
        assertEquals(1, received.size)
        assertEquals(1, images.batches.size)
        assertEquals(listOf("p1", "p2", "p3"), images.batches.single().map { (it as DownloadTelegramImage).fileId })
        val text = received[0].text
        assertTrue(text, text.startsWith("compare these three"))
        assertTrue(text, text.contains("/workspace/inbox/telegram-1.jpg"))
        assertTrue(text, text.contains("/workspace/inbox/telegram-3.jpg"))
        assertEquals(1, store.pending().size)
        assertEquals(93L, store.offset())
        reg.close()
    }

    @Test
    fun `an album split across two polls still becomes one task`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val images = RecordingImageFiles()
        val received = mutableListOf<ChannelInput.Text>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, imageFiles = images)
        val reg = channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })

        // First round only gets the album's first photo; the remaining two arrive in the next update (resent together with the first)
        val first = albumUpdate(90, 1, "p1", caption = "compare these three")
        val all = updatesBody(first, albumUpdate(91, 2, "p2"), albumUpdate(92, 3, "p3"))
        server.enqueue(MockResponse().setBody(updatesBody(first)))
        server.enqueue(MockResponse().setBody(all))
        // After collecting them all, confirm once more that there is nothing new
        server.enqueue(MockResponse().setBody(all))

        channel.pollOnce()

        assertEquals(1, received.size)
        assertEquals(1, images.batches.size)
        assertEquals(3, images.batches.single().size)
        assertTrue(received[0].text.startsWith("compare these three"))
        assertEquals(93L, store.offset())
        // The remaining two are also recorded as processed along with the first, so a resent update won't start a separate task for each
        assertTrue(store.hasMessage("tg-777-2"))
        assertTrue(store.hasMessage("tg-777-3"))
        reg.close()
    }

    @Test
    fun `unrelated updates do not split a Telegram album`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val images = RecordingImageFiles()
        val received = mutableListOf<ChannelInput.Text>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, imageFiles = images)
        val reg = channel.start(ChannelInputSink {
            if (it is ChannelInput.Text) {
                received += it
                channel.acknowledge(it.messageId)
            }
        })
        val first = albumUpdate(90, 1, "p1", caption = "compare these")
        val unrelated = """{"update_id":91,"message":{"message_id":3,"from":{"id":789,"is_bot":false},"chat":{"id":789,"type":"private"},"text":"other chat"}}"""
        val second = albumUpdate(92, 2, "p2")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = kotlinx.serialization.json.Json.parseToJsonElement(request.body.readUtf8())
                val offset = (body as kotlinx.serialization.json.JsonObject)["offset"]?.toString()?.toLongOrNull() ?: 0L
                val available = if (server.requestCount == 1) listOf(90L to first, 91L to unrelated)
                    else listOf(90L to first, 91L to unrelated, 92L to second)
                return MockResponse().setBody(updatesBody(*available.filter { it.first >= offset }.map { it.second }.toTypedArray()))
            }
        }

        channel.pollOnce()

        assertEquals(93L, store.offset())
        assertEquals(listOf(listOf("p1", "p2")), images.batches.map { batch -> batch.map { (it as DownloadTelegramImage).fileId } })
        assertEquals(1, received.size)
        reg.close()
    }

    @Test
    fun `album on consecutive full and partial pages survives reopening the store`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val images = RecordingImageFiles()
        val received = mutableListOf<ChannelInput.Text>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val sink = ChannelInputSink { if (it is ChannelInput.Text) received += it }
        val firstChannel = TelegramChannel(store, api, log = {}, imageFiles = images)
        val firstReg = firstChannel.start(sink)
        val firstPage = listOf(albumUpdate(1, 1, "p1", caption = "both photos")) +
            (2..100).map { """{"update_id":$it}""" }
        server.enqueue(MockResponse().setBody(updatesBody(*firstPage.toTypedArray())))

        firstChannel.pollOnce()
        assertEquals(101L, store.offset())
        assertTrue(received.isEmpty())
        firstReg.close()

        val reopened = TelegramStore(tmp.root.resolve("tg"), passThroughCipher)
        val nextChannel = TelegramChannel(reopened, api, log = {}, imageFiles = images)
        val reg = nextChannel.start(sink)
        val nextPage = updatesBody(albumUpdate(101, 2, "p2"))
        repeat(2) { server.enqueue(MockResponse().setBody(nextPage)) }
        nextChannel.pollOnce()

        assertEquals(1, received.size)
        assertTrue(received.single().text.startsWith("both photos"))
        assertEquals(listOf("p1", "p2"), images.batches.single().map { (it as DownloadTelegramImage).fileId })
        assertEquals(102L, reopened.offset())
        reg.close()
    }

    /** An album with a video mixed in: the photos and caption still form one task as usual, and the video entry only replies "not supported yet" without marking the whole photo group as unsupported. */
    @Test
    fun `a video among the album photos does not sink the photos`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val images = RecordingImageFiles()
        val received = mutableListOf<ChannelInput>()
        val notices = mutableListOf<Delivery.Notice>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, imageFiles = images, reportImageFailure = { _, n -> notices += n })
        val reg = channel.start(ChannelInputSink { received += it })

        // The album caption is attached to the first item in the group, and in a mixed album that first item may be the video
        val album = updatesBody(
            videoUpdate(90, 1, caption = "compare these two"),
            albumUpdate(91, 2, "p1"),
            albumUpdate(92, 3, "p2"),
        )
        server.enqueue(MockResponse().setBody(album))
        server.enqueue(MockResponse().setBody(album))

        channel.pollOnce()

        assertEquals(listOf("这类消息暂不支持，请发文字或图片。"), notices.map { it.text })
        val texts = received.filterIsInstance<ChannelInput.Text>()
        assertEquals(1, texts.size)
        assertTrue(texts[0].text, texts[0].text.startsWith("compare these two"))
        assertEquals(listOf("p1", "p2"), images.batches.single().map { (it as DownloadTelegramImage).fileId })
        assertEquals(93L, store.offset())
        // the video entry is recorded as processed; only the task entry remains pending
        assertTrue(store.hasMessage("tg-777-1"))
        assertEquals(1, store.pending().size)
        reg.close()
    }

    /**
     * Replying to a voice message, file, or video and then writing a sentence: Claire can't accept the replied-to attachment, so it replies with a hint just like when this message carries an attachment itself,
     * instead of dropping the attachment and starting a task from that sentence (the same shape as the WeChat fix in #1535); replying without writing anything also gives a hint. Replying to a text message still starts a task with the quote.
     */
    @Test
    fun `replying to a voice, file or video message gets an unsupported notice instead of a task without the attachment`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val received = mutableListOf<ChannelInput>()
        val notices = mutableListOf<Delivery.Notice>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, reportImageFailure = { _, n -> notices += n })
        val reg = channel.start(ChannelInputSink { received += it })
        fun replied(updateId: Int, messageId: Int, text: String?, repliedId: Int, repliedFields: String) =
            """{"update_id":$updateId,"message":{"message_id":$messageId,"from":{"id":777,"is_bot":false},"chat":{"id":777,"type":"private"}${if (text == null) "" else ",\"text\":\"$text\""},"reply_to_message":{"message_id":$repliedId,"from":{"id":777,"is_bot":false},"chat":{"id":777,"type":"private"}$repliedFields}}}"""
        server.enqueue(MockResponse().setBody(updatesBody(
            replied(30, 6, "summarize", 5, ",\"voice\":{\"file_id\":\"v5\"}"),
            replied(31, 8, "summarize", 7, ",\"caption\":\"the report\",\"document\":{\"file_id\":\"d7\",\"mime_type\":\"application/pdf\"}"),
            replied(32, 10, null, 9, ",\"video\":{\"file_id\":\"v9\"}"),
            replied(33, 12, "and this?", 11, ",\"text\":\"hello\""),
        )))

        channel.pollOnce()

        val texts = received.filterIsInstance<ChannelInput.Text>()
        assertEquals(1, texts.size)
        assertEquals("and this?\n\n[Quoted: hello]", texts[0].text)
        assertEquals(List(3) { "这类消息暂不支持，请发文字或图片。" }, notices.map { it.text })
        assertEquals(34L, store.offset())
        // The three notices are confirmed as soon as they are sent; the only pending item left is the task started by the reply text message
        assertEquals(listOf("tg-777-12"), store.pending().map { it.messageId })
        reg.close()
    }

    /** This message carries its own photo and also replies to a voice message: the photo itself is the content, so the task starts as usual (attachments in the quote don't come through, same as before this change). */
    @Test
    fun `a photo sent while replying to a voice message still starts the task`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val images = RecordingImageFiles()
        val received = mutableListOf<ChannelInput>()
        val notices = mutableListOf<Delivery.Notice>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, imageFiles = images, reportImageFailure = { _, n -> notices += n })
        val reg = channel.start(ChannelInputSink { received += it })
        server.enqueue(MockResponse().setBody(updatesBody(
            """{"update_id":40,"message":{"message_id":14,"from":{"id":777,"is_bot":false},"chat":{"id":777,"type":"private"},"caption":"look at this","photo":[{"file_id":"p14","width":100,"height":100}],"reply_to_message":{"message_id":13,"from":{"id":777,"is_bot":false},"chat":{"id":777,"type":"private"},"voice":{"file_id":"v13"}}}}""",
        )))

        channel.pollOnce()

        val texts = received.filterIsInstance<ChannelInput.Text>()
        assertEquals(1, texts.size)
        assertTrue(texts[0].text, texts[0].text.startsWith("look at this"))
        assertTrue(notices.isEmpty())
        assertEquals(41L, store.offset())
        reg.close()
    }

    private fun groupUpdates(first: Int) = MockResponse().setBody(
        """{
            "ok": true,
            "result": [
                {"update_id": $first, "message": {"message_id": 1, "from": {"id": 777, "is_bot": false}, "chat": {"id": -100, "type": "supergroup"}, "text": "@Mika_Test_Bot check battery"}},
                {"update_id": ${first + 1}, "message": {"message_id": 2, "from": {"id": 999, "is_bot": false}, "chat": {"id": -100, "type": "supergroup"}, "text": "@mika_test_bot hi"}},
                {"update_id": ${first + 2}, "message": {"message_id": 3, "from": {"id": 999, "is_bot": false}, "chat": {"id": -100, "type": "supergroup"}, "text": "random chat"}},
                {"update_id": ${first + 3}, "message": {"message_id": 4, "from": {"id": 999, "is_bot": false}, "chat": {"id": -100, "type": "supergroup"}, "text": "and this?", "reply_to_message": {"message_id": 9, "from": {"id": 123456, "is_bot": true}, "chat": {"id": -100, "type": "supergroup"}, "text": "earlier answer"}}}
            ]
        }""",
    )

    @Test
    fun `groups stay ignored and unsaved until the toggle is on`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val received = mutableListOf<ChannelInput>()
        val reg = channel.start(ChannelInputSink { received += it })
        server.enqueue(groupUpdates(30))
        channel.pollOnce()
        assertTrue(received.isEmpty())
        assertTrue(store.pending().isEmpty())
        reg.close()
    }

    @Test
    fun `group mentions reply in the group and each sender gets their own conversation`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))
        val received = mutableListOf<ChannelInput.Text>()
        val reg = channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
        server.enqueue(groupUpdates(40))
        channel.pollOnce()

        // The one without @ is not received; those with @ and replies to the bot are accepted, with the @ mention stripped
        assertEquals(listOf("check battery", "hi"), received.take(2).map { it.text })
        assertTrue(received[2].text, received[2].text.startsWith("and this?"))
        assertTrue(received.all { it.peer.group == "-100" })
        val owner = received[0].peer
        val stranger = received[1].peer
        assertEquals("777", owner.peerId)
        assertEquals("999", stranger.peerId)
        assertTrue(owner.threadId != stranger.threadId)
        assertEquals(stranger.threadId, received[2].peer.threadId)

        // Replies go back to the group, not to the owner's private chat
        server.enqueue(MockResponse().setBody("""{"ok":true,"result":{"message_id":50,"chat":{"id":-100,"type":"supergroup"}}}"""))
        assertEquals(SendOutcome.Delivered, channel.send(stranger, Delivery.Result("r1", stranger.threadId, "Hello")))
        val sent = generateSequence { server.takeRequest() }.first { it.path!!.endsWith("/sendMessage") }
        assertTrue(sent.body.readUtf8().contains("\"chat_id\":-100"))
        reg.close()
    }

    @Test
    fun `owner-only group mode ignores everyone else`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        val received = mutableListOf<ChannelInput.Text>()
        val reg = channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
        server.enqueue(groupUpdates(50))
        channel.pollOnce()
        assertEquals(listOf("777"), received.map { it.peer.peerId })
        reg.close()
    }

    /** After group messages are recorded in the inbox but before the task side confirms them, the process is killed, and then the owner turns off the group chat switch: these messages are no longer accepted, but they must not stall every poll either. */
    @Test
    fun `pending group messages that are no longer accepted are dropped instead of stalling every poll`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))
        // Accepted by the inbox but not yet confirmed by the task side: three entries remain in the inbox
        val first = channel.start(ChannelInputSink { })
        server.enqueue(groupUpdates(60))
        channel.pollOnce()
        assertEquals(3, store.pending().size)
        first.close()

        // Then the owner turns off the group chat switch and restarts listening; the owner's private message arrives after that
        store.groups.set(ChannelGroupPolicy())
        val received = mutableListOf<ChannelInput>()
        val second = channel.start(ChannelInputSink { received += it })
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"result":[{"update_id":70,"message":{"message_id":7,"from":{"id":777,"is_bot":false},"chat":{"id":777,"type":"private"},"text":"check my schedule"}}]}""",
            ),
        )
        val updates = channel.pollOnce()
        assertEquals(1, updates?.size)
        assertEquals(listOf("check my schedule"), received.map { (it as ChannelInput.Text).text })
        // Only the just-received DM remains in the inbox; the three group messages are gone
        assertEquals(listOf("check my schedule"), store.pending().map { it.text })
        second.close()
    }

    @Test
    fun `turning off anyone keeps the owner's pending group messages and drops the others`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))
        val first = channel.start(ChannelInputSink { })
        server.enqueue(groupUpdates(80))
        channel.pollOnce()
        assertEquals(listOf("777", "999", "999"), store.pending().map { it.peer.peerId })
        first.close()

        store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        val received = mutableListOf<ChannelInput.Text>()
        val second = channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
        server.enqueue(MockResponse().setBody("""{"ok":true,"result":[]}"""))
        channel.pollOnce()
        // The owner's message is handed to the task as usual (not confirmed yet); the other two are confirmed and discarded
        assertEquals(listOf("777"), received.map { it.peer.peerId })
        assertEquals(listOf("777"), store.pending().map { it.peer.peerId })
        second.close()
    }

    @Test
    fun `a bare group mention with nothing attached is ignored without an unsupported notice`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        store.groups.set(ChannelGroupPolicy(allowGroupMentions = true))
        val received = mutableListOf<ChannelInput.Text>()
        val notices = mutableListOf<Delivery.Notice>()
        val api = TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/'))
        val channel = TelegramChannel(store, api, log = {}, reportImageFailure = { _, n -> notices += n })
        val reg = channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
        server.enqueue(
            MockResponse().setBody(
                """{
                    "ok": true,
                    "result": [
                        {"update_id": 60, "message": {"message_id": 1, "from": {"id": 777, "is_bot": false}, "chat": {"id": -100, "type": "supergroup"}, "text": "@mika_test_bot"}},
                        {"update_id": 61, "message": {"message_id": 2, "from": {"id": 777, "is_bot": false}, "chat": {"id": -100, "type": "supergroup"}, "text": "@mika_test_bot", "reply_to_message": {"message_id": 9, "from": {"id": 999, "is_bot": false}, "chat": {"id": -100, "type": "supergroup"}, "text": "look at this"}}}
                    ]
                }""",
            ),
        )
        channel.pollOnce()
        // Only an @ with nothing attached: no "not supported" reply and nothing saved to disk; an @ that also quotes someone else's message still receives the quoted content as usual
        assertTrue(notices.map { it.text }.toString(), notices.isEmpty())
        assertEquals(listOf("look at this"), received.map { it.text })
        assertEquals(62L, store.offset())
        reg.close()
    }

    @Test
    fun `pollOnce passes explicit timeoutSeconds for instant initial probe`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        val reg = channel.start(ChannelInputSink { })

        server.enqueue(MockResponse().setBody("""{"ok":true,"result":[]}"""))
        server.enqueue(MockResponse().setBody("""{"ok":true,"result":[]}"""))

        assertEquals(emptyList<Any>(), channel.pollOnce(timeoutSeconds = 0))
        assertEquals(emptyList<Any>(), channel.pollOnce())

        val probeBody = server.takeRequest().body.readUtf8()
        val longPollBody = server.takeRequest().body.readUtf8()
        assertTrue(probeBody, probeBody.contains("\"timeout\":0"))
        assertTrue(longPollBody, longPollBody.contains("\"timeout\":30"))
        reg.close()
    }

    /** In a forum supergroup, @Claire: typing status and results both go back to the topic the message was sent in, not to "General"; recorded in the ledger, so it's remembered after a restart. */
    @Test
    fun `replies in a forum topic go back to that topic`() = runBlocking {
        store.saveAccount(testAccount)
        store.setEnabled(true)
        store.groups.set(ChannelGroupPolicy(allowGroupMentions = true, allowAnyone = true))
        val received = mutableListOf<ChannelInput.Text>()
        val reg = channel.start(ChannelInputSink { if (it is ChannelInput.Text) received += it })
        fun update(id: Int, chat: Long, extra: String, text: String) =
            """{"update_id":$id,"message":{"message_id":$id,"from":{"id":999,"is_bot":false},"chat":{"id":$chat,"type":"supergroup"}$extra,"text":"$text"}}"""
        fun sent(id: Int) = MockResponse().setBody("""{"ok":true,"result":{"message_id":$id,"chat":{"id":-100,"type":"supergroup"}}}""")

        server.enqueue(MockResponse().setBody(updatesBody(update(60, -100, ",\"message_thread_id\":77,\"is_topic_message\":true", "@mika_test_bot hi"))))
        channel.pollOnce()
        // First take the long-poll request that pollOnce itself sent; what's taken afterwards is the send request
        assertTrue(server.takeRequest().path!!.endsWith("/getUpdates"))
        val peer = received.single().peer
        // Progress = typing status + text, and the result is sent as a separate message: all three requests must carry the topic id
        repeat(3) { server.enqueue(sent(70 + it)) }
        assertEquals(SendOutcome.Delivered, channel.send(peer, Delivery.Progress("p1", peer.threadId, "Thinking")))
        assertEquals(SendOutcome.Delivered, channel.send(peer, Delivery.Result("r1", peer.threadId, "Hello")))
        val bodies = List(3) { server.takeRequest().body.readUtf8() }
        assertTrue(bodies.toString(), bodies.all { it.contains("\"message_thread_id\":77") })

        // Deliveries without an explicit reply position can still recover the most recent topic from the ledger
        assertEquals(77L, TelegramStore(tmp.root.resolve("tg"), passThroughCipher).lastTopic(peer))

        // Reply threads in a regular supergroup (no topics): they also carry a message thread id, but it is not a topic, so replies don't include it
        server.enqueue(MockResponse().setBody(updatesBody(update(61, -200, ",\"message_thread_id\":55", "@mika_test_bot again"))))
        channel.pollOnce()
        assertTrue(server.takeRequest().path!!.endsWith("/getUpdates"))
        val plain = received.last().peer
        assertEquals("-200", plain.group)
        server.enqueue(sent(80))
        assertEquals(SendOutcome.Delivered, channel.send(plain, Delivery.Result("r2", plain.threadId, "Hi")))
        val body = server.takeRequest().body.readUtf8()
        assertTrue(body, body.contains("\"chat_id\":-200"))
        assertFalse(body, body.contains("message_thread_id"))

        // The same person speaks again in the same group in a regular thread and another topic; redelivery of the earlier task still replies to its original place.
        server.enqueue(MockResponse().setBody(updatesBody(
            update(62, -100, "", "@mika_test_bot general"),
            update(63, -100, ",\"message_thread_id\":88,\"is_topic_message\":true", "@mika_test_bot next"),
        )))
        channel.pollOnce()
        server.takeRequest()
        val pending = TelegramStore(tmp.root.resolve("tg"), passThroughCipher).pending()
        val original = pending.single { it.messageId == "tg--100-60" }.peer
        val general = pending.single { it.messageId == "tg--100-62" }.peer
        suspend fun reply(target: ChannelPeer, id: Int): String {
            server.enqueue(sent(id))
            assertEquals(SendOutcome.Delivered, channel.send(target, Delivery.Result("r$id", target.threadId, "answer")))
            return server.takeRequest().body.readUtf8()
        }
        assertTrue(reply(original, 81).contains("\"message_thread_id\":77"))
        assertFalse(reply(general, 82).contains("message_thread_id"))
        assertTrue(reply(original.withoutReplyReference(), 83).contains("\"message_thread_id\":88"))
        reg.close()
    }
}
