package com.wangzan101.mika.chat.ui

import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.task.TaskGate

import com.wangzan101.mika.cap.sandbox.AttachmentFailure
import com.wangzan101.mika.cap.sandbox.AttachmentFailureReason
import com.wangzan101.mika.cap.sandbox.AttachmentLimits
import com.wangzan101.mika.cap.sandbox.Attachments
import com.wangzan101.mika.cap.sandbox.ImportResult
import com.wangzan101.mika.cap.sandbox.JVM_GATE
import com.wangzan101.mika.cap.sandbox.SandboxDirs
import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.cap.sandbox.WorkspaceKey
import com.wangzan101.mika.chat.AndroidBranchWorkspace
import com.wangzan101.mika.chat.BranchCopyResult
import com.wangzan101.mika.chat.BranchOrigin
import com.wangzan101.mika.chat.BranchWorkspace
import com.wangzan101.mika.chat.RetryAttachmentResult
import com.wangzan101.mika.chat.RetryAttachmentStatus
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.CurrentChat
import com.wangzan101.mika.chat.DeleteBatch
import com.wangzan101.mika.chat.KeptFiles
import com.wangzan101.mika.chat.SharedDraft
import com.wangzan101.mika.chat.SharedDraftAttachment
import com.wangzan101.mika.chat.SharedDraftStore
import com.wangzan101.mika.task.ConfirmationNotifier
import com.wangzan101.mika.core.agent.FailKind
import com.wangzan101.mika.core.agent.GateReason
import com.wangzan101.mika.core.agent.GeneratedAudio
import com.wangzan101.mika.core.agent.GeneratedPhoto
import com.wangzan101.mika.core.agent.GeneratedVideo
import com.wangzan101.mika.core.workspace.SandboxTree
import com.wangzan101.mika.core.agent.QuoteMessage
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.core.safety.gate.ConfirmationRequest
import com.wangzan101.mika.core.safety.gate.IrrevAction
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.remote.RemoteTaskService
import com.wangzan101.mika.core.run.record.RunEvent
import com.wangzan101.mika.settings.AccessibilityState
import com.wangzan101.mika.settings.ModelChoice
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.settings.Problem
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.settings.SystemStatus
import com.wangzan101.mika.takeover.Takeover
import com.wangzan101.mika.task.SteerNote
import com.wangzan101.mika.task.SteerState
import com.wangzan101.mika.task.QueuedFollowUp
import com.wangzan101.mika.task.QueuedSource
import com.wangzan101.mika.chat.ui.PipPhysics.Corner
import com.wangzan101.mika.core.agent.AttachedPage
import com.wangzan101.mika.core.screen.user.UserScreenMessage
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import com.wangzan101.mika.files.ui.LibraryAttachmentResult
import com.wangzan101.mika.files.ui.LibraryFileHandle
import com.wangzan101.mika.files.ui.LibraryStaged
import com.wangzan101.mika.settings.ui.models.Page
import com.wangzan101.mika.settings.ui.models.refresh

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelTest {
    @get:Rule val texts = ChineseTexts()

    @get:Rule val tmp = TemporaryFolder()

    @Test fun readAloudReportsFailureAndAllowsRetry() = runTest {
        val errors = mutableListOf<String>()
        var attempts = 0
        val media = com.wangzan101.mika.media.ChatMedia(com.wangzan101.mika.MikaApp())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            speakText = { text -> media.speak(text) { if (++attempts == 1) throw java.io.IOException("offline") } },
            voiceFailed = errors::add, shownTask = shown, activeConversations = active)
        vm.speak("你好")
        runCurrent()
        assertEquals(1, errors.size)
        assertTrue(errors.single().contains("offline"))
        vm.speak("再试一次")
        runCurrent()
        assertEquals(2, attempts)
        assertEquals(1, errors.size)
    }

    @Test fun workspaceAudioReportsPlaybackFailureButNotCancellation() = runTest {
        val errors = mutableListOf<String>()
        var attempts = 0
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            playAudio = { _, _ ->
                if (++attempts == 1) throw java.io.IOException("cannot play audio")
                throw kotlinx.coroutines.CancellationException("stopped")
            },
            voiceFailed = errors::add, shownTask = shown, activeConversations = active)
        repeat(2) {
            vm.playAudio("/workspace/out/audio/line.wav", "child")
            runCurrent()
        }
        assertEquals(2, attempts)
        assertTrue(errors.single().contains("cannot play audio"))
    }

    @Test fun readAloudCancellationDoesNotBecomeAPlaybackError() = runTest {
        val errors = mutableListOf<String>()
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            speakText = { throw kotlinx.coroutines.CancellationException("stopped") },
            voiceFailed = errors::add, shownTask = shown, activeConversations = active)
        vm.speak("你好")
        runCurrent()
        assertTrue(errors.isEmpty())
    }

    private val state = MutableStateFlow<TaskState>(TaskState.Idle)
    private val stage = MutableStateFlow(Takeover.Stage.None)
    private val calls = mutableListOf<String>()
    private val acts = MutableStateFlow<List<RunEvent.Activity>>(emptyList())
    private val steerFlow = MutableStateFlow<List<SteerNote>>(emptyList())
    private val followUpFlow = MutableStateFlow<List<QueuedFollowUp>>(emptyList())
    private val steerIds = mutableListOf<String>()
    private var canWithdraw = true
    private var queueSaveSucceeds = true
    private val queueStartIfIdle = mutableListOf<Boolean>()
    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) { calls += "start:$goal"; startedIn = conversationId }
        override fun steer(conversationId: String, messageId: String, text: String) { calls += "steer:$text"; steerIds += messageId }
        override fun enqueueFollowUp(conversationId: String, messageId: String, text: String, startIfIdle: Boolean): Boolean {
            calls += "queue:$text"; steerIds += messageId; queueStartIfIdle += startIfIdle
            if (!queueSaveSucceeds) return false
            followUpFlow.value = followUpFlow.value + QueuedFollowUp(messageId, conversationId, text)
            return true
        }
        override fun cancelFollowUp(conversationId: String, messageId: String): Boolean {
            calls += "cancelQueued:$messageId"
            followUpFlow.value = followUpFlow.value.filterNot { it.id == messageId }
            return true
        }
        override fun drainFollowUps(conversationId: String) { calls += "drain:$conversationId" }
        override fun withdrawSteer(conversationId: String, messageId: String): Boolean {
            calls += "withdraw:$messageId"
            return canWithdraw
        }
        override fun takeOverIn(conversationId: String) { calls += "takeOver" }
        override fun handBackIn(conversationId: String) { calls += "handBack" }
        override fun finishedMyselfIn(conversationId: String) { calls += "finishedMyself" }
        override fun skipIn(conversationId: String) { calls += "skip" }
        override fun show(conversationId: String) { calls += "show:$conversationId" }
        override fun cancelIn(conversationId: String) { calls += "cancel@$conversationId" }
        override fun resumeIn(conversationId: String) { calls += "resume@$conversationId" }
        override fun answerIn(conversationId: String, text: String) { calls += "answer@$conversationId:$text" }
        override fun approveIn(conversationId: String, key: Int) { calls += "approve@$conversationId:$key" }
        override fun declineIn(conversationId: String, key: Int) { calls += "decline@$conversationId:$key" }
        override fun togglePipSoundIn(conversationId: String) { calls += "toggle-sound@$conversationId" }
    }

    private val ready = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)
    private val ok = Prerequisites.check(ready, hasMainModel = true)

    private fun TestScope.vm(store: ConversationStore = ConversationStore(tmp.newFolder())) =
        ChatViewModel(backgroundScope, state, stage, actions, store, appLabel = { if (it == "com.chat") "聊天" else it },
            activities = acts, steers = steerFlow, followUps = followUpFlow, io = testIo(), shownTask = shown, activeConversations = active).also { runCurrent() }

    /** Reads conversations in the background after a save change: in tests it follows the test dispatcher, so it finishes after runCurrent. */
    private fun TestScope.testIo() = UnconfinedTestDispatcher(testScheduler)

    /** Same as [vm], but lets you specify whether this screen is open. */
    private fun TestScope.vmWithScreen(open: MutableStateFlow<Boolean>) =
        ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            appLabel = { if (it == "com.chat") "聊天" else it }, activities = acts, steers = steerFlow,
            screenOpen = open, followUps = followUpFlow, shownTask = shown, activeConversations = active).also { runCurrent() }

    /** The conversation of the most recent task started here; states from [emit] are attributed to it. */
    private var startedIn: String? = null

    /**
     * The service reports a state: like the service, it carries the conversation the task belongs to (the most recent one started here; if none, the one the service is showing; if none, one from elsewhere),
     * registered in the task list while running, removed when it finishes.
     */
    private fun TestScope.emit(s: TaskState) {
        val id = startedIn ?: shown.value?.first ?: "elsewhere"
        val running = s !is TaskState.Succeeded && s !is TaskState.Failed && s != TaskState.Cancelled && s != TaskState.Idle
        if (running && id !in active.value) active.value = active.value + id
        state.value = s
        shown.value = id to s
        if (!running) active.value = active.value - id
        runCurrent()
    }

    /** One more thing actually done is added to the run events. */
    private fun TestScope.did(step: Int, kind: String, tool: String, target: String?, effect: String = "completed", title: String? = null, failed: Boolean = false) {
        acts.value = acts.value + RunEvent.Activity(0, step, kind, tool, target, effect, title = title, failed = failed)
        runCurrent()
    }

    // The notification-reminder turn (Claire writes it straight into the conversation, no task was run): no user bubble, and no run record to open; opening twice on the same day gives two turns, each its own
    @Test fun noticeTurnsHaveNoUserBubbleAndNoRunToOpen() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("talk", Turn("", "我从通知里挑出 1 条", "succeeded", runId = "notice:n1"))
        store.append("talk", Turn("帮我回一下", "已回复", "succeeded", runId = "run-1"))
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), stage, actions, store, sandboxReady = MutableStateFlow(true), io = testIo(), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("talk")
        runCurrent()
        val (notice, reply) = vm.ui.value.exchanges
        assertEquals("", notice.goal)
        assertEquals("notice:n1", notice.runId)
        assertNull(notice.recordedRun)
        assertEquals("我从通知里挑出 1 条", (notice.status as ExchangeStatus.Done).answer)
        assertEquals("run-1", reply.recordedRun)
        // The row count on the page matches what is drawn: a time row first, the reminder turn has only the answer row, and a normal turn has three rows — the user's words, the collapsed task row, and the answer
        assertEquals(1 + 1 + 3, chatItemCount(vm.ui.value.exchanges, kept = null, phoneSetupRow = null, hasBlocked = false))
        // While the conversation is open, another reminder turn is written in: it is appended at the end, earlier turns stay untouched and are not merged
        store.append("talk", Turn("", "我从通知里挑出 2 条", "succeeded", runId = "notice:n2"))
        runCurrent()
        assertEquals(listOf("notice:n1", "run-1", "notice:n2"), vm.ui.value.exchanges.map { it.runId })
        assertEquals(listOf("我从通知里挑出 1 条", "已回复", "我从通知里挑出 2 条"), vm.ui.value.exchanges.map { (it.status as ExchangeStatus.Done).answer })
    }


    @Test fun draftsStayWithTheirConversation() = runTest {
        val vm = ChatViewModel(backgroundScope, MutableStateFlow(TaskState.Idle), stage, actions,
            ConversationStore(tmp.newFolder()), sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.input("draft A")
        vm.quote(QuoteMessage.From.Mika, "answer A")
        vm.attach(listOf("content://files/a.pdf"))
        runCurrent()
        vm.openConversation("b")
        assertEquals("", vm.ui.value.input)
        assertTrue(vm.ui.value.attachments.isEmpty())
        assertNull(vm.ui.value.quote)
        assertTrue(vm.ui.value.attachEnabled)
        vm.input("draft B")
        vm.openConversation("a")
        assertEquals("draft A", vm.ui.value.input)
        assertEquals("answer A", vm.ui.value.quote?.items?.single()?.text)
        assertEquals(listOf("content://files/a.pdf"), vm.ui.value.attachments.map { it.uri })
        vm.openConversation("a")
        assertEquals("draft A", vm.ui.value.input)
        vm.openConversation("b")
        assertEquals("draft B", vm.ui.value.input)
    }

    /** Switching to B while editing a sent message in A: ends A's edit, keeps both drafts, and neither cancelling nor saving applies A's edit state to B. */
    @Test fun switchingConversationsEndsThePreviousEditAndKeepsBothDrafts() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val a = store.newConversation()
        val b = store.newConversation()
        store.append(a, Turn("问题 A", "回答 A", "succeeded"))
        store.append(b, Turn("问题 B", "回答 B", "succeeded"))
        val vm = vm(store)
        vm.openConversation(a)
        vm.input("草稿 A")
        vm.openConversation(b)
        vm.input("草稿 B")
        vm.openConversation(a)
        runCurrent()
        assertEquals("草稿 A", vm.ui.value.input)

        // Enter edit mode in A, then change the text in the edit box a bit
        assertTrue(vm.startEditMessage(0))
        assertEquals(0, vm.ui.value.editing?.turnIndex)
        vm.input("改了一半")

        vm.openConversation(b)
        runCurrent()

        // Switch to B: A's edit ends, B's own draft remains, and the old edit bar is no longer attached to B
        assertEquals(b, vm.ui.value.conversationId)
        assertNull(vm.ui.value.editing)
        assertEquals("草稿 B", vm.ui.value.input)
        // Save-only does not write B's history based on A's stale edit state
        assertFalse(vm.saveEditOnly())
        assertEquals(listOf("问题 B"), store.turns(b).map { it.userText })
        // Cancelling also does not apply A's pre-edit draft to B
        vm.cancelEditMessage()
        assertNull(vm.ui.value.editing)
        assertEquals("草稿 B", vm.ui.value.input)

        // Switch back to A: still restores the pre-edit draft, not the text typed while editing
        vm.openConversation(a)
        runCurrent()
        assertEquals(a, vm.ui.value.conversationId)
        assertNull(vm.ui.value.editing)
        assertEquals("草稿 A", vm.ui.value.input)
        assertEquals(listOf("问题 A"), store.turns(a).map { it.userText })
    }

    private fun TestScope.editingVm(vararg turns: Turn, store: ConversationStore = ConversationStore(tmp.newFolder())): ChatViewModel {
        val id = store.newConversation()
        turns.forEach { store.append(id, it) }
        val vm = vm(store)
        vm.openConversation(id)
        runCurrent()
        vm.input("stashed draft")
        assertTrue(vm.startEditMessage(0))
        return vm
    }

    @Test fun sendingDirectlyWhileEditingPreservesTheEditAndDraft() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val vm = editingVm(Turn("original", "reply", "succeeded"), store = store)
        vm.input("edited text")
        val before = vm.ui.value
        val id = requireNotNull(before.conversationId)
        val turns = store.turns(id)
        assertEquals("stashed draft", before.editing?.stashedDraft?.input)

        assertFalse(vm.send(before.input, ok))

        assertEquals(before, vm.ui.value)
        assertEquals(turns, store.turns(id))
        assertTrue(calls.none { it.startsWith("start:") })
        vm.cancelEditMessage()
        assertEquals("stashed draft", vm.ui.value.input)
    }

    @Test fun submittingUnchangedTextClosesTheEditWithoutResending() = runTest {
        for (spoken in listOf(null, "text")) {
            val vm = editingVm(Turn("original text", "reply", "succeeded"))
            if (spoken != null) vm.input("original")
            vm.submitComposer(ok, spoken) { error("Unexpected edit confirmation") }

            assertNull(vm.ui.value.editing)
            assertEquals("stashed draft", vm.ui.value.input)
            assertEquals("original text", vm.ui.value.exchanges.single().goal)
            assertTrue(calls.none { it.startsWith("start:") })
        }
    }

    @Test fun submittingChangedTextWithAReplyOrLaterTurnRequiresConfirmation() = runTest {
        val histories = listOf(
            listOf(Turn("original", "reply", "succeeded")),
            listOf(Turn("original", "", "succeeded"), Turn("later", "reply", "succeeded")),
        )
        for (turns in histories) for (spoken in listOf(null, "change")) {
            val vm = editingVm(*turns.toTypedArray())
            val before = vm.ui.value
            if (spoken == null) vm.input("original change")
            var confirmations = 0
            vm.submitComposer(ok, spoken) { confirmations++ }

            assertEquals(1, confirmations)
            assertEquals(before.editing, vm.ui.value.editing)
            assertEquals(before.exchanges, vm.ui.value.exchanges)
            assertEquals("original change", vm.ui.value.input)
            assertTrue(calls.none { it.startsWith("start:") })
        }
    }

    @Test fun submittingChangedTextToTheLastUnansweredTurnReplacesIt() = runTest {
        for (spoken in listOf(null, "change")) {
            val vm = editingVm(Turn("original", "", "succeeded"))
            if (spoken == null) vm.input("original change")
            vm.submitComposer(ok, spoken) { error("Unexpected edit confirmation") }

            val replacement = vm.ui.value.exchanges.single()
            assertEquals("original change", replacement.goal)
            assertEquals(listOf("original"), replacement.editHistory)
            assertNull(vm.ui.value.editing)
            assertEquals("stashed draft", vm.ui.value.input)
        }
    }

    @Test fun blockedEditKeepsSubmittedTextWithoutRequestingConfirmation() = runTest {
        for (spoken in listOf(null, "change")) {
            val vm = editingVm(Turn("original", "reply", "succeeded"))
            val before = vm.ui.value
            active.value = listOf(requireNotNull(before.conversationId))
            if (spoken == null) vm.input("original change")
            vm.submitComposer(ok, spoken) { error("Unexpected edit confirmation") }

            assertEquals(before.editing, vm.ui.value.editing)
            assertEquals(before.exchanges, vm.ui.value.exchanges)
            assertEquals("original change", vm.ui.value.input)
            assertTrue(calls.none { it.startsWith("start:") })
        }
    }

    @Test fun unsentNewConversationCanBeReopenedAndDeleted() = runTest {
        val vm = vm()
        vm.input("\nnot sent yet")
        val first = vm.ui.value.conversationId!!
        vm.newConversation()
        vm.input("another draft")
        val second = vm.ui.value.conversationId!!
        runCurrent()
        assertEquals(setOf(first, second), vm.draftConversations.value.map { it.id }.toSet())
        assertEquals("not sent yet", vm.draftConversations.value.first { it.id == first }.title)
        vm.openConversation(first)
        assertEquals("\nnot sent yet", vm.ui.value.input)
        vm.deleteConversation(first)
        runCurrent()
        assertEquals(listOf(second), vm.draftConversations.value.map { it.id })
        vm.openConversation(second)
        assertEquals("another draft", vm.ui.value.input)
    }

    @Test fun openingAtAMessageKeepsTheTargetForTheChatPage() = runTest {
        val vm = vm()
        vm.openConversation("a")
        vm.openConversationAt("b", ChatTarget.Message(1, null))
        assertEquals("b", vm.ui.value.conversationId)
        assertEquals(ChatTarget.Message(1, null), vm.jump.value?.target)

        val first = vm.jump.value!!
        vm.consumeJump(first)
        assertNull(vm.jump.value)

        // Must be able to jump again even when already in this conversation; serial lets the chat page treat the same spot as a new request
        vm.openConversationAt("b", ChatTarget.Status(2))
        assertEquals("b", vm.ui.value.conversationId)
        assertEquals(ChatTarget.Status(2), vm.jump.value?.target)
        assertTrue(vm.jump.value!!.serial > first.serial)
    }

    @Test fun parallelRunningTasksKeepTheirDrafts() = runTest {
        val running = MutableStateFlow<TaskState>(TaskState.Running(1, "working"))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            activeConversations = MutableStateFlow(listOf("a", "b")),
            runGoal = { "task $it" }, runState = { running }, sandboxReady = MutableStateFlow(true), shownTask = shown)
        runCurrent()
        vm.switchTo("a")
        vm.input("A next task")
        runCurrent()
        vm.switchTo("b")
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        assertEquals("", vm.ui.value.input)
        vm.input("B correction")
        vm.switchTo("a")
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        assertEquals("A next task", vm.ui.value.input)
        vm.switchTo("b")
        assertEquals("B correction", vm.ui.value.input)
        assertTrue(calls.none { it.startsWith("start:") || it.startsWith("steer:") || it.startsWith("queue:") })
    }

    @Test fun aPendingCallQuestionTakesTheNextMessageInItsConversation() = runTest {
        val answered = mutableListOf<Pair<String, String>>()
        var waiting = true
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            ownerAnswer = { id, text -> if (waiting && id == "a") { waiting = false; answered += id to text; true } else false },
            activities = acts, steers = steerFlow, followUps = followUpFlow, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation("a")
        vm.input("周日也行")
        // Call is waiting for the owner's reply: this line goes to the call, no task is started, input is cleared
        assertTrue(vm.send(vm.ui.value.input, ok))
        assertEquals(listOf("a" to "周日也行"), answered)
        assertTrue(calls.none { it.startsWith("start:") })
        assertEquals("", vm.ui.value.input)
        // Already replied: the next line starts a task as usual
        assertTrue(vm.send("帮我订个闹钟", ok))
        assertTrue("start:帮我订个闹钟" in calls)
    }

    @Test fun failedSendKeepsDraftAndSuccessfulSendOnlyClearsItsConversation() = runTest {
        val vm = vm()
        vm.openConversation("a")
        vm.input("draft A")
        vm.openConversation("b")
        vm.input("draft B")
        assertFalse(vm.send(vm.ui.value.input, Prerequisites.check(ready, hasMainModel = false)))
        assertEquals("draft B", vm.ui.value.input)
        assertTrue(vm.send(vm.ui.value.input, ok))
        assertEquals("", vm.ui.value.input)
        emit(TaskState.Succeeded("done"))
        vm.openConversation("a")
        assertEquals("draft A", vm.ui.value.input)
    }

    @Test fun unsentDraftsKeepTheirSidebarActionsAndStayAheadOfOldHistory() = runTest {
        val store = ConversationStore(tmp.newFolder())
        repeat(55) { store.append("old-$it", Turn("old $it", "done", "succeeded")) }
        val vm = vm(store)
        vm.input("unsent")
        val id = vm.ui.value.conversationId!!
        vm.renameConversation(id, "renamed draft")
        vm.setPinned(id, true)
        runCurrent()
        val all = vm.withDrafts(store.list())
        assertEquals(id, all.first().id)
        assertEquals("renamed draft", all.first().title)
        assertTrue(all.first().pinnedAt != null)
        val rows = drawerSections(all, CurrentConversation(id, false, "", ""), emptyList(), { null }, 1L)
        assertEquals(id, rows.pinned.single().id)
        assertEquals("", rows.pinned.single().time)
        vm.setPinned(id, false)
        assertEquals(id, vm.withDrafts(store.list()).first().id)
    }

    @Test fun delayedAttachmentDescriptionReturnsToItsOriginalDraftAndIgnoresDeletion() = runTest {
        var described = CompletableDeferred<List<PendingAttachment>>()
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), describeAttachments = { described.await() }, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.attach(listOf("content://a.pdf"))
        vm.openConversation("b")
        vm.input("B")
        described.complete(listOf(PendingAttachment("content://a.pdf", "a.pdf", 1)))
        runCurrent()
        assertTrue(vm.ui.value.attachments.isEmpty())
        assertEquals("B", vm.ui.value.input)
        vm.openConversation("a")
        assertEquals("a.pdf", vm.ui.value.attachments.single().name)
        vm.attach(listOf("content://stale.pdf"), "b")
        runCurrent()
        assertEquals(1, vm.ui.value.attachments.size)
        described = CompletableDeferred()
        vm.attach(listOf("content://late.pdf"))
        runCurrent()
        vm.deleteConversation("a")
        described.complete(listOf(PendingAttachment("content://late.pdf", "late.pdf", 1)))
        runCurrent()
        assertTrue(vm.draftConversations.value.none { it.id == "a" })
        assertTrue(vm.ui.value.attachments.isEmpty())
        described = CompletableDeferred()
        vm.attach(listOf("content://late.pdf"))
        runCurrent()
        assertTrue(vm.send("already started", ok))
        described.complete(listOf(PendingAttachment("content://late.pdf", "late.pdf", 1)))
        runCurrent()
        assertTrue(vm.ui.value.attachments.isEmpty())
    }

    @Test fun deviceImportKeepsOriginalDraftAndReportsPartialFailure() = runTest {
        val gate = CompletableDeferred<Unit>()
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.importDeviceAttachments("a", listOf("/good.pdf", "/bad.pdf")) { path, id ->
            assertEquals("a", id)
            gate.await()
            if (path.contains("bad")) throw IllegalStateException()
            com.wangzan101.mika.core.workspace.DeviceFileImport("/workspace/inbox/good.pdf", 12)
        }
        runCurrent()
        assertTrue(vm.ui.value.importing)
        assertFalse(vm.send("hello", ok))
        vm.openConversation("b")
        gate.complete(Unit)
        runCurrent()
        assertTrue(vm.ui.value.attachments.isEmpty())
        vm.openConversation("a")
        assertFalse(vm.ui.value.importing)
        assertEquals("a", vm.ui.value.attachments.single().workspaceConversationId)
        assertEquals("bad.pdf", vm.ui.value.rejectedAttachments.single().name)
    }

    @Test fun deviceImportOnlyCopiesAvailableAttachmentSlots() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        repeat(8) { vm.addLibraryAttachment("a", PendingAttachment("content://$it", "$it.pdf", 1)) }
        val copied = mutableListOf<String>()
        vm.importDeviceAttachments("a", listOf("/one", "/two")) { path, _ ->
            copied += path
            com.wangzan101.mika.core.workspace.DeviceFileImport("/workspace/inbox/one", 1)
        }
        runCurrent()
        assertEquals(listOf("/one"), copied)
        assertEquals(9, vm.ui.value.attachments.size)
        assertEquals(1, vm.ui.value.overLimit)
    }

    @Test fun deviceImportFinishesBeforeConversationDeletion() = runTest {
        val gate = CompletableDeferred<Unit>()
        var deleted = false
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), removeConversation = { deleted = true }, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.importDeviceAttachments("a", listOf("/file")) { _, _ ->
            gate.await()
            com.wangzan101.mika.core.workspace.DeviceFileImport("/workspace/inbox/file", 1)
        }
        runCurrent()
        vm.deleteConversation("a")
        runCurrent()
        assertFalse(deleted)
        gate.complete(Unit)
        runCurrent()
        assertTrue(deleted)
        assertTrue(vm.draftConversations.value.none { it.id == "a" })
    }

    @Test fun libraryAttachmentMergesIntoTargetDraftWithoutSwitchingOrOverwriting() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.input("draft A")
        vm.openConversation("b")
        vm.input("draft B")
        val attachment = PendingAttachment("content://library/a", "a.pdf", 1)
        assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("a", attachment))
        assertEquals("draft B", vm.ui.value.input)
        assertTrue(vm.ui.value.attachments.isEmpty())
        vm.openConversation("a")
        assertEquals("draft A", vm.ui.value.input)
        assertEquals(listOf(attachment), vm.ui.value.attachments)
        repeat(8) { assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("a", PendingAttachment("content://library/$it", "$it.pdf", 1))) }
        assertEquals(LibraryAttachmentResult.Full, vm.addLibraryAttachment("a", PendingAttachment("content://library/overflow", "overflow.pdf", 1)))
        assertEquals(9, vm.ui.value.attachments.size)
        vm.deleteConversation("a")
        assertEquals(LibraryAttachmentResult.Unavailable, vm.addLibraryAttachment("a", attachment))
    }

    @Test fun librarySourceIsAddedOncePerDraftAndDuplicateCopyIsReleased() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.input("existing draft")
        val source = LibraryFileHandle.Workspace("origin", "/workspace/inbox/a.pdf")
        val first = PendingAttachment("content://library/first", "a.pdf", 1)
        val duplicate = PendingAttachment("content://library/second", "a.pdf", 1)
        var firstReleased = 0
        var duplicateReleased = 0
        val existing = PendingAttachment("content://other/file", "other.txt", 1)
        assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("a", existing))
        assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("a", first, source) { firstReleased++ })
        vm.openConversation("b")
        assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("a", duplicate, source) { duplicateReleased++ })
        assertEquals(1, duplicateReleased)
        assertEquals(0, firstReleased)
        vm.openConversation("a")
        assertEquals("existing draft", vm.ui.value.input)
        assertEquals(listOf(existing, first), vm.ui.value.attachments)
        vm.removeAttachment(first.uri)
        assertEquals(1, firstReleased)
        assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("a", duplicate, source))
        assertEquals(listOf(existing, duplicate), vm.ui.value.attachments)
    }

    @Test fun libraryCopiesRemainWhileReferencedOrImportingAndReleaseAfterward() = runTest {
        val imported = CompletableDeferred<ImportResult>()
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), importAttachments = { _, _ -> imported.await() }, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        var released = 0
        val item = PendingAttachment("content://library/copy", "copy.pdf", 1)
        assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("a", item) { released++ })
        assertEquals(LibraryAttachmentResult.Added, vm.addLibraryAttachment("b", item))
        vm.removeAttachment(item.uri)
        assertEquals(0, released)
        vm.openConversation("b")
        assertTrue(vm.send("send", ok))
        runCurrent()
        vm.deleteConversation("b")
        assertEquals(0, released)
        imported.complete(ImportResult(listOf("/workspace/inbox/copy.pdf" to 1L), emptyList()))
        runCurrent()
        assertEquals(1, released)
    }

    @Test fun replacingSharedDraftReleasesLibraryCopies() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), sharedDrafts = SharedDraftStore(tmp.newFolder()), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        var replacedReleased = 0
        val first = PendingAttachment("content://library/first", "first.pdf", 1)
        vm.addLibraryAttachment("a", first) { replacedReleased++ }
        assertTrue(vm.openSharedDraft(SharedDraft("", "replacement"), inCurrentConversation = true))
        assertEquals(0, replacedReleased)
        assertTrue(vm.confirmPendingSharedDraft())
        assertEquals(1, replacedReleased)
        assertEquals("replacement", vm.ui.value.input)
    }

    @Test fun libraryCopyIsReleasedAfterSuccessfulSend() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true),
            importAttachments = { _, _ -> ImportResult(listOf("/workspace/inbox/a.pdf" to 1L), emptyList()) }, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        var released = 0
        vm.addLibraryAttachment("a", PendingAttachment("content://library/a", "a.pdf", 1)) { released++ }
        assertTrue(vm.send("send", ok))
        runCurrent()
        assertEquals(1, released)
    }

    @Test fun libraryBatchAddsFilesInOrderWithoutSwitchingDrafts() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.input("draft A")
        vm.openConversation("b")
        vm.input("draft B")
        val handles = (1..3).map { LibraryFileHandle.Workspace("origin", "/workspace/inbox/$it.pdf") }
        val plan = vm.planLibraryAttachments("a", handles)
        assertNotNull(plan)
        assertEquals(handles, plan!!.accepted)
        var released = 0
        val staged = handles.mapIndexed { index, source ->
            LibraryStaged(PendingAttachment("content://library/$index", "${index + 1}.pdf", 1), source) { released++ }
        }
        val result = vm.addLibraryAttachments("a", staged, plan.overLimit)
        assertEquals(3, result.added)
        assertEquals(0, result.duplicates)
        assertEquals(0, result.full)
        assertFalse(result.unavailable)
        assertEquals(0, released)
        assertEquals("draft B", vm.ui.value.input)
        assertTrue(vm.ui.value.attachments.isEmpty())
        vm.openConversation("a")
        assertEquals("draft A", vm.ui.value.input)
        assertEquals(listOf("1.pdf", "2.pdf", "3.pdf"), vm.ui.value.attachments.map { it.name })
    }

    @Test fun libraryBatchPlanSkipsDuplicateSourcesAndStopsAtCapacity() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        val existing = LibraryFileHandle.Workspace("origin", "/workspace/inbox/existing.pdf")
        assertEquals(LibraryAttachmentResult.Added,
            vm.addLibraryAttachment("a", PendingAttachment("content://library/existing", "existing.pdf", 1), existing))
        repeat(7) { index ->
            assertEquals(LibraryAttachmentResult.Added,
                vm.addLibraryAttachment("a", PendingAttachment("content://library/fill-$index", "fill-$index.pdf", 1)))
        }
        val more = listOf(existing) + (1..2).map { LibraryFileHandle.Workspace("origin", "/workspace/inbox/new-$it.pdf") }
        val plan = vm.planLibraryAttachments("a", more)!!
        assertEquals(1, plan.duplicates)
        assertEquals(listOf(more[1]), plan.accepted)
        assertEquals(1, plan.overLimit)
    }

    @Test fun libraryBatchCommitRechecksCapacityAndReleasesRejectedCopies() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        repeat(8) { index ->
            vm.addLibraryAttachment("a", PendingAttachment("content://library/fill-$index", "fill-$index.pdf", 1))
        }
        val first = LibraryFileHandle.Workspace("origin", "/workspace/inbox/first.pdf")
        val second = LibraryFileHandle.Workspace("origin", "/workspace/inbox/second.pdf")
        val plan = vm.planLibraryAttachments("a", listOf(first, second))!!
        assertEquals(1, plan.accepted.size)
        // The last slot was taken during copying: re-check when merging.
        vm.addLibraryAttachment("a", PendingAttachment("content://other/last", "last.pdf", 1))
        val released = mutableListOf<String>()
        val staged = listOf(first, second).mapIndexed { index, source ->
            LibraryStaged(PendingAttachment("content://library/$index", "$index.pdf", 1), source) { released += "$index" }
        }
        val result = vm.addLibraryAttachments("a", staged, plan.overLimit)
        assertEquals(0, result.added)
        assertEquals(2, result.full)
        assertEquals(setOf("0", "1"), released.toSet())
        assertEquals(9, vm.ui.value.attachments.size)
    }

    @Test fun libraryBatchCommitSkipsDuplicatesAndReleasesTheirCopies() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        val source = LibraryFileHandle.Workspace("origin", "/workspace/inbox/a.pdf")
        vm.addLibraryAttachment("a", PendingAttachment("content://library/existing", "a.pdf", 1), source)
        var released = 0
        val result = vm.addLibraryAttachments("a",
            listOf(LibraryStaged(PendingAttachment("content://library/copy", "a.pdf", 1), source) { released++ }))
        assertEquals(0, result.added)
        assertEquals(1, result.duplicates)
        assertEquals(1, released)
    }

    @Test fun libraryBatchReleasesEverythingWhenTargetIsGone() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        val source = LibraryFileHandle.Workspace("origin", "/workspace/inbox/a.pdf")
        assertNotNull(vm.planLibraryAttachments("a", listOf(source)))
        vm.deleteConversation("a")
        var released = 0
        val result = vm.addLibraryAttachments("a",
            listOf(LibraryStaged(PendingAttachment("content://library/a", "a.pdf", 1), source) { released++ }), 0)
        assertTrue(result.unavailable)
        assertEquals(1, released)
    }

    @Test fun libraryBatchCopiesAreReleasedWhenRemoved() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        val source = LibraryFileHandle.Workspace("origin", "/workspace/inbox/a.pdf")
        var released = 0
        val item = PendingAttachment("content://library/a", "a.pdf", 1)
        val result = vm.addLibraryAttachments("a", listOf(LibraryStaged(item, source) { released++ }))
        assertEquals(1, result.added)
        assertEquals(0, released)
        vm.removeAttachment(item.uri)
        assertEquals(1, released)
    }

    @Test fun failedAttachmentImportKeepsTheComposerDraft() = runTest {
        var result = ImportResult(emptyList(), listOf("a.pdf"))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), importAttachments = { _, _ -> result }, followUps = followUpFlow, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.attach(listOf("content://a.pdf"))
        runCurrent()
        assertTrue(vm.send("", ok))
        runCurrent()
        assertEquals(1, vm.ui.value.attachments.size)
        assertTrue(calls.isEmpty())
        vm.removeAttachment("content://a.pdf")
        assertTrue(vm.send("first task", ok))
        assertEquals(listOf("start:first task"), calls)
    }

    @Test fun attachmentSendInterruptedBySwitchRetainsTheOriginalDraftWithoutSendingInAnotherChat() = runTest {
        val imported = CompletableDeferred<ImportResult>()
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true), importAttachments = { _, _ -> imported.await() }, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation("a")
        vm.input("A with file")
        vm.attach(listOf("content://a.pdf"))
        runCurrent()
        assertTrue(vm.send(vm.ui.value.input, ok))
        vm.openConversation("b")
        vm.input("B untouched")
        imported.complete(ImportResult(emptyList(), listOf("a.pdf")))
        runCurrent()
        assertEquals("B untouched", vm.ui.value.input)
        assertTrue(calls.none { it.startsWith("start:") })
        vm.openConversation("a")
        assertEquals("A with file", vm.ui.value.input)
        assertFalse(vm.ui.value.importing)
        assertEquals(1, vm.ui.value.attachments.size)
    }

    @Test fun savedStateRestoresProjectOfCurrentAndParkedDraftsBeforeFirstSend() = runTest {
        val chatDir = tmp.newFolder("chats")
        val projectDir = tmp.newFolder("projects")
        val projects = com.wangzan101.mika.chat.ProjectStore(projectDir)
        val first = projects.create("项目一").getOrThrow()
        val second = projects.create("项目二").getOrThrow()
        val original = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(chatDir),
            projectStore = projects).also { runCurrent() }
        original.newConversation(first.id)
        original.input("稍后发送")
        val parked = original.ui.value.conversationId!!
        original.newConversation(second.id)
        original.input("当前草稿")
        val current = original.ui.value.conversationId!!
        val saved = original.saveDraftTexts()

        val chats = ConversationStore(chatDir)
        val reopened = com.wangzan101.mika.chat.ProjectStore(projectDir)
        val resolver = com.wangzan101.mika.chat.WorkspaceResolver(chats, reopened)
        val restored = ChatViewModel(backgroundScope, state, stage, actions, chats,
            projectStore = reopened, workspaceResolver = resolver).also { runCurrent() }
        restored.restoreDraftTexts(saved)

        assertEquals("当前草稿", restored.ui.value.input)
        assertEquals(second.id, restored.ui.value.projectId)
        assertEquals(second.id, resolver.projectIdOf(current))
        assertEquals(first.id, resolver.projectIdOf(parked))
        assertNull(chats.projectId(parked))
        restored.openConversation(parked)
        assertEquals("稍后发送", restored.ui.value.input)
        assertEquals(first.id, restored.ui.value.projectId)
        assertTrue(restored.send("稍后发送", ok))
        assertEquals(first.id, chats.projectId(parked))
    }

    @Test fun savedStateIgnoresDeletedProjectAndRespectsExistingBindingAndLegacyText() = runTest {
        val chats = ConversationStore(tmp.newFolder())
        val projects = com.wangzan101.mika.chat.ProjectStore(tmp.newFolder())
        val original = projects.create("原项目").getOrThrow()
        val bound = projects.create("已绑定").getOrThrow()
        fun fresh() = ChatViewModel(backgroundScope, state, stage, actions, chats, projectStore = projects,
            workspaceResolver = com.wangzan101.mika.chat.WorkspaceResolver(chats, projects)).also { runCurrent() }
        val old = fresh()
        old.newConversation(original.id)
        old.input("文字")
        val id = old.ui.value.conversationId!!
        val saved = old.saveDraftTexts()
        assertTrue(projects.delete(original.id))

        val restored = fresh()
        restored.restoreDraftTexts(saved)
        assertEquals("文字", restored.ui.value.input)
        assertNull(restored.ui.value.projectId)
        assertNull(restored.workspaceResolver!!.projectIdOf(id))

        assertTrue(chats.setProject(id, bound.id))
        val rebound = fresh()
        rebound.restoreDraftTexts(saved)
        assertEquals(bound.id, rebound.ui.value.projectId)
        val legacy = fresh()
        legacy.restoreDraftTexts(listOf(id, id, "旧版文字"))
        assertEquals("旧版文字", legacy.ui.value.input)
        assertEquals(bound.id, legacy.ui.value.projectId)
    }

    @Test fun androidSavedStateRestoresTextsButDoesNotOverwriteLiveDrafts() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val vm = vm(store)
        vm.openConversation("a")
        vm.input("A")
        vm.openConversation("b")
        vm.input("B")
        val saved = vm.saveDraftTexts()
        vm.input("newer B")
        vm.restoreDraftTexts(saved)
        assertEquals("newer B", vm.ui.value.input)
        val restored = vm(store)
        restored.restoreDraftTexts(saved)
        assertEquals("b", restored.ui.value.conversationId)
        assertEquals("B", restored.ui.value.input)
        restored.openConversation("a")
        assertEquals("A", restored.ui.value.input)
    }

    @Test fun consecutiveSharesRetainEditedTextAndPrivateImagesInTheirOwnConversations() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val shared = SharedDraftStore(tmp.newFolder())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, sharedDrafts = shared, shownTask = shown, activeConversations = active)
        runCurrent()
        shared.attachmentFile("one.jpg")!!.writeBytes(byteArrayOf(1))
        val image = SharedDraftAttachment("one.jpg", "one.jpg", 1)
        vm.openSharedDraft(SharedDraft("", "first share", image))
        val first = vm.ui.value.conversationId!!
        vm.input("edited share")
        vm.openSharedDraft(SharedDraft("", "second share"))
        val second = vm.ui.value.conversationId!!
        vm.openConversation(first)
        assertEquals("edited share", vm.ui.value.input)
        assertEquals("one.jpg", vm.ui.value.attachments.single().name)
        assertTrue(shared.attachmentFile("one.jpg")!!.exists())
        vm.openConversation(second)
        assertEquals("second share", vm.ui.value.input)
        vm.deleteConversation(first)
        assertFalse(shared.attachmentFile("one.jpg")!!.exists())
        assertEquals("second share", vm.ui.value.input)
    }

    @Test fun clearingSharedTextBeforeSwitchDoesNotRestoreTheOldShareOnRestart() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val shared = SharedDraftStore(tmp.newFolder())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, sharedDrafts = shared, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openSharedDraft(SharedDraft("", "clear me"))
        val id = vm.ui.value.conversationId!!
        vm.input("")
        vm.newConversation()
        assertTrue(shared.readAll().isEmpty())
        val restored = ChatViewModel(backgroundScope, state, stage, actions, store, sharedDrafts = shared, shownTask = shown, activeConversations = active)
        runCurrent()
        restored.openConversation(id)
        assertEquals("", restored.ui.value.input)
        assertNull(restored.ui.value.sharedDraft)
    }

    @Test fun blocksWhenPrerequisiteMissing() = runTest {
        val vm = vm()
        val check = Prerequisites.check(ready.copy(accessibility = AccessibilityState.Off), hasMainModel = false)
        assertFalse(vm.send("查天气", check))
        assertTrue(calls.isEmpty())
        // Accessibility is only needed when operating phone apps, so it doesn't block tasks; only a missing model blocks
        assertEquals(listOf(Problem.NoModel), vm.ui.value.blocked)
        assertTrue(vm.ui.value.exchanges.isEmpty())

        // Notifications being off doesn't count as blocking
        assertTrue(vm.send("查天气", Prerequisites.check(ready.copy(notificationsAllowed = false), hasMainModel = true)))
        assertNull(vm.ui.value.blocked)
        assertEquals(listOf("start:查天气"), calls)
    }

    @Test fun showsStepsFromState() = runTest {
        val vm = vm()
        vm.send("打开设置看电量", ok)
        emit(TaskState.Running(0, "正在准备"))
        assertTrue(vm.ui.value.exchanges.single().steps.isEmpty())

        emit(TaskState.Running(1, ""))
        var steps = vm.ui.value.exchanges.single().steps
        assertTrue(steps.isEmpty())

        // A tool was chosen but not yet executed: don't list a row by tool name; list it only once actually executed
        emit(TaskState.Running(1, "我先打开设置", "phone_launch_app"))
        assertTrue(vm.ui.value.exchanges.single().steps.isEmpty())
        did(1, "act", "phone_launch_app", "com.chat", "place_changed")
        steps = vm.ui.value.exchanges.single().steps
        assertEquals(StepRow(1, "打开 App · 聊天", "", StepState.Run), steps.single())

        // Reads: no "look at screen" row; consecutive reads of the same spot merge into one row; reads whose location is unknown are not listed
        emit(TaskState.Running(2, "我先打开设置"))
        emit(TaskState.Running(2, "phone_observe", "phone_observe"))
        did(2, "observe", "phone_observe", "com.chat", title = "会话列表")
        did(2, "observe", "phone_diagnose", "com.chat", title = "会话列表")
        did(2, "observe", "phone_observe", null)
        steps = vm.ui.value.exchanges.single().steps
        assertEquals(listOf("打开 App · 聊天", "看了聊天的会话列表"), steps.map { it.text })
        assertEquals(listOf(StepState.Ok, StepState.Run), steps.map { it.state })

        emit(TaskState.WaitingTakeover("captcha", "出现滑块验证码"))
        val ex = vm.ui.value.exchanges.single()
        assertEquals(StepState.Wait, ex.steps.last().state)
        assertEquals(ExchangeStatus.NeedsTakeover("captcha", "出现滑块验证码"), ex.status)
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)

        vm.takeOver()
        assertEquals("takeOver", calls.last())
    }

    /** Calling an external connector via MCP: while running, show which one is being called; when done, a separate row labeled with the connector config's name, so failures also reveal which connector. */
    @Test fun mcpConnectorNamedOnLiveLineAndSteps() = runTest {
        val vm = vm()
        vm.send("查一下团队笔记", ok)
        emit(TaskState.Running(1, "我去笔记里找找", mcpConnector = "Team notes"))

        acts.value = acts.value + RunEvent.Activity(0, 1, "act", "mcp_demo__search", null, "completed", mcpConnector = "Team notes")
        runCurrent()
        acts.value = acts.value + RunEvent.Activity(0, 2, "act", "mcp_demo__search", null, "some_error", failed = true, mcpConnector = "Team notes")
        runCurrent()
        emit(TaskState.Succeeded("找到了"))
        val steps = vm.ui.value.exchanges.single().steps
        assertEquals(StepRow(1, "已调用 Team notes MCP", "", StepState.Ok), steps[0])
        assertEquals(StepRow(2, "已调用 Team notes MCP", tr(R.string.step_failed), StepState.Ok), steps[1])
        // error codes are not shown to the user
        assertFalse(steps.joinToString().contains("some_error") || steps.joinToString().contains("mcp_demo"))
    }

    @Test fun paymentTakeoverCarriesDetailsAndCanBeSkipped() = runTest {
        val vm = vm()
        vm.send("买一杯咖啡", ok)
        emit(TaskState.WaitingTakeover("payment", "请付款", item = "拿铁 大杯", amount = "¥18", address = "公司前台"))
        assertEquals(
            ExchangeStatus.NeedsTakeover("payment", "请付款", "拿铁 大杯", "¥18", "公司前台"),
            vm.ui.value.exchanges.single().status,
        )
        vm.skip()
        assertEquals("skip", calls.last())
    }

    // the answer is shown as-is; sources are not extracted from the answer, they come from the copy recorded by code in the run record
    @Test fun finalAnswerShownAsIs() = runTest {
        val vm = vm()
        vm.send("电量多少", ok)
        emit(TaskState.Running(1, "phone_observe", "phone_observe"))
        did(1, "observe", "phone_observe", "com.chat")
        emit(TaskState.Running(2, "phone_observe")) // ended while still waiting for the model on the next step: this line is not kept
        emit(TaskState.Succeeded("电量 86%,正在充电。来源:设置 › 电池"))
        val ex = vm.ui.value.exchanges.single()
        assertEquals(ExchangeStatus.Done("电量 86%,正在充电。来源:设置 › 电池", null), ex.status)
        assertEquals(listOf(StepRow(1, "看了聊天", "", StepState.Ok)), ex.steps)
        assertEquals(ComposerMode.Idle, vm.ui.value.composer)

        assertEquals("没有依据段落" to null, splitEvidence("没有依据段落"))
        // Legacy format in old records (conversation files): the last standalone line starts with "Evidence:"; split it out as before
        assertEquals("已把亮度调到 50%。\n自动亮度已关闭。" to "设置 › 显示 页面的亮度滑块显示 50%,自动亮度开关为关",
            splitEvidence("已把亮度调到 50%。\n自动亮度已关闭。\n依据: 设置 › 显示 页面的亮度滑块显示 50%,自动亮度开关为关"))
        assertEquals("结论。" to "来自搜索结果第一条", splitEvidence("结论。证据：来自搜索结果第一条"))
    }


    @Test fun unverifiedIsMarkedOnTheResult() = runTest {
        val vm = vm()
        vm.send("查余额", ok)
        emit(TaskState.Running(1, "phone_observe", "phone_observe"))
        emit(TaskState.Succeeded("余额 10 元", verified = false, note = "结果页受系统防截屏保护"))
        val ex = vm.ui.value.exchanges.single()
        assertEquals(ExchangeStatus.Done("余额 10 元", null, verified = false, note = "结果页受系统防截屏保护"), ex.status)
        assertEquals("办完了，但没能核实：结果页受系统防截屏保护", (ex.status as ExchangeStatus.Done).unverifiedLine)
        assertEquals(PipMode.Done, vm.ui.value.pip.mode)

        vm.send("再查", ok)
        emit(TaskState.Running(1, "phone_observe", "phone_observe"))
        emit(TaskState.Succeeded("余额 10 元"))
        assertNull((vm.ui.value.exchanges.last().status as ExchangeStatus.Done).unverifiedLine)
    }

    @Test fun stepsUseTheModelsReason() = runTest {
        var now = 1_000L
        val screen = MutableStateFlow(false)
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), screenOpen = screen, clock = { now },
            activities = acts, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.send("查上海到杭州的车次", ok)
        emit(TaskState.Running(1, "", "phone_launch_app", reason = "打开 12306"))
        did(1, "act", "phone_launch_app", "cn.railway")
        screen.value = true
        runCurrent()
        var ex = vm.ui.value.exchanges.single()
        assertEquals(StepRow(1, "打开 App · cn.railway", "", StepState.Run, "打开 12306"), ex.steps.single())

        // Show a neutral state while the model request is in flight; do not fabricate new steps.
        emit(TaskState.Running(2, ""))
        ex = vm.ui.value.exchanges.single()
        assertEquals(1, ex.steps.size)

        emit(TaskState.Running(2, "", "phone_tap", reason = "正在 12306 搜索上海到杭州的车次"))
        did(2, "act", "phone_tap", "cn.railway", "changed")

        emit(TaskState.Held(TaskGate.LOCKED))

        emit(TaskState.Running(3, "正在核实结果", reason = "正在核实结果"))
        did(3, "observe", "phone_observe", "cn.railway", title = "查询结果")
        now = 81_000L
        emit(TaskState.Succeeded("有 3 趟\n依据:12306 查询结果页"))
        ex = vm.ui.value.exchanges.single()
        assertEquals(80_000L, ex.elapsedMs)
    }

    /** Top bar subtitle "Operating …": the App of the most recent event that has a target (package name replaced with the App name). */
    @Test fun livePlaceIsTheLatestTargetedApp() = runTest {
        val vm = vm()
        vm.send("看聊天", ok)
        emit(TaskState.Running(1, "", "phone_launch_app"))
        assertNull(vm.livePlace(vm.ui.value.exchanges.single()))
        did(1, "act", "phone_launch_app", "com.chat")
        did(2, "act", "phone_wait", null)
        val ex = vm.ui.value.exchanges.single()
        assertEquals("聊天", vm.livePlace(ex))
        assertEquals("正在操作聊天" to ChatCopy.Tone.Accent, ChatCopy.subtitle(ex, vm.livePlace(ex)))
    }


    @Test fun streamedTextIsVisibleDuringRequestAndClearedAtCompletion() = runTest {
        val vm = vm()
        vm.send("解释这个概念", ok)
        emit(TaskState.Running(1, "", preview = "第一段"))
        var ex = vm.ui.value.exchanges.single()
        assertEquals("第一段", ex.draft)
        assertTrue(ex.steps.isEmpty())

        emit(TaskState.Running(1, "", preview = "第一段和第二段"))
        assertEquals("第一段和第二段", vm.ui.value.exchanges.single().draft)

        emit(TaskState.Succeeded("完整答复"))
        ex = vm.ui.value.exchanges.single()
        assertNull(ex.draft)
        assertEquals(ExchangeStatus.Done("完整答复", null), ex.status)
    }

    // Items still unmatched after one retry: list them one by one on the result card, without a green checkmark
    @Test fun unconfirmedItemsAreListedOnTheCard() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.send("看价格", ok)
        emit(TaskState.Running(1, "", "phone_observe"))
        emit(TaskState.Succeeded("咖啡豆 ¥79", verified = false, note = "未确认:79", unconfirmed = listOf("79")))
        val done = vm.ui.value.exchanges.single().status as ExchangeStatus.Done
        assertEquals("咖啡豆 ¥79", done.answer)
        assertNull(done.evidence)
        assertEquals("这几处没能确认：79", done.unverifiedLine)
    }


    @Test fun answerPartsPrefersAStructuredEvidence() {
        assertEquals("电量 86%" to "设置 › 电池", answerParts("电量 86%\n依据:设置 › 电池"))
        assertEquals("电量 86%" to "电池页", answerParts("电量 86% ", evidence = " 电池页 "))
        assertEquals("电量 86%\n依据:设置 › 电池" to "电池页", answerParts("电量 86%\n依据:设置 › 电池", evidence = "电池页"))
        // If an empty value is given, fall back to splitting it out of the answer as before
        assertEquals("电量 86%" to "设置 › 电池", answerParts("电量 86%\n依据:设置 › 电池", evidence = " "))
        assertEquals("没有依据" to null, answerParts("没有依据"))
    }

    @Test fun livePreviewVisibleOnlyWhileRunning() = runTest {
        val screen = MutableStateFlow(false)
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), screenOpen = screen, shownTask = shown, activeConversations = active).also { runCurrent() }
        assertFalse(vm.ui.value.pip.visible)
        vm.send("任务", ok)
        emit(TaskState.Running(1, "", null))
        screen.value = true
        runCurrent()
        assertTrue(vm.ui.value.pip.visible)
        assertEquals(PipMode.Running, vm.ui.value.pip.mode)

        emit(TaskState.Succeeded("好了"))
        assertTrue(vm.ui.value.pip.visible)
        assertEquals(PipMode.Done, vm.ui.value.pip.mode)
        advanceTimeBy(ChatViewModel.DONE_LINGER_MS + 1)
        runCurrent()
        assertFalse(vm.ui.value.pip.visible)

        screen.value = false
        runCurrent()
        vm.send("再来", ok)
        emit(TaskState.Running(1, "", null))
        screen.value = true
        runCurrent()
        assertTrue(vm.ui.value.pip.visible)
        emit(TaskState.Failed("出错了", FailKind.GaveUp))
        assertFalse(vm.ui.value.pip.visible)
    }

    @Test fun pipOnlyOnceTheTaskHasAScreen() = runTest {
        val screen = MutableStateFlow(false)
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), screenOpen = screen, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.send("打开设置看安卓版本", ok)
        assertFalse(vm.ui.value.pip.visible)
        emit(TaskState.Running(1, "phone_observe", "phone_observe"))
        assertFalse(vm.ui.value.pip.visible)
        vm.expandPip()
        assertFalse(vm.ui.value.pip.expanded)
        // Questions asked before launching the app only appear in the chat card
        emit(TaskState.WaitingInput("哪个?", null))
        assertFalse(vm.ui.value.pip.visible)
        emit(TaskState.Running(2, "phone_launch_app", "phone_launch_app"))

        screen.value = true // the first phone_launch_app created the screen
        runCurrent()
        assertTrue(vm.ui.value.pip.visible)
        assertEquals(PipMode.Running, vm.ui.value.pip.mode)
        // Takeover after the screen has been opened still needs your attention
        emit(TaskState.WaitingTakeover("login", "需要登录"))
        assertTrue(vm.ui.value.pip.visible)
        assertEquals(PipMode.NeedsYou, vm.ui.value.pip.mode)

        // Teardown removes the screen before reporting completion: the few seconds it lingers after finishing still show
        screen.value = false
        runCurrent()
        emit(TaskState.Succeeded("安卓 14\n依据:关于手机页"))
        assertTrue(vm.ui.value.pip.visible)
        assertEquals(PipMode.Done, vm.ui.value.pip.mode)
    }

    @Test fun chatOnlyTaskNeverShowsPip() = runTest {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), screenOpen = MutableStateFlow(false), shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.send("你好", ok)
        emit(TaskState.Running(1, "phone_observe", "phone_observe"))
        emit(TaskState.Running(2, ""))
        emit(TaskState.Succeeded("你好!", verified = false, reviewed = false))
        assertFalse(vm.ui.value.pip.visible)
        val done = vm.ui.value.exchanges.single().status as ExchangeStatus.Done
        assertEquals(ExchangeStatus.Done("你好!", null, verified = false, reviewed = false), done)
        // Chat with nothing verified: no marking
        assertNull(done.unverifiedLine)
    }

    @Test fun pipSnapsToNearestCorner() {
        val b = PipPhysics.Bounds(1080f, 2400f, 200f, 420f, margin = 30f, top = 300f, bottom = 250f)
        assertEquals(850f to 330f, b.position(Corner.TopEnd))
        assertEquals(30f to 1700f, b.position(Corner.BottomStart))
        // Resting near the top-right with no velocity: snaps back to top-right
        assertEquals(Corner.TopEnd, PipPhysics.snapCorner(700f, 500f, 0f, 0f, b))
        // Fling downward from the same position: projected landing point is in the lower half of the screen
        assertEquals(Corner.BottomEnd, PipPhysics.snapCorner(700f, 500f, 0f, 2500f, b))
        // Fling toward the bottom-left
        assertEquals(Corner.BottomStart, PipPhysics.snapCorner(700f, 500f, -2000f, 2500f, b))
        assertEquals(499f, PipPhysics.project(1000f), 0.01f)
        // Window too short (e.g. keyboard shown): don't slip under the top bar; the bottom corner retreats to match the top
        val short = b.copy(height = 900f)
        assertEquals(30f to 330f, short.position(Corner.BottomStart))

        // Critically damped: converges to the target without overshooting
        val spring = PipPhysics.Spring()
        var m = PipPhysics.Motion(0f, 0f)
        var max = 0f
        repeat(120) {
            m = spring.step(m, 100f, 1f / 60)
            max = maxOf(max, m.position)
        }
        assertTrue(spring.settled(m, 100f))
        assertTrue("overshoot $max", max <= 100.5f)
    }

    @Test fun pipAutoExpandsWhenNeedsUser() = runTest {
        val screen = MutableStateFlow(false)
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), screenOpen = screen, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.send("任务", ok)
        emit(TaskState.Running(1, "", null))
        screen.value = true
        runCurrent()
        assertFalse(vm.ui.value.pip.expanded)

        emit(TaskState.WaitingTakeover("login", "需要登录"))
        assertTrue(vm.ui.value.pip.expanded)
        assertEquals(PipMode.NeedsYou, vm.ui.value.pip.mode)

        vm.collapsePip()
        assertFalse(vm.ui.value.pip.expanded)
        stage.value = Takeover.Stage.HandedOver
        runCurrent()
        assertFalse(vm.ui.value.pip.expanded) // don't re-expand repeatedly within the same wait
        assertEquals(Takeover.Stage.HandedOver, vm.ui.value.takeoverStage)

        emit(TaskState.Running(2, "", null))
        assertFalse(vm.ui.value.pip.expanded)
        // only takeover auto-expands: on a question, keep the input box and options in view
        emit(TaskState.WaitingInput("选哪个?", listOf("A", "B")))
        assertFalse(vm.ui.value.pip.expanded)
        assertEquals(PipMode.NeedsYou, vm.ui.value.pip.mode)
        assertEquals(ComposerMode.Answer, vm.ui.value.composer)
        assertTrue(vm.send("A", ok))
        assertEquals("answer@${vm.ui.value.conversationId}:A", calls.last())
    }

    @Test fun sharedDraftIsFreshPersistentAndNeverRunsBeforeExplicitSend() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active)
        runCurrent()

        assertTrue(vm.openSharedDraft(SharedDraft("", "https://example.com")))
        val first = vm.ui.value.conversationId!!
        assertEquals("https://example.com", vm.ui.value.sharedDraft?.text)
        assertEquals(CurrentChat.Open(first), conversations.currentChat())
        assertTrue(conversations.list().isEmpty())
        assertTrue(calls.isEmpty())

        // Sharing the same text again also creates another new conversation, leaving no two empty conversation records.
        assertTrue(vm.openSharedDraft(SharedDraft("", "https://example.com")))
        val second = vm.ui.value.conversationId!!
        assertTrue(first != second)
        assertEquals(second, drafts.read()?.conversationId)
        assertTrue(conversations.list().isEmpty())
        assertTrue(calls.isEmpty())

        // Process recreation restores only the one matching the current conversation, and still does not execute it.
        val restored = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active)
        runCurrent()
        assertEquals(second, restored.ui.value.conversationId)
        assertEquals("https://example.com", restored.ui.value.sharedDraft?.text)
        assertTrue(calls.isEmpty())

        assertTrue(restored.send("https://example.com", ok))
        assertEquals(listOf("start:https://example.com"), calls)
        assertEquals(listOf(first), drafts.readAll().map { it.conversationId })
    }

    @Test fun restoringSharedDraftKeepsAlreadyReadAttachmentCapability() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        val initial = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active).also { runCurrent() }
        assertTrue(initial.openSharedDraft(SharedDraft("", "分享草稿")))

        // On a real device the main thread immediately receives the initial sandboxReady value, then restores the draft; restoring must not overwrite the capability already read.
        val immediate = kotlinx.coroutines.CoroutineScope(
            backgroundScope.coroutineContext + kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler),
        )
        val restored = ChatViewModel(
            immediate, state, stage, actions, conversations,
            sandboxReady = MutableStateFlow(true), sharedDrafts = drafts, shownTask = shown, activeConversations = active,
        )
        assertEquals("分享草稿", restored.ui.value.sharedDraft?.text)
        assertTrue(restored.ui.value.attachEnabled)
    }

    @Test fun sharedDraftImageUsesTheExistingAttachmentImportAndSendPath() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        drafts.attachmentFile("shared.jpg")!!.writeBytes(byteArrayOf(1, 2, 3))
        val imported = mutableListOf<List<String>>()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://mika.shared/${it.fileName}" },
            importAttachments = { _, uris ->
                imported += uris
                ImportResult(listOf("/workspace/inbox/photo.jpg" to 3L), emptyList())
            }, shownTask = shown, activeConversations = active,
        )
        runCurrent()
        val image = SharedDraftAttachment("shared.jpg", "photo.jpg", 3)
        assertTrue(vm.openSharedDraft(SharedDraft("", "说明这张图", image)))
        assertEquals(PendingAttachment("content://mika.shared/shared.jpg", "photo.jpg", 3, photo = true),
            vm.ui.value.attachments.single())
        assertTrue(imported.isEmpty())
        assertTrue(calls.isEmpty())

        assertTrue(vm.send("说明这张图", ok))
        runCurrent()
        assertEquals(listOf(listOf("content://mika.shared/shared.jpg")), imported)
        assertEquals(listOf("start:说明这张图\nAttachment:/workspace/inbox/photo.jpg(3 B)"), calls)
        assertNull(drafts.read())
        assertFalse(drafts.attachmentFile("shared.jpg")!!.exists())
    }

    @Test fun sharedDocumentRestoresAsAFileAndSurvivesAFailedSend() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        val document = SharedDraftAttachment("unique.pdf", "周报.pdf", 3, photo = false)
        val file = drafts.attachmentFile(document.fileName)!!
        file.writeBytes(byteArrayOf(1, 2, 3))
        val initial = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active)
        runCurrent()
        assertTrue(initial.openSharedDraft(SharedDraft("", "", document)))

        val pending = PendingAttachment("content://mika.shared/unique.pdf", "周报.pdf", 3, photo = false)
        var attempts = 0
        val restored = ChatViewModel(
            backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts,
            sharedDraftUri = { "content://mika.shared/${it.fileName}" },
            importAttachments = { _, uris ->
                assertEquals(listOf(pending.uri), uris)
                if (++attempts == 1) ImportResult(emptyList(), listOf(document.name))
                else ImportResult(listOf("/workspace/inbox/周报.pdf" to document.size), emptyList())
            }, shownTask = shown, activeConversations = active,
        )
        runCurrent()
        assertEquals(listOf(pending), restored.ui.value.attachments)
        assertEquals(0, attempts)
        assertTrue(calls.isEmpty())

        assertTrue(restored.send("", ok))
        runCurrent()
        assertTrue(calls.isEmpty())
        assertEquals(document, drafts.read()?.attachment)
        assertEquals(listOf(pending), restored.ui.value.attachments)

        assertTrue(restored.send("", ok))
        runCurrent()
        assertEquals(listOf("start:Attachment:/workspace/inbox/周报.pdf(3 B)"), calls)
        assertNull(drafts.read())
        assertFalse(file.exists())
    }

    @Test fun olderAttachmentImportCannotClearANewerSharedDraft() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        drafts.attachmentFile("first.jpg")!!.writeBytes(byteArrayOf(1))
        drafts.attachmentFile("second.jpg")!!.writeBytes(byteArrayOf(2))
        val releaseImport = CompletableDeferred<Unit>()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://mika.shared/${it.fileName}" },
            importAttachments = { _, _ ->
                releaseImport.await()
                com.wangzan101.mika.cap.sandbox.ImportResult(listOf("/workspace/inbox/first.jpg" to 1L), emptyList())
            }, shownTask = shown, activeConversations = active,
        )
        runCurrent()
        val first = SharedDraftAttachment("first.jpg", "first.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "第一份", first)))
        val firstId = vm.ui.value.conversationId
        assertTrue(vm.send("第一份", ok))
        assertTrue(vm.ui.value.importing)

        val second = SharedDraftAttachment("second.jpg", "second.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "", second)))
        val secondId = vm.ui.value.conversationId
        releaseImport.complete(Unit)
        runCurrent()
        assertEquals(secondId, vm.ui.value.conversationId)
        assertEquals(second, vm.ui.value.sharedDraft?.attachment)
        assertEquals(listOf("content://mika.shared/second.jpg"), vm.ui.value.attachments.map { it.uri })
        assertTrue(calls.isEmpty())

        // After removing the image from an image-only draft, the draft disappears completely, leaving no empty share metadata.
        vm.removeAttachment("content://mika.shared/second.jpg")
        assertNull(vm.ui.value.sharedDraft)
        assertTrue(vm.ui.value.attachments.isEmpty())
        assertEquals(listOf(firstId), drafts.readAll().map { it.conversationId })
        assertTrue(drafts.attachmentFile("first.jpg")!!.exists())
        assertFalse(drafts.attachmentFile("second.jpg")!!.exists())
    }

    @Test fun inactiveSharedDraftDoesNotReplaceAnotherCurrentConversation() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active)
        runCurrent()
        assertTrue(vm.openSharedDraft(SharedDraft("", "draft")))
        assertFalse(vm.openSharedDraft(SharedDraft("", " ")))
        assertEquals("draft", vm.ui.value.sharedDraft?.text)

        conversations.setCurrent(CurrentChat.Fresh)
        val recreated = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active)
        runCurrent()
        assertNull(recreated.ui.value.conversationId)
        assertNull(recreated.ui.value.sharedDraft)
        assertEquals("draft", drafts.read()?.text)
        assertTrue(calls.isEmpty())
    }

    @Test fun shareInCurrentConversationPrefillsDirectlyAndPreservesHistoryOnRestart() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val existing = conversations.newConversation()
        conversations.append(existing, Turn("上一轮问题", "上一轮回答", "succeeded"))
        val drafts = SharedDraftStore(tmp.newFolder())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active)
        runCurrent()

        // When a conversation is already open and there is no draft, background sharing goes directly into the current conversation: no new conversation is created and no history turns are lost.
        vm.openConversation(existing)
        assertEquals(existing, vm.ui.value.conversationId)
        assertEquals(1, vm.ui.value.exchanges.size)
        assertTrue(vm.openSharedDraft(SharedDraft("", "后台分享文字"), inCurrentConversation = true))
        assertEquals(existing, vm.ui.value.conversationId)
        assertNull(vm.ui.value.pendingSharedDraft)
        assertEquals("后台分享文字", vm.ui.value.input)
        assertEquals("后台分享文字", vm.ui.value.sharedDraft?.text)
        assertEquals(1, vm.ui.value.exchanges.size)
        assertEquals("上一轮问题", vm.ui.value.exchanges.single().goal)

        // When the shared text is edited directly in the current conversation without switching conversations, the edit is synced to disk in real time; restoring after restart keeps the edited text and the original history turns.
        vm.input("修改后的分享文字")
        val restored = ChatViewModel(backgroundScope, state, stage, actions, conversations, sharedDrafts = drafts, shownTask = shown, activeConversations = active)
        runCurrent()
        assertEquals(existing, restored.ui.value.conversationId)
        assertEquals("修改后的分享文字", restored.ui.value.input)
        assertEquals(listOf("上一轮问题"), restored.ui.value.exchanges.map { it.goal })
    }

    @Test fun shareInCurrentConversationPromptsWhenDraftExistsAndSupportsReplaceOrCancel() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        drafts.attachmentFile("old.jpg")!!.writeBytes(byteArrayOf(1))
        drafts.attachmentFile("cancelled.jpg")!!.writeBytes(byteArrayOf(2))
        drafts.attachmentFile("replaced.jpg")!!.writeBytes(byteArrayOf(3))
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://mika.shared/${it.fileName}" }, shownTask = shown, activeConversations = active,
        )
        runCurrent()

        val oldImage = SharedDraftAttachment("old.jpg", "old.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "原有草稿", oldImage), inCurrentConversation = true))
        val currentId = vm.ui.value.conversationId!!
        vm.quote(QuoteMessage.From.Mika, "被引用的回复")

        // When a background share arrives while a draft already exists: stash it in pendingSharedDraft and wait for the user's choice; the original draft stays untouched.
        val cancelledImage = SharedDraftAttachment("cancelled.jpg", "cancelled.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "将被取消的分享", cancelledImage), inCurrentConversation = true))
        assertEquals("将被取消的分享", vm.ui.value.pendingSharedDraft?.text)
        assertEquals("原有草稿", vm.ui.value.input)
        assertNotNull(vm.ui.value.quote)

        val missingImage = cancelledImage.copy(fileName = "missing.jpg")
        assertFalse(vm.openSharedDraft(SharedDraft("", "无效的替换", missingImage), inCurrentConversation = true))
        assertEquals("将被取消的分享", vm.ui.value.pendingSharedDraft?.text)
        assertEquals(vm.ui.value.pendingSharedDraft, drafts.readPending())
        assertTrue(drafts.attachmentFile("cancelled.jpg")!!.isFile)

        // Tap "Cancel": keep the original draft and its image, and delete the temporary image copy of the new share.
        vm.cancelPendingSharedDraft()
        assertNull(vm.ui.value.pendingSharedDraft)
        assertEquals("原有草稿", vm.ui.value.input)
        assertNotNull(vm.ui.value.quote)
        assertTrue(drafts.attachmentFile("old.jpg")!!.exists())
        assertFalse(drafts.attachmentFile("cancelled.jpg")!!.exists())

        // Background share again: if the process is killed and recreated while the dialog is showing, cleanup must not delete the pending image, and "Replace" can still be tapped after recreation.
        val replacedImage = SharedDraftAttachment("replaced.jpg", "replaced.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "确认替换的分享", replacedImage), inCurrentConversation = true))
        drafts.cleanup()
        assertTrue(drafts.attachmentFile("replaced.jpg")!!.exists())
        val restored = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://mika.shared/${it.fileName}" }, shownTask = shown, activeConversations = active,
        )
        runCurrent()
        assertEquals("确认替换的分享", restored.ui.value.pendingSharedDraft?.text)
        assertTrue(restored.confirmPendingSharedDraft())
        assertNull(restored.ui.value.pendingSharedDraft)
        assertEquals(currentId, restored.ui.value.conversationId)
        assertEquals("确认替换的分享", restored.ui.value.input)
        assertNull(restored.ui.value.quote)
        assertEquals(listOf("content://mika.shared/replaced.jpg"), restored.ui.value.attachments.map { it.uri })
        assertFalse(drafts.attachmentFile("old.jpg")!!.exists())
        assertTrue(drafts.attachmentFile("replaced.jpg")!!.exists())
    }

    @Test fun shareIntoCurrentConversationDuringAttachmentImportDoesNotPromptOrDeleteImportingFile() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        drafts.attachmentFile("first.jpg")!!.writeBytes(byteArrayOf(1))
        drafts.attachmentFile("second.jpg")!!.writeBytes(byteArrayOf(2))
        val releaseImport = CompletableDeferred<Unit>()
        var firstFileExistedDuringImport = false
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://mika.shared/${it.fileName}" },
            importAttachments = { _, _ ->
                releaseImport.await()
                firstFileExistedDuringImport = drafts.attachmentFile("first.jpg")!!.exists()
                ImportResult(listOf("/workspace/inbox/first.jpg" to 1L), emptyList())
            }, shownTask = shown, activeConversations = active,
        )
        runCurrent()

        val first = SharedDraftAttachment("first.jpg", "first.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "看图", first), inCurrentConversation = true))
        assertTrue(vm.send("看图", ok))
        assertTrue(vm.ui.value.importing)

        // Receiving a new share for the same conversation while the previous shared image is still importing asynchronously: do not show the stale-replacement confirmation dialog, and do not delete the first.jpg that is still importing early.
        val second = SharedDraftAttachment("second.jpg", "second.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "看图", second), inCurrentConversation = true))
        assertNull(vm.ui.value.pendingSharedDraft)
        assertTrue(drafts.attachmentFile("first.jpg")!!.exists())

        releaseImport.complete(Unit)
        runCurrent()
        assertTrue(firstFileExistedDuringImport)
        assertFalse(drafts.attachmentFile("first.jpg")!!.exists())
        assertTrue(drafts.attachmentFile("second.jpg")!!.exists())
        assertEquals("看图", vm.ui.value.input)
        assertEquals(listOf("content://mika.shared/second.jpg"), vm.ui.value.attachments.map { it.uri })
    }

    @Test fun editingSharedTextDuringImportStillClearsSentAttachmentsAndSharedDraft() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        drafts.attachmentFile("shot.jpg")!!.writeBytes(byteArrayOf(1))
        val releaseImport = CompletableDeferred<Unit>()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://mika.shared/${it.fileName}" },
            importAttachments = { _, _ ->
                releaseImport.await()
                ImportResult(listOf("/workspace/inbox/shot.jpg" to 1L), emptyList())
            }, shownTask = shown, activeConversations = active,
        )
        runCurrent()

        val shot = SharedDraftAttachment("shot.jpg", "shot.jpg", 1)
        assertTrue(vm.openSharedDraft(SharedDraft("", "看图", shot), inCurrentConversation = true))
        assertTrue(vm.send("看图", ok))
        assertTrue(vm.ui.value.importing)

        // During import only the text changed, so it doesn't count as replaced by a new share: already-sent images must not stay above the input box, and the share draft and image copies are cleared as usual.
        vm.input("看图改")
        releaseImport.complete(Unit)
        runCurrent()
        assertTrue(vm.ui.value.attachments.isEmpty())
        assertNull(vm.ui.value.sharedDraft)
        assertNull(drafts.read())
        assertFalse(drafts.attachmentFile("shot.jpg")!!.exists())
    }

    @Test fun multiFileSharedDraftSupportsPartialRemovalOverLimitAndSendingAll() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        drafts.attachmentFile("a.jpg")!!.writeBytes(byteArrayOf(1, 2))
        drafts.attachmentFile("b.pdf")!!.writeBytes(byteArrayOf(3, 4, 5))
        drafts.attachmentFile("c.png")!!.writeBytes(byteArrayOf(6))
        val imported = mutableListOf<List<String>>()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://mika.shared/${it.fileName}" },
            importAttachments = { _, uris ->
                imported += uris
                ImportResult(listOf("/workspace/inbox/a.jpg" to 2L, "/workspace/inbox/c.png" to 1L), emptyList())
            }, shownTask = shown, activeConversations = active,
        )
        runCurrent()
        val a = SharedDraftAttachment("a.jpg", "a.jpg", 2, photo = true)
        val b = SharedDraftAttachment("b.pdf", "b.pdf", 3, photo = false)
        val c = SharedDraftAttachment("c.png", "c.png", 1, photo = true)
        val failure = com.wangzan101.mika.cap.sandbox.AttachmentFailure(
            "huge.zip", com.wangzan101.mika.cap.sandbox.AttachmentFailureReason.TOO_LARGE,
        )
        assertTrue(vm.openSharedDraft(SharedDraft("", "一起看", listOf(a, b, c)), rejected = listOf(failure), overLimit = 2))
        assertEquals(listOf("a.jpg", "b.pdf", "c.png"), vm.ui.value.attachments.map { it.name })
        assertEquals(listOf(failure), vm.ui.value.rejectedAttachments)
        assertEquals(2, vm.ui.value.overLimit)

        // Only the middle attachment is removed: the other two attachments and their disk copies are kept, and they can be restored after a restart.
        vm.removeAttachment("content://mika.shared/b.pdf")
        assertEquals(listOf("a.jpg", "c.png"), vm.ui.value.attachments.map { it.name })
        assertEquals(listOf(a, c), vm.ui.value.sharedDraft?.attachments)
        assertFalse(drafts.attachmentFile("b.pdf")!!.exists())
        assertTrue(drafts.attachmentFile("a.jpg")!!.exists())
        assertTrue(drafts.attachmentFile("c.png")!!.exists())
        assertEquals(listOf(a, c), SharedDraftStore(drafts.attachmentFile("a.jpg")!!.parentFile!!).read()?.attachments)

        // Send the remaining two attachments and clear all private copies.
        assertTrue(vm.send("一起看", ok))
        runCurrent()
        assertEquals(listOf(listOf("content://mika.shared/a.jpg", "content://mika.shared/c.png")), imported)
        assertEquals(listOf("start:一起看\nAttachment:/workspace/inbox/a.jpg(2 B)\nAttachment:/workspace/inbox/c.png(1 B)"), calls)
        assertNull(drafts.read())
        assertFalse(drafts.attachmentFile("a.jpg")!!.exists())
        assertFalse(drafts.attachmentFile("c.png")!!.exists())
    }

    @Test fun multiFilePendingSharePreservesWarningsOnConfirmAndProtectsAllDuringImport() = runTest {
        val conversations = ConversationStore(tmp.newFolder())
        val drafts = SharedDraftStore(tmp.newFolder())
        drafts.attachmentFile("p1.jpg")!!.writeBytes(byteArrayOf(1))
        drafts.attachmentFile("p2.pdf")!!.writeBytes(byteArrayOf(2))
        drafts.attachmentFile("n1.jpg")!!.writeBytes(byteArrayOf(3))
        val releaseImport = CompletableDeferred<Unit>()
        var bothExisted = false
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            sharedDrafts = drafts,
            sharedDraftUri = { "content://mika.shared/${it.fileName}" },
            importAttachments = { _, _ ->
                releaseImport.await()
                bothExisted = drafts.attachmentFile("p1.jpg")!!.exists() && drafts.attachmentFile("p2.pdf")!!.exists()
                ImportResult(listOf("/workspace/inbox/p1.jpg" to 1L, "/workspace/inbox/p2.pdf" to 1L), emptyList())
            }, shownTask = shown, activeConversations = active,
        )
        runCurrent()
        vm.input("已有输入")

        val p1 = SharedDraftAttachment("p1.jpg", "p1.jpg", 1, photo = true)
        val p2 = SharedDraftAttachment("p2.pdf", "p2.pdf", 1, photo = false)
        val failure = com.wangzan101.mika.cap.sandbox.AttachmentFailure(
            "bad.bin", com.wangzan101.mika.cap.sandbox.AttachmentFailureReason.IO_ERROR,
        )
        assertTrue(vm.openSharedDraft(SharedDraft("", "新多图", listOf(p1, p2)), inCurrentConversation = true, rejected = listOf(failure), overLimit = 1))
        assertNotNull(vm.ui.value.pendingSharedDraft)
        assertTrue(vm.confirmPendingSharedDraft())
        assertEquals(listOf("p1.jpg", "p2.pdf"), vm.ui.value.attachments.map { it.name })
        assertEquals(listOf(failure), vm.ui.value.rejectedAttachments)
        assertEquals(1, vm.ui.value.overLimit)

        // A new share for the same conversation arrives while these two files are importing: neither in-progress copy is deleted early.
        assertTrue(vm.send("新多图", ok))
        assertTrue(vm.ui.value.importing)
        val n1 = SharedDraftAttachment("n1.jpg", "n1.jpg", 1, photo = true)
        assertTrue(vm.openSharedDraft(SharedDraft("", "覆盖", listOf(n1)), inCurrentConversation = true))
        assertTrue(drafts.attachmentFile("p1.jpg")!!.exists())
        assertTrue(drafts.attachmentFile("p2.pdf")!!.exists())

        releaseImport.complete(Unit)
        runCurrent()
        assertTrue(bothExisted)
        assertFalse(drafts.attachmentFile("p1.jpg")!!.exists())
        assertFalse(drafts.attachmentFile("p2.pdf")!!.exists())
        assertTrue(drafts.attachmentFile("n1.jpg")!!.exists())
    }

    // The chat page sees the service idle and hands the work over; before that, something else (a schedule, the desktop) started one first: the service queues this one behind it (not dropped),
    // the chat shows it as queued; once that task finishes, this one starts and completes as usual
    private fun TestScope.raceVm(): ChatViewModel {
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            shownTask = shown, activeConversations = active).also { runCurrent() }
        assertTrue(vm.send("订会议室", ok))
        assertEquals(listOf("start:订会议室"), calls)
        val mine = vm.ui.value.conversationId!!
        // A task elsewhere started first and is shown in the service: don't attach it to this conversation
        active.value = listOf("remote")
        shown.value = "remote" to TaskState.Running(3, "查快递")
        emit(TaskState.Running(3, "查快递"))
        assertEquals("订会议室", vm.ui.value.exchanges.single().goal)
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.single().status)
        // This one is queued behind it, and the service shows its queued state
        val queued = TaskState.Held(GateReason.queued("排队中:前面还有 1 个任务"))
        active.value = listOf("remote", mine)
        shown.value = mine to queued
        emit(queued)
        return vm
    }

    @Test fun messageQueuedBehindATaskStartedElsewhereStartsAfterIt() = runTest {
        val vm = raceVm()
        val mine = vm.ui.value.conversationId!!
        assertEquals(ExchangeStatus.Queued("排队中:前面还有 1 个任务"), vm.ui.value.exchanges.single().status)
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        // That task wraps up, this one is released and starts running until it finishes
        active.value = listOf(mine)
        shown.value = mine to TaskState.Running(1, "打开日历", reason = "打开日历")
        emit(TaskState.Running(1, "打开日历", reason = "打开日历"))
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.single().status)
        shown.value = mine to TaskState.Succeeded("订好了")
        emit(TaskState.Succeeded("订好了"))
        assertEquals("订好了", (vm.ui.value.exchanges.single().status as ExchangeStatus.Done).answer)
    }

    // Clicking stop while queued: cancel only this conversation's entry; don't send an unnumbered stop (that would stop the task the service is displaying, started elsewhere)
    @Test fun stopWhileQueuedInServiceCancelsOnlyThisMessage() = runTest {
        val vm = raceVm()
        val mine = vm.ui.value.conversationId!!
        vm.cancel()
        assertEquals("cancel@$mine", calls.last())
        assertFalse("cancel" in calls)
    }

    @Test fun historyLoadsWhenOpeningConversation() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        store.append(id, Turn("查天气", "晴\n依据:天气 App", "succeeded"))
        store.append(id, Turn("订票", "验证码过不去", "failed"))
        store.append(id, Turn("查余额", "余额 10 元\n依据:钱包页", "unverified", note = "防截屏"))
        val vm = vm(store)
        vm.openConversation(id)
        val ex = vm.ui.value.exchanges
        assertEquals(listOf("查天气", "订票", "查余额"), ex.map { it.goal })
        assertEquals(ExchangeStatus.Done("余额 10 元", "钱包页", verified = false, note = "防截屏"), ex[2].status)
        assertEquals(ExchangeStatus.Done("晴", "天气 App"), ex[0].status)
        assertEquals(ExchangeStatus.Failed("验证码过不去"), ex[1].status)

        vm.send("再查一次", ok)
        assertEquals("start:再查一次", calls.last())
        assertEquals(id, vm.ui.value.conversationId)
    }

    @Test fun confirmationCardShowsButtons() = runTest {
        val vm = vm()
        assertTrue(vm.send("给张三发明天见", ok))
        emit(TaskState.Running(3, "打字", "phone_type_text"))
        did(3, "act", "phone_type_text", "com.chat", "changed")
        val waiting = TaskState.WaitingConfirmation(ConfirmationRequest(IrrevAction.send, "张三", "明天见", null, "com.chat"))
        emit(waiting)
        val ex = vm.ui.value.exchanges.last()
        assertEquals(ExchangeStatus.NeedsConfirmation("要你同意：发送", "在 聊天\n对象：张三\n内容：明天见", ConfirmationNotifier.requestKey(waiting)), ex.status)
        assertEquals(StepState.Wait, ex.steps.last().state)
        assertEquals(PipMode.NeedsYou, vm.ui.value.pip.mode)
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        // Back to running after answering
        emit(TaskState.Running(4, "", null))
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.last().status)
    }

    @Test fun approveCallsAction() = runTest {
        val vm = vm()
        vm.send("删掉旧照片", ok)
        emit(TaskState.Running(1, "处理中"))
        val id = vm.ui.value.conversationId
        // Card buttons carry the approval they belong to and only act on this conversation's task
        vm.approve(7)
        vm.decline(8)
        assertEquals(listOf("approve@$id:7", "decline@$id:8"), calls.drop(1))
    }

    @Test fun endedTaskCarriesItsRunId() = runTest {
        val endedRunId = MutableStateFlow<String?>("r-before")
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        store.append(id, Turn("查天气", "晴", "succeeded", runId = "r-old"))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, endedRunId = endedRunId, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation(id)
        assertEquals("r-old", vm.ui.value.exchanges.single().runId)

        vm.send("查电量", ok)
        emit(TaskState.Running(1, "看看", "phone_observe"))
        assertNull(vm.ui.value.exchanges.last().runId) // no entry point while it is still running
        // the service records this run's id before reporting completion
        endedRunId.value = "r-new"
        emit(TaskState.Succeeded("85%"))
        assertEquals("r-new", vm.ui.value.exchanges.last().runId)

        // the next task's id arrives later: the already-finished entry does not change with it
        vm.send("再查", ok)
        emit(TaskState.Running(1, "看看", "phone_observe"))
        endedRunId.value = "r-next"
        runCurrent()
        assertEquals("r-new", vm.ui.value.exchanges[1].runId)
        emit(TaskState.Failed("没找到", FailKind.GaveUp))
        assertEquals("r-next", vm.ui.value.exchanges[2].runId)
        assertEquals("r-new", vm.ui.value.exchanges[1].runId)
    }

    // Stop: stops immediately and frees the input box; while the summary is still being written it is marked "Organizing", and once written into the conversation it becomes this turn's answer
    @Test fun stoppedTurnShowsSummaryWhenItArrives() = runTest {
        val endedRunId = MutableStateFlow<String?>(null)
        val summarizing = MutableStateFlow<Set<String>>(emptySet())
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, endedRunId = endedRunId, summarizing = summarizing, io = testIo(), shownTask = shown, activeConversations = active)
        runCurrent()
        vm.openConversation(id)
        vm.send("看四个设置页", ok)
        emit(TaskState.Running(1, "看看", "phone_launch_app"))
        vm.cancel()
        assertEquals("cancel@$id", calls.last())
        // the service first registers "summarizing", records the run id, then reports the end, then records the "cancelled" round
        summarizing.value = setOf("r1")
        endedRunId.value = "r1"
        emit(TaskState.Cancelled)
        store.append(id, Turn("看四个设置页", "已取消", "cancelled", runId = "r1"))
        runCurrent()
        assertEquals(ExchangeStatus.Cancelled(summarizing = true), vm.ui.value.exchanges.single().status)
        assertEquals(ComposerMode.Idle, vm.ui.value.composer)

        store.updateTurn(id, "r1") { it.copy(outcome = "停止前看完了网络、蓝牙;显示、声音还没看。") }
        runCurrent()
        summarizing.value = emptySet()
        runCurrent()
        val ex = vm.ui.value.exchanges.single()
        assertEquals(ExchangeStatus.Cancelled("停止前看完了网络、蓝牙;显示、声音还没看。"), ex.status)
        assertEquals("r1", ex.runId)
        // reopen the conversation: read the handover back from the stored copy
        vm.newConversation()
        vm.openConversation(id)
        assertEquals(ExchangeStatus.Cancelled("停止前看完了网络、蓝牙;显示、声音还没看。"), vm.ui.value.exchanges.single().status)
    }

    // Summary can't be written (or there's nothing to summarize): drop the "Organizing" hint, keep only stopped
    @Test fun stoppedTurnWithoutSummaryDropsTheHint() = runTest {
        val endedRunId = MutableStateFlow<String?>(null)
        val summarizing = MutableStateFlow<Set<String>>(emptySet())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), endedRunId = endedRunId, summarizing = summarizing, shownTask = shown, activeConversations = active)
        runCurrent()
        vm.send("看设置", ok)
        emit(TaskState.Running(1, "看看", "phone_launch_app"))
        summarizing.value = setOf("r2")
        endedRunId.value = "r2"
        emit(TaskState.Cancelled)
        assertEquals(ExchangeStatus.Cancelled(summarizing = true), vm.ui.value.exchanges.single().status)
        summarizing.value = emptySet()
        runCurrent()
        assertEquals(ExchangeStatus.Cancelled(), vm.ui.value.exchanges.single().status)
    }

    @Test fun conversationSwitchesKeepOwnAttachmentsAndCapability() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("第一件事", "好了", "succeeded"))
        store.append("b", Turn("第二件事", "好了", "succeeded"))
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, store,
            sandboxReady = MutableStateFlow(true),
            shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.openConversation("a")
        vm.attach(listOf("content://draft/a"))
        runCurrent()
        val pending = vm.ui.value.attachments
        assertEquals(listOf("content://draft/a"), pending.map { it.uri })

        vm.openConversation("b")
        assertTrue(vm.ui.value.attachEnabled)
        assertTrue(vm.ui.value.attachments.isEmpty())
        vm.openConversation("a")
        assertTrue(vm.ui.value.attachEnabled)
        assertEquals(pending, vm.ui.value.attachments)

        // A new conversation has its own empty input box; device capabilities and the original conversation's pending attachments must not be lost.
        vm.newConversation()
        assertTrue(vm.ui.value.attachEnabled)
        assertTrue(vm.ui.value.attachments.isEmpty())
        vm.openConversation("a")
        assertTrue(vm.ui.value.attachEnabled)
        assertEquals(pending, vm.ui.value.attachments)
    }

    @Test fun partialAttachmentFailureKeepsDraftUntilFailedFileIsRemoved() = runTest {
        val sandbox = MutableStateFlow(false)
        val imported = mutableListOf<Pair<String, List<String>>>()
        val workspace = tmp.newFolder()
        val inbox = File(workspace, "inbox").apply { mkdir() }
        val existing = File(inbox, "报表.csv").apply { writeText("原文件") }
        val otherInbox = tmp.newFolder("other", "inbox")
        val otherFile = File(otherInbox, "报表 (2).csv").apply { writeText("另一个会话") }
        val data = mapOf(
            "content://x/1" to ("报表.csv" to "new".toByteArray()),
            "content://x/2" to ("big.iso" to ByteArray(9)),
            "content://x/3" to ("extra.txt" to ByteArray(1)),
        )
        val limits = AttachmentLimits(maxFileBytes = 8)
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = sandbox,
            importAttachments = { id, uris ->
                imported += id to uris
                Attachments.importBatch(
                    workspace, JVM_GATE, uris.asSequence().map { uri ->
                        val (name, bytes) = data.getValue(uri)
                        name to { bytes.inputStream() }
                    },
                    freeBytes = { Attachments.MIN_FREE }, workspaceBytes = { 0 }, limits = limits,
                )
            },
            describeAttachments = { uris ->
                uris.map { uri ->
                    val (name, bytes) = data.getValue(uri)
                    PendingAttachment(uri, name, bytes.size.toLong())
                }
            }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        // Sandbox not ready: no attach button, and attachments are not accepted
        assertFalse(vm.ui.value.attachEnabled)
        vm.attach(listOf("content://x/1"))
        runCurrent()
        assertTrue(vm.ui.value.attachments.isEmpty())

        sandbox.value = true
        runCurrent()
        assertTrue(vm.ui.value.attachEnabled)
        // When selected, they are only staged above the input box, not copied
        val selection = listOf("content://x/1", "content://x/2")
        vm.attach(selection)
        runCurrent()
        assertEquals(selection, vm.ui.value.attachments.map { it.uri })
        assertTrue(imported.isEmpty())

        // Both the first send and retries keep the draft and the failure reason, while cleaning up copies created in this round.
        vm.input("汇总一下")
        val id = vm.ui.value.conversationId!!
        repeat(2) { attempt ->
            assertTrue(vm.send(vm.ui.value.input, ok))
            runCurrent()
            assertEquals(List(attempt + 1) { id to selection }, imported)
            assertTrue(calls.isEmpty())
            assertEquals("汇总一下", vm.ui.value.input)
            assertEquals(selection, vm.ui.value.attachments.map { it.uri })
            assertEquals(listOf(AttachmentFailure("big.iso", AttachmentFailureReason.TOO_LARGE)), vm.ui.value.rejectedAttachments)
            assertFalse(vm.ui.value.importing)
            assertEquals(setOf(existing.name), inbox.list()!!.toSet())
        }

        // After the user explicitly removes the failed item, send the remaining attachments.
        vm.removeAttachment("content://x/2")
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertEquals(id to listOf("content://x/1"), imported.last())
        val sent = File(inbox, "报表 (2).csv")
        assertEquals(listOf("start:汇总一下\nAttachment:/workspace/inbox/${sent.name}(3 B)"), calls)
        assertEquals(setOf(existing.name, sent.name), inbox.list()!!.toSet())
        assertEquals("new", sent.readText())
        assertEquals("原文件", existing.readText())
        assertEquals(setOf(otherFile.name), otherInbox.list()!!.toSet())
        assertEquals("另一个会话", otherFile.readText())
        assertTrue(vm.ui.value.attachments.isEmpty())
        assertTrue(vm.ui.value.input.isEmpty())
        assertTrue(vm.ui.value.rejectedAttachments.isEmpty())
        // This conversation does not accept attachments while it is running a task (attachments only start directly with a new task)
        emit(TaskState.Running(1, "在做"))
        vm.attach(listOf("content://x/3"))
        runCurrent()
        assertTrue(vm.ui.value.attachments.isEmpty())
    }

    @Test fun pickedFilesMixedWithWorkspaceAttachmentsImportTogetherAndKeepTheirOrder() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        val existing = "/workspace/inbox/existing.txt"
        val uris = listOf("content://files/a.txt", "content://files/b.txt")
        val imports = mutableListOf<List<String>>()
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(0)
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 2) }
        }
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, store, branchWorkspace = workspace,
            sandboxReady = MutableStateFlow(true),
            importAttachments = { _, selected ->
                imports += selected
                ImportResult(selected.map { "/workspace/inbox/${it.substringAfterLast('/')}" to 1L }, emptyList())
            }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.openConversation(id)
        vm.attach(uris.take(1))
        runCurrent()
        vm.toggleAttachment(PendingAttachment("workspace:$id:$existing", "existing.txt", 2,
            workspaceConversationId = id, workspacePath = existing))
        vm.attach(uris.drop(1))
        runCurrent()

        assertTrue(vm.send("汇总一下", ok))
        runCurrent()
        assertEquals(listOf(uris), imports)
        assertEquals(listOf("start:汇总一下\nAttachment:/workspace/inbox/a.txt(1 B)\nAttachment:$existing(2 B)\nAttachment:/workspace/inbox/b.txt(1 B)"),
            calls.filter { it.startsWith("start:") })
    }

    /** Copied but never sent (conversation switched, or this conversation started another task): the new copy is deleted, the draft is kept; resending leaves only one copy. */
    @Test fun copiedAttachmentsThatWereNotSentAreDiscardedSoResendLeavesOneCopy() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        val other = store.newConversation()
        val workspace = tmp.newFolder()
        val inbox = File(workspace, "inbox")
        var release = CompletableDeferred<Unit>()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, store,
            sandboxReady = MutableStateFlow(true),
            importAttachments = { _, uris ->
                val r = Attachments.importBatch(
                    workspace, JVM_GATE, uris.asSequence().map { "报表.csv" to { "new".toByteArray().inputStream() } },
                    freeBytes = { Attachments.MIN_FREE }, workspaceBytes = { 0 }, limits = AttachmentLimits(),
                )
                release.await()
                r
            },
            describeAttachments = { uris -> uris.map { PendingAttachment(it, "报表.csv", 3L) } },
            shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.openConversation(id)
        vm.attach(listOf("content://x/1"))
        runCurrent()
        vm.input("汇总")

        // Switching to another conversation during copy: don't send, delete the copy; on return, the draft and attachment selection are still there
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertEquals(listOf("报表.csv"), inbox.list()!!.toList())
        vm.openConversation(other)
        release.complete(Unit)
        runCurrent()
        assertTrue(calls.none { it.startsWith("start:") })
        assertTrue(inbox.list()!!.isEmpty())
        vm.openConversation(id)
        runCurrent()
        assertEquals("汇总", vm.ui.value.input)
        assertEquals(listOf("content://x/1"), vm.ui.value.attachments.map { it.uri })

        // During copy this conversation started another task (not attached to foreground): likewise don't send, delete the copy
        release = CompletableDeferred()
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        startedIn = id
        emit(TaskState.Running(1, "在做"))
        release.complete(Unit)
        runCurrent()
        assertTrue(calls.none { it.startsWith("start:") })
        assertTrue(inbox.list()!!.isEmpty())
        assertEquals(listOf("content://x/1"), vm.ui.value.attachments.map { it.uri })

        // Send again after the task ends: it goes out, and the workspace holds only this one
        emit(TaskState.Succeeded("好了"))
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertEquals(listOf("start:汇总\nAttachment:/workspace/inbox/报表.csv(3 B)"), calls.filter { it.startsWith("start:") })
        assertEquals(listOf("报表.csv"), inbox.list()!!.toList())
    }

    @Test fun attachmentsAloneCanBeSent() = runTest {
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true),
            importAttachments = { _, _ -> com.wangzan101.mika.cap.sandbox.ImportResult(listOf("/workspace/inbox/a.jpg" to 3L * 1024 * 1024), emptyList()) }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        assertTrue(vm.toggleAttachment(PendingAttachment("content://m/1", "a.jpg", 1L)))
        assertTrue(vm.send("", ok))
        runCurrent()
        assertEquals(listOf("start:Attachment:/workspace/inbox/a.jpg(3.0 MB)"), calls)
    }

    @Test fun failedImportWithTextKeepsDraftAndCanBeRetried() = runTest {
        var fails = true
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true),
            importAttachments = { _, _ ->
                if (fails) throw java.io.IOException("read failed")
                ImportResult(listOf("/workspace/inbox/a.pdf" to 1L), emptyList())
            }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.input("分析这个文件")
        vm.toggleAttachment(PendingAttachment("content://a", "a.pdf", 1L))
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertTrue(calls.isEmpty())
        assertEquals("分析这个文件", vm.ui.value.input)
        assertEquals(listOf("a.pdf"), vm.ui.value.attachments.map { it.name })
        assertEquals(listOf("a.pdf"), vm.ui.value.rejectedAttachments.map { it.name })
        fails = false
        assertTrue(vm.send(vm.ui.value.input, ok))
        runCurrent()
        assertEquals(listOf("start:分析这个文件\nAttachment:/workspace/inbox/a.pdf(1 B)"), calls)
        assertTrue(vm.ui.value.attachments.isEmpty())
    }

    @Test fun nothingIsSentWhenEveryAttachmentFailsAndThereAreNoWords() = runTest {
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true),
            importAttachments = { _, _ -> com.wangzan101.mika.cap.sandbox.ImportResult(emptyList(), listOf("huge.mov")) }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.toggleAttachment(PendingAttachment("content://m/1", "huge.mov", 1L))
        vm.send("", ok)
        runCurrent()
        assertTrue(calls.isEmpty())
        assertTrue(vm.ui.value.exchanges.isEmpty())
        assertEquals(listOf("huge.mov"), vm.ui.value.rejectedAttachments.map { it.name })
    }

    @Test fun pickingPhotosStopsAtTheLimit() = runTest {
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            sandboxReady = MutableStateFlow(true),
            describeAttachments = { uris -> uris.map { PendingAttachment(it, "p.jpg", 1L) } }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        repeat(AttachTray.LIMIT) { assertTrue(vm.toggleAttachment(PendingAttachment("content://m/$it", "p.jpg", 1L))) }
        assertFalse(vm.toggleAttachment(PendingAttachment("content://m/x", "p.jpg", 1L)))
        // Tapping an already selected one again deselects it
        assertTrue(vm.toggleAttachment(PendingAttachment("content://m/0", "p.jpg", 1L)))
        assertEquals(AttachTray.LIMIT - 1, vm.ui.value.attachments.size)
        vm.attach(listOf("content://f/1", "content://f/2"))
        runCurrent()
        assertEquals(AttachTray.LIMIT, vm.ui.value.attachments.size)
        assertEquals(1, vm.ui.value.overLimit)
        vm.dismissRejected()
        assertEquals(0, vm.ui.value.overLimit)
    }

    @Test fun sharedFilesShowOnTheLiveExchangeAndAreRestored() = runTest {
        val files = MutableStateFlow<List<com.wangzan101.mika.cap.sandbox.SharedFile>>(emptyList())
        val store = ConversationStore(tmp.newFolder())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, sharedFiles = files, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.send("导出表格", ok)
        emit(TaskState.Running(1, "整理"))
        val f = com.wangzan101.mika.cap.sandbox.SharedFile("表.xlsx", 5000, "Download/Claire/表.xlsx", "content://media/1")
        files.value = listOf(f)
        runCurrent()
        assertEquals(listOf(f), vm.ui.value.exchanges.last().files)
        emit(TaskState.Succeeded("好了\n依据: 已导出"))
        assertEquals(listOf(f), vm.ui.value.exchanges.last().files)

        val id = vm.ui.value.conversationId!!
        store.append(id, Turn("导出表格", "好了", "succeeded"), listOf(f))
        vm.openConversation(id)
        assertEquals(listOf(f), vm.ui.value.exchanges.single().files)
    }

    @Test fun sizeLabels() {
        assertEquals("12 B", ChatViewModel.sizeLabel(12))
        assertEquals("2 KB", ChatViewModel.sizeLabel(2048))
        assertEquals("1.5 MB", ChatViewModel.sizeLabel(1_572_864))
    }

    // ---- tasks of multiple conversations run concurrently ----
    private val shown = MutableStateFlow<Pair<String, TaskState>?>(null)
    private val active = MutableStateFlow<List<String>>(emptyList())

    private fun TestScope.parallelVm(
        store: ConversationStore,
        files: MutableStateFlow<List<com.wangzan101.mika.cap.sandbox.SharedFile>> = MutableStateFlow(emptyList()),
        sandbox: MutableStateFlow<Boolean> = MutableStateFlow(false),
    ) = ChatViewModel(
        backgroundScope, state, stage, actions, store,
        shownTask = shown, activeConversations = active, runGoal = { if (it == "b") "查快递" else null },
        sharedFiles = files, sandboxReady = sandbox,
    ).also { runCurrent() }

    private fun TestScope.show(conversationId: String, s: TaskState) {
        shown.value = conversationId to s
        runCurrent()
    }

    /** Delete the conversation on screen: immediately swap in a fresh empty one, drop it from the sidebar, and hand the deletion off to the background. */
    @Test fun deletingTheOpenConversationShowsAFreshOne() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded"))
        store.append("b", Turn("订票", "好了", "succeeded"))
        val removed = mutableListOf<String>()
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, removeConversation = { removed += it; store.delete(it) }, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation("a")
        assertEquals(1, vm.ui.value.exchanges.size)

        vm.deleteConversation("a")
        runCurrent()
        assertEquals(listOf("a"), removed)
        assertEquals(setOf("a"), vm.deleted.value)
        assertTrue(vm.ui.value.conversationId != "a")
        assertTrue(vm.ui.value.exchanges.isEmpty())
        assertEquals(ComposerMode.Idle, vm.ui.value.composer)

        // Deleting another conversation: the one on screen stays put
        vm.openConversation("b")
        vm.deleteConversation("x")
        runCurrent()
        assertEquals("b", vm.ui.value.conversationId)
        assertEquals(listOf("订票"), vm.ui.value.exchanges.map { it.goal })
    }

    /** Batch delete: several are deleted together and progress advances one by one; a failed deletion doesn't block the rest, and at the end it honestly reports how many failed. */
    @Test fun deletingABatchReportsProgressAndFailures() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        listOf("a", "b", "c").forEach { store.append(it, Turn("问题 $it", "好", "succeeded")) }
        val blocker = java.io.File(dir, "b.json.tmp")
        assertTrue(blocker.mkdir())
        val removed = mutableListOf<String>()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, store,
            removeConversation = { id ->
                store.delete(id)
                removed += id
            }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }

        vm.deleteConversations(listOf("a", "b", "c"))
        // Remove from the drawer immediately on submit, without waiting for the background delete to finish
        assertEquals(setOf("a", "b", "c"), vm.deleted.value)
        assertEquals(DeleteBatch(3, 0, 0), vm.deleteBatch.value)

        runCurrent()
        assertEquals(listOf("a", "c"), removed)
        assertEquals(setOf("a", "c"), vm.deleted.value)
        assertEquals(listOf("b"), store.list().map { it.id })
        assertEquals(DeleteBatch(3, 3, 1), vm.deleteBatch.value)
        assertTrue(vm.deleteBatch.value!!.finished)

        assertTrue(blocker.delete())
        vm.deleteConversations(listOf("b"))
        runCurrent()
        assertEquals(listOf("a", "c", "b"), removed)
        assertTrue(store.list().isEmpty())
        assertEquals(DeleteBatch(1, 1, 0), vm.deleteBatch.value)
        vm.clearDeleteBatch()
        assertNull(vm.deleteBatch.value)
    }

    /** Rename and pin in the drawer: persist them, and the drawer reorders from what was stored (pinned ones in a "Pinned" section, most recently pinned first); deleted conversations are no longer modified. */
    @Test fun renameAndPinReorderTheDrawer() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded"))
        store.append("b", Turn("订票", "好了", "succeeded"))
        store.append("c", Turn("写周报", "好了", "succeeded"))
        var now = 1_000L
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, clock = { now }, removeConversation = { store.delete(it) }, shownTask = shown, activeConversations = active).also { runCurrent() }
        fun sections() = drawerSections(store.list(), CurrentConversation(null, false, "", ""), emptyList(), vm::runningGoal, 0L)

        vm.renameConversation("b", " 回家的票 ")
        vm.setPinned("c", true)
        now = 2_000L
        vm.setPinned("b", true)
        val s = sections()
        assertEquals(listOf("回家的票", "写周报"), s.pinned.map { it.title })
        assertEquals(listOf("a"), s.recent.map { it.id })

        vm.setPinned("b", false)
        assertEquals(listOf("c"), sections().pinned.map { it.id })
        assertEquals(setOf("a", "b"), sections().recent.mapNotNull { it.id }.toSet())

        vm.deleteConversation("c")
        runCurrent()
        vm.renameConversation("c", "不该写进去")
        vm.setPinned("c", true)
        assertNull(store.title("c"))
        assertNull(store.pinnedAt("c"))
    }

    /** A deleted conversation that someone writes into again (the floating capsule keeps talking under that id): the sidebar lists it again. */
    @Test fun aDeletedConversationThatIsWrittenAgainIsListedAgain() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded"))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, removeConversation = { store.delete(it) }, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.deleteConversation("a")
        runCurrent()
        assertEquals(setOf("a"), vm.deleted.value)
        store.append("a", Turn("再来", "好", "succeeded"))
        runCurrent()
        assertTrue(vm.deleted.value.isEmpty())
    }

    /** Deleting the on-screen conversation that is running a task: stop following that task, and its later state is not carried into the new conversation. */
    @Test fun deletingARunningOpenConversationStopsFollowingIt() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val vm = parallelVm(store)
        vm.switchTo("a")
        assertTrue(vm.send("设置版本号", ok))
        active.value = listOf("a")
        show("a", TaskState.Running(1, "打开设置"))
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)

        vm.deleteConversation("a")
        runCurrent()
        val fresh = vm.ui.value.conversationId
        assertTrue(fresh != null && fresh != "a")
        assertEquals(ComposerMode.Idle, vm.ui.value.composer)
        assertFalse(vm.ui.value.pip.visible)
        show("a", TaskState.Running(2, "看屏幕"))
        show("a", TaskState.Cancelled)
        assertTrue(vm.ui.value.exchanges.isEmpty())
        assertEquals(fresh, vm.ui.value.conversationId)
    }

    // A child conversation dispatched from the foreground does not appear directly in the UI: whichever entry point opens it, it is the chat it belongs to; the sidebar's "In progress" list also shows that chat, with what is being worked on written below
    @Test fun deskChildAlwaysShownAsItsParent() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("p", Turn("比比哪家便宜", "我来对比", "desk"))
        store.append("a", Turn("查天气", "晴", "succeeded"))
        store.setDeskParent("b", "p")
        val vm = parallelVm(store)
        val opens: List<(String) -> Unit> = listOf(
            vm::switchTo, vm::openConversation,
            { id -> vm.openConversationAt(id, ChatTarget.Message(0, null)) },
        )
        opens.forEach { open ->
            vm.switchTo("a")
            open("b")
            assertEquals("p", vm.ui.value.conversationId)
            assertEquals(CurrentChat.Open("p"), store.currentChat())
        }
        vm.switchTo("a")
        active.value = listOf("b")
        runCurrent()
        assertEquals(listOf("p"), vm.otherRunning.value)
        val sections = drawerSections(store.list(), CurrentConversation("a", false, "查天气", ""), vm.otherRunning.value, vm::runningGoal, 0L,
            otherSubtitle = { id -> deskWorkLine(id, vm.runningByShown.value, vm::runningGoal) })
        assertEquals(listOf("p"), sections.running.map { it.id })
        assertEquals(listOf("查快递"), sections.running.map { it.subtitle })
        assertEquals(0, vm.branchTurn("r0"))
        // Just switched back to the owning chat; branching is not allowed even before the task board reconnects.
        vm.switchTo("p")
        assertNull(vm.branchTurn("r0"))
        assertNull(vm.retryTurn("u0"))
        // This chat is the one on screen: not counted as "another conversation running", but it is running itself
        runCurrent()
        assertEquals(emptyList<String>(), vm.otherRunning.value)
        assertEquals("查快递", deskWorkLine("p", vm.runningByShown.value, vm::runningGoal))
    }

    @Test fun otherRunningExcludesCurrent() = runTest {
        val vm = parallelVm(ConversationStore(tmp.newFolder()))
        vm.switchTo("a")
        active.value = listOf("a", "b", "c")
        runCurrent()
        assertEquals(listOf("b", "c"), vm.otherRunning.value)
        vm.switchTo("b")
        runCurrent()
        assertEquals(listOf("a", "c"), vm.otherRunning.value)
    }

    @Test fun switchToLoadsThatConversation() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("b", Turn("查天气", "晴\n依据:天气 App", "succeeded"))
        val vm = parallelVm(store)
        // Conversation a's task is running
        vm.switchTo("a")
        assertTrue(vm.send("设置版本号", ok))
        show("a", TaskState.Running(1, "打开设置"))
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)

        // Conversation b also has a running task: switching over first lets the service show it, loads history, and attaches its current state
        active.value = listOf("a", "b")
        show("b", TaskState.Running(2, "看屏幕"))
        vm.switchTo("b")
        assertEquals("b", vm.ui.value.conversationId)
        assertTrue("show:b" in calls)
        assertEquals(listOf("查天气", "查快递"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.last().status)
        // a's state does not leak into b's conversation
        show("a", TaskState.Succeeded("done"))
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.last().status)

        // b is on screen: stop only targets b's task, without changing the display first
        calls.clear()
        vm.cancel()
        assertEquals(listOf("cancel@b"), calls)

        // New conversation with no task: a new task can start even while other tasks are still running, without waiting for the service to go idle
        vm.newConversation()
        assertEquals(ComposerMode.Idle, vm.ui.value.composer)
        assertTrue(vm.send("新建闹钟", ok))
        assertEquals("start:新建闹钟", calls.last())
    }

    /** Switching conversations rebuilds ChatUi entirely: attachment support is a device capability that does not change per conversation, so the plus button must not disappear after a switch. */
    @Test fun switchToKeepsAttachmentsEnabled() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("b", Turn("查天气", "晴", "succeeded"))
        val vm = parallelVm(store, sandbox = MutableStateFlow(true))
        assertTrue(vm.ui.value.attachEnabled)

        // Switching back and forth between idle conversations
        vm.switchTo("a")
        assertTrue(vm.ui.value.attachEnabled)
        vm.switchTo("b")
        assertTrue(vm.ui.value.attachEnabled)

        // Switching to another conversation while one conversation's task is running
        vm.switchTo("a")
        assertTrue(vm.send("设置版本号", ok))
        show("a", TaskState.Running(1, "打开设置"))
        vm.switchTo("b")
        assertTrue(vm.ui.value.attachEnabled)
    }

    private val learnCalls = mutableListOf<String>()
    private val savedNotes = mutableListOf<com.wangzan101.mika.memory.RunNotes>()
    private val learning = object : LearningActions {
        override suspend fun undo(token: String): Boolean { learnCalls += "undo:$token"; return token != "expired" }
        override fun viewSkill(draftId: String) { learnCalls += "view:$draftId" }
        override suspend fun restoreSkill(name: String) { learnCalls += "restore:$name" }
        override suspend fun deleteSkill(name: String) { learnCalls += "delete:$name" }
        override suspend fun save(notes: com.wangzan101.mika.memory.RunNotes) { savedNotes += notes }
    }
    private val notesFlow = MutableStateFlow<Map<String, com.wangzan101.mika.memory.RunNotes>>(emptyMap())
    private fun item(id: String, content: String) = com.wangzan101.mika.core.learn.memory.MemoryItem(
        id, com.wangzan101.mika.core.learn.memory.MemoryKind.preference, content, emptyList(),
        com.wangzan101.mika.core.learn.memory.MemorySource("manual", atMs = 0), com.wangzan101.mika.core.learn.memory.MemoryStatus.active, createdAt = 0, updatedAt = 0,
    )
    private val items = MutableStateFlow(listOf(item("a", "用户点外卖不要香菜"), item("b", "用户喝咖啡不加糖"), item("p1", "点外卖先比价")))

    private fun TestScope.vmWithHistory(): ChatViewModel {
        val store = ConversationStore(tmp.newFolder())
        store.append("c1", Turn("点外卖", "已下单\n依据: 订单页", "succeeded", runId = "r1"))
        return ChatViewModel(backgroundScope, state, stage, actions, store, runNotes = notesFlow, learning = learning, memoryItems = items, shownTask = shown, activeConversations = active).also {
            runCurrent(); it.openConversation("c1"); runCurrent()
        }
    }

    private val remembered = com.wangzan101.mika.core.learn.memory.MemoryNote(com.wangzan101.mika.core.learn.memory.NoteKind.added, "a", "t1", null)

    @Test fun memoryNotesShownUnderResult() = runTest {
        val vm = vmWithHistory()
        notesFlow.value = mapOf("r1" to com.wangzan101.mika.memory.RunNotes("c1", "r1", listOf(remembered)))
        runCurrent()
        val note = vm.ui.value.exchanges.single().memoryNotes.single()
        assertEquals("Remembered: 用户点外卖不要香菜", vm.noteText(note))
        // Content is fetched live: once that item is deleted it reads "a deleted memory"
        items.value = items.value.filter { it.id != "a" }
        assertEquals("Remembered: a deleted memory", vm.noteText(note))
        // Read back from the stored turn when the conversation is reopened (only kind and id are stored)
        val store = ConversationStore(tmp.newFolder())
        store.append("c2", Turn("点外卖", "ok", "succeeded", runId = "r2", memoryNotes = listOf(remembered), usedMemory = listOf("a")))
        val vm2 = ChatViewModel(backgroundScope, state, stage, actions, store, shownTask = shown, activeConversations = active).also { runCurrent(); it.openConversation("c2"); runCurrent() }
        assertEquals(listOf(remembered), vm2.ui.value.exchanges.single().memoryNotes)
    }

    @Test fun undoRemovesNote() = runTest {
        val vm = vmWithHistory()
        val expired = remembered.copy(undoToken = "expired")
        notesFlow.value = mapOf("r1" to com.wangzan101.mika.memory.RunNotes("c1", "r1", listOf(remembered, expired)))
        runCurrent()
        vm.undoNote("r1", remembered); runCurrent()
        assertEquals(listOf("undo:t1"), learnCalls)
        assertEquals(listOf(expired), vm.ui.value.exchanges.single().memoryNotes)
        // Token expired: keep the note, just drop "Undo"
        vm.undoNote("r1", expired); runCurrent()
        assertEquals(listOf(expired.copy(undoToken = null)), vm.ui.value.exchanges.single().memoryNotes)
        assertEquals(listOf(expired.copy(undoToken = null)), savedNotes.last().memoryNotes)
    }

    @Test fun usedMemoryCountShown() = runTest {
        val vm = vmWithHistory()
        notesFlow.value = mapOf("r1" to com.wangzan101.mika.memory.RunNotes("c1", "r1", usedMemory = listOf("a", "b")))
        runCurrent()
        val ex = vm.ui.value.exchanges.single()
        assertEquals(listOf("用户点外卖不要香菜", "用户喝咖啡不加糖"), vm.usedMemoryTexts(ex.usedMemory))
        // After clearing all, nothing is listed (the UI uses this to hide "used n memories")
        items.value = emptyList()
        assertTrue(vm.usedMemoryTexts(ex.usedMemory).isEmpty())
    }

    @Test fun suspendedSkillRestoreAndView() = runTest {
        val vm = vmWithHistory()
        val learned = com.wangzan101.mika.core.learn.skills.SkillNote("Claire 学会了一项技能:发微信", draftId = "d1")
        val suspended = com.wangzan101.mika.core.learn.skills.SkillNote("这项技能最近不灵,先停用了", suspended = "wechat-msg")
        notesFlow.value = mapOf("r1" to com.wangzan101.mika.memory.RunNotes("c1", "r1", skillNotes = listOf(learned, suspended)))
        runCurrent()
        vm.viewSkill(learned)
        vm.restoreSkill("r1", suspended); runCurrent()
        assertEquals(listOf("view:d1", "restore:wechat-msg"), learnCalls)
        assertEquals(listOf(learned), vm.ui.value.exchanges.single().skillNotes)
    }

    // Pressing a button in a conversation with no run never lands on another conversation's run; the press carries the conversation that was on screen at that moment
    @Test fun buttonsInConversationWithoutRunGoNowhere() = runTest {
        val vm = parallelVm(ConversationStore(tmp.newFolder()))
        active.value = listOf("a")
        show("a", TaskState.WaitingInput("哪个?", null))
        vm.switchTo("b")
        calls.clear()
        vm.cancel(); vm.resume(); vm.answer("第一个"); vm.approve(7)
        assertTrue(calls.isEmpty())

        vm.switchTo("a")
        calls.clear()
        vm.resume()
        vm.switchTo("b")
        assertEquals(listOf("resume@a"), calls.filter { "@" in it })
    }

    // Takeover progress only follows the task of the conversation on screen; clear it when switching to a conversation with no task
    @Test fun takeoverStageFollowsScreenConversation() = runTest {
        val vm = parallelVm(ConversationStore(tmp.newFolder()))
        active.value = listOf("a")
        vm.switchTo("a")
        show("a", TaskState.WaitingTakeover("login", "请登录"))
        stage.value = Takeover.Stage.HandedOver
        runCurrent()
        assertEquals(Takeover.Stage.HandedOver, vm.ui.value.takeoverStage)
        vm.switchTo("b")
        assertEquals(Takeover.Stage.None, vm.ui.value.takeoverStage)
        stage.value = Takeover.Stage.Waiting
        runCurrent()
        assertEquals(Takeover.Stage.None, vm.ui.value.takeoverStage)
        vm.newConversation()
        assertEquals(Takeover.Stage.None, vm.ui.value.takeoverStage)
    }

    // Exported files, like success criteria, are per task: when the service shows another conversation's task, don't attach them to the on-screen conversation's card
    @Test fun sharedFilesFollowScreenConversation() = runTest {
        val files = MutableStateFlow<List<com.wangzan101.mika.cap.sandbox.SharedFile>>(emptyList())
        val vm = parallelVm(ConversationStore(tmp.newFolder()), files)
        active.value = listOf("a", "b")
        vm.switchTo("a")
        show("a", TaskState.Running(1, "整理"))
        val mine = com.wangzan101.mika.cap.sandbox.SharedFile("a.csv", 1, "Download/Claire/a.csv", "content://media/1")
        files.value = listOf(mine)
        runCurrent()
        assertEquals(listOf(mine), vm.ui.value.exchanges.last().files)
        show("b", TaskState.Running(1, "查快递"))
        files.value = listOf(com.wangzan101.mika.cap.sandbox.SharedFile("b.csv", 1, "Download/Claire/b.csv", "content://media/2"))
        runCurrent()
        assertEquals(listOf(mine), vm.ui.value.exchanges.last().files)
    }

    // Each conversation's card uses its own run id, regardless of which task the service is currently showing
    @Test fun endedCardUsesItsConversationsRunId() = runTest {
        val ended = MutableStateFlow<Map<String, String?>>(emptyMap())
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            endedRunId = MutableStateFlow("r-shown-other"), endedRunIds = ended,
            shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.switchTo("a")
        assertTrue(vm.send("设置版本号", ok))
        show("a", TaskState.Running(1, "打开设置"))
        // Another conversation's task ended; it is recorded only under that conversation
        ended.value = mapOf("b" to "r-b")
        runCurrent()
        assertNull(vm.ui.value.exchanges.last().runId)
        ended.value = mapOf("b" to "r-b", "a" to "r-a")
        show("a", TaskState.Succeeded("12"))
        assertEquals("r-a", vm.ui.value.exchanges.last().runId)
    }

    // The run id is attached as soon as it runs (so the "Run process" view is reachable right away), taken from the card's own conversation rather than the one the service is showing
    @Test fun runningCardUsesItsOwnConversationsLiveRunId() = runTest {
        val live = mutableMapOf<String, String>()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            endedRunIds = MutableStateFlow(mapOf("a" to "r-a")), liveRunId = { live[it] },
            shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.switchTo("a")
        assertTrue(vm.send("设置版本号", ok))
        live["b"] = "r-b"
        show("a", TaskState.Running(0, "正在准备"))
        assertNull("这个对话的任务还没分到编号:不拿别的对话的", vm.ui.value.exchanges.last().runId)
        live["a"] = "r-a"
        show("a", TaskState.Running(1, "打开设置"))
        assertEquals("r-a", vm.ui.value.exchanges.last().runId)
        show("a", TaskState.Succeeded("12"))
        assertEquals("r-a", vm.ui.value.exchanges.last().runId)
    }

    // While one conversation's task is running: a second can be started in a new conversation
    @Test fun newConversationStartsAnotherTaskWhileOneRuns() = runTest {
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        assertTrue(vm.send("设置版本号", ok))
        assertEquals("start:设置版本号", calls.last())
        val first = vm.ui.value.conversationId
        active.value = listOf(first!!)
        runCurrent()
        // A second task can be started in the new conversation
        vm.newConversation()
        assertTrue(vm.ui.value.conversationId != first)
        assertTrue(vm.send("新建闹钟", ok))
        assertEquals("start:新建闹钟", calls.last())
    }

    // Switching to a conversation with a running task makes the service show it
    @Test fun openingARunningConversationShowsItsTask() = runTest {
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()),
            shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        active.value = listOf("b")
        runCurrent()
        vm.openConversation("b")
        assertTrue("show:b" in calls)
    }

    // Whether there is a screen is also per task: when the one being displayed belongs to another conversation's task, don't enter this card
    @Test fun otherConversationsScreenStaysOut() = runTest {
        val screen = MutableStateFlow(true)
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, ConversationStore(tmp.newFolder()), screenOpen = screen,
            shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.switchTo("a")
        // Another conversation's task has the screen on: the new task has no screen yet, so no picture-in-picture
        assertTrue(vm.send("设置版本号", ok))
        assertFalse(vm.ui.value.pip.visible)
        show("b", TaskState.Running(1, "看屏幕"))
        runCurrent()
        show("a", TaskState.Running(1, "打开设置"))
        runCurrent()
    }

    // On a real device the UI thread is dispatched immediately: as soon as the service switches the display, the state arrives right away. Switching away and back to a still-running conversation,
    // the original words of that exchange, the steps (including those during the switch-away), and the files must all be there; it must not start a new one with empty original words
    @Test fun switchingBackRestoresTheRunningExchange() = runTest {
        val runStates = mapOf("a" to MutableStateFlow<TaskState>(TaskState.Running(0, "")), "b" to MutableStateFlow<TaskState>(TaskState.Running(0, "")))
        val fileA = com.wangzan101.mika.cap.sandbox.SharedFile("a.csv", 1, "Download/Claire/a.csv", "content://media/1")
        val runFiles = mapOf("a" to listOf(fileA), "b" to emptyList())
        val goals = mapOf("a" to "第一个任务", "b" to "第二个任务")
        val files = MutableStateFlow<List<com.wangzan101.mika.cap.sandbox.SharedFile>>(emptyList())
        // Same as the service: when switching the display, copy the files first, then the state carrying the conversation id
        val immediate = object : TaskActions by actions {
            override fun show(conversationId: String) {
                files.value = runFiles.getValue(conversationId)
                shown.value = conversationId to runStates.getValue(conversationId).value
            }
        }
        fun publish(c: String, s: TaskState) {
            runStates.getValue(c).value = s
            if (shown.value?.first == c) shown.value = c to s
        }
        val ui = kotlinx.coroutines.CoroutineScope(backgroundScope.coroutineContext + kotlinx.coroutines.test.UnconfinedTestDispatcher(testScheduler))
        val vm = ChatViewModel(
            ui, state, stage, immediate, ConversationStore(tmp.newFolder()),
            shownTask = shown, activeConversations = active, runGoal = goals::get, runState = runStates::get,
            sharedFiles = files,
        )
        vm.switchTo("a")
        assertTrue(vm.send("第一个任务", ok))
        active.value = listOf("a")
        immediate.show("a")
        publish("a", TaskState.Running(1, "打开设置", "phone_launch_app"))

        // switch to b, which has no task, and start a second task: a's exchange is set aside while a keeps running
        vm.switchTo("b")
        assertTrue(vm.send("第二个任务", ok))
        active.value = listOf("a", "b")
        immediate.show("b")
        publish("b", TaskState.Running(1, "看屏幕"))
        publish("a", TaskState.Running(2, "点版本号", "phone_tap", reason = "点版本号"))
        assertEquals("第二个任务", vm.ui.value.exchanges.last().goal)

        vm.switchTo("a")
        val ex = vm.ui.value.exchanges.last()
        assertEquals("第一个任务", ex.goal)
        assertEquals(listOf(fileA), ex.files)
        // a's progress is still recorded while switched away
        assertEquals("点版本号", ex.line)
        assertEquals(ExchangeStatus.Working, ex.status)
        assertEquals(1, vm.ui.value.exchanges.size)
    }

    @Test fun withdrawRemovesOnlyTheUnprocessedMessage() = runTest {
        val vm = vm()
        vm.send("当前任务", ok)
        emit(TaskState.Running(1, "在做"))
        steerFlow.value = listOf(SteerNote("s1", "撤回这句", SteerState.Pending), SteerNote("s2", "留下这句", SteerState.Pending))
        runCurrent()
        assertTrue(vm.withdrawSteer("s1"))
        assertEquals(listOf(SteerState.Withdrawn, SteerState.Pending), vm.ui.value.exchanges.single().steers.map { it.state })
        assertFalse(vm.withdrawSteer("s1"))
        assertEquals(1, calls.count { it == "withdraw:s1" })
        assertEquals("留下这句", vm.ui.value.exchanges.single().steers.last().text)
    }

    @Test fun queuedTrayFollowsStoreAndHidesClaimedAndFallback() = runTest {
        val vm = vm()
        vm.send("当前任务", ok)
        emit(TaskState.Running(1, "在做"))
        followUpFlow.value = listOf(QueuedFollowUp("q1", vm.ui.value.conversationId!!, "下一件"))
        runCurrent()
        val item = vm.ui.value.queued.single()
        // Claimed by the service: the queue bar is hidden
        followUpFlow.value = listOf(item.copy(claimed = true))
        runCurrent()
        assertTrue(vm.ui.value.queued.isEmpty())
        // Fallback items are not shown in the queue bar (left to the "Next" on the interjection row)
        followUpFlow.value = listOf(item.copy(claimed = false, source = QueuedSource.Fallback))
        runCurrent()
        assertTrue(vm.ui.value.queued.isEmpty())
        // Queued items from other conversations are not mixed in
        followUpFlow.value = listOf(item.copy(conversationId = "other"))
        runCurrent()
        assertTrue(vm.ui.value.queued.isEmpty())
    }

    @Test fun cancelAndEditQueuedUseTheServiceAndRestoreText() = runTest {
        val vm = vm()
        vm.send("当前任务", ok)
        emit(TaskState.Running(1, "在做"))
        val cid = vm.ui.value.conversationId!!
        followUpFlow.value = listOf(QueuedFollowUp("q1", cid, "取回这句"))
        runCurrent()
        val id = vm.ui.value.queued.single().id
        assertEquals("取回这句", vm.editQueued(id))
        assertTrue(vm.ui.value.queued.isEmpty())
        assertTrue(calls.contains("cancelQueued:$id"))

        followUpFlow.value = listOf(QueuedFollowUp("q2", cid, "取消这句"))
        runCurrent()
        val cancelId = vm.ui.value.queued.single().id
        assertTrue(vm.cancelQueued(cancelId))
        assertTrue(vm.ui.value.queued.isEmpty())
    }

    @Test fun stopKeepsExplicitQueue() = runTest {
        val vm = vm()
        vm.send("当前任务", ok)
        emit(TaskState.Running(1, "在做"))
        followUpFlow.value = listOf(QueuedFollowUp("q1", vm.ui.value.conversationId!!, "下一件"))
        runCurrent()
        vm.cancel()
        assertEquals(listOf("下一件"), vm.ui.value.queued.map { it.text })
    }


    @Test fun editingRestoresQuoteAndTextWithoutOverwritingAnotherQuote() = runTest {
        val vm = vm()
        vm.send("当前任务", ok)
        emit(TaskState.Running(1, "在做"))
        val quote = QuoteMessage.Quote(QuoteMessage.From.Mika, "明天有雨")
        steerFlow.value = listOf(SteerNote("s1", QuoteMessage.compose(quote, "改这句话"), SteerState.Pending))
        runCurrent()
        vm.quote(QuoteMessage.From.You, "正在写的引用")
        assertNull(vm.editSteer("s1"))
        vm.clearQuote()
        assertEquals("改这句话", vm.editSteer("s1"))
        assertEquals(QuoteMessage.Quotes(QuoteMessage.From.Mika, listOf(QuoteMessage.AnnotatedQuote("明天有雨"))), vm.ui.value.quote)
        assertEquals(SteerState.Withdrawn, vm.ui.value.exchanges.single().steers.single().state)
    }

    @Test fun failedWithdrawalDoesNotPretendTheModelMissedTheMessage() = runTest {
        val vm = vm()
        vm.send("当前任务", ok)
        emit(TaskState.Running(1, "在做"))
        steerFlow.value = listOf(SteerNote("s1", "模型刚取走", SteerState.Pending))
        runCurrent()
        canWithdraw = false
        assertNull(vm.editSteer("s1"))
        assertEquals(SteerState.Pending, vm.ui.value.exchanges.single().steers.single().state)
        assertNull(vm.ui.value.quote)
        steerFlow.value = listOf(SteerNote("s1", "模型刚取走", SteerState.Joined))
        runCurrent()
        assertFalse(vm.withdrawSteer("s1"))
        assertEquals(SteerState.Joined, vm.ui.value.exchanges.single().steers.single().state)
    }

    // Messages appended by the computer also show in the conversation, but long-press offers no withdraw or edit; calling directly can't withdraw either, and the service isn't asked
    @Test fun remoteSteersOfferNoWithdrawOrEdit() = runTest {
        val vm = vm()
        vm.send("当前任务", ok)
        emit(TaskState.Running(1, "在做"))
        val local = "s1"
        steerFlow.value = listOf(SteerNote(local, "手机插话", SteerState.Received), SteerNote("r", "电脑追加", SteerState.Received, remote = true))
        runCurrent()
        val exchanges = vm.ui.value.exchanges
        assertEquals(listOf(false, true), exchanges.single().steers.map { it.remote })
        assertNull(withdrawableSteer(exchanges, "m0-r"))
        assertEquals(local, withdrawableSteer(exchanges, "m0-$local")?.id)
        assertFalse(vm.withdrawSteer("r"))
        assertNull(vm.editSteer("r"))
        assertFalse(calls.any { it == "withdraw:r" })
        assertEquals(SteerState.Received, vm.ui.value.exchanges.single().steers.last().state)
    }

    // Messages inserted by the floating capsule with a screen, or by a browser page with a page description, also show in the conversation: fetching for edit would put the raw marker text into the input box, so only withdraw is offered, not edit
    @Test fun steersWithAScreenOrAPageCanOnlyBeWithdrawn() = runTest {
        val vm = vm()
        vm.send("当前任务", ok)
        emit(TaskState.Running(1, "在做"))
        val screen = UserScreenMessage.compose("s1", "这个按钮是干什么的")
        val page = AttachedPage.compose(AttachedPage.Page("https://example.com/a", "标题", "选中的一段"), "这段什么意思")
        steerFlow.value = listOf(SteerNote("s", screen, SteerState.Received), SteerNote("p", page, SteerState.Received))
        runCurrent()
        assertEquals("s", withdrawableSteer(vm.ui.value.exchanges, "m0-s")?.id)
        assertFalse(editableSteer(screen))
        assertFalse(editableSteer(page))
        assertNull(vm.editSteer("s"))
        assertNull(vm.editSteer("p"))
        assertFalse(calls.any { it.startsWith("withdraw:") })
        assertTrue(vm.withdrawSteer("p"))
        assertEquals(listOf(SteerState.Received, SteerState.Withdrawn), vm.ui.value.exchanges.single().steers.map { it.state })
        // Plain text and quoted messages remain editable as before
        assertTrue(editableSteer("改这句话"))
        assertTrue(editableSteer(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Mika, "明天有雨"), "改这句话")))
    }

    // Messages injected from elsewhere while a task is running (floating capsule, etc.) hang under this exchange; the service reports where they went
    @Test fun steerFromElsewhereShowsWhereItWent() = runTest {
        val vm = vm()
        vm.send("订明天的会议室", ok)
        emit(TaskState.Running(1, "", "phone_launch_app"))
        steerFlow.value = listOf(SteerNote("s1", "改成后天", SteerState.Pending))
        runCurrent()
        var ex = vm.ui.value.exchanges.single()
        assertEquals(listOf("改成后天"), ex.steers.map { it.text })
        assertNull(steerLabel(ex.steers.single().state))

        // The model received this message before its next step
        steerFlow.value = listOf(SteerNote("s1", "改成后天", SteerState.Joined))
        runCurrent()
        assertEquals("已加入当前任务", steerLabel(vm.ui.value.exchanges.single().steers.single().state))

        // Another message is injected and the task wraps up: this one never reached the task and becomes the next item
        steerFlow.value = listOf(SteerNote("s1", "改成后天", SteerState.Joined), SteerNote("s2", "顺便订午饭", SteerState.Pending))
        runCurrent()
        emit(TaskState.Succeeded("订好了"))
        ex = vm.ui.value.exchanges.single()
        assertEquals(listOf(SteerState.Joined, SteerState.Next), ex.steers.map { it.state })
        assertEquals("当前任务已结束，已排到下一件", steerLabel(ex.steers.last().state))
        assertEquals(1, vm.ui.value.exchanges.size)
    }

    // A steer interrupts the reply being written: that text is reported back together with the steer's outcome and attached to the steer; it is not lost when the state changes later
    @Test fun interruptedReplyStaysWithItsSteer() = runTest {
        val vm = vm()
        vm.send("查今天的天气", ok)
        emit(TaskState.Running(1, "", preview = "今天晴,最高"))
        steerFlow.value = listOf(SteerNote("s1", "改成查明天", SteerState.Pending))
        runCurrent()

        steerFlow.value = listOf(SteerNote("s1", "改成查明天", SteerState.Joined, interrupted = "今天晴,最高"))
        emit(TaskState.Running(2, ""))
        val note = vm.ui.value.exchanges.single().steers.single()
        assertEquals("今天晴,最高", note.interrupted)
        assertEquals(SteerState.Joined, note.state)

        steerFlow.value = listOf(SteerNote("s1", "改成查明天", SteerState.Joined))
        runCurrent()
        assertEquals("今天晴,最高", vm.ui.value.exchanges.single().steers.single().interrupted)
    }

    // As soon as the task's inbox accepts it, it echoes back "Received, next step: adjust the current task"; if the run ends here, it counts as the next item just like one not yet delivered
    @Test fun receivedSteerIsShownAtOnceAndBecomesNextIfTheRunEnds() = runTest {
        val vm = vm()
        vm.send("订明天的会议室", ok)
        emit(TaskState.Running(1, "", "phone_launch_app"))
        steerFlow.value = listOf(SteerNote("s1", "改成后天", SteerState.Received))
        runCurrent()
        val note = vm.ui.value.exchanges.single().steers.single()
        assertEquals(SteerState.Received, note.state)
        assertEquals("已收到，下一步调整当前任务", steerLabel(note.state))
        emit(TaskState.Succeeded("订好了"))
        assertEquals(SteerState.Next, vm.ui.value.exchanges.single().steers.single().state)
    }

    @Test fun stopCancelsReceivedSteersToo() = runTest {
        val vm = vm()
        vm.send("订明天的会议室", ok)
        emit(TaskState.Running(1, "", "phone_launch_app"))
        steerFlow.value = listOf(SteerNote("s1", "改成后天", SteerState.Received))
        runCurrent()
        vm.cancel()
        assertEquals(SteerState.Cancelled, vm.ui.value.exchanges.single().steers.single().state)
    }

    // The service reports the steer outcome only after wrap-up: still apply it to that exchange
    @Test fun lateSteerOutcomeStillLandsOnItsExchange() = runTest {
        val vm = vm()
        vm.send("查快递", ok)
        emit(TaskState.Running(1, "", "phone_launch_app"))
        steerFlow.value = listOf(SteerNote("s1", "只看顺丰的", SteerState.Pending))
        runCurrent()
        emit(TaskState.Failed("网络断了", FailKind.Environment))
        steerFlow.value = listOf(SteerNote("s1", "只看顺丰的", SteerState.Next))
        runCurrent()
        assertEquals(SteerState.Next, vm.ui.value.exchanges.single().steers.single().state)
    }

    // A failed action only says it failed; don't show the error code to the user
    @Test fun failedActionHidesErrorCode() = runTest {
        val vm = vm()
        vm.send("发消息", ok)
        emit(TaskState.Running(1, "", "phone_tap"))
        did(1, "act", "phone_tap", "com.chat", "ref_expired", failed = true)
        val row = vm.ui.value.exchanges.single().steps.single()
        assertEquals("点击 · 聊天", row.title)
        assertEquals("没成功", row.subtitle)
        assertFalse(row.toString().contains("ref_expired"))
    }

    // When asked to remember, it declines per the rules (not said by the user, sensitive, no explicit request to change): this is not a failure, so don't write "Didn't succeed" — state the decline and the reason; tools use the names shown in the UI
    @Test fun declinedMemoryWriteSaysWhyInsteadOfFailed() = runTest {
        val vm = vm()
        vm.send("总结几条写进记忆", ok)
        emit(TaskState.Running(1, "", "memory_save"))
        did(1, "observe", "memory_save", null, "content_not_from_user", failed = true)
        did(2, "observe", "memory_save", null, "sensitive", failed = true)
        did(3, "observe", "memory_edit", null, "edit_not_requested", failed = true)
        did(4, "observe", "memory_edit", null, "not_found", failed = true)
        val rows = vm.ui.value.exchanges.single().steps
        assertEquals(listOf("写入记忆", "写入记忆", "修改记忆", "修改记忆"), rows.map { it.title })
        assertEquals(listOf("不是你亲口说的，没有写入", "含敏感信息，没有写入", "你没明确要改或删，没有改动", "没成功"), rows.map { it.subtitle })
        assertFalse(rows.toString().contains("content_not_from_user") || rows.toString().contains("memory_save"))
        // Expanding a step and the run progress page use the same wording
        assertEquals("不是你亲口说的，没有写入", ChatCopy.effectLabel("quote_not_from_user"))
        assertEquals("没成功", ChatCopy.effectLabel("memory_full"))
        // With "let Claire summarize and remember on its own" enabled, but this message didn't ask it to remember
        assertEquals("这句话没让它记，没有写入", ChatCopy.effectLabel("inference_not_requested"))
    }

    // On stop, steers not yet handed to the task are discarded too and marked as cancelled
    @Test fun stopCancelsPendingSteers() = runTest {
        val vm = vm()
        vm.send("查快递", ok)
        emit(TaskState.Running(1, "", "phone_launch_app"))
        steerFlow.value = listOf(SteerNote("s1", "只看顺丰的", SteerState.Pending))
        runCurrent()
        vm.cancel()
        assertEquals("cancel@${vm.ui.value.conversationId}", calls.last())
        assertEquals(SteerState.Cancelled, vm.ui.value.exchanges.single().steers.single().state)
        assertEquals("已取消", steerLabel(SteerState.Cancelled))
        emit(TaskState.Cancelled)
        assertEquals(SteerState.Cancelled, vm.ui.value.exchanges.single().steers.single().state)
    }

    // The quote is sent along with the next message and cleared afterwards; if there is only a quote and no text, nothing is sent
    @Test fun quoteGoesWithTheNextMessage() = runTest {
        val vm = vm()
        vm.quote(QuoteMessage.From.Mika, "  明天有小雨 ")
        assertEquals(QuoteMessage.Quotes(QuoteMessage.From.Mika, listOf(QuoteMessage.AnnotatedQuote("明天有小雨"))), vm.ui.value.quote)
        assertFalse(vm.send("  ", ok))
        assertTrue(calls.isEmpty())

        assertTrue(vm.send("那要带伞吗", ok))
        val goal = "> [Quoting your earlier reply]\n> 明天有小雨\n\n那要带伞吗"
        assertEquals(listOf("start:$goal"), calls)
        assertEquals(goal, vm.ui.value.exchanges.single().goal)
        assertNull(vm.ui.value.quote)

        // Quote removed: only the text is sent as usual
        emit(TaskState.Succeeded("要带"))
        vm.quote(QuoteMessage.From.Mika, "x")
        vm.clearQuote()
        vm.send("再快一点", ok)
        assertEquals("start:再快一点", calls.last())
    }

    // The note box writes back on every keystroke: store input verbatim while typing, otherwise the controlled text field would delete a just-typed space on the spot (trim only when composing the message)
    @Test fun quoteNoteKeepsWhatWasTypedWhileTyping() = runTest {
        val vm = vm()
        vm.quote(QuoteMessage.From.Mika, "明天有小雨")
        vm.updateNote(0, "what ")
        assertEquals("what ", vm.ui.value.quote?.items?.single()?.note)
    }

    // The quote belongs only to the conversation on screen: clear it when switching conversations or starting a new one
    @Test fun quoteIsDroppedWhenTheConversationChanges() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        store.append(id, Turn("查天气", "晴", "succeeded"))
        val vm = vm(store)
        vm.quote(QuoteMessage.From.Mika, "晴")
        vm.openConversation(id)
        assertNull(vm.ui.value.quote)
        vm.quote(QuoteMessage.From.Mika, "晴")
        vm.newConversation()
        assertNull(vm.ui.value.quote)
    }

    // Editing an old message that has a quote can also add a note to the quote: what is saved must read back in the multi-segment format, and the quote must not turn into its own body text
    @Test fun editingAQuotedMessageAndAddingANoteKeepsTheQuoteReadable() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val quoted = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Mika, "明天有小雨"), "那要带伞吗")
        val vm = editingVm(Turn(quoted, "要带", "succeeded"), store = store)
        vm.updateNote(0, "这里的明天指哪天")
        assertTrue(vm.saveEditOnly())
        val saved = QuoteMessage.parseQuotes(store.turns(vm.ui.value.conversationId!!).single().userText)
        assertEquals(QuoteMessage.Quotes(QuoteMessage.From.Mika, listOf(QuoteMessage.AnnotatedQuote("明天有小雨", "这里的明天指哪天"))), saved.quotes)
        assertEquals("那要带伞吗", saved.words)
    }

    @Test fun editingOneNotePreservesTheOtherAnnotatedPassage() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val first = QuoteMessage.AnnotatedQuote("明天有小雨", "哪一天？")
        val second = QuoteMessage.AnnotatedQuote("建议带伞", "为什么？")
        val quotes = QuoteMessage.Quotes(QuoteMessage.From.Mika, listOf(first, second))
        val goal = QuoteMessage.compose(quotes, "继续")
        val vm = editingVm(Turn(goal, "好的", "succeeded"), store = store)
        assertEquals(quotes, vm.ui.value.quote)
        assertFalse(vm.hasPendingEditChanges())
        vm.updateNote(1, "需要雨衣吗？")
        assertTrue(vm.saveEditOnly())
        val saved = store.turns(vm.ui.value.conversationId!!).single().userText
        val updated = quotes.copy(items = listOf(first, second.copy(note = "需要雨衣吗？")))
        assertEquals(QuoteMessage.compose(updated, "继续"), saved)
    }

    // Saved turns with quotes come back unchanged on reopen (the UI draws the quoted turn from this); old turns have no quotes
    @Test fun quotedTurnsSurviveReopening() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        val quoted = QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Mika, "晴"), "那后天呢")
        store.append(id, Turn("查天气", "晴", "succeeded"))
        store.append(id, Turn(quoted, "多云", "succeeded", steers = listOf(QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.You, "查天气"), "顺便看风"))))
        val vm = vm(store)
        vm.openConversation(id)
        val (old, new) = vm.ui.value.exchanges
        assertNull(QuoteMessage.parse(old.goal).quote)
        assertEquals("查天气", QuoteMessage.parse(old.goal).words)
        assertEquals(QuoteMessage.Quote(QuoteMessage.From.Mika, "晴"), QuoteMessage.parse(new.goal).quote)
        assertEquals("那后天呢", QuoteMessage.parse(new.goal).words)
        assertEquals("顺便看风", QuoteMessage.parse(new.steers.single().text).words)
        assertEquals("查天气", ChatCopy.title(vm.ui.value.exchanges))
    }

    // Multiple quotes: several quotes from the same reply accumulate above the input box and are sent at once; each can be deleted or have its annotation edited
    @Test fun multipleQuotesAccumulateAndSendTogether() = runTest {
        val vm = vm()
        vm.addAnnotated(QuoteMessage.From.Mika, "明天上午有小雨", "这里的明天指哪天？")
        vm.quote(QuoteMessage.From.Mika, "建议带伞，午后转晴")
        val q = vm.ui.value.quote!!
        assertEquals(QuoteMessage.From.Mika, q.from)
        assertEquals(listOf("明天上午有小雨", "建议带伞，午后转晴"), q.items.map { it.text })
        assertEquals(listOf("这里的明天指哪天？", ""), q.items.map { it.note })

        vm.updateNote(1, "下午真的转晴吗")
        assertEquals("下午真的转晴吗", vm.ui.value.quote!!.items[1].note)

        vm.removeQuote(0)
        assertEquals(listOf("建议带伞，午后转晴"), vm.ui.value.quote!!.items.map { it.text })

        assertTrue(vm.send("那要带伞吗", ok))
        val goal = QuoteMessage.compose(
            QuoteMessage.Quotes(
                QuoteMessage.From.Mika,
                listOf(QuoteMessage.AnnotatedQuote("建议带伞，午后转晴", "下午真的转晴吗")),
            ),
            "那要带伞吗",
        )
        assertEquals(listOf("start:$goal"), calls)
        assertNull(vm.ui.value.quote)
    }

    @Test fun emptyQuoteTextIsNotAppendedAndEmptyListAloneDoesNotSend() = runTest {
        val vm = vm()
        vm.quote(QuoteMessage.From.Mika, "   ")
        assertNull(vm.ui.value.quote)
        vm.addAnnotated(QuoteMessage.From.Mika, "", "note")
        assertNull(vm.ui.value.quote)
        // Quote only, no text written: don't send
        vm.quote(QuoteMessage.From.Mika, "明天有小雨")
        assertFalse(vm.send("", ok))
        assertTrue(calls.isEmpty())
        // Remove the last one, list is empty and no text either: don't send
        vm.removeQuote(0)
        assertNull(vm.ui.value.quote)
        assertFalse(vm.send("", ok))
        assertTrue(calls.isEmpty())
    }

    @Test fun quotingFromADifferentSourceReplacesThePendingList() = runTest {
        val vm = vm()
        vm.quote(QuoteMessage.From.Mika, "Claire 的话")
        vm.quote(QuoteMessage.From.You, "我自己说过的话")
        val q = vm.ui.value.quote!!
        assertEquals(QuoteMessage.From.You, q.from)
        assertEquals(listOf("我自己说过的话"), q.items.map { it.text })
    }

    // Steers handed to the task are saved with that turn: they still show under that turn after reopening the conversation or restarting
    @Test fun joinedSteersSurviveReopening() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        store.append(id, Turn("订会议室", "订好了", "succeeded", steers = listOf("要大一点的")))
        val vm = vm(store)
        vm.openConversation(id)
        val ex = vm.ui.value.exchanges.single()
        assertEquals(listOf("要大一点的"), ex.steers.map { it.text })
        assertEquals("已加入当前任务", steerLabel(ex.steers.single().state))
    }

    // The reply segment interrupted by the interjection is saved with that turn too, and on reopening it is still attached to that interjection; the one that wasn't interrupted has none
    @Test fun interruptedRepliesSurviveReopening() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        store.append(id, Turn("查天气", "明天多云", "succeeded", steers = listOf("改成查明天", "顺便看看后天"), interruptedReplies = listOf("今天晴", "")))
        val vm = vm(store)
        vm.openConversation(id)
        assertEquals(listOf("今天晴", null), vm.ui.value.exchanges.single().steers.map { it.interrupted })
    }

    // A reply that finished before the interjection: it is reported back along with the interjection's outcome and isn't lost when the state changes later; after saving and reopening it is still attached to that interjection
    @Test fun finishedReplyStaysWithItsSteer() = runTest {
        val vm = vm()
        vm.send("查今天的天气", ok)
        emit(TaskState.Running(1, "", preview = "今天晴,最高 25 度。"))
        steerFlow.value = listOf(SteerNote("s1", "改成查明天", SteerState.Pending))
        runCurrent()
        steerFlow.value = listOf(SteerNote("s1", "改成查明天", SteerState.Joined, finished = "今天晴,最高 25 度。"))
        emit(TaskState.Running(2, ""))
        steerFlow.value = listOf(SteerNote("s1", "改成查明天", SteerState.Joined))
        runCurrent()
        assertEquals("今天晴,最高 25 度。", vm.ui.value.exchanges.single().steers.single().finished)
    }

    @Test fun finishedRepliesSurviveReopening() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        store.append(id, Turn("查天气", "明天多云", "succeeded", steers = listOf("改成查明天", "顺便看看后天"), finishedReplies = listOf("今天晴", "")))
        val vm = vm(store)
        vm.openConversation(id)
        assertEquals(listOf("今天晴", null), vm.ui.value.exchanges.single().steers.map { it.finished })
    }

    // ---- Tasks started elsewhere (floating capsule, scheduled tasks) and saved turns ----

    /** The service state carries the conversation id ([shown]). */
    private fun TestScope.taggedVm(store: ConversationStore, endedRunId: MutableStateFlow<String?> = MutableStateFlow(null)) = ChatViewModel(
        backgroundScope, state, stage, actions, store, endedRunId = endedRunId,
        shownTask = shown, activeConversations = active, runGoal = { if (it == "a") "胶囊里说的" else null }, steers = steerFlow, activities = acts,
    ).also { runCurrent() }

    /** The task shown by the service changed state: the tagged copy is written first, same as in the service. */
    private fun TestScope.serve(conversationId: String, s: TaskState) {
        shown.value = conversationId to s
        state.value = s
        runCurrent()
    }

    // A turn finished elsewhere and saved into the conversation on screen: appended right away, just one
    @Test fun turnSavedElsewhereIsReadOnTheIoDispatcher() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded", runId = "r1"))
        val held = mutableListOf<Runnable>()
        var holding = false
        val base = UnconfinedTestDispatcher(testScheduler)
        val io = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                if (holding) held += block else base.dispatch(context, block)
            }
        }
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, appLabel = { it },
            activities = acts, steers = steerFlow, followUps = followUpFlow, io = io, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation("a")
        runCurrent()
        holding = true
        store.append("a", Turn("订会议室", "订好了", "succeeded", runId = "r2"))
        runCurrent()
        // Disk read and parsing happen on io: until io is released, the screen still shows the old data
        assertEquals(1, held.size)
        assertEquals(listOf("查天气"), vm.ui.value.exchanges.map { it.goal })
        holding = false
        held.toList().also { held.clear() }.forEach { it.run() }
        runCurrent()
        assertEquals(listOf("查天气", "订会议室"), vm.ui.value.exchanges.map { it.goal })
    }

    @Test fun turnSavedElsewhereAppearsOnce() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded", runId = "r1"))
        val vm = vm(store)
        vm.openConversation("a")
        store.append("a", Turn("订会议室", "订好了", "succeeded", runId = "r2", steers = listOf("要大一点的")))
        runCurrent()
        assertEquals(listOf("查天气", "订会议室"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(listOf("要大一点的"), vm.ui.value.exchanges.last().steers.map { it.text })
        // That turn is modified later (memory hint added): re-read, no extra entry
        store.updateTurn("a", "r2") { it.copy(outcome = "订好了 3 楼") }
        runCurrent()
        assertEquals(2, vm.ui.value.exchanges.size)
        assertEquals("订好了 3 楼", (vm.ui.value.exchanges.last().status as ExchangeStatus.Done).answer)
    }

    // A turn saved into another conversation does not touch the conversation on screen
    @Test fun turnSavedInAnotherConversationLeavesScreenAlone() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded", runId = "r1"))
        val vm = vm(store)
        vm.openConversation("a")
        val before = vm.ui.value
        store.append("b", Turn("订会议室", "订好了", "succeeded", runId = "r2"))
        runCurrent()
        assertEquals(before, vm.ui.value)
    }

    // The task followed here ends and that turn is saved into the conversation: whether it is saved first or the end is reported first, there is only one entry, keeping the steps from here
    @Test fun ownRunSavedIsNotDuplicated() = runTest {
        val ended = MutableStateFlow<String?>(null)
        for (savedFirst in listOf(false, true)) {
            val store = ConversationStore(tmp.newFolder())
            val vm = taggedVm(store, ended)
            assertTrue(vm.send("查快递", ok))
            val id = vm.ui.value.conversationId!!
            serve(id, TaskState.Running(1, "", "phone_launch_app"))
            did(1, "act", "phone_launch_app", "com.chat")
            val turn = Turn("查快递", "到了", "succeeded", runId = "r-$savedFirst")
            ended.value = "r-$savedFirst"
            if (savedFirst) { store.append(id, turn); runCurrent() }
            serve(id, TaskState.Succeeded("到了"))
            if (!savedFirst) { store.append(id, turn); runCurrent() }
            val ex = vm.ui.value.exchanges.single()
            assertEquals("r-$savedFirst", ex.runId)
            assertTrue(ex.live)
            assertEquals(1, ex.steps.size)
            assertEquals(ComposerMode.Idle, vm.ui.value.composer)
            acts.value = emptyList()
        }
    }

    // A task started elsewhere in this on-screen conversation: keep showing it, use the task's own original text, attach messages inserted elsewhere too; after it ends and is saved, only one entry remains
    @Test fun runStartedElsewhereInThisConversationIsFollowed() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded", runId = "r1"))
        val ended = MutableStateFlow<String?>(null)
        val vm = taggedVm(store, ended)
        vm.openConversation("a")
        active.value = listOf("a")
        serve("a", TaskState.Running(1, "打开设置"))
        assertEquals(listOf("查天气", "胶囊里说的"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.last().status)
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        steerFlow.value = listOf(SteerNote("m1", "只看顺丰的", SteerState.Joined))
        runCurrent()
        assertEquals(listOf("只看顺丰的"), vm.ui.value.exchanges.last().steers.map { it.text })
        ended.value = "r2"
        serve("a", TaskState.Succeeded("好了"))
        store.append("a", Turn("胶囊里说的", "好了", "succeeded", runId = "r2", steers = listOf("只看顺丰的")))
        runCurrent()
        assertEquals(listOf("查天气", "胶囊里说的"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(listOf("只看顺丰的"), vm.ui.value.exchanges.last().steers.map { it.text })
    }

    // Opening (or returning to) a conversation with a running task that isn't being tracked here yet: attach right away, without waiting for the next state change
    @Test fun openingOrRefreshingAttachesActiveRun() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val vm = taggedVm(store)
        active.value = listOf("a")
        shown.value = "a" to TaskState.Running(2, "看屏幕")
        vm.openConversation("a")
        assertTrue("show:a" in calls)
        assertEquals("胶囊里说的", vm.ui.value.exchanges.single().goal)
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.single().status)

        // Attach again when returning to the foreground: already tracking, so don't start another entry
        vm.refresh()
        assertEquals(1, vm.ui.value.exchanges.size)
    }

    // A task from another conversation is not attached to the conversation shown on screen; when the task being tracked here is swapped out of view, let the service show it again
    @Test fun runInAnotherConversationIsNotAttached() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded", runId = "r1"))
        val vm = taggedVm(store)
        vm.openConversation("a")
        active.value = listOf("b")
        serve("b", TaskState.Running(1, "打开设置"))
        assertEquals(listOf("查天气"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(ComposerMode.Idle, vm.ui.value.composer)
        serve("b", TaskState.Succeeded("好了"))
        assertEquals(1, vm.ui.value.exchanges.size)

        assertTrue(vm.send("查快递", ok))
        active.value = listOf("a")
        serve("a", TaskState.Running(1, "", "phone_launch_app"))
        calls.clear()
        // The scheduled task is queued in conversation b, and the service shows it
        active.value = listOf("a", "b")
        serve("b", TaskState.Held(GateReason.queued("排队中:前面还有 1 个任务")))
        assertEquals(listOf("show:a"), calls)
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.last().status)
    }

    // A task adopted before any conversation exists: shown together with the turns saved for that conversation, and later-saved ones match up too
    @Test fun adoptingARunLoadsItsConversation() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded", runId = "r1"))
        val vm = taggedVm(store)
        active.value = listOf("a")
        serve("a", TaskState.Running(1, "打开设置"))
        assertEquals("a", vm.ui.value.conversationId)
        assertEquals(listOf("查天气", "胶囊里说的"), vm.ui.value.exchanges.map { it.goal })
    }

    // ---- Tasks started elsewhere, in the service's real order: shown first (state emitted), then registered in the task list ----

    private val goals = mutableMapOf<String, String>()
    private val endedRun = MutableStateFlow<String?>(null)

    private fun TestScope.registryVm(store: ConversationStore) = ChatViewModel(
        backgroundScope, state, stage, actions, store, appLabel = { if (it == "com.chat") "聊天" else it }, endedRunId = endedRun,
        shownTask = shown, activeConversations = active, runGoal = goals::get, steers = steerFlow, activities = acts,
    ).also { runCurrent() }

    /** The service starts a task: show it first (numbered status, state), then register it into the task list (conversation, original text). */
    private fun TestScope.startedElsewhere(conversationId: String, goal: String) {
        val s = TaskState.Running(0, "正在准备")
        shown.value = conversationId to s
        state.value = s
        runCurrent()
        goals[conversationId] = goal
        active.value = active.value + conversationId
        runCurrent()
    }

    // A message sent elsewhere (floating capsule) in this conversation on screen: while running, show that message and its steps, just like sending it here
    @Test fun runStartedElsewhereShowsMessageWhileRunning() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded", runId = "r1"))
        val vm = registryVm(store)
        vm.openConversation("a")
        startedElsewhere("a", "胶囊里说的")
        assertEquals(listOf("查天气", "胶囊里说的"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
        shown.value = "a" to TaskState.Running(1, "打开设置", "phone_launch_app")
        state.value = shown.value!!.second
        runCurrent()
        did(1, "act", "phone_launch_app", "com.chat")
        assertEquals(listOf("打开 App · 聊天"), vm.ui.value.exchanges.last().steps.map { it.text })
        // Returning to foreground adopts again: no separate exchange is created
        vm.refresh()
        assertEquals(2, vm.ui.value.exchanges.size)
        assertEquals("胶囊里说的", vm.ui.value.exchanges.last().goal)
        endedRun.value = "r2"
        serve("a", TaskState.Succeeded("好了"))
        store.append("a", Turn("胶囊里说的", "好了", "succeeded", runId = "r2"))
        runCurrent()
        assertEquals(listOf("查天气", "胶囊里说的"), vm.ui.value.exchanges.map { it.goal })
    }

    // Adopting a run started elsewhere when no conversation is on screen: that message is there too
    @Test fun adoptedRunShowsItsMessage() = runTest {
        val vm = registryVm(ConversationStore(tmp.newFolder()))
        startedElsewhere("a", "胶囊里说的")
        assertEquals("a", vm.ui.value.conversationId)
        assertEquals(listOf("胶囊里说的"), vm.ui.value.exchanges.map { it.goal })
    }

    // A run started elsewhere in a new conversation: listed as in progress in the sidebar; opening it (back to Claire) shows that message and the running state
    @Test fun runInNewConversationElsewhereOpensWithMessage() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded", runId = "r1"))
        val vm = registryVm(store)
        vm.openConversation("a")
        startedElsewhere("n", "新对话里说的")
        assertEquals(listOf("查天气"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(listOf("n"), vm.otherRunning.value)
        val sections = drawerSections(store.list(), CurrentConversation("a", false, "查天气", ""), vm.otherRunning.value, vm::runningGoal, 0L)
        assertEquals(listOf("新对话里说的"), sections.running.map { it.title })
        vm.openConversation("n")
        assertEquals("n", vm.ui.value.conversationId)
        assertEquals(listOf("新对话里说的"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.single().status)
        serve("n", TaskState.Succeeded("好了"))
    }

    // The answer being generated sits after steers already handed to the model and before steers not yet handed over
    @Test fun draftSitsBetweenJoinedAndWaitingSteers() {
        val joined = SteerNote("a", "改成明天", SteerState.Joined)
        val received = SteerNote("b", "简短点", SteerState.Received)
        val pending = SteerNote("c", "再简单点", SteerState.Pending)
        assertEquals(listOf(joined) to listOf(received, pending), steersAroundDraft(listOf(joined, received, pending)))
        assertEquals(listOf(joined) to emptyList<SteerNote>(), steersAroundDraft(listOf(joined)))
        assertEquals(emptyList<SteerNote>() to listOf(received), steersAroundDraft(listOf(received)))
    }
    /** Still working while waiting for another task to release the App: the progress line says who it is waiting for; this is neither paused nor something needing your attention. */
    @Test fun waitingForAnotherTasksAppIsStillWorking() = runTest {
        val vm = vm()
        vm.send("给张三发消息", ok)
        emit(TaskState.Running(2, "打开聊天", tool = "phone_launch_app", progress = com.wangzan101.mika.core.agent.RunProgress.WaitingForApp("聊天")))
        val ex = vm.ui.value.exchanges.single()
        assertEquals(ExchangeStatus.Working, ex.status)
        assertEquals("等另一个任务用完聊天", ex.line)
        assertEquals(ComposerMode.Busy, vm.ui.value.composer)
    }

    /** The small window pops up as soon as the screen opens; after the user closes it, only a small button remains and the task keeps running as usual. */
    @Test fun smallWindowCanBeClosedForThisTask() = runTest {
        val open = MutableStateFlow(false)
        val vm = vmWithScreen(open)
        vm.send("打开设置看电量", ok)
        emit(TaskState.Running(0, "正在准备"))
        assertFalse("还没开屏时不浮出来", vm.ui.value.pip.visible)
        open.value = true
        runCurrent()
        assertTrue(vm.ui.value.pip.visible)
        assertFalse(vm.ui.value.pip.closed)

        vm.closePip()
        assertTrue("关掉后还有小按钮", vm.ui.value.pip.visible)
        assertTrue(vm.ui.value.pip.closed)
        assertEquals(ExchangeStatus.Working, vm.ui.value.exchanges.single().status)
        // Later progress must not make it pop back up on its own
        emit(TaskState.Running(1, "点了设置"))
        assertTrue(vm.ui.value.pip.closed)

        vm.reopenPip()
        assertFalse("点小按钮再打开", vm.ui.value.pip.closed)
    }

    @Test fun pipSoundButtonAlwaysDispatchesRealActionAndDoesNotInventState() = runTest {
        val vm = vm()
        vm.send("打开视频", ok)
        val id = vm.ui.value.conversationId!!
        calls.clear()
        val before = vm.ui.value.pip
        // Direction is determined by the real audio record in the task (resume / mute again); the UI only sends real actions each time and does not track the toggle state itself
        vm.togglePipSound()
        vm.togglePipSound()
        assertEquals(listOf("toggle-sound@$id", "toggle-sound@$id"), calls)
        assertEquals(before, vm.ui.value.pip)
    }

    /** When the small window is closed and it needs you to take over: it does not pop open by itself, but the small button takes on the "needs your attention" look, and what you need to do still appears in the conversation card. */
    @Test fun closedSmallWindowStillSignalsWhenItNeedsYou() = runTest {
        val open = MutableStateFlow(false)
        val vm = vmWithScreen(open)
        vm.send("付款", ok)
        emit(TaskState.Running(0, "正在准备"))
        open.value = true
        runCurrent()
        vm.closePip()
        emit(TaskState.WaitingTakeover("payment", "要你付款"))
        val pip = vm.ui.value.pip
        assertTrue(pip.visible)
        assertTrue(pip.closed)
        assertFalse("关着时接管也不弹开", pip.expanded)
        assertEquals(PipMode.NeedsYou, pip.mode)
        assertTrue(vm.ui.value.exchanges.single().status is ExchangeStatus.NeedsTakeover)
    }

    /** Closing it only affects that one task: the next task still pops up the small window as usual. */
    @Test fun closingTheSmallWindowOnlyLastsForThatTask() = runTest {
        val open = MutableStateFlow(false)
        val vm = vmWithScreen(open)
        vm.send("打开设置看电量", ok)
        emit(TaskState.Running(0, "正在准备"))
        open.value = true
        runCurrent()
        vm.closePip()
        emit(TaskState.Succeeded("电量 80%"))
        open.value = false
        advanceTimeBy(ChatViewModel.DONE_LINGER_MS + 1)
        runCurrent()

        vm.send("再看看存储", ok)
        emit(TaskState.Running(0, "正在准备"))
        open.value = true
        runCurrent()
        assertTrue(vm.ui.value.pip.visible)
        assertFalse(vm.ui.value.pip.closed)
    }

    // ---------- Which conversation the capsule continues ----------
    // The capsule doesn't look at who last wrote the conversation file, but at which conversation the UI is currently in: these three changes each tell it once.

    @Test fun newChatTellsTheCapsuleItIsAFreshOne() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val vm = vm(store)
        assertEquals(null, store.currentChat())
        vm.newConversation()
        assertEquals(CurrentChat.Fresh, store.currentChat())
    }

    @Test fun openingAConversationTellsTheCapsuleWhichOne() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("c-old", Turn("查天气", "晴", "succeeded"))
        val vm = vm(store)
        vm.openConversation("c-old")
        assertEquals(CurrentChat.Open("c-old"), store.currentChat())
    }

    /** The first message in a new chat sets the id: the capsule then continues this conversation, not the previous one. */
    @Test fun theFirstMessageInANewChatTellsTheCapsuleItsId() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val vm = vm(store)
        vm.newConversation()
        assertTrue(vm.send("查天气", ok))
        val id = vm.ui.value.conversationId
        assertTrue(id != null)
        assertEquals(CurrentChat.Open(id!!), store.currentChat())
        emit(TaskState.Succeeded("晴"))
        // After it finishes it's still the same: the capsule doesn't jump back to the previous conversation
        assertEquals(CurrentChat.Open(id), store.currentChat())
    }

    /** Only records which two workspaces were copied, and returns the preset result. */
    private class FakeBranchWorkspace(var result: BranchCopyResult? = BranchCopyResult(copied = 1)) : BranchWorkspace {
        val calls = mutableListOf<Pair<String, String>>()
        override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long): BranchCopyResult? {
            calls += sourceId to targetId
            return result
        }
    }

    /** Branch from an answer: copy up to and including this turn, add a suffix to the title, switch to the new conversation; the original conversation is unchanged, and the workspace's inbox is copied too. */
    @Test fun branchFromCopiesThroughTheTurnAndOpensTheBranch() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        store.append(source, Turn("二", "乙", "succeeded"))
        store.append(source, Turn("三", "丙", "succeeded"))
        store.setTitle(source, "原对话")
        val workspace = FakeBranchWorkspace()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, store,
            branchWorkspace = workspace, branchTitle = { it + " · 分支" }, clock = { 123L }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.openConversation(source)

        val target = vm.branchFrom(1)

        assertNotNull(target)
        assertTrue(target != source)
        assertEquals(target, vm.ui.value.conversationId)
        assertEquals(listOf("一", "二"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(listOf("一", "二", "三"), store.turns(source).map { it.userText })
        assertEquals("原对话 · 分支", store.title(target!!))
        assertEquals(BranchOrigin(source, 1, afterTurn = true, at = 123L), store.branchOrigin(target))
        assertEquals(listOf(source to target), workspace.calls)
    }

    @Test fun anOldBranchWithMissingFilesCanStillBranchAndRetry() = runTest {
        val root = tmp.newFolder()
        val authority = "mika.attachfiles"
        val store = ConversationStore(tmp.newFolder(), KeptFiles.History(root, authority))
        val source = "old-branch"
        val kept = "$source/3fb01ee9-222e-4e8d-a145-5eb6e6fce2eb/report.md"
        val diskFile = File(root, kept).apply { parentFile!!.mkdirs(); writeText("仍可读的文档") }
        val live = SharedFile("report.md", diskFile.length(), uri = "content://$authority/kept/$kept")
        val missing = SharedFile("lost.pdf", uri = "content://$authority/kept/deleted/3fb01ee9-222e-4e8d-a145-5eb6e6fce2eb/lost.pdf")
        val outside = missing.copy(name = "outside.pdf", uri = missing.uri.replace("lost.pdf", "outside.pdf"))
        val public = SharedFile("public.txt", 5, "Download/Claire/public.txt", "content://media/external/downloads/42")
        val path = "/workspace/inbox/input.txt"
        val question = com.wangzan101.mika.core.agent.AttachmentLines.compose("二", listOf(path to "8 B"))
        store.append(source, Turn("一", "甲", "succeeded"), listOf(live, missing, public))
        store.append(source, Turn(question, "乙", "succeeded"))
        store.append(source, Turn("三", "丙", "succeeded"), listOf(outside))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(1)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 8) }
        }
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = workspace,
            io = testIo(), shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)
        val branch = requireNotNull(vm.branchFrom(requireNotNull(vm.branchTurn("r1"))))
        assertEquals(listOf("一", question), store.turns(branch).map { it.userText })
        assertEquals(listOf(live, public), vm.ui.value.exchanges.first().files)
        assertEquals(BranchCopyResult(1, missingHistoryFiles = listOf("lost.pdf")), vm.branchCopy.value)

        vm.openConversation(source)
        val retry = requireNotNull(vm.branchBefore(requireNotNull(vm.retryTurn("u1"))))
        assertEquals("二", retry.prefill)
        assertEquals(listOf(path), vm.ui.value.attachments.map { it.workspacePath })
        assertEquals(listOf(live, public), vm.ui.value.exchanges.single().files)
        assertEquals(listOf("lost.pdf"), vm.branchCopy.value?.missingHistoryFiles)
        assertEquals(listOf(live, missing, public), store.records(source).first().second)
        assertEquals("仍可读的文档", diskFile.readText())
    }

    @Test fun deletingABranchAfterResendingKeepsTheOriginalRemoteTaskFile() = runTest {
        val source = RemoteTaskService.newConversation()
        val kept = KeptFiles.History(tmp.newFolder(), "mika.attachfiles")
        val store = ConversationStore(tmp.newFolder(), kept)
        val card = SharedFile("report.txt", uri = "content://mika.attachfiles/kept/$source/3fb01ee9-222e-4e8d-a145-5eb6e6fce2eb/report.txt")
        val file = requireNotNull(kept.file(card.uri)).apply { parentFile!!.mkdirs(); writeText("original report") }
        store.append(source, Turn("Make a report", "Done", "succeeded"), listOf(card))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, io = testIo(), shownTask = shown,
            activeConversations = active, removeConversation = { store.delete(it) }).also { runCurrent() }

        vm.openConversation(source)
        val branch = requireNotNull(vm.branchFrom(requireNotNull(vm.branchTurn("r0"))))
        vm.openConversation(source)
        assertTrue(vm.startEditMessage(0))
        vm.input("Make a revised report")
        assertTrue(vm.saveEditAndResend(ok))
        vm.deleteConversation(branch)
        runCurrent()

        assertTrue(store.exists(source))
        assertTrue(store.records(source).isEmpty())
        assertFalse(store.exists(branch))
        assertEquals("original report", file.readText())
        store.delete(source)
        assertFalse(file.exists())
    }

    /** When the source conversation has no title, use the first sentence as the base and add a suffix. */
    @Test fun branchTitleFallsBackToTheFirstWords() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("帮我整理发票", "好了", "succeeded"))
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, store, branchTitle = { it + " · 分支" }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.openConversation(source)
        val target = vm.branchFrom(0)
        assertNotNull(target)
        assertEquals("帮我整理发票 · 分支", store.title(target!!))
    }

    /** Task running, input box busy, turn out of range, this turn not finished, no conversation: none of these branch. */
    @Test fun branchFromRefusesRunningBusyAndBadTurns() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        val activeNow = MutableStateFlow<List<String>>(emptyList())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, activeConversations = activeNow, shownTask = shown).also { runCurrent() }
        vm.openConversation(source)

        activeNow.value = listOf(source)
        runCurrent()
        assertTrue(vm.currentRunning())
        assertNull(vm.branchFrom(0))

        activeNow.value = emptyList()
        runCurrent()
        assertFalse(vm.currentRunning())
        assertNull(vm.branchFrom(1))
        assertNull(vm.branchFrom(-1))

        // After sending a new message the input is busy, so branching is no longer allowed
        assertTrue(vm.send("新一句", ok))
        assertNull(vm.branchFrom(0))
    }

    /** Workspace exceeds the limit and copying fails: the turn is branched as usual, and the UI gets the "Attachments were not all copied" notice. */
    @Test fun branchFromReportsAttachmentsThatDidNotCopy() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        val workspace = FakeBranchWorkspace(BranchCopyResult(copied = 0, truncated = true))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = workspace, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)

        assertNotNull(vm.branchFrom(0))
        assertEquals(BranchCopyResult(copied = 0, truncated = true), vm.branchCopy.value)
        vm.clearBranchCopy()
        assertNull(vm.branchCopy.value)
    }

    /** The source conversation file is corrupt: returns null and does not switch away. */
    @Test fun branchFromFailsWithoutSwitchingWhenTheSourceIsUnreadable() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        val vm = vm(store)
        vm.openConversation(source)
        java.io.File(dir, "$source.json").writeText("{not json")

        assertNull(vm.branchFrom(0))
        assertEquals(source, vm.ui.value.conversationId)
    }

    /** Re-ask from a user message: copy the turns before this round and return the text to prefill; the original conversation stays unchanged and we switch to a new conversation. */
    @Test fun branchBeforeCopiesEarlierTurnsAndReturnsPrefill() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        store.append(source, Turn("二", "乙", "succeeded"))
        store.append(source, Turn("三", "丙", "succeeded"))
        store.setTitle(source, "原对话")
        val workspace = FakeBranchWorkspace()
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, store,
            branchWorkspace = workspace, branchTitle = { it + " · 分支" }, clock = { 7L }, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }
        vm.openConversation(source)

        val result = vm.branchBefore(1)

        assertNotNull(result)
        val branch = result!!.conversationId
        assertEquals("二", result.prefill)
        assertFalse(result.needsReattach)
        assertEquals(listOf("一"), store.turns(branch).map { it.userText })
        assertEquals("原对话 · 分支", store.title(branch))
        assertEquals(BranchOrigin(source, 1, afterTurn = false, at = 7L), store.branchOrigin(branch))
        assertEquals(branch, vm.ui.value.conversationId)
        assertEquals(listOf("一"), vm.ui.value.exchanges.map { it.goal })
        assertEquals(listOf(source to branch), workspace.calls)
    }

    @Test fun retryWithAttachmentsKeepsGeneratedMediaFromEarlierTurnsReadable() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        val dirs = SandboxDirs(tmp.newFolder(), tmp.newFolder(), tmp.newFolder(), JVM_GATE, SandboxTree())
        val workspace = dirs.workspace(WorkspaceKey.Conversation(source))
        val files = listOf("inbox/a.pdf", "out/audio/line.wav", "out/images/cat.png", "out/video/clip.mp4")
        for (path in files) {
            File(workspace, path).apply { parentFile!!.mkdirs(); writeText(path) }
        }
        store.append(source, Turn("生成媒体", "好", "succeeded",
            audios = listOf(GeneratedAudio("/workspace/out/audio/line.wav")),
            photos = listOf(GeneratedPhoto("/workspace/out/images/cat.png")),
            videos = listOf(GeneratedVideo("/workspace/out/video/clip.mp4"))))
        store.append(source, Turn("附件:/workspace/inbox/a.pdf(11 B)", "好", "succeeded"))
        // JVM_GATE attachment reads/writes need Unix file attributes. Only replace this step; generated media uses real workspace copying.
        val branch = object : BranchWorkspace by AndroidBranchWorkspace(dirs) {
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> {
                assertEquals(listOf("/workspace/inbox/a.pdf"), paths)
                val target = dirs.workspace(WorkspaceKey.Conversation(targetId))
                File(workspace, "inbox/a.pdf").copyTo(File(target, "inbox/a.pdf"))
                return listOf(RetryAttachmentResult(paths.single(), RetryAttachmentStatus.COPIED, 11))
            }
        }
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = branch).also { runCurrent() }
        vm.openConversation(source)

        val retry = vm.branchBefore(1)!!

        assertTrue(retry.failures.isEmpty())
        assertEquals("/workspace/inbox/a.pdf", vm.ui.value.attachments.single().workspacePath)
        val target = dirs.workspace(WorkspaceKey.Conversation(retry.conversationId))
        for (path in files) assertEquals(path, File(target, path).readText())
        assertEquals(BranchCopyResult(3), vm.branchCopy.value)
    }

    @Test fun retryRestoresAttachmentsInOrderAndSendsEditedTextWithoutImportingThem() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        val paths = listOf("/workspace/inbox/a.pdf", "/workspace/inbox/b.jpg", "/workspace/inbox/c.jpg")
        store.append(source, Turn(paths.joinToString("\n") { "Attachment:$it(2 B)" }, "好", "succeeded"))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(0)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 2) }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 2) }
        }
        var imports = 0
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = workspace,
            importAttachments = { _, _ -> imports++; ImportResult(emptyList(), emptyList()) }, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)
        val result = vm.branchBefore(0)!!
        assertEquals("", vm.ui.value.input)
        assertEquals(paths, vm.ui.value.attachments.map { it.workspacePath })
        assertTrue(calls.none { it.startsWith("start:") })
        vm.removeAttachment(vm.ui.value.attachments[1].uri)
        vm.input("修改后的问题")
        assertTrue(vm.send("修改后的问题", ok))
        runCurrent()
        assertEquals(0, imports)
        assertEquals("start:修改后的问题\nAttachment:${paths[0]}(2 B)\nAttachment:${paths[2]}(2 B)", calls.last { it.startsWith("start:") })
        assertFalse(result.needsReattach)
    }

    @Test fun retryReportsMissingItemsAndKeepsDraftsSeparate() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        val first = "/workspace/inbox/a.pdf"
        val missing = "/workspace/inbox/b.jpg"
        store.append(source, Turn("原文\nAttachment:$first(2 B)\nAttachment:$missing(2 B)", "好", "succeeded"))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(0)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long) =
                listOf(RetryAttachmentResult(first, RetryAttachmentStatus.COPIED, 2), RetryAttachmentResult(missing, RetryAttachmentStatus.MISSING))
        }
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = workspace, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)
        vm.input("原会话草稿")
        val result = vm.branchBefore(0)!!
        assertEquals(listOf(missing), result.failures.map { it.path })
        assertEquals(listOf(first), vm.ui.value.attachments.map { it.workspacePath })
        vm.openConversation(source)
        assertEquals("原会话草稿", vm.ui.value.input)
        assertTrue(vm.ui.value.attachments.isEmpty())
        vm.openConversation(result.conversationId)
        assertEquals("原文", vm.ui.value.input)
        assertEquals(listOf(first), vm.ui.value.attachments.map { it.workspacePath })
    }

    @Test fun retryReportsFailuresForAttachmentsInEarlierTurns() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        val previous = "/workspace/inbox/old.pdf"
        val current = "/workspace/inbox/new.jpg"
        store.append(source, Turn("以前\nAttachment:$previous(2 B)", "好", "succeeded"))
        store.append(source, Turn("现在\nAttachment:$current(2 B)", "好", "succeeded"))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(0)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long): List<RetryAttachmentResult> {
                assertEquals(listOf(current, previous), paths)
                return listOf(RetryAttachmentResult(current, RetryAttachmentStatus.COPIED, 2), RetryAttachmentResult(previous, RetryAttachmentStatus.OVER_LIMIT))
            }
        }
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = workspace, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)
        val result = vm.branchBefore(1)!!
        assertEquals(listOf(previous), result.failures.map { it.path })
        assertEquals(listOf(current), vm.ui.value.attachments.map { it.workspacePath })
    }

    @Test fun retryDoesNotSendWhenRestoredFileDisappears() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        val path = "/workspace/inbox/a.pdf"
        store.append(source, Turn("看看\nAttachment:$path(2 B)", "好", "succeeded"))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(0)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 2) }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.MISSING) }
        }
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = workspace, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)
        vm.branchBefore(0)!!
        assertTrue(vm.send("看看", ok))
        runCurrent()
        assertTrue(calls.none { it.startsWith("start:") })
        assertEquals("看看", vm.ui.value.input)
        assertEquals(listOf("a.pdf"), vm.ui.value.rejectedAttachments.map { it.name })
        assertEquals(1, vm.ui.value.attachments.size)
    }

    // Resend after edit: the attachment from the original message is no longer in the workspace → don't send; this turn and the later turns are still there (same as a normal send with an attachment); stay in edit state and name the file
    @Test fun resendingAnEditedTurnWhoseAttachmentIsGoneKeepsTheLaterTurns() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        val path = "/workspace/inbox/a.pdf"
        val original = "看看\nAttachment:$path(2 B)"
        store.append(source, Turn(original, "好", "succeeded"))
        store.append(source, Turn("后来的一句", "也好", "succeeded"))
        val workspace = object : BranchWorkspace {
            override suspend fun copyInbox(sourceId: String, targetId: String, maxBytes: Long) = BranchCopyResult(0)
            override suspend fun copyInboxForRetry(sourceId: String, targetId: String, paths: List<String>, maxBytes: Long) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.COPIED, 2) }
            override suspend fun checkInboxAttachments(targetId: String, paths: List<String>) =
                paths.map { RetryAttachmentResult(it, RetryAttachmentStatus.MISSING) }
        }
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchWorkspace = workspace, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)
        runCurrent()

        assertTrue(vm.startEditMessage(0))
        vm.input("再看看")
        assertTrue(vm.saveEditAndResend(ok))
        runCurrent()

        // Both the store and the UI still show the original two turns; no task was started
        assertEquals(listOf(original, "后来的一句"), store.turns(source).map { it.userText })
        assertEquals(listOf(original, "后来的一句"), vm.ui.value.exchanges.map { it.goal })
        assertTrue(calls.none { it.startsWith("start:") })
        // Still in editing state; above the input box, the files that could not be added are named
        assertEquals(0, vm.ui.value.editing?.turnIndex)
        assertEquals("再看看", vm.ui.value.input)
        assertEquals(listOf("a.pdf"), vm.ui.value.rejectedAttachments.map { it.name })
    }

    /** There are no turns before the first one: a new conversation is empty; when the original message has attachments, the user is prompted to re-add them. */
    @Test fun branchBeforeTheFirstTurnIsEmptyAndFlagsAttachments() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("看这个\nAttachment:/workspace/inbox/a.pdf(1 KB)", "好", "succeeded"))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, branchTitle = { it + " · 分支" }, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.openConversation(source)

        val result = vm.branchBefore(0)

        assertNotNull(result)
        assertEquals("看这个", result!!.prefill)
        assertTrue(result.needsReattach)
        assertTrue(store.turns(result.conversationId).isEmpty())
        assertTrue(store.list().none { it.id == result.conversationId })
        assertEquals(result.conversationId, vm.ui.value.conversationId)
        assertTrue(vm.ui.value.exchanges.isEmpty())
    }

    /** The menu's displayed entries match the check after clicking: when this round hasn't ended, neither entry is shown and neither action runs; the same applies while running or busy. */
    @Test fun branchMenuMatchesWhatTheActionAllows() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        val activeNow = MutableStateFlow<List<String>>(emptyList())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, activeConversations = activeNow, shownTask = shown).also { runCurrent() }
        assertNull(vm.branchTurn("r0"))
        assertNull(vm.retryTurn("u0"))
        vm.openConversation(source)

        assertEquals(0, vm.branchTurn("r0"))
        assertEquals(0, vm.retryTurn("u0"))
        assertNull(vm.branchTurn("u0"))
        assertNull(vm.retryTurn("r0"))

        activeNow.value = listOf(source)
        runCurrent()
        assertNull(vm.branchTurn("r0"))
        assertNull(vm.retryTurn("u0"))

        activeNow.value = emptyList()
        runCurrent()
        // Send a new message: round 1 hasn't finished yet, the input box is busy, neither entry is shown, and the action does nothing
        assertTrue(vm.send("新一句", ok))
        assertNull(vm.branchTurn("r1"))
        assertNull(vm.retryTurn("u1"))
        assertNull(vm.retryTurn("u0"))
        assertNull(vm.branchBefore(1))
        assertNull(vm.branchFrom(1))
    }

    /** Task running, turn out of range, input box busy: none of them re-ask. */
    @Test fun branchBeforeRefusesRunningBusyAndBadTurns() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val source = store.newConversation()
        store.append(source, Turn("一", "甲", "succeeded"))
        val activeNow = MutableStateFlow<List<String>>(emptyList())
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, activeConversations = activeNow, shownTask = shown).also { runCurrent() }
        vm.openConversation(source)

        activeNow.value = listOf(source)
        runCurrent()
        assertNull(vm.branchBefore(0))

        activeNow.value = emptyList()
        runCurrent()
        assertNull(vm.branchBefore(1))
        assertNull(vm.branchBefore(-1))

        assertTrue(vm.send("新一句", ok))
        assertNull(vm.branchBefore(0))
    }
    /** Archive this conversation from the archive screen: switch to a new empty conversation, keep the original draft so it can still be edited after opening. */
    @Test fun archiveCurrentConversationStartsNewOneAndKeepsDraft() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded"))
        val vm = vm(store)
        vm.openConversation("a")
        vm.input("还没发出去的补充")
        runCurrent()

        assertTrue(vm.archiveConversation("a"))

        assertTrue(vm.ui.value.conversationId != "a")
        assertNotNull(store.archivedAt("a"))
        assertTrue(store.list().none { it.id == "a" })
        vm.openConversation("a")
        assertEquals("还没发出去的补充", vm.ui.value.input)
    }

    /** Archiving another conversation leaves the current one untouched and only hides it from the list. */
    @Test fun archiveOtherConversationKeepsCurrentAndHidesIt() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded"))
        store.append("b", Turn("订票", "好了", "succeeded"))
        val vm = vm(store)
        vm.openConversation("a")

        assertTrue(vm.archiveConversation("b"))

        assertEquals("a", vm.ui.value.conversationId)
        assertNotNull(store.archivedAt("b"))
        assertEquals(listOf("a"), store.list().map { it.id })
    }

    /** A conversation with running or queued tasks is not archived. */
    @Test fun archiveRunningConversationIsRefused() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded"))
        val running = MutableStateFlow(listOf("a"))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, activeConversations = running, shownTask = shown).also { runCurrent() }

        assertFalse(vm.archiveConversation("a"))
        assertNull(store.archivedAt("a"))
    }

    /** After unarchiving it returns to the list, and the original pin is preserved. */
    @Test fun unarchiveConversationBringsItBack() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded"))
        val vm = vm(store)
        vm.setPinned("a", true)
        assertTrue(vm.archiveConversation("a"))

        vm.unarchiveConversation("a")

        assertNull(store.archivedAt("a"))
        assertEquals(listOf("a"), store.list().map { it.id })
        assertNotNull(store.pinnedAt("a"))
    }

    /** Multi-select restore in the archive view: selected ones return to the list, unselected ones stay archived. */
    @Test fun unarchiveConversationsRestoresSelectedOnes() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("a", Turn("查天气", "晴", "succeeded"))
        store.append("b", Turn("订票", "好了", "succeeded"))
        store.append("c", Turn("记账", "记好了", "succeeded"))
        val vm = vm(store)
        listOf("a", "b", "c").forEach { assertTrue(store.setArchived(it, true)) }

        vm.unarchiveConversations(listOf("a", "c"))

        assertNull(store.archivedAt("a"))
        assertNull(store.archivedAt("c"))
        assertNotNull(store.archivedAt("b"))
        assertEquals(setOf("a", "c"), store.list().map { it.id }.toSet())
    }

    /** Multi-select archive in the normal sidebar: running and currently viewed ones are skipped, the rest are archived; returns how many were actually archived. */
    @Test fun archiveConversationsSkipsRunningAndCurrentOnes() = runTest {
        val store = ConversationStore(tmp.newFolder())
        listOf("a", "b", "c", "d").forEach { store.append(it, Turn("第 $it 个", "好", "succeeded")) }
        val running = MutableStateFlow(listOf("c"))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, activeConversations = running, shownTask = shown).also { runCurrent() }
        vm.openConversation("a")

        assertEquals(2, vm.archiveConversations(listOf("a", "b", "c", "d")))

        assertEquals("a", vm.ui.value.conversationId)
        assertNull(store.archivedAt("a"))
        assertNotNull(store.archivedAt("b"))
        assertNull(store.archivedAt("c"))
        assertNotNull(store.archivedAt("d"))
    }

    @Test fun batchArchiveSkipsUnsentDraftButArchivesSavedConversationWithDraft() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("saved", Turn("已有消息", "回答", "succeeded"))
        val vm = vm(store)
        vm.input("尚未发送")
        val unsent = vm.ui.value.conversationId!!
        vm.openConversation("saved")
        vm.input("已有对话的草稿")
        vm.newConversation()
        runCurrent()

        assertTrue(vm.withDrafts(store.list()).any { it.id == unsent })
        assertEquals(1, vm.archiveConversations(listOf(unsent, "saved")))
        assertNull(store.archivedAt(unsent))
        assertNotNull(store.archivedAt("saved"))
        vm.openConversation(unsent)
        assertEquals("尚未发送", vm.ui.value.input)
        vm.openConversation("saved")
        assertEquals("已有对话的草稿", vm.ui.value.input)
    }


    @Test fun projectDraftPersistsOnSendAndDeletesWithProject() = runTest {
        val conversations = ConversationStore(tmp.newFolder("chats"))
        val projects = com.wangzan101.mika.chat.ProjectStore(tmp.newFolder("projects"))
        val resolver = com.wangzan101.mika.chat.WorkspaceResolver(conversations, projects)
        val p1 = projects.create("科研").getOrThrow()
        var deletedProjectId: String? = null
        val vm = ChatViewModel(
            backgroundScope, state, stage, actions, conversations,
            appLabel = { it }, activities = acts, steers = steerFlow,
            projectStore = projects,
            removeProject = { pid -> deletedProjectId = pid },
            workspaceResolver = resolver, shownTask = shown, activeConversations = active,
        ).also { runCurrent() }

        vm.newConversation(p1.id)
        assertEquals(p1.id, vm.ui.value.projectId)
        vm.input("先建个草稿")
        val draftId = vm.ui.value.conversationId!!
        assertEquals(com.wangzan101.mika.cap.sandbox.WorkspaceKey.Project(p1.id), resolver.resolve(draftId))
        assertTrue(vm.send("先建个草稿", ok))
        assertEquals(p1.id, conversations.projectId(draftId))

        vm.deleteProject(p1.id)
        runCurrent()
        assertEquals(p1.id, deletedProjectId)
        assertTrue(vm.ui.value.conversationId != draftId)
        assertNull(vm.ui.value.projectId)
    }

    @Test fun deletingProjectImmediatelyMarksItsHiddenConversationForDeletion() = runTest {
        val store = ConversationStore(tmp.newFolder())
        store.append("parent", Turn("安排任务", "已完成", "desk"))
        store.setProject("parent", "project")
        store.append("member", Turn("办任务", "已完成", "succeeded"))
        store.setDeskParent("member", "parent")
        store.setProject("member", "project")
        store.append("legacy", Turn("旧任务", "已完成", "succeeded"))
        store.setDeskParent("legacy", "parent")
        val vm = vm(store)

        assertEquals(listOf("parent"), store.list().map { it.id })
        vm.deleteProject("project")

        assertEquals(setOf("parent", "member"), vm.deleted.value)
    }

    @Test fun choosingMainModelWaitsForFirstMessageBeforeWritingSidecar() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-2")
        val catalog = FakeMainModelCatalog(global = "m1", options = listOf(MainModelOption(choice, "m2")),
            labels = mapOf(choice to "m2"), allowed = setOf(choice))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, mainModels = catalog, shownTask = shown, activeConversations = active).also { runCurrent() }

        vm.chooseMainModel(choice)
        assertNull(vm.ui.value.conversationId)
        assertEquals(choice, vm.ui.value.mainModel.override)
        assertEquals("m2", vm.ui.value.mainModel.label)
        assertFalse(vm.ui.value.mainModel.fallback)
        assertTrue(tmp.root.listFiles().orEmpty().none { it.name.endsWith(".settings.json") })

        assertTrue(vm.send("用新模型", ok))
        val id = vm.ui.value.conversationId!!
        assertEquals(choice, store.settings(id).main)
        vm.chooseMainModel(null)
        assertNull(store.settings(id).main)
        assertNull(vm.ui.value.mainModel.override)
        assertEquals("m1", vm.ui.value.mainModel.label)
    }

    @Test fun thinkingEffortIsKeptWithTheModelChoiceAndFollowGlobalClearsIt() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-2")
        val catalog = FakeMainModelCatalog(global = "m1", options = listOf(MainModelOption(choice, "m2")),
            labels = mapOf(choice to "m2"), allowed = setOf(choice))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, mainModels = catalog, shownTask = shown, activeConversations = active).also { runCurrent() }

        vm.chooseReasoningEffort("high")
        vm.chooseMainModel(choice)
        assertEquals("high", vm.ui.value.mainModel.effort)
        assertTrue(vm.send("想深一点", ok))
        val id = vm.ui.value.conversationId!!
        assertEquals(com.wangzan101.mika.chat.ConversationSettings(choice, "high"), store.settings(id))
        assertEquals("high", store.runReasoningEffort(id))
        vm.chooseReasoningEffort(null)
        assertEquals(com.wangzan101.mika.chat.ConversationSettings(choice), store.settings(id))
        assertNull(vm.ui.value.mainModel.effort)
    }

    @Test fun assignedButUnmaterializedConversationDoesNotGetEarlySidecar() = runTest {
        val dir = tmp.newFolder()
        val store = ConversationStore(dir)
        val choice = ModelChoice.Group("group-2")
        val catalog = FakeMainModelCatalog(global = "m1", options = listOf(MainModelOption(choice, "组", group = true)),
            labels = mapOf(choice to "组"), allowed = setOf(choice))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store,
            mainModels = catalog, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.newConversation()
        val id = vm.ui.value.conversationId!!
        assertFalse(store.exists(id))

        vm.chooseMainModel(choice)
        assertFalse(java.io.File(dir, "$id.settings.json").exists())
        assertTrue(vm.send("第一句话", ok))
        assertEquals(choice, store.settings(id).main)
    }

    @Test fun unavailableChoiceIsRetainedWhileChipShowsGlobalFallback() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val id = store.newConversation()
        store.append(id, Turn("一", "甲", "succeeded"))
        val gone = ModelChoice.Model("gone")
        store.setSettings(id, com.wangzan101.mika.chat.ConversationSettings(gone))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store,
            mainModels = FakeMainModelCatalog(global = "m1"), shownTask = shown, activeConversations = active).also { runCurrent() }

        vm.openConversation(id)
        runCurrent()
        assertTrue(vm.ui.value.mainModel.fallback)
        assertEquals("m1", vm.ui.value.mainModel.label)
        assertEquals(gone, vm.ui.value.mainModel.override)
        assertEquals(gone, store.settings(id).main)
    }

    @Test fun catalogChangesRefreshChipWithoutChangingStoredChoice() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val catalog = FakeMainModelCatalog(global = "m1")
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, mainModels = catalog, shownTask = shown, activeConversations = active).also { runCurrent() }
        assertEquals("m1", vm.ui.value.mainModel.label)

        catalog.global = "m3"
        catalog.changes.emit(Unit)
        runCurrent()
        assertEquals("m3", vm.ui.value.mainModel.label)
        assertNull(vm.ui.value.mainModel.override)
    }

    @Test fun switchingConversationsDoesNotCarryPendingChoice() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val choice = ModelChoice.Model("cfg-2")
        val catalog = FakeMainModelCatalog(global = "m1", labels = mapOf(choice to "m2"), allowed = setOf(choice))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, mainModels = catalog, shownTask = shown, activeConversations = active).also { runCurrent() }
        vm.chooseMainModel(choice)
        vm.newConversation()
        assertNull(vm.ui.value.mainModel.override)
        assertEquals("m1", vm.ui.value.mainModel.label)
        assertTrue(vm.send("跟随全局", ok))
        assertNull(store.settings(vm.ui.value.conversationId!!).main)
    }

    @Test fun abandonedUnnumberedChoiceDoesNotReturnAfterOpeningExistingAndStartingNew() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val existing = store.newConversation()
        store.append(existing, Turn("已有", "回答", "succeeded"))
        val choice = ModelChoice.Model("cfg-2")
        val catalog = FakeMainModelCatalog(global = "m1", labels = mapOf(choice to "m2"), allowed = setOf(choice))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store, mainModels = catalog, shownTask = shown, activeConversations = active).also { runCurrent() }

        vm.chooseMainModel(choice)
        vm.openConversation(existing)
        vm.newConversation()

        assertTrue(vm.ui.value.conversationId != existing)
        assertNull(vm.ui.value.mainModel.override)
        assertEquals("m1", vm.ui.value.mainModel.label)
        assertTrue(vm.send("跟随全局", ok))
        assertNull(store.settings(vm.ui.value.conversationId!!).main)
    }

    @Test fun assignedDraftChoiceDoesNotLeakIntoAnotherConversation() = runTest {
        val store = ConversationStore(tmp.newFolder())
        val existing = store.newConversation()
        store.append(existing, Turn("已有", "回答", "succeeded"))
        val choice = ModelChoice.Model("cfg-2")
        val catalog = FakeMainModelCatalog(global = "m1", labels = mapOf(choice to "m2"), allowed = setOf(choice))
        val vm = ChatViewModel(backgroundScope, state, stage, actions, store,
            mainModels = catalog, shownTask = shown, activeConversations = active).also { runCurrent() }

        vm.chooseMainModel(choice)
        val draft = vm.claimConversation()
        vm.openConversation(existing)
        assertTrue(vm.send("不动旧对话", ok))

        assertNull(store.settings(existing).main)
        assertFalse(java.io.File(tmp.root, "$draft.settings.json").exists())
    }
}

private class FakeMainModelCatalog(
    var global: String? = null,
    private val options: List<MainModelOption> = emptyList(),
    private val labels: Map<ModelChoice, String> = emptyMap(),
    private val allowed: Set<ModelChoice> = emptySet(),
) : MainModelCatalog {
    override val changes = MutableSharedFlow<Unit>()
    override fun options(): List<MainModelOption> = options
    override fun usable(choice: ModelChoice?): ModelChoice? = choice?.takeIf { it in allowed }
    override fun label(choice: ModelChoice): String? = labels[choice]
    override fun globalLabel(): String? = global
    override fun isGroup(choice: ModelChoice): Boolean = choice is ModelChoice.Group
}
