package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.cap.sandbox.ImportResult
import com.wangzan101.mika.chat.BranchCopyResult
import com.wangzan101.mika.chat.BranchWorkspace
import com.wangzan101.mika.chat.ConversationDeleter
import com.wangzan101.mika.chat.ConversationSettings
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.RetryAttachmentResult
import com.wangzan101.mika.chat.RetryAttachmentStatus
import com.wangzan101.mika.chat.SharedDraft
import com.wangzan101.mika.chat.SharedDraftStore
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.FailKind
import com.wangzan101.mika.core.agent.FailureCode
import com.wangzan101.mika.core.agent.FailureTexts
import com.wangzan101.mika.core.agent.GateReason
import com.wangzan101.mika.core.agent.GeneratedAudio
import com.wangzan101.mika.core.agent.QuoteMessage
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.DeskLedger
import com.wangzan101.mika.core.frontdesk.DeskReport
import com.wangzan101.mika.core.frontdesk.DeskSink
import com.wangzan101.mika.core.frontdesk.DeskSurface
import com.wangzan101.mika.core.frontdesk.DeskTaskPhase
import com.wangzan101.mika.core.frontdesk.DeskTaskPort
import com.wangzan101.mika.core.frontdesk.DeskToolExecutor
import com.wangzan101.mika.core.frontdesk.DeskToolSet
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.frontdesk.DispatchOutcome
import com.wangzan101.mika.core.frontdesk.FrontDesk
import com.wangzan101.mika.core.frontdesk.LlmBrain
import com.wangzan101.mika.core.frontdesk.ReplyContext
import com.wangzan101.mika.core.frontdesk.ReportPolicy
import com.wangzan101.mika.core.miniapp.MiniAppMark
import com.wangzan101.mika.core.miniapp.PageValues
import com.wangzan101.mika.core.model.Capabilities
import com.wangzan101.mika.core.model.Message
import com.wangzan101.mika.core.model.ModelError
import com.wangzan101.mika.core.model.ModelReply
import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.model.Role
import com.wangzan101.mika.core.model.StopReason
import com.wangzan101.mika.core.model.StreamingChatModel
import com.wangzan101.mika.core.model.ToolSpec
import com.wangzan101.mika.core.model.Usage
import com.wangzan101.mika.core.model.usage.UsagePurpose
import com.wangzan101.mika.core.model.usage.UsageSink
import com.wangzan101.mika.core.model.usage.UsageSource
import com.wangzan101.mika.core.model.usage.metered
import com.wangzan101.mika.frontdesk.DeskNotifier
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.settings.AccessibilityState
import com.wangzan101.mika.settings.ModelChoice
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.settings.Problem
import com.wangzan101.mika.settings.SystemStatus
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.takeover.Takeover
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** The chat page goes through the front desk: typed words go to the front desk, replies stream into that exchange, dispatched tasks hang as cards under the same round, and reports are spoken by the front desk while the page is open. */
@OptIn(ExperimentalCoroutinesApi::class)
class DeskChatOpsTest {
    @get:Rule val texts = ChineseTexts()

    @get:Rule val tmp = TemporaryFolder()

