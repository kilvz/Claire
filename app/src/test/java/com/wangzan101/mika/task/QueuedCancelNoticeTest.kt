package com.wangzan101.mika.task

import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.cap.telegram.TelegramAccount
import com.wangzan101.mika.core.cap.telegram.TelegramApi
import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.Delivery
import com.wangzan101.mika.core.run.DeliveryState
import com.wangzan101.mika.core.run.Outbox
import com.wangzan101.mika.core.run.RunDeliveryIds
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.telegram.TelegramChannel
import com.wangzan101.mika.telegram.TelegramStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.TimeUnit

/** The one owed to the channel for a channel task cancelled while queued ([queuedCancelDelivery]). */
class QueuedCancelNoticeTest {
    @get:Rule val texts = ChineseTexts()
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var channel: TelegramChannel
    private lateinit var peer: ChannelPeer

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
        val store = TelegramStore(tmp.newFolder("tg"), object : KeyCipher {
            override fun encrypt(plain: ByteArray): ByteArray = plain
            override fun decrypt(cipher: ByteArray): ByteArray = cipher
        })
        store.saveAccount(testAccount)
        store.setEnabled(true)
        peer = store.messagePeer(testAccount)!!
        channel = TelegramChannel(store, TelegramApi(OkHttpClient(), baseUrl = server.url("/").toString().trimEnd('/')), log = {})
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    /** Takes the next request; if the awaited one never arrives, it fails after a while instead of hanging forever. */
    private fun request(what: String): RecordedRequest =
        checkNotNull(server.takeRequest(10, TimeUnit.SECONDS)) { "no $what request reached Telegram" }

    private fun RecordedRequest.messageId() = Json.parseToJsonElement(body.readUtf8()).jsonObject["message_id"]!!.jsonPrimitive.long

    @Test
    fun `a task cancelled while queued owes the channel a stopped result carrying its run key`() {
        val owed = queuedCancelDelivery(ChannelPeer("telegram", "owner", "c1"), "run-7", "c1")

        // Same wording as when stopped after starting; the id carries the task id, so it resolves to the same task as the registered confirmation
        assertEquals(TaskService.resultDelivery("result:run-7", "c1", TaskState.Cancelled, null), owed)
        assertEquals("任务已停止", owed.title)
        assertEquals("你停止了这个任务", owed.text)
        assertEquals(RunDeliveryIds.runKey(Delivery.Notice(RunDeliveryIds.accepted("run-7"), "c1", "")), RunDeliveryIds.runKey(owed))
    }

    @Test
    fun `the stopped result deletes that task's own placeholder and leaves the earlier task's alone`() = runBlocking {
        fun sent(id: Int) = MockResponse().setBody("""{"ok":true,"result":{"message_id":$id,"chat":{"id":777,"type":"private"}}}""")
        fun deleted() = MockResponse().setBody("""{"ok":true,"result":true}""")
        val outbox = Outbox()
        val thinking = "Claire 正在思考…"

        // Two tasks registered one after another in the same conversation (the queued one also gets an acceptance notice), each with its own placeholder
        server.enqueue(sent(101)); server.enqueue(sent(102))
        outbox.deliver(channel, peer, Delivery.Notice(RunDeliveryIds.accepted("run-1"), peer.threadId, thinking))
        outbox.deliver(channel, peer, Delivery.Notice(RunDeliveryIds.accepted("run-2"), peer.threadId, thinking))
        request("first accepted"); request("second accepted")

        // The later-queued task is cancelled before it starts: send a new "Stopped" notice, then delete its own placeholder (102), not the earlier-registered 101
        server.enqueue(sent(103)); server.enqueue(deleted())
        assertEquals(DeliveryState.Delivered, outbox.deliver(channel, peer, queuedCancelDelivery(peer, "run-2", peer.threadId)).state)
        val result = request("stopped result")
        assertTrue(result.path!!, result.path!!.endsWith("/sendMessage"))
        assertEquals("你停止了这个任务", Json.parseToJsonElement(result.body.readUtf8()).jsonObject["text"]!!.jsonPrimitive.content)
        val delete = request("placeholder delete")
        assertTrue(delete.path!!, delete.path!!.endsWith("/deleteMessage"))
        assertEquals(102L, delete.messageId())

        // The first task's placeholder is still there: it is deleted only when its result arrives
        server.enqueue(sent(104)); server.enqueue(deleted())
        outbox.deliver(channel, peer, Delivery.Result(RunDeliveryIds.result("run-1"), peer.threadId, "办好了"))
        request("first task's result")
        assertEquals(101L, request("first task's placeholder delete").messageId())
    }
}