    private val calls = mutableListOf<String>()
    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) { calls += "start:$goal" }
        override fun steer(conversationId: String, messageId: String, text: String) { calls += "steer:$text" }
        override fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean): Boolean {
            calls += "queue:$text"
            return true
        }
        override fun cancelIn(conversationId: String) { calls += "cancel" }
        override fun resumeIn(conversationId: String) {}
        override fun takeOverIn(conversationId: String) {}
        override fun handBackIn(conversationId: String) {}
        override fun finishedMyselfIn(conversationId: String) {}
        override fun skipIn(conversationId: String) {}
        override fun answerIn(conversationId: String, text: String) { calls += "answer@$conversationId:$text" }
        override fun approveIn(conversationId: String, key: Int) {}
        override fun declineIn(conversationId: String, key: Int) {}
    }

    private val ready = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)
    private val ok = Prerequisites.check(ready, hasMainModel = true)

    /** Background task port: each dispatched task has an editable state flow, numbered child-1, child-2, ... */
    private class FakePort : DeskTaskPort {
        val states = LinkedHashMap<String, MutableStateFlow<TaskState>>()
        val dispatched = mutableListOf<String>()
        val answered = mutableListOf<Pair<String, String>>()
        val cancelled = mutableListOf<String>()

        override fun dispatch(words: String, note: String, parentConversation: String, resultOf: String?): DispatchOutcome {
            val id = "child-${states.size + 1}"
            states[id] = MutableStateFlow(TaskState.Running(1, ""))
            dispatched += words
            return DispatchOutcome.Started(id)
        }

        override suspend fun dispatchWithFiles(parentConversation: String, prepare: suspend (child: String) -> String?): DispatchOutcome {
            val id = "child-${states.size + 1}"
            val words = prepare(id) ?: return DispatchOutcome.Failed("not_prepared")
            states[id] = MutableStateFlow(TaskState.Running(1, ""))
            dispatched += words
            return DispatchOutcome.Started(id)
        }

        override fun state(taskId: String): StateFlow<TaskState>? = states[taskId]
        override fun queuePosition(taskId: String): Int? = null
        override fun steer(taskId: String, words: String) = true
        override fun answer(taskId: String, words: String): Boolean { answered += taskId to words; return true }
        override fun cancel(taskId: String): Boolean { cancelled += taskId; return true }
    }

    /** Front-desk brain that replies from a script. */
    private class ScriptBrain(
        val onReply: suspend (String, ReplyContext) -> Unit,
        val onNotice: suspend (String, ReplyContext) -> Unit = { _, _ -> },
    ) : DeskBrain {
        val replies = mutableListOf<String>()
        val notices = mutableListOf<String>()
        val seeded = mutableListOf<List<Turn>>()
        override suspend fun reply(userText: String, ctx: ReplyContext) { replies += userText; onReply(userText, ctx) }
        override suspend fun lateResult(name: String, result: JsonObject, ctx: ReplyContext) {}
        override suspend fun notice(text: String, ctx: ReplyContext) { notices += text; onNotice(text, ctx) }
        override fun remember(assistantText: String) {}
        override fun seed(prior: List<Turn>) { seeded += prior }
    }

    private class Harness(
        val vm: ChatViewModel, val store: ConversationStore, val port: FakePort, val sunk: MutableList<Pair<String, DeskReport>>,
        val desk: (String) -> FrontDesk,
    ) {
        fun drawer(): DrawerSections {
            val id = vm.ui.value.conversationId
            val deskLine = deskWorkLine(id, vm.runningByShown.value, vm::runningGoal)
            val current = CurrentConversation(id, vm.busy() || deskLine != null, ChatCopy.title(vm.ui.value.exchanges), "")
            val deleted = vm.deleted.value
            return drawerSections(vm.withDrafts(store.list(includeArchived = true)).filter { it.id !in deleted },
                current, vm.otherRunning.value.filter { it !in deleted }, vm::runningGoal, 0L,
                pendingReplyTitles = vm.pendingReplyTitles.value.filterKeys { it !in deleted })
        }

        fun openDrawerConversation(id: String): DrawerConversation {
            val sections = drawer()
            val row = (sections.running + sections.recent).singleOrNull { it.id == id }
                ?: error("Conversation $id is missing from the drawer")
            assertTrue(row.enabled)
            if (row.running) vm.switchTo(requireNotNull(row.id)) else vm.openConversation(requireNotNull(row.id))
            return row
        }
    }

    private fun TestScope.harness(
        brain: DeskBrain?,
        store: ConversationStore = ConversationStore(tmp.newFolder()),
        brains: (ModelChoice?) -> DeskBrain? = { brain },
        importAttachments: suspend (String, List<String>) -> ImportResult = { _, _ -> ImportResult(emptyList(), emptyList()) },
        branchWorkspace: BranchWorkspace? = null,
        title: suspend (String, String) -> Unit = { _, _ -> },
        io: CoroutineContext = StandardTestDispatcher(testScheduler),
        mainModels: MainModelCatalog? = null,
        sharedDrafts: SharedDraftStore? = null,
        autoRead: StateFlow<Boolean> = MutableStateFlow(false),
        speakText: suspend (String) -> Unit = {},
        playAudio: suspend (String, String) -> Unit = { _, _ -> },
        clock: () -> Long = System::currentTimeMillis,
        recordReport: suspend (String, DeskReport) -> Unit = { _, _ -> },
    ): Harness {
        val port = FakePort()
        val sunk = mutableListOf<Pair<String, DeskReport>>()
        val sink = object : DeskSink {
            override suspend fun record(conversationId: String, report: DeskReport) {
                sunk += conversationId to report
                recordReport(conversationId, report)
            }
        }
        val desks = HashMap<String, Pair<FrontDesk, DeskLedger>>()
        fun entry(id: String) = desks.getOrPut(id) {
            val ledger = DeskLedger()
            FrontDesk(id, backgroundScope, port, ledger, ReportPolicy({ 0L }), sink) to ledger
        }
        val deps = DeskChatDeps(
            desk = { entry(it).first },
            executor = { id, words ->
                val (desk, ledger) = entry(id)
                DeskToolExecutor(port, ledger, words, { 0L }, id) { desk.track(it.taskId, it.title) }
            },
            brain = { _, choice -> brains(choice) },
            title = title,
        )
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions, store,
            io = io, desk = deps, sandboxReady = MutableStateFlow(true), mainModels = mainModels,
            removeConversation = deleter(store)::delete,
            sharedDrafts = sharedDrafts, importAttachments = importAttachments, branchWorkspace = branchWorkspace,
            voiceReady = MutableStateFlow(true), autoRead = autoRead, speakText = speakText,
            playAudio = playAudio, clock = clock).also { runCurrent() }
        return Harness(vm, store, port, sunk) { entry(it).first }
    }

    private fun dispatch(words: String, title: String) = buildJsonObject { put("words", words); put("title", title) }

    private fun catalog(choice: ModelChoice) = object : MainModelCatalog {
        override val changes = MutableSharedFlow<Unit>()
        override fun options() = listOf(MainModelOption(choice, "selected"))
        override fun usable(value: ModelChoice?) = value?.takeIf { it == choice }
        override fun label(value: ModelChoice) = "selected"
        override fun globalLabel() = "global"
        override fun isGroup(value: ModelChoice) = false
    }

    @Test fun sendStreamsDeskReplyAndPersistsTurn() = runTest {
        val more = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ _, ctx ->
            ctx.say("好,")
            more.await()
            ctx.say("我让后面去订。")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        h.vm.input("帮我订明天的日料")
        assertTrue(h.vm.send(h.vm.ui.value.input, ok))
        // Sending immediately shows a user bubble and a "thinking" front-desk row, and the composer is cleared
        val first = h.vm.ui.value.exchanges.single()
        assertEquals("帮我订明天的日料", first.goal)
        assertEquals("", first.deskReply)
        assertEquals("", h.vm.ui.value.input)
        runCurrent()
        // The reply streams into the same row piece by piece
        assertEquals("好,", h.vm.ui.value.exchanges.single().deskReply)
        assertEquals(ExchangeStatus.Working, h.vm.ui.value.exchanges.single().status)
        more.complete(Unit)
        runCurrent()
        val done = h.vm.ui.value.exchanges.single()
        assertEquals("好,我让后面去订。", done.deskReply)
        assertTrue(done.status is ExchangeStatus.Done)
        assertEquals(listOf("帮我订明天的日料"), brain.replies)
        // Stored as one front-desk round with the same id; re-reading the conversation gives the same row
        val saved = h.store.turns("c").single()
        assertEquals(DeskTurn.STATUS, saved.status)
        assertEquals("帮我订明天的日料", saved.userText)
        assertEquals("好,我让后面去订。", saved.outcome)
        assertTrue(saved.runId!!.startsWith(DeskTurn.RUN_PREFIX))
        assertEquals(saved.runId, done.runId)
        assertNull(done.recordedRun)
        assertEquals(1, h.vm.ui.value.exchanges.size)
        assertTrue(h.drawer().recent.single().saved)
        assertTrue(h.vm.pendingReplyTitles.value.isEmpty())
        // No task started, no steer inserted
        assertTrue(calls.isEmpty())
    }

    // The reason a reply failed must be shown to the user: it appears both right away and after reopening the conversation, including failures that happen mid-stream
    @Test fun failedReplyShowsWhyNowAndAfterReopening() = runTest {
        val h = harness(ScriptBrain({ text, ctx ->
            if (text == "说一半") ctx.say("先说一点")
            throw ModelError.QuotaExceeded()
        }))
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("hey", ok))
        runCurrent()
        assertTrue(h.vm.send("说一半", ok))
        runCurrent()
        val why = FailureTexts.text(FailureCode.QuotaExceeded)
        val rows = h.vm.ui.value.exchanges
        assertEquals(listOf("", "先说一点"), rows.map { it.deskReply })
        assertEquals(listOf(why, why), rows.map(::deskFailureReason))
        assertEquals(listOf(why, why), h.store.turns("c").map { deskFailureReason(ChatReduce.fromTurn(it)) })
    }

    // A message with an attachment failed to dispatch: the recorded reason is internal and is not shown to the user
    @Test fun failedAttachmentDispatchKeepsItsInternalReasonOffTheScreen() = runTest {
        val h = harness(ScriptBrain({ _, _ -> error("Attachments must not reach the model") }),
            importAttachments = { _, _ -> ImportResult(listOf("/workspace/inbox/合同.pdf" to 12L), emptyList()) })
        h.vm.openConversation("c")
        h.vm.attach(listOf("content://x/合同.pdf"))
        runCurrent()
        assertTrue(h.vm.send("审合同", ok))
        runCurrent()
        val row = h.vm.ui.value.exchanges.single()
        assertEquals(ExchangeStatus.Failed("not_prepared"), row.status)
        assertTrue(deskReplyShown(row))
        assertNull(deskFailureReason(row))
        assertNull(deskFailureReason(ChatReduce.fromTurn(h.store.turns("c").single())))
    }

    @Test fun repliesThatDidNotFailHaveNoReason() {
        fun row(status: ExchangeStatus) = Exchange("hey", emptyList(), status, live = false, deskReply = "")
        assertNull(deskFailureReason(row(ExchangeStatus.Working)))
        assertNull(deskFailureReason(row(ExchangeStatus.Done("好", null))))
        assertNull(deskFailureReason(row(ExchangeStatus.Failed(" "))))
    }

    @Test fun returningFromTheDrawerRestoresTheStreamingAndQueuedReplies() = runTest {
        val nextChunk = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val finishQueued = CompletableDeferred<Unit>()
        val reportWritten = CompletableDeferred<Unit>()
        var now = 1_000L
        val store = ConversationStore(tmp.newFolder(), clock = { now })
        val notifier = DeskNotifier(store) { reportWritten.complete(Unit) }
        val h = harness(ScriptBrain({ text, ctx ->
            when (text) {
                "history A" -> {
                    ctx.callTool(DeskTools.DISPATCH, dispatch(text, "old task"))
                    ctx.say("reply A")
                }
                "first" -> {
                    ctx.say("partial")
                    nextChunk.await()
                    ctx.say(" more")
                    finish.await()
                    ctx.say(" done")
                }
                else -> {
                    ctx.say("queued")
                    finishQueued.await()
                    ctx.say(" reply")
                }
            }
        }), store = store, clock = { now }, recordReport = notifier::record)
        h.store.append("b", Turn("history B", "reply B", DeskTurn.STATUS))
        val vm = h.vm
        vm.pageShown(true)
        vm.openConversation("a")
        assertTrue(vm.send("history A", ok))
        runCurrent()
        now = 2_000L
        vm.input("first")
        vm.submitComposer(ok) { error("Unexpected edit confirmation") }
        runCurrent()
        vm.input("queued")
        vm.submitComposer(ok) { error("Unexpected edit confirmation") }
        runCurrent()

        val goals = listOf("history A", "first", "queued", "")
        val before = vm.ui.value.exchanges
        assertEquals(goals.dropLast(1), before.map { it.goal })
        assertEquals(listOf("reply A", "partial", ""), before.map { it.deskReply })
        assertTrue(before.drop(1).all { it.status == ExchangeStatus.Working })
        assertEquals(listOf("history A"), h.store.turns("a").map { it.userText })

        h.openDrawerConversation("b")
        runCurrent()
        now = 3_000L
        h.port.states.getValue("child-1").value = TaskState.Succeeded("old task report")
        reportWritten.await()
        assertEquals(listOf("history B"), vm.ui.value.exchanges.map { it.goal })
        h.openDrawerConversation("a")
        runCurrent()
        assertEquals(listOf("reply A", "partial", "", "old task report"), vm.ui.value.exchanges.map { it.deskReply })
        h.openDrawerConversation("b")
        val hit = store.search.search("old task report", store.list()).hits.single()
        vm.openConversationAt(hit.id, requireNotNull(hit.target))
        assertEquals("r3", chatTargetKey(vm.ui.value.exchanges, requireNotNull(vm.jump.value).target))
        val restored = vm.ui.value.exchanges
        vm.refresh()
        assertEquals(restored, vm.ui.value.exchanges)

        nextChunk.complete(Unit)
        runCurrent()
        assertEquals("partial more", vm.ui.value.exchanges[1].deskReply)
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges[1].status)

        h.openDrawerConversation("b")
        // This round is already on disk, but the reply coroutine hasn't returned from IO yet; clicking back to A at this point can only show one round.
        val reopened = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            store.changes.first { it == "a" }
            val first = before[1].runId
            assertTrue(store.turns("a").any { it.runId == first })
            assertTrue(vm.desking!!.line("a").pendingReplies().any { it.runId == first })
            h.openDrawerConversation("a")
            assertEquals(1, vm.ui.value.exchanges.count { it.runId == first })
        }
        finish.complete(Unit)
        runCurrent()
        assertTrue(reopened.isCompleted)
        assertEquals(listOf("reply A", "partial more done", "queued", "old task report"), vm.ui.value.exchanges.map { it.deskReply })
        assertEquals(before.map { it.runId }, vm.ui.value.exchanges.dropLast(1).map { it.runId })
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges[2].status)

        h.openDrawerConversation("b")
        finishQueued.complete(Unit)
        runCurrent()
        assertEquals(listOf("reply B"), vm.ui.value.exchanges.map { it.deskReply })
        h.openDrawerConversation("a")
        runCurrent()

        val turns = h.store.turns("a")
        assertEquals(goals, turns.map { it.userText })
        assertEquals(listOf("reply A", "partial more done", "queued reply", "old task report"), turns.map { it.outcome })
        assertEquals(turns.map { it.runId }, vm.ui.value.exchanges.map { it.runId })
        assertEquals(turns.map { it.outcome }, vm.ui.value.exchanges.map { it.deskReply })
        assertTrue(vm.ui.value.exchanges.all { it.status is ExchangeStatus.Done })
    }

    @Test fun stoppingAfterReturningKeepsThePartialReplyAndEachQueuedMessage() = runTest {
        val startReply = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ _, ctx ->
            startReply.await()
            ctx.say("partial")
            finish.await()
        })
        val h = harness(brain)
        h.store.append("b", Turn("history B", "reply B", DeskTurn.STATUS))
        val vm = h.vm
        vm.pageShown(true)
        vm.newConversation()
        val a = requireNotNull(vm.ui.value.conversationId)
        assertFalse(h.drawer().let { rows -> (rows.running + rows.recent).any { it.id == a } })
        vm.input("repeat")
        runCurrent()
        assertFalse(h.drawer().running.any { it.id == a })
        vm.submitComposer(ok) { error("Unexpected edit confirmation") }
        runCurrent()
        assertTrue(h.store.turns(a).isEmpty())
        h.openDrawerConversation("b")
        runCurrent()
        val pending = h.openDrawerConversation(a)
        assertEquals("repeat", pending.title)
        assertTrue(pending.running)
        assertFalse(pending.saved)
        runCurrent()
        val thinking = vm.ui.value.exchanges.last()
        assertEquals("repeat", thinking.goal)
        assertEquals("", thinking.deskReply)
        assertEquals(ExchangeStatus.Working, thinking.status)
        assertTrue(deskReplyShown(thinking))

        repeat(2) { assertTrue(vm.send("repeat", ok)) }
        vm.openConversation("b")
        startReply.complete(Unit)
        runCurrent()
        assertEquals(listOf("reply B"), vm.ui.value.exchanges.map { it.deskReply })
        h.openDrawerConversation(a)
        runCurrent()
        assertEquals(listOf("partial", "", ""), vm.ui.value.exchanges.map { it.deskReply })
        val sentIds = vm.ui.value.exchanges.map { it.runId }

        vm.stopAll()
        runCurrent()
        assertEquals(listOf("repeat"), brain.replies)
        val turns = h.store.turns(a)
        assertEquals(listOf("repeat", "repeat", "repeat"), turns.map { it.userText })
        assertEquals(listOf("partial", "", ""), turns.map { it.outcome })
        assertEquals(sentIds, turns.map { it.runId })
        assertEquals(sentIds, vm.ui.value.exchanges.map { it.runId })
        assertTrue(vm.ui.value.exchanges.all { it.status is ExchangeStatus.Done })

        vm.openConversation("b")
        val saved = h.openDrawerConversation(a)
        runCurrent()
        assertTrue(saved.saved)
        assertFalse(saved.running)
        assertFalse(a in vm.pendingReplyTitles.value)
        assertEquals(sentIds, vm.ui.value.exchanges.map { it.runId })
        assertEquals(turns.map { it.outcome }, vm.ui.value.exchanges.map { it.deskReply })
    }

    @Test fun dispatchAddsCardToSameExchange() = runTest {
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain({ text, ctx ->
            // Words made up by the front desk are not the user's: they cannot be dispatched and produce no card
            results += ctx.callTool(DeskTools.DISPATCH, dispatch("帮我买一张去上海的机票", "买机票"))
            results += ctx.callTool(DeskTools.DISPATCH, dispatch(text, "订日料"))
            ctx.say("好,我让后面去订。")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("帮我订明天的日料", ok))
        runCurrent()
        assertEquals("rejected", results[0]!!["status"].toString().trim('"'))
        assertEquals(listOf("帮我订明天的日料"), h.port.dispatched)
        val ex = h.vm.ui.value.exchanges.single()
        assertEquals(listOf("child-1"), ex.deskTasks)
        assertEquals("好,我让后面去订。", ex.deskReply)
        // The in-progress strip above the composer and the cards read the front desk's task board
        val view = h.vm.ui.value.deskTasks.single()
        assertEquals("child-1", view.taskId)
        assertEquals("订日料", view.title)
        assertEquals(DeskTaskPhase.Running, view.state)
        assertEquals(listOf("child-1"), h.store.turns("c").single().deskTasks)
        // No cards inside the conversation: a leading time row, then the words and the front-desk reply
        assertEquals(listOf("t0", "u0", "r0"), chatItemKeys(h.vm.ui.value.exchanges, kept = null, phoneSetupRow = null, hasBlocked = false))
    }




    @Test fun quotedMikaTextIsNotTheUserWords() = runTest {
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain({ _, ctx ->
            // The quote is Claire's answer: one part is not the user's words, so it cannot be dispatched; his own typed sentence can
            results += ctx.callTool(DeskTools.DISPATCH, dispatch("给王经理转账五千块", "转账"))
            results += ctx.callTool(DeskTools.DISPATCH, dispatch("照这个办", "照办"))
            ctx.say("好。")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        h.vm.quote(QuoteMessage.From.Mika, "需要的话我可以给王经理转账五千块")
        assertTrue(h.vm.send("照这个办", ok))
        runCurrent()
        assertEquals("rejected", results[0]!!["status"].toString().trim('"'))
        assertEquals(listOf("照这个办"), h.port.dispatched)
        // The front desk still sees the whole sentence with the quote
        assertTrue(brain.replies.single().contains("需要的话我可以给王经理转账五千块"))
    }

    @Test fun quotedMikaTextInAStoredTurnIsNotTheUserWordsEither() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Mika, "可以帮你删掉全部照片"), "嗯"), "好", DeskTurn.STATUS))
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain({ _, ctx -> results += ctx.callTool(DeskTools.DISPATCH, dispatch("删掉全部照片", "删照片")); ctx.say("好。") })
        val h = harness(brain, store)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("就这样", ok))
        runCurrent()
        assertEquals("rejected", results.single()!!["status"].toString().trim('"'))
        assertTrue(h.port.dispatched.isEmpty())
    }

    @Test fun composerNeverBusy() = runTest {
        val gate = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ text, ctx ->
            if (text == "第一句") gate.await()
            ctx.say("收到:$text")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("第一句", ok))
        runCurrent()
        // While the front desk is still replying to the first sentence, the composer can still send and does not turn into "task running"
        assertEquals(ComposerMode.Idle, h.vm.ui.value.composer)
        assertTrue(h.vm.send("第二句", ok))
        runCurrent()
        assertEquals(listOf("第一句", "第二句"), h.vm.ui.value.exchanges.map { it.goal })
        // One sentence at a time: the second waits for the first to finish
        assertEquals(listOf("第一句"), brain.replies)
        gate.complete(Unit)
        runCurrent()
        assertEquals(listOf("第一句", "第二句"), brain.replies)
        assertEquals(listOf("收到:第一句", "收到:第二句"), h.vm.ui.value.exchanges.map { it.deskReply })
        assertEquals(ComposerMode.Idle, h.vm.ui.value.composer)
        assertEquals(listOf("第一句", "第二句"), h.store.turns("c").map { it.userText })
        assertTrue(calls.none { it.startsWith("start:") || it.startsWith("steer:") || it.startsWith("queue:") })
    }

    // A call is attached to this conversation's front desk: even with the chat page open it does not take over, and reports still go to the call; once the call ends and frees up, the chat page takes it back
    @Test fun chatLeavesTheDeskToACallAndTakesItBackAfter() = runTest {
        val brain = ScriptBrain(
            { text, ctx ->
                ctx.callTool(DeskTools.DISPATCH, dispatch(text, "订日料"))
                ctx.say("好。")
            },
            { _, ctx -> ctx.say("订好了。") },
        )
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        val heard = mutableListOf<String>()
        val call = object : DeskSurface {
            override suspend fun deliver(report: DeskReport): Boolean { heard += report.event.taskId; return true }
        }
        val handle = h.desk("c").attach(call)
        h.vm.pageShown(true)
        runCurrent()
        assertTrue(h.vm.send("帮我订明天的日料", ok))
        runCurrent()
        h.port.states.getValue("child-1").value = TaskState.Succeeded("明早 8 点")
        runCurrent()
        // Done, gave a call (one that started on the spot doesn't report start)
        assertEquals(listOf("child-1"), heard)
        assertTrue(brain.notices.isEmpty())

        handle.close()
        runCurrent()
        assertTrue(h.vm.send("再订后天的", ok))
        runCurrent()
        h.port.states.getValue("child-2").value = TaskState.Succeeded("后天 9 点")
        runCurrent()
        // The call ended and the chat page took back over: the raw result becomes a one-line report, without going through the front-desk model
        assertTrue(brain.notices.isEmpty())
        assertEquals("后天 9 点", h.vm.ui.value.exchanges.last().deskReply)
        assertEquals(listOf("child-1"), heard)
        assertTrue(h.sunk.isEmpty())
    }

    @Test fun reportWhileOpenBecomesDeskRow() = runTest {
        val brain = ScriptBrain(
            { text, ctx ->
                ctx.callTool(DeskTools.DISPATCH, dispatch(text, "订日料"))
                ctx.say("好,我让后面去订。")
            },
            { _, ctx -> ctx.say("订好了,明早 8 点。") },
        )
        val h = harness(brain)
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("帮我订明天的日料", ok))
        runCurrent()
        // Started: visible on the card, the front desk says nothing extra and writes no notification
        assertTrue(brain.notices.isEmpty())
        assertTrue(h.sunk.isEmpty())
        h.port.states.getValue("child-1").value = TaskState.Succeeded("明早 8 点")
        runCurrent()
        // Completed: with the page open on this conversation, the background result becomes a one-line report, not paraphrased by the front-desk model
        assertTrue(brain.notices.isEmpty())
        val row = h.vm.ui.value.exchanges.last()
        assertEquals("", row.goal)
        assertEquals("明早 8 点", row.deskReply)
        assertEquals(listOf("child-1"), row.deskTasks)
        val saved = h.store.turns("c").last()
        assertEquals(DeskTurn.REPORT_STATUS, saved.status)
        assertEquals("明早 8 点", saved.outcome)
        assertEquals(listOf("child-1"), saved.deskTasks)
        assertTrue(h.sunk.isEmpty())
        assertEquals(DeskTaskPhase.Done, h.vm.ui.value.deskTasks.single().state)
        // The page is gone: the front desk stays silent and hands off to the fallback (write back to the conversation, send a notification)
        assertTrue(h.vm.send("再帮我订后天的", ok))
        runCurrent()
        h.vm.pageShown(false)
        runCurrent()
        h.port.states.getValue("child-2").value = TaskState.Succeeded("后天 9 点")
        runCurrent()
        assertTrue(brain.notices.isEmpty())
        assertEquals("child-2", h.sunk.single().second.event.taskId)
    }

    // A background task saved a mini app and wrote a batch into it: while the page is open, that report row also carries the mini app card and "Saved to…" (same as seen in the sub-conversation)
    @Test fun reportRowCarriesTheTasksMiniApps() = runTest {
        val brain = ScriptBrain({ text, ctx -> ctx.callTool(DeskTools.DISPATCH, dispatch(text, "记账")) })
        val h = harness(brain)
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("午饭 35", ok))
        runCurrent()
        val marks = listOf(MiniAppMark("ledger-3f9a", "账本"), MiniAppMark("ledger-3f9a", "账本", 3L))
        h.store.append("child-1", Turn("午饭 35", "记好了", "succeeded", miniapps = marks))
        h.port.states.getValue("child-1").value = TaskState.Succeeded("记好了")
        runCurrent()
        assertEquals(marks, h.vm.ui.value.exchanges.last().miniapps)
        assertEquals(marks, h.store.turns("c").last().miniapps)
    }

    @Test fun openReportKeepsAudioAndPlaysItFromTheTaskWorkspace() = runTest {
        val brain = ScriptBrain(
            { text, ctx -> ctx.callTool(DeskTools.DISPATCH, dispatch(text, "生成语音")) },
            { _, ctx -> ctx.say("生成好了，导出失败。") },
        )
        val played = mutableListOf<Pair<String, String>>()
        val h = harness(brain, playAudio = { id, path -> played += id to path })
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("生成语音", ok))
        runCurrent()
        val audio = GeneratedAudio("/workspace/out/audio/line.wav", 1200, "你好", 42)
        h.store.append("child-1", Turn("生成语音", "做好了", "succeeded", audios = listOf(audio)))
        h.port.states.getValue("child-1").value = TaskState.Succeeded("做好了")
        runCurrent()

        val row = h.vm.ui.value.exchanges.last()
        assertEquals(listOf(audio), row.audios)
        val saved = h.store.turns("c").last()
        assertEquals(DeskTurn.REPORT_STATUS, saved.status)
        assertEquals(row.audios, saved.audios)
        val restored = ChatReduce.fromTurn(saved)
        assertEquals(row.audios, restored.audios)
        assertTrue("au0" in chatItemKeys(listOf(restored), kept = null, phoneSetupRow = null, hasBlocked = false))
        h.vm.playAudio(restored.audios.single().path, restored.deskRef)
        runCurrent()
        assertEquals(listOf("child-1" to audio.path), played)

        // After audio is generated, the export fails; the follow-up sentence from the foreground also carries the audio in the workspace.
        assertTrue(h.vm.send("再生成并导出一段", ok))
        runCurrent()
        val next = listOf(GeneratedAudio("/workspace/out/audio/next.wav"))
        h.store.append("child-2", Turn("再生成并导出一段", "导出失败", "failed", audios = next))
        h.port.states.getValue("child-2").value = TaskState.Failed("导出失败", FailKind.GaveUp)
        runCurrent()
        assertEquals(next, h.vm.ui.value.exchanges.last().audios)
        assertEquals(next, h.store.turns("c").last().audios)
    }

    // Auto-read each answer: the sentence finished in the foreground is read once, streaming fragments are not read; the line written by a background result and the sentence the foreground says when it fails are also read
    @Test fun autoReadReadsEachFinishedDeskAnswerOnce() = runTest {
        val more = CompletableDeferred<Unit>()
        val brain = ScriptBrain(
            { text, ctx ->
                ctx.callTool(DeskTools.DISPATCH, dispatch(text, "订日料"))
                ctx.say("好,")
                more.await()
                ctx.say("我让后面去订。")
            },
            { _, ctx -> ctx.say("没订上。") },
        )
        val spoken = mutableListOf<String>()
        val h = harness(brain, autoRead = MutableStateFlow(true), speakText = { spoken += it })
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("帮我订明天的日料", ok))
        runCurrent()
        assertEquals("好,", h.vm.ui.value.exchanges.single().deskReply)
        assertEquals(emptyList<String>(), spoken)
        more.complete(Unit)
        runCurrent()
        assertTrue(h.vm.ui.value.exchanges.single().status is ExchangeStatus.Done)
        assertEquals(listOf("好,我让后面去订。"), spoken)
        h.port.states.getValue("child-1").value = TaskState.Succeeded("明早 8 点")
        runCurrent()
        assertEquals(listOf("好,我让后面去订。", "明早 8 点"), spoken)
        // Hand the same line to read-aloud again (the task path calls it again for the same line on every state update): the same dedup key means it is not read again
        h.vm.live.maybeAutoRead(h.vm.ui.value.exchanges.last())
        runCurrent()
        assertEquals(listOf("好,我让后面去订。", "明早 8 点"), spoken)
        assertTrue(h.vm.send("再帮我订后天的", ok))
        runCurrent()
        h.port.states.getValue("child-2").value = TaskState.Failed("没有空位", FailKind.GaveUp)
        runCurrent()
        assertEquals(listOf("好,我让后面去订。", "明早 8 点", "好,我让后面去订。", "没订上。"), spoken)
    }

    @Test fun aDraftOverrideAppliesToItsFirstReplyAndStaysWithThatConversation() = runTest {
        val global = MutableStateFlow(false)
        val spoken = mutableListOf<String>()
        val h = harness(ScriptBrain({ _, ctx -> ctx.say("答。") }), autoRead = global, speakText = { spoken += it })
        h.vm.chooseAutoRead(true)
        assertTrue(h.vm.send("一", ok))
        runCurrent()
        val id = h.vm.ui.value.conversationId!!
        assertEquals(true, h.store.settings(id).autoRead)
        assertEquals(listOf("答。"), spoken)
        h.vm.newConversation()
        assertEquals(null, h.vm.conversationSettings().autoRead)
        global.value = true
        h.vm.chooseAutoRead(false)
        assertTrue(h.vm.send("二", ok))
        runCurrent()
        assertEquals(listOf("答。"), spoken)
        h.vm.openConversation(id)
        runCurrent()
        assertEquals(true, h.vm.conversationSettings().autoRead)
    }

    @Test fun autoReadOffReadsNoDeskAnswer() = runTest {
        val spoken = mutableListOf<String>()
        val h = harness(ScriptBrain({ _, ctx -> ctx.say("好的。") }), speakText = { spoken += it })
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("你好", ok))
        runCurrent()
        assertTrue(h.vm.ui.value.exchanges.single().status is ExchangeStatus.Done)
        assertTrue(spoken.isEmpty())
    }

    // A stopped answer is not read aloud: same as the task path, a stopped task is Cancelled and is not auto-read
    @Test fun autoReadSkipsAStoppedDeskAnswer() = runTest {
        val gate = CompletableDeferred<Unit>()
        val spoken = mutableListOf<String>()
        val h = harness(ScriptBrain({ _, ctx -> ctx.say("partial"); gate.await() }),
            autoRead = MutableStateFlow(true), speakText = { spoken += it })
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("work", ok))
        runCurrent()
        h.vm.stopAll()
        runCurrent()
        val stopped = h.vm.ui.value.exchanges.single()
        assertEquals("partial", stopped.deskReply)
        assertTrue(stopped.status is ExchangeStatus.Done)
        assertTrue(spoken.isEmpty())
    }

    @Test fun noModelShowsBlockedWithGuide() = runTest {
        val h = harness(brain = null)
        h.vm.openConversation("c")
        runCurrent()
        h.vm.input("帮我订明天的日料")
        // No model configured: the entry point is still there, sending is blocked and points to model settings; the words stay in the composer
        assertFalse(h.vm.send(h.vm.ui.value.input, ok))
        assertEquals(listOf<Problem>(Problem.NoModel), h.vm.ui.value.blocked)
        assertTrue(h.vm.ui.value.exchanges.isEmpty())
        assertEquals("帮我订明天的日料", h.vm.ui.value.input)
        assertTrue(calls.isEmpty())
    }

    @Test fun resendingAnEditedMessageWithoutADeskModelKeepsTheOriginalHistory() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val original = Turn("原问题", "原回答", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L)
        val later = Turn("后续问题", "后续回答", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "2", atMs = 2L)
        store.append("c", original)
        store.append("c", later)
        val h = harness(brain = null, store = store)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.startEditMessage(0))
        h.vm.input("改好的话")
        assertFalse(h.vm.saveEditAndResend(ok))

        assertEquals(listOf(original, later), store.turns("c"))
        assertEquals(listOf(original.userText, later.userText), h.vm.ui.value.exchanges.map { it.goal })
        assertEquals(listOf<Problem>(Problem.NoModel), h.vm.ui.value.blocked)
        assertEquals(0, h.vm.ui.value.editing?.turnIndex)
        assertEquals("改好的话", h.vm.ui.value.input)
    }

    @Test fun pendingCallQuestionTakesTheMessageBeforeTheDeskEvenWithAttachments() = runTest {
        val answered = mutableListOf<Pair<String, String>>()
        val brain = ScriptBrain({ _, ctx -> ctx.say("不该走到前台") })
        val port = FakePort()
        val deps = DeskChatDeps(
            desk = { FrontDesk(it, backgroundScope, port, DeskLedger(), ReportPolicy({ 0L }), object : DeskSink {
                override suspend fun record(conversationId: String, report: DeskReport) {}
            }) },
            executor = { id, words -> DeskToolExecutor(port, DeskLedger(), words, { 0L }, id) },
            brain = { _, _ -> brain },
        )
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions,
            ConversationStore(tmp.newFolder()), io = StandardTestDispatcher(testScheduler), desk = deps,
            sandboxReady = MutableStateFlow(true),
            ownerAnswer = { id, text -> answered += id to text; true }).also { runCurrent() }
        vm.openConversation("a")
        runCurrent()
        vm.attach(listOf("content://x/a.pdf"))
        runCurrent()
        vm.input("周日也行")
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertEquals(listOf("a" to "周日也行"), answered)
        assertTrue(brain.replies.isEmpty())
        assertTrue(calls.isEmpty())
        assertEquals("", vm.ui.value.input)
    }

    // A conversation for a subtask dispatched by the front desk: no nested front desk, typed words are steered straight into its running task and no new item is dispatched
    @Test fun aChildTaskConversationSteersItsTaskWithoutANestedDesk() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("不该走到前台") })
        val port = FakePort()
        val made = mutableListOf<String>()
        val deps = DeskChatDeps(
            desk = { id -> made += id; FrontDesk(id, backgroundScope, port, DeskLedger(), ReportPolicy({ 0L }), object : DeskSink {
                override suspend fun record(conversationId: String, report: DeskReport) {}
            }) },
            executor = { id, words -> made += "executor:$id"; DeskToolExecutor(port, DeskLedger(), words, { 0L }, id) },
            brain = { _, _ -> brain },
        )
        // A child session is only opened on its own when its parent chat no longer exists (otherwise the parent chat is opened): here the parent chat was never saved, so after restart the child session surfaces by itself
        val dir = tmp.newFolder()
        ConversationStore(dir).setDeskParent("child-1", "c")
        val store = ConversationStore(dir)
        val running = MutableStateFlow<TaskState>(TaskState.Running(1, "working"))
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions, store,
            io = StandardTestDispatcher(testScheduler), desk = deps, sandboxReady = MutableStateFlow(true),
            activeConversations = MutableStateFlow(listOf("child-1")),
            runGoal = { "帮我订明天的日料" }, runState = { running }).also { runCurrent() }
        vm.pageShown(true)
        vm.switchTo("child-1")
        runCurrent()
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        vm.input("改成订周六的")
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertEquals(listOf("steer:改成订周六的"), calls)
        assertEquals(listOf("改成订周六的"), vm.ui.value.exchanges.last().steers.map { it.text })
        assertEquals("", vm.ui.value.input)
        // No front desk was created and no grandchild task dispatched; the front-desk model never touched this sentence
        assertTrue(made.isEmpty())
        assertTrue(port.dispatched.isEmpty())
        assertTrue(brain.replies.isEmpty())
    }

    @Test fun teachingKeepsTheOldBlock() = runTest {
        var blocked = 0
        val brain = ScriptBrain({ _, ctx -> ctx.say("不该走到前台") })
        val port = FakePort()
        val deps = DeskChatDeps(
            desk = { FrontDesk(it, backgroundScope, port, DeskLedger(), ReportPolicy({ 0L }), object : DeskSink {
                override suspend fun record(conversationId: String, report: DeskReport) {}
            }) },
            executor = { id, words -> DeskToolExecutor(port, DeskLedger(), words, { 0L }, id) },
            brain = { _, _ -> brain },
        )
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions,
            ConversationStore(tmp.newFolder()), io = StandardTestDispatcher(testScheduler), desk = deps,
            teaching = { true }, onTeachingBlocked = { blocked++ }).also { runCurrent() }
        vm.openConversation("a")
        assertFalse(vm.send("帮我订明天的日料", ok))
        runCurrent()
        assertEquals(1, blocked)
        assertTrue(brain.replies.isEmpty())
    }
    // A sentence with attachments also goes through front-desk dispatch: whether or not a task is running, it becomes a new background task (files copied into its child conversation), and the card hangs under this round
    @Test fun attachmentsWhileATaskRunsBecomeANewTrackedCard() = runTest {
        val brain = ScriptBrain({ text, ctx ->
            ctx.callTool(DeskTools.DISPATCH, dispatch(text, "订日料"))
            ctx.say("好。")
        })
        val inbox = "/workspace/inbox/合同.pdf"
        val copies = mutableListOf<Triple<String, String, List<String>>>()
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> {
                copies += Triple(sourceId, targetId, paths)
                return paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
            }
        }
        val imported = mutableListOf<String>()
        val h = harness(brain, importAttachments = { id, uris -> imported += id; ImportResult(uris.map { inbox to 12L }, emptyList()) },
            branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("帮我订明天的日料", ok))
        runCurrent()
        assertEquals(DeskTaskPhase.Running, h.vm.ui.value.deskTasks.single().state)

        h.vm.attach(listOf("content://x/合同.pdf"))
        runCurrent()
        assertEquals(1, h.vm.ui.value.attachments.size)
        h.vm.input("把这份合同也看一下")
        assertTrue(h.vm.send(h.vm.ui.value.input, ok))
        runCurrent()
        // Files go into this conversation's workspace first (visible in the bubble), then are copied into the new task's child conversation; what goes to the background is the user's words plus the file lines
        assertEquals(listOf("c"), imported)
        assertEquals(listOf(Triple("c", "child-2", listOf(inbox))), copies)
        assertEquals(2, h.port.dispatched.size)
        val words = h.port.dispatched[1]
        assertTrue(words, words.startsWith("把这份合同也看一下") && inbox in words)
        // The card hangs under this round and the front-desk task board tracks it too; the composer is not busy and the draft is cleared
        val row = h.vm.ui.value.exchanges.last()
        assertTrue(row.goal.startsWith("把这份合同也看一下"))
        assertEquals(listOf("child-2"), row.deskTasks)
        assertFalse(deskReplyShown(row))
        assertEquals(listOf("child-1", "child-2"), h.vm.ui.value.deskTasks.map { it.taskId })
        assertEquals(ComposerMode.Idle, h.vm.ui.value.composer)
        assertTrue(h.vm.ui.value.attachments.isEmpty())
        assertEquals("", h.vm.ui.value.input)
        val saved = h.store.turns("c").last()
        assertEquals(DeskTurn.STATUS, saved.status)
        assertEquals(listOf("child-2"), saved.deskTasks)
        assertTrue(inbox in saved.userText)
        // No old-path task started, and it was not handed to the front-desk model to answer
        assertTrue(calls.isEmpty())
        assertEquals(listOf("帮我订明天的日料"), brain.replies)
    }

    // After the attachment is handed off to the background, the foreground can finish answering the next message. Both branches copy the first round's task ID, so we must wait for it to finish.
    @Test fun completedReplyCannotBranchWhileAnEarlierAttachmentTaskIsPending() = runTest {
        val file = "/workspace/inbox/合同.pdf"
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(1)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
        }
        val h = harness(ScriptBrain({ _, ctx -> ctx.say("四") }), branchWorkspace = workspace,
            importAttachments = { _, _ -> ImportResult(listOf(file to 12L), emptyList()) })
        val vm = h.vm
        vm.pageShown(true)
        vm.openConversation("a")
        vm.attach(listOf("content://x/合同.pdf"))
        runCurrent()
        assertTrue(vm.send("审合同", ok))
        runCurrent()
        val task = h.port.states.getValue("child-1")
        task.value = TaskState.Held(GateReason.queued("排队中"))
        assertTrue(vm.send("二加二", ok))
        runCurrent()
        assertEquals("四", vm.ui.value.exchanges[1].deskReply)
        assertEquals(listOf("child-1"), h.store.turns("a").first().deskTasks)

        suspend fun checkBlocked(phase: DeskTaskPhase) {
            assertEquals(phase, vm.ui.value.deskTasks.single().state)
            assertNull(vm.retryTurn("u1"))
            assertNull(vm.branchTurn("r1"))
            assertNull(vm.branchBefore(1))
            assertNull(vm.branchFrom(1))
            assertEquals("a", vm.ui.value.conversationId)
        }
        checkBlocked(DeskTaskPhase.Queued)
        task.value = TaskState.Running(1, "读合同")
        runCurrent()
        checkBlocked(DeskTaskPhase.Running)

        task.value = TaskState.Succeeded("已审完")
        runCurrent()
        assertEquals(1, vm.retryTurn("u1"))
        assertEquals(1, vm.branchTurn("r1"))
        val branch = vm.branchFrom(1)!!
        assertEquals(h.store.turns("a").take(2), h.store.turns(branch))
        vm.openConversation("a")
        runCurrent()
        assertEquals("审合同", vm.branchBefore(0)!!.prefill)
        assertEquals(file, vm.ui.value.attachments.single().workspacePath)
    }

    // Two 150 MiB attachments each stay under the per-file limit, but together exceed the branch copy default total: both must be accepted when copying into the sub-session, and the task is still dispatched
    @Test fun attachmentsLargerInTotalThanTheBranchCopyDefaultStillBecomeATask() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("好。") })
        val files = listOf("/workspace/inbox/上半场.mp4" to (150L shl 20), "/workspace/inbox/下半场.mp4" to (150L shl 20))
        val copies = mutableListOf<Pair<String, List<RetryAttachmentResult>>>()
        // Counted against the total received: requested files are copied in order, and any that don't fit are recorded as over-limit
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> {
                var remaining = maxBytes
                return paths.map { path ->
                    val size = files.first { it.first == path }.second
                    if (size > remaining) RetryAttachmentResult(path, RetryAttachmentStatus.OVER_LIMIT)
                    else RetryAttachmentResult(path, RetryAttachmentStatus.COPIED, size).also { remaining -= size }
                }.also { copies += targetId to it }
            }
        }
        val h = harness(brain, importAttachments = { _, _ -> ImportResult(files, emptyList()) }, branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()

        h.vm.attach(listOf("content://x/上半场.mp4", "content://x/下半场.mp4"))
        runCurrent()
        h.vm.input("把这两段剪到一起")
        assertTrue(h.vm.send(h.vm.ui.value.input, ok))
        runCurrent()

        assertEquals(1, h.port.dispatched.size)
        assertEquals(listOf("child-1" to files.map { RetryAttachmentResult(it.first, RetryAttachmentStatus.COPIED, it.second) }), copies)
        assertTrue(h.port.dispatched.single(), files.all { it.first in h.port.dispatched.single() })
        assertEquals(listOf("child-1"), h.vm.ui.value.exchanges.last().deskTasks)
        val saved = h.store.turns("c").last()
        assertEquals(listOf("child-1"), saved.deskTasks)
        assertNull(saved.note)
    }

    // Turns written into this session during a call are known to the foreground the next time a message is sent on the chat page (using the same session record as when the call was opened), and what was said during the call also counts as the user's own words
    @Test fun nextSendKnowsTheTurnsACallWrote() = runTest {
        val made = mutableListOf<ScriptBrain>()
        val results = mutableListOf<JsonObject?>()
        val h = harness(null, brains = {
            ScriptBrain({ text, ctx ->
                if (text == "就按电话里说的办") results += ctx.callTool(DeskTools.DISPATCH, dispatch("帮我订后天的日料", "订日料"))
                ctx.say("好。")
            }).also { made += it }
        })
        h.vm.openConversation("c")
        h.vm.pageShown(true)
        runCurrent()
        assertTrue(h.vm.send("你好", ok))
        runCurrent()
        // Made a call: the call attaches to the front desk, writes back two sentences, then hangs up
        val call = h.desk("c").attach(object : DeskSurface {
            override suspend fun deliver(report: DeskReport) = true
        })
        h.store.append("c", Turn("帮我订后天的日料", "好,我让后面去订。", DeskTurn.STATUS))
        runCurrent()
        call.close()
        runCurrent()
        assertTrue(h.vm.send("就按电话里说的办", ok))
        runCurrent()
        val seeded = made.last { it.replies.isNotEmpty() }.seeded.flatten()
        assertTrue(seeded.map { it.userText }.toString(), seeded.any { it.userText == "帮我订后天的日料" })
        assertEquals("started", results.single()!!["status"].toString().trim('"'))
        assertEquals(listOf("帮我订后天的日料"), h.port.dispatched)
    }

    // The front-desk model changed in settings: the next sentence uses the new one, and earlier words are still carried along
    @Test fun nextSendUsesTheModelChosenSinceTheLastOne() = runTest {
        var model = "A"
        val made = mutableListOf<Pair<String, ScriptBrain>>()
        val h = harness(null, brains = {
            val name = model
            ScriptBrain({ _, ctx -> ctx.say("$name 回") }).also { made += name to it }
        })
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("第一句", ok))
        runCurrent()
        model = "B"
        assertTrue(h.vm.send("第二句", ok))
        runCurrent()
        assertEquals(listOf("A 回", "B 回"), h.vm.ui.value.exchanges.map { it.deskReply })
        val b = made.filter { it.first == "B" }.map { it.second }.single { it.replies.isNotEmpty() }
        assertEquals(listOf("第二句"), b.replies)
        assertTrue(b.seeded.flatten().any { it.userText == "第一句" && it.outcome == "A 回" })
        assertTrue(made.filter { it.first == "A" }.none { "第二句" in it.second.replies })
    }

    // The first sentence of a new conversation through the front desk: it starts a title just like a directly started task (while this round has not been persisted yet), and later sentences do not
    @Test fun theFirstDeskTurnNamesTheConversation() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("好。") })
        val titled = mutableListOf<Triple<String, String, Int>>()
        lateinit var h: Harness
        h = harness(brain, title = { id, first -> titled += Triple(id, first, h.store.turns(id).size) })
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("帮我查明天的天气", ok))
        runCurrent()
        assertTrue(h.vm.send("后天呢", ok))
        runCurrent()
        assertEquals(listOf(Triple("c", "帮我查明天的天气", 0)), titled)
    }

    @Test fun deskBrainReceivesPendingChoiceBeforeAcceptedSidecarCommit() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        val catalog = object : MainModelCatalog {
            override val changes = MutableSharedFlow<Unit>()
            override fun options() = listOf(MainModelOption(choice, "selected"))
            override fun usable(value: ModelChoice?) = value?.takeIf { it == choice }
            override fun label(value: ModelChoice) = "selected"
            override fun globalLabel() = "global"
            override fun isGroup(value: ModelChoice) = false
        }
        var received: ModelChoice? = null
        var sidecarExistedDuringBrain = false
        val h = harness(null, store = store, mainModels = catalog, brains = { override ->
            received = override
            sidecarExistedDuringBrain = tmp.root.walkTopDown().any { it.name.endsWith(".settings.json") }
            ScriptBrain({ _, ctx -> ctx.say("好。") })
        })
        h.vm.chooseMainModel(choice)

        assertTrue(h.vm.send("用选中的模型", ok))
        runCurrent()

        val id = h.vm.ui.value.conversationId!!
        assertEquals(choice, received)
        assertFalse(sidecarExistedDuringBrain)
        assertEquals(choice, store.settings(id).main)
    }

    @Test fun conversationChoiceSatisfiesOnlyTheNoModelGate() = runTest {
        val choice = ModelChoice.Model("cfg-selected")
        var received: ModelChoice? = null
        val h = harness(null, mainModels = catalog(choice), brains = { override ->
            received = override
            ScriptBrain({ _, ctx -> ctx.say("好。") })
        })
        h.vm.chooseMainModel(choice)
        val noGlobalMain = Prerequisites.check(ready, hasMainModel = false)

        val sent = h.vm.send("用本对话的模型", noGlobalMain)
        runCurrent()

        assertEquals(choice, received)
        assertTrue(sent)
        assertTrue(h.vm.ui.value.blocked.orEmpty().isEmpty())
    }

    @Test fun invalidConversationChoiceKeepsTheNoModelGate() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val valid = ModelChoice.Model("cfg-selected")
        assertTrue(store.setSettings("c", ConversationSettings(ModelChoice.Model("cfg-missing"))))
        var brainCalled = false
        val h = harness(null, store = store, mainModels = catalog(valid), brains = {
            brainCalled = true
            ScriptBrain({ _, _ -> })
        })
        h.vm.openConversation("c")
        h.vm.input("不能使用失效模型")
        val noGlobalMain = Prerequisites.check(ready, hasMainModel = false)

        assertFalse(h.vm.send(h.vm.ui.value.input, noGlobalMain))

        assertFalse(brainCalled)
        assertEquals(listOf<Problem>(Problem.NoModel), h.vm.ui.value.blocked)
        assertEquals("不能使用失效模型", h.vm.ui.value.input)
    }

    @Test fun immediateSharedDraftKeepsPendingChoiceForActualSend() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        var received: ModelChoice? = null
        val h = harness(null, store = store, mainModels = catalog(choice),
            sharedDrafts = SharedDraftStore(tmp.newFolder()), brains = { override ->
                received = override
                ScriptBrain({ _, ctx -> ctx.say("好。") })
            })
        h.vm.chooseMainModel(choice)

        assertTrue(h.vm.openSharedDraft(SharedDraft("", "分享的文字"), inCurrentConversation = true))
        val sent = h.vm.send("分享的文字", ok)
        runCurrent()

        assertEquals(choice, received)
        assertTrue(sent)
        assertEquals(choice, h.vm.ui.value.mainModel.override)
        assertEquals(choice, store.settings(h.vm.ui.value.conversationId!!).main)
    }

    @Test fun confirmedSharedDraftReplacementKeepsPendingChoiceForActualSend() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        var received: ModelChoice? = null
        val h = harness(null, store = store, mainModels = catalog(choice),
            sharedDrafts = SharedDraftStore(tmp.newFolder()), brains = { override ->
                received = override
                ScriptBrain({ _, ctx -> ctx.say("好。") })
            })
        h.vm.chooseMainModel(choice)
        assertTrue(h.vm.openSharedDraft(SharedDraft("", "原有分享"), inCurrentConversation = true))

        assertTrue(h.vm.openSharedDraft(SharedDraft("", "确认替换的分享"), inCurrentConversation = true))
        assertEquals("确认替换的分享", h.vm.ui.value.pendingSharedDraft?.text)
        assertTrue(h.vm.confirmPendingSharedDraft())
        val sent = h.vm.send("确认替换的分享", ok)
        runCurrent()

        assertEquals(choice, received)
        assertTrue(sent)
        assertEquals(choice, h.vm.ui.value.mainModel.override)
        assertEquals(choice, store.settings(h.vm.ui.value.conversationId!!).main)
    }

    @Test fun rejectedFirstDeskSendRetriesWithTheSamePendingChoice() = runTest {
        val storeDir = tmp.newFolder()
        val store = ConversationStore(storeDir)
        val choice = ModelChoice.Model("cfg-selected")
        val received = mutableListOf<ModelChoice?>()
        val h = harness(null, store = store, mainModels = catalog(choice), brains = { override ->
            received += override
            if (received.size == 1) null else ScriptBrain({ _, ctx -> ctx.say("好。") })
        })
        h.vm.chooseMainModel(choice)

        assertFalse(h.vm.send("第一次会被拒绝", ok))
        assertNull(h.vm.ui.value.conversationId)
        assertFalse(storeDir.listFiles().orEmpty().any { it.name.endsWith(".settings.json") })
        val retried = h.vm.send("重试", ok)
        runCurrent()

        assertTrue(retried)
        assertEquals(listOf<ModelChoice?>(choice, choice), received)
        assertEquals(choice, store.settings(h.vm.ui.value.conversationId!!).main)
    }

    @Test fun firstDeskTitleReadsTheAcceptedPendingMainChoice() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        val catalog = object : MainModelCatalog {
            override val changes = MutableSharedFlow<Unit>()
            override fun options() = listOf(MainModelOption(choice, "selected"))
            override fun usable(value: ModelChoice?) = value?.takeIf { it == choice }
            override fun label(value: ModelChoice) = "selected"
            override fun globalLabel() = "global"
            override fun isGroup(value: ModelChoice) = false
        }
        val titled = mutableListOf<ModelChoice?>()
        val brain = ScriptBrain({ _, ctx -> ctx.say("好。") })
        val h = harness(brain, store = store, title = { id, _ -> titled += store.settings(id).main },
            io = Dispatchers.Unconfined, mainModels = catalog)
        h.vm.chooseMainModel(choice)

        assertTrue(h.vm.send("帮我查明天的天气", ok))
        runCurrent()

        val id = h.vm.ui.value.conversationId!!
        assertEquals(listOf<ModelChoice?>(choice), titled)
        assertEquals(choice, store.settings(id).main)
    }

    @Test fun firstDeskAttachmentTitleReadsTheAcceptedPendingMainChoice() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-selected")
        val catalog = object : MainModelCatalog {
            override val changes = MutableSharedFlow<Unit>()
            override fun options() = listOf(MainModelOption(choice, "selected"))
            override fun usable(value: ModelChoice?) = value?.takeIf { it == choice }
            override fun label(value: ModelChoice) = "selected"
            override fun globalLabel() = "global"
            override fun isGroup(value: ModelChoice) = false
        }
        val titled = mutableListOf<ModelChoice?>()
        val brain = ScriptBrain({ _, ctx -> ctx.say("好。") })
        val h = harness(brain, store = store, title = { id, _ -> titled += store.settings(id).main },
            io = Dispatchers.Unconfined, mainModels = catalog)
        h.vm.chooseMainModel(choice)
        val id = h.vm.claimConversation()

        h.vm.desking!!.line(id).sendFiles("看看附件", "看看附件", emptyList(), "附件")
        runCurrent()

        assertEquals(listOf<ModelChoice?>(choice), titled)
        assertEquals(choice, store.settings(id).main)
    }

    // Resending an edited message goes through the same dispatch as sending from the input box: when the original text carries workspace attachments, it is still dispatched as a background task with files (files copied into the child session), not handed to the foreground model
    @Test fun resendingAnEditedMessageWithAttachmentsDispatchesTheFilesLikeANormalSend() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("好。") })
        val inbox = "/workspace/inbox/合同.pdf"
        val copies = mutableListOf<Triple<String, String, List<String>>>()
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> {
                copies += Triple(sourceId, targetId, paths)
                return paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
            }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>): List<RetryAttachmentResult> =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
        }
        val store = ConversationStore(tmp.newFolder())
        val original = ChatReduce.withAttachments("看看合同", listOf(inbox to 12L))
        store.append("c", Turn(original, "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        val h = harness(brain, store = store, branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()
        h.vm.input("草稿里别的话")

        assertTrue(h.vm.startEditMessage(0))
        assertEquals("看看合同", h.vm.ui.value.input)
        h.vm.input("把这份合同的付款条款找出来")
        assertTrue(h.vm.saveEditAndResend(ok))
        runCurrent()

        // The file is copied into the new task's child session; what is handed to the background is the edited words plus the file line; the foreground model did not reply to this message
        assertEquals(listOf(Triple("c", "child-1", listOf(inbox))), copies)
        val words = h.port.dispatched.single()
        assertTrue(words, words.startsWith("把这份合同的付款条款找出来") && inbox in words)
        assertTrue(brain.replies.isEmpty())
        // The bubble still carries the attachment, the pre-edit version is kept, and after resending it is no longer marked "edited but not resent"; the input box returns to the pre-edit draft
        val row = h.vm.ui.value.exchanges.single()
        assertTrue(inbox in row.goal)
        assertEquals(listOf("child-1"), row.deskTasks)
        assertEquals(listOf(original), row.editHistory)
        assertFalse(row.edited)
        assertEquals("草稿里别的话", h.vm.ui.value.input)
        val saved = h.store.turns("c").single()
        assertTrue(inbox in saved.userText)
        assertEquals(listOf(original), saved.editHistory)
        assertFalse(saved.edited)
    }

    // Edited words drop the mini-app page value marks just like sending from the input box; saving alone marks it "edited", and after tapping "Resend" under the bubble the mark is cleared while the pre-edit version is kept
    @Test fun editedWordsDropPageValueMarksAndResendClearsTheEditedMark() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("好。") })
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn("查天气", "晴。", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        val h = harness(brain, store = store)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.startEditMessage(0))
        h.vm.input("查${PageValues.OPEN}北京${PageValues.CLOSE}的天气")
        assertTrue(h.vm.saveEditOnly())
        val saved = h.vm.ui.value.exchanges.single()
        assertEquals("查北京的天气", saved.goal)
        assertTrue(saved.edited)
        assertEquals("查北京的天气", h.store.turns("c").single().userText)

        assertTrue(h.vm.resendEditedTurn(0, ok))
        runCurrent()
        assertEquals(listOf("查北京的天气"), brain.replies)
        val row = h.vm.ui.value.exchanges.single()
        assertFalse(row.edited)
        assertEquals(listOf("查天气"), row.editHistory)
        assertFalse(h.store.turns("c").single().edited)
    }

    // Resend after edit: the attachment from the original message is no longer in the workspace → no task is dispatched; this turn and the later turns are still there, the foreground model hasn't replied either, so it stays in edit state and names the file
    @Test fun resendingAnEditedMessageWhoseAttachmentIsGoneKeepsTheLaterTurns() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("好。") })
        val inbox = "/workspace/inbox/合同.pdf"
        val original = ChatReduce.withAttachments("看看合同", listOf(inbox to 12L))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.MISSING) }
        }
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn(original, "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        store.append("c", Turn("后来的一句", "好。", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "2", atMs = 2L))
        val h = harness(brain, store = store, branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.startEditMessage(0))
        h.vm.input("把付款条款找出来")
        assertTrue(h.vm.saveEditAndResend(ok))
        runCurrent()

        // Both the store and the UI still show the original two turns; no subtask was dispatched and the foreground model did not reply
        assertEquals(listOf(original, "后来的一句"), h.store.turns("c").map { it.userText })
        assertEquals(listOf(original, "后来的一句"), h.vm.ui.value.exchanges.map { it.goal })
        assertTrue(h.port.dispatched.isEmpty())
        assertTrue(brain.replies.isEmpty())
        // Still in editing state; above the input box, the file that could not be added is named
        assertEquals(0, h.vm.ui.value.editing?.turnIndex)
        assertEquals("把付款条款找出来", h.vm.ui.value.input)
        assertEquals(listOf("合同.pdf"), h.vm.ui.value.rejectedAttachments.map { it.name })
    }

    // Clicking "Resend" under the bubble after saving only is the same entry point: with the attachment gone it likewise doesn't send, and the edited text and later turns are kept
    @Test fun resendingFromTheBubbleWhoseAttachmentIsGoneKeepsTheSavedEdit() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("好。") })
        val inbox = "/workspace/inbox/合同.pdf"
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.MISSING) }
        }
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn(ChatReduce.withAttachments("看看合同", listOf(inbox to 12L)), "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        store.append("c", Turn("后来的一句", "好。", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "2", atMs = 2L))
        val h = harness(brain, store = store, branchWorkspace = workspace)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.startEditMessage(0))
        h.vm.input("把付款条款找出来")
        assertTrue(h.vm.saveEditOnly())
        assertTrue(h.vm.resendEditedTurn(0, ok))
        runCurrent()

        val edited = ChatReduce.withAttachments("把付款条款找出来", listOf(inbox to 12L))
        assertEquals(listOf(edited, "后来的一句"), h.store.turns("c").map { it.userText })
        assertEquals(listOf(edited, "后来的一句"), h.vm.ui.value.exchanges.map { it.goal })
        assertTrue(h.port.dispatched.isEmpty())
        assertTrue(brain.replies.isEmpty())
        assertEquals(listOf("合同.pdf"), h.vm.ui.value.rejectedAttachments.map { it.name })
    }

    // Before editing, the input box already holds an attachment: after a turn with an attachment is resent successfully, the pre-edit text and attachment are put back exactly as they were
    @Test fun resendingAnEditedMessageKeepsTheAttachmentTypedBeforeTheEdit() = runTest {
        val brain = ScriptBrain({ _, ctx -> ctx.say("好。") })
        val inbox = "/workspace/inbox/合同.pdf"
        val typed = "/workspace/inbox/草稿.txt"
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? = null
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 12L) }
        }
        val store = ConversationStore(tmp.newFolder())
        store.append("c", Turn(ChatReduce.withAttachments("看看合同", listOf(inbox to 12L)), "", DeskTurn.STATUS, runId = DeskTurn.RUN_PREFIX + "1", atMs = 1L))
        val h = harness(brain, store = store, branchWorkspace = workspace,
            importAttachments = { _, _ -> ImportResult(listOf(typed to 3L), emptyList()) })
        h.vm.openConversation("c")
        runCurrent()
        h.vm.attach(listOf("content://x/草稿.txt"))
        runCurrent()
        val typedAttachments = h.vm.ui.value.attachments
        assertEquals(1, typedAttachments.size)
        h.vm.input("草稿里别的话")

        assertTrue(h.vm.startEditMessage(0))
        assertTrue(h.vm.ui.value.attachments.isEmpty())
        h.vm.input("把这份合同的付款条款找出来")
        assertTrue(h.vm.saveEditAndResend(ok))
        runCurrent()

        assertEquals(1, h.port.dispatched.size)
        assertEquals("草稿里别的话", h.vm.ui.value.input)
        assertEquals(typedAttachments, h.vm.ui.value.attachments)
        assertNull(h.vm.ui.value.editing)
    }

    // The foreground extracted a fragment (with "don't" removed): what goes to the backend is still the user's whole sentence, not that fragment
    @Test fun aFragmentReachesTheBackendAsTheWholeMessage() = runTest {
        val brain = ScriptBrain({ _, ctx ->
            ctx.callTool(DeskTools.DISPATCH, dispatch("删除那些照片", "看照片"))
            ctx.say("好。")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("不要删除那些照片，先帮我看看有多少张", ok))
        runCurrent()
        assertEquals(listOf("不要删除那些照片，先帮我看看有多少张"), h.port.dispatched)
        assertFalse(h.port.dispatched.contains("删除那些照片"))
    }

    // A report round was not opened by the user: the front desk must not use the user's earlier words to answer for him, add words, dispatch, or cancel; it can only speak to him
    @Test fun aReportTurnCannotActOnEarlierWords() = runTest {
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain(
            { text, ctx ->
                ctx.callTool(DeskTools.DISPATCH, dispatch(text, "打开应用"))
                ctx.say("好。")
            },
            { _, ctx ->
                results += ctx.callTool(DeskTools.ANSWER, buildJsonObject { put("task_id", "child-1"); put("words", "计算器") })
                results += ctx.callTool(DeskTools.ADD, buildJsonObject { put("task_id", "child-1"); put("words", "时钟都行") })
                results += ctx.callTool(DeskTools.DISPATCH, dispatch("打开计算器或者时钟都行", "再开一个"))
                results += ctx.callTool(DeskTools.CANCEL, buildJsonObject { put("task_id", "child-1"); put("words", "打开计算器") })
                ctx.say("它问你打开哪一个。")
            },
        )
        val h = harness(brain)
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("打开计算器或者时钟都行", ok))
        runCurrent()
        // Failure is spoken by the front desk (problems needing your attention get a problem card, bypassing the front desk)
        h.port.states.getValue("child-1").value = TaskState.Failed("不知道打开哪一个", com.wangzan101.mika.core.agent.FailKind.GaveUp)
        runCurrent()
        assertEquals(1, brain.notices.size)
        assertEquals(List(4) { "rejected" }, results.map { it!!["status"].toString().trim('"') })
        assertTrue(h.port.answered.isEmpty())
        assertTrue(h.port.cancelled.isEmpty())
        assertEquals(listOf("打开计算器或者时钟都行"), h.port.dispatched)
    }

    // Cancellation only counts the words in the user's current round: "do not book it" was said earlier, this round asks something else, and the front desk must not use that sentence to stop the task
    @Test fun cancelNeedsWhatTheUserJustSaid() = runTest {
        val results = mutableListOf<JsonObject?>()
        val brain = ScriptBrain({ text, ctx ->
            when (text) {
                "帮我订明天的日料" -> ctx.callTool(DeskTools.DISPATCH, dispatch(text, "订日料"))
                else -> results += ctx.callTool(DeskTools.CANCEL, buildJsonObject { put("task_id", "child-1"); put("words", "别订了") })
            }
            ctx.say("好。")
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("帮我订明天的日料", ok))
        assertTrue(h.vm.send("别订了", ok))
        assertTrue(h.vm.send("明天天气怎么样", ok))
        runCurrent()
        assertEquals(listOf("ok", "rejected"), results.map { it!!["status"].toString().trim('"') })
        assertEquals(listOf("child-1"), h.port.cancelled)
    }

    @Test fun deletingConversationDiscardsStreamingAndQueuedReplies() = runTest {
        for (bulk in listOf(false, true)) {
            val gate = CompletableDeferred<Unit>()
            val requests = mutableListOf<String>()
            val model = object : StreamingChatModel {
                override val name = "desk-model"
                override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false)
                override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("Unexpected follow-through check")
                override suspend fun completeStreaming(
                    system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
                ): ModelReply {
                    if (messages.last().role == Role.Tool) return ModelReply(emptyList(), StopReason.EndTurn, null)
                    val text = messages.last().parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                    requests += text
                    if (text == "first") {
                        onText("partial")
                        gate.await()
                        return ModelReply(emptyList(), StopReason.EndTurn, null)
                    }
                    val args = dispatch(text, "queued task").toString()
                    return ModelReply(listOf(Part.ToolCall("queued-call", DeskTools.DISPATCH, args)), StopReason.ToolUse, null)
                }
            }
            val specs = DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec)
            val h = harness(null, brains = { LlmBrain(model, "You are Claire", specs) })
            h.store.append("other", Turn("prior", "ok", DeskTurn.STATUS))
            h.vm.newConversation()
            val id = requireNotNull(h.vm.ui.value.conversationId)
            if (bulk) {
                h.store.append(id, Turn("history A", "reply A", DeskTurn.STATUS))
                h.store.append("extra", Turn("also selected", "ok", DeskTurn.STATUS))
            }
            runCurrent()
            assertTrue(h.vm.send("first", ok))
            runCurrent()
            assertEquals("partial", h.vm.ui.value.exchanges.last().deskReply)
            assertTrue(h.vm.send("queued", ok))
            assertEquals(listOf("first"), requests)

            h.openDrawerConversation("other")
            if (bulk) {
                val selected = drawerSelectableIds(h.drawer(), emptyList(), archivedView = false).intersect(setOf("extra", id))
                assertEquals(setOf("extra", id), selected)
                h.vm.deleteConversations(selected)
            } else {
                val row = h.drawer().running.single { it.id == id }
                h.vm.deleteConversation(requireNotNull(row.id))
            }
            h.vm.openConversation(id)
            assertEquals("other", h.vm.ui.value.conversationId)
            assertEquals(listOf("prior"), h.vm.ui.value.exchanges.map { it.goal })
            assertTrue(h.drawer().running.isEmpty())
            runCurrent()
            gate.complete(Unit)
            runCurrent()

            assertEquals("Model requests and task dispatches after deleting A",
                listOf("first") to emptyList<String>(), requests to h.port.dispatched)
            assertTrue(h.store.turns(id).isEmpty())
            assertTrue(h.vm.pendingReplyTitles.value.isEmpty())
            assertTrue(h.drawer().running.isEmpty())
            assertEquals("other", h.drawer().recent.single().id)
        }
    }

    /** Deleting a project works like deleting a single message / a batch: the text awaiting a reply is discarded on confirmation. If tasks are still running in the project, deletion waits for them to finish (up to 15 seconds) before removing the conversation; messages queued during that window must not request the model or dispatch tasks. */
    @Test fun deletingProjectDiscardsStreamingAndQueuedReplies() = runTest {
        val gate = CompletableDeferred<Unit>()
        val requests = mutableListOf<String>()
        val model = object : StreamingChatModel {
            override val name = "desk-model"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("Unexpected follow-through check")
            override suspend fun completeStreaming(
                system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
            ): ModelReply {
                if (messages.last().role == Role.Tool) return ModelReply(emptyList(), StopReason.EndTurn, null)
                val text = messages.last().parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
                requests += text
                if (text == "first") {
                    onText("partial")
                    gate.await()
                    return ModelReply(emptyList(), StopReason.EndTurn, null)
                }
                return ModelReply(listOf(Part.ToolCall("queued-call", DeskTools.DISPATCH, dispatch(text, "queued task").toString())), StopReason.ToolUse, null)
            }
        }
        val specs = DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec)
        val h = harness(null, brains = { LlmBrain(model, "You are Claire", specs) })
        h.store.append("other", Turn("prior", "ok", DeskTurn.STATUS))
        h.vm.newConversation()
        val id = requireNotNull(h.vm.ui.value.conversationId)
        h.store.append(id, Turn("history A", "reply A", DeskTurn.STATUS))
        assertTrue(h.store.setProject(id, "project"))
        runCurrent()
        assertTrue(h.vm.send("first", ok))
        runCurrent()
        assertTrue(h.vm.send("queued", ok))
        assertEquals(listOf("first"), requests)

        h.openDrawerConversation("other")
        h.vm.deleteProject("project")
        h.vm.openConversation(id)
        assertEquals("other", h.vm.ui.value.conversationId)
        runCurrent()
        gate.complete(Unit)
        runCurrent()

        assertEquals("Model requests and task dispatches after deleting the project",
            listOf("first") to emptyList<String>(), requests to h.port.dispatched)
        assertTrue(h.drawer().running.isEmpty())
    }

    @Test fun lateReplyDoesNotMixWithNewHistoryAndSwitchingAwayStillSaves() = runTest {
        val gate = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ text, ctx ->
            if (text == "old") {
                ctx.callTool(DeskTools.DISPATCH, dispatch(text, "started task"))
                withContext(NonCancellable) { gate.await() }
            }
            ctx.say("done:$text")
        })
        val h = harness(brain)
        h.store.append("c", Turn("prior", "ok", DeskTurn.STATUS))
        h.store.append("other", Turn("prior B", "ok", DeskTurn.STATUS))
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("old", ok))
        runCurrent()
        assertEquals(listOf("old"), h.port.dispatched)
        h.openDrawerConversation("other")
        h.vm.deleteConversation("c")
        runCurrent()
        assertTrue(h.vm.send("B", ok))

        // The scheduled task leaves its result again under the original id; the user says one more thing and then switches away.
        h.store.append("c", Turn("scheduled", "ok", "succeeded"), runEpoch = h.store.epoch("c"))
        runCurrent()
        h.vm.openConversation("c")
        assertEquals(listOf("scheduled"), h.vm.ui.value.exchanges.map { it.goal })
        assertTrue(h.vm.send("new", ok))
        h.openDrawerConversation("other")
        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf("old", "B", "new"), brain.replies)
        assertEquals(listOf("prior B", "B"), h.store.turns("other").map { it.userText })
        assertEquals(listOf("old"), h.port.dispatched)
        assertTrue(h.port.cancelled.isEmpty())
        assertEquals(listOf("scheduled", "new"), h.store.turns("c").map { it.userText })
        h.vm.openConversation("c")
        assertEquals(listOf("scheduled", "new"), h.vm.ui.value.exchanges.map { it.goal })
    }

    @Test fun stoppingQueuedRepliesKeepsSentMessagesInOrder() = runTest {
        val gate = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ _, ctx -> ctx.say("partial"); gate.await() })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("first", ok))
        runCurrent()
        listOf("second", "third", "fourth").forEach { assertTrue(h.vm.send(it, ok)) }
        runCurrent()

        h.vm.stopAll()
        runCurrent()

        val expected = listOf("first", "second", "third", "fourth")
        assertEquals(expected, h.store.turns("c").map { it.userText })
        assertEquals(listOf("partial", "", "", ""), h.store.turns("c").map { it.outcome })
        assertEquals(listOf("first"), brain.replies)
        assertTrue(h.vm.ui.value.exchanges.all { it.status is ExchangeStatus.Done })
        h.vm.openConversation("other")
        runCurrent()
        h.vm.openConversation("c")
        runCurrent()
        assertEquals(expected, h.vm.ui.value.exchanges.map { it.goal })
    }

    @Test fun stoppingImmediatelyStillSavesEverySentMessage() = runTest {
        val brain = ScriptBrain({ _, _ -> error("A stopped reply must not reach the model") })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        listOf("first", "second", "third").forEach { assertTrue(h.vm.send(it, ok)) }
        h.vm.stopAll()
        runCurrent()

        assertEquals(listOf("first", "second", "third"), h.store.turns("c").map { it.userText })
        assertTrue(brain.replies.isEmpty())
        assertTrue(h.vm.ui.value.exchanges.all { it.status is ExchangeStatus.Done })
    }

    @Test fun stoppingAnAnswerSavesItsPartialReplyAndTaskExactlyOnce() = runTest {
        val gate = CompletableDeferred<Unit>()
        val brain = ScriptBrain({ text, ctx ->
            ctx.callTool(DeskTools.DISPATCH, dispatch(text, "task"))
            ctx.say("partial")
            gate.await()
        })
        val h = harness(brain)
        h.vm.openConversation("c")
        runCurrent()
        assertTrue(h.vm.send("work", ok))
        runCurrent()
        h.vm.stopAll()
        runCurrent()

        val saved = h.store.turns("c").single()
        assertEquals("work", saved.userText)
        assertEquals("partial", saved.outcome)
        assertEquals(listOf("child-1"), saved.deskTasks)
        assertEquals(h.vm.ui.value.exchanges.single().runId, saved.runId)
    }

    // Even when the parent conversation's first turn has not been persisted yet, the task entry should still return to the conversation that started the task.
    @Test fun openingAChildConversationOpensItsParent() = runTest {
        val h = harness(ScriptBrain({ _, _ -> }))
        h.store.setDeskParent("child-9", "c")
        h.vm.openConversation("child-9")
        runCurrent()
        assertEquals("c", h.vm.ui.value.conversationId)
    }

    private fun completedDeskTask(store: ConversationStore) {
        store.setDeskParent("child", "parent")
        store.append("parent", Turn("查一下车次", "我让后台去查了", DeskTurn.STATUS, deskTasks = listOf("child")))
        store.append("child", Turn("查询明早车次", "最早一班七点发车", "succeeded"))
    }

    private fun deleter(store: ConversationStore) = ConversationDeleter(
        store, MutableStateFlow(emptyList()), cancelTasks = {}, schedulesOf = { emptyList() },
        deleteWorkspace = {}, io = EmptyCoroutineContext,
    )

    private suspend fun deleteParent(store: ConversationStore) {
        val deleter = deleter(store)
        assertEquals(1, deleter.impact("parent").keptChildren)
        deleter.delete("parent")
        assertEquals("parent", store.deskParent("child"))
    }

    @Test fun retainedChildOpensItsSavedHistoryFromTheDrawer() = runTest {
        val h = harness(null)
        completedDeskTask(h.store)
        deleteParent(h.store)
        val row = h.store.list().single()
        assertEquals("child", row.id)
        assertEquals("最早一班七点发车", h.store.turns(row.id).single().outcome)

        h.vm.openConversation(row.id)

        assertEquals("child", h.vm.ui.value.conversationId)
        val exchange = h.vm.ui.value.exchanges.single()
        assertEquals("查询明早车次", exchange.goal)
        assertEquals("最早一班七点发车", (exchange.status as ExchangeStatus.Done).answer)
    }

    @Test fun retainedChildBodyHitOpensAtItsMessageAfterRestart() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        completedDeskTask(store)
        deleteParent(store)
        val h = harness(null, store = ConversationStore(dir))
        val hit = h.store.search.search("七点发车", h.store.list(includeArchived = true)).hits.single()
        assertEquals("child", hit.id)
        assertFalse(hit.inTitle)
        assertEquals(ChatTarget.Status(0), hit.target)

        h.vm.openConversationAt(hit.id, requireNotNull(hit.target))

        assertEquals("child", h.vm.ui.value.conversationId)
        assertEquals("child", h.vm.jump.value?.conversationId)
        assertEquals(hit.target, h.vm.jump.value?.target)
        val exchange = h.vm.ui.value.exchanges.single()
        assertEquals("最早一班七点发车", (exchange.status as ExchangeStatus.Done).answer)
    }

    @Test fun completedChildStillNavigatesToItsSavedParentAfterRestart() = runTest {
        val dir = tmp.newFolder()
        completedDeskTask(ConversationStore(dir))
        val h = harness(null, store = ConversationStore(dir))
        assertEquals(listOf("parent"), h.store.list().map { it.id })

        h.vm.openConversation("child")

        assertEquals("parent", h.vm.ui.value.conversationId)
        assertEquals("查一下车次", h.vm.ui.value.exchanges.single().goal)
    }

    @Test fun deskReplyAndNoticeMeterTokensAndContextIntoConversation() = runTest {
        var stepCall = 0
        val model = object : StreamingChatModel {
            override val name = "desk-model"
            override val capabilities = Capabilities(toolCalls = true, vision = false, contextTokens = 64_000, reasoning = false)
            override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>) = error("unused")
            override suspend fun completeStreaming(
                system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
            ): ModelReply = when (++stepCall) {
                1 -> ModelReply(
                    listOf(Part.ToolCall("call-1", DeskTools.DISPATCH, """{"words":"帮我订票","title":"订票"}""")),
                    StopReason.ToolUse, Usage(100, 12, 80, cacheReported = true),
                )
                2 -> {
                    onText("好，我让后面去订。")
                    ModelReply(listOf(Part.Text("好，我让后面去订。")), StopReason.EndTurn, Usage(120, 10, 100, cacheReported = true))
                }
                else -> {
                    onText("没订成，缺少时间。")
                    ModelReply(listOf(Part.Text("没订成，缺少时间。")), StopReason.EndTurn, Usage(80, 8, 20, cacheReported = true))
                }
            }
        }.metered(UsageSource("p1", "Provider", "desk-model", UsagePurpose.Main), UsageSink { _, _ -> })
        val specs = DeskTools.specs(DeskToolSet.User).map(LlmBrain::toolSpec)
        val h = harness(null, brains = { LlmBrain(model, "You are Claire", specs) })
        h.vm.pageShown(true)
        h.vm.openConversation("c")
        runCurrent()

        assertTrue(h.vm.send("帮我订票", ok))
        runCurrent()
        val afterReply = h.store.usageSnapshot("c")
        assertEquals(220L, afterReply.input)
        assertEquals(22L, afterReply.output)
        assertEquals(180L, afterReply.cached)
        assertEquals("desk-model", afterReply.latest?.model)
        assertEquals(2, afterReply.latest?.step)
        assertEquals(64_000, afterReply.latest?.window)
        assertTrue(afterReply.latest!!.instructions > 0)
        assertTrue(afterReply.latest!!.dialogue > 0)
        assertTrue(afterReply.latest!!.toolsAndMedia > 0)

        h.port.states.getValue("child-1").value = TaskState.Failed("缺少时间", com.wangzan101.mika.core.agent.FailKind.GaveUp)
        runCurrent()
        val afterNotice = h.store.usageSnapshot("c")
        assertEquals(300L, afterNotice.input)
        assertEquals(30L, afterNotice.output)
        assertEquals(200L, afterNotice.cached)
        assertEquals(200.0 / 300.0, afterNotice.cacheRate!!, 0.0001)
        assertEquals(1, afterNotice.latest?.step)
        assertTrue(afterNotice.latest!!.runtime > 0)
    }
}
