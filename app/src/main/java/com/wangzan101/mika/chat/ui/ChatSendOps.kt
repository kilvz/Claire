package com.wangzan101.mika.chat.ui
import com.wangzan101.mika.core.miniapp.PageValues
import com.wangzan101.mika.chat.RetryAttachmentStatus
import com.wangzan101.mika.chat.CurrentChat
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.cap.sandbox.ImportResult
import com.wangzan101.mika.cap.sandbox.AttachmentFailure
import com.wangzan101.mika.core.agent.QuoteMessage
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.settings.Problem
import com.wangzan101.mika.task.SteerNote
import com.wangzan101.mika.task.SteerState
import com.wangzan101.mika.task.unconsumed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import com.wangzan101.mika.chat.ui.ChatReduce.state
import com.wangzan101.mika.chat.ui.ChatReduce.withAttachments

/** Sending: delegates to the front desk, answers, starts tasks with attachments, quotes, plus task buttons such as the queue row, stop, and takeover, and picture-in-picture. */
internal class ChatSendOps(private val vm: ChatViewModel, private val session: ChatSession) {
    private val _ui = session._ui
    private val libraryImports = session.libraryImports
    private var sharedDraftSerial by session::sharedDraftSerial
    private val _deleted = session._deleted
    private var liveIndex by session::liveIndex
    private var lingerJob by session::lingerJob
    private var screenSeen by session::screenSeen
    private var pipClosed by session::pipClosed
    private val scope = vm.scope
    private val actions = vm.actions
    private val store = vm.store
    private val activeConversations = vm.activeConversations
    private val importAttachments = vm.importAttachments
    private val clock = vm.clock
    private val branchWorkspace = vm.branchWorkspace
    private val sharedDrafts = vm.sharedDrafts
    private val teaching = vm.teaching
    private val paused = vm.paused
    private val onTeachingBlocked = vm.onTeachingBlocked
    private val projectStore = vm.projectStore
    private val workspaceResolver = vm.workspaceResolver

    /** "Quote" chosen on a long-press: the quoted content goes above the input field and is sent with the next message (carried by new tasks, steers and answers alike). Nothing is quoted when empty. */
    fun quote(from: QuoteMessage.From, text: String) {
        val t = text.trim()
        if (t.isNotEmpty()) {
            session.draftConversation()
            _ui.update { it.copy(quote = QuoteMessage.Quote(from, t)) }
        }
    }

    fun clearQuote() = _ui.update { it.copy(quote = null) }

    /**
     * Sends the text in the input field; when there is a quote, the quote goes before the text (see [QuoteMessage]) and is cleared after sending. Returns false when it was not sent (conditions not met).
     * Destination in order: hand it to the call when a call is waiting for the owner's reply; when a task is waiting for an answer it is the answer; with attachments, dispatch it as a new task the desk follows along (without going through the desk model);
     * everything else goes to this conversation's desk (the desk can still send while replying, without turning into "task running"). Never send while learning from the user or while the user has paused Claire.
     * Conversations of subtasks dispatched by the desk do not go through the desk (see [ChatDesk.handles]): while a task is running the message is inserted into it, when idle a new one is started, and with attachments the new task starts with them.
     */
    fun send(text: String, check: Prerequisites.Check): Boolean {
        val ui = _ui.value
        if (ui.editing != null) return false
        if (paused()) {
            vm.onPausedBlocked()
            return false
        }
        if (teaching()) {
            onTeachingBlocked()
            return false
        }
        if (ui.importing) return false
        // 输入框里的字(打的、说的、粘贴的):去掉小应用页面值的标记,见 PageValues
        val routed = route(PageValues.plain(text).trim(), ui, check)
        if (routed == Routed.Sent) {
            _ui.value.conversationId?.let(vm::flushPendingMainModel)
            clearSent(ui, text)
        }
        return routed != Routed.NotSent
    }

    private enum class Routed { NotSent, Sent, Importing }

    private fun withConversationMainModel(check: Prerequisites.Check): Prerequisites.Check {
        if (Problem.NoModel !in check.problems) return check
        val choice = vm.effectiveMainModelChoice(_ui.value.conversationId)
        if (vm.mainModels?.usable(choice) == null) return check
        return Prerequisites.Check(check.problems.filterNot { it == Problem.NoModel })
    }

    private fun route(words: String, ui: ChatUi, check: Prerequisites.Check): Routed {
        val goal = QuoteMessage.compose(ui.quote, words)
        val desk = vm.deskFor(ui.conversationId)
        // A call is waiting for the owner's reply: these words are the reply, so hand them to the call (it records them into this conversation); with attachments they still go to the call first and the attachments stay in the input bar
        if (words.isNotEmpty() && ui.conversationId?.let { vm.ownerAnswer(it, goal) } == true) return Routed.Sent
        // A task is waiting for an answer: these words are the answer
        if (words.isNotEmpty() && ui.composer == ComposerMode.Answer) {
            act { actions.answerIn(it, goal) }
            return Routed.Sent
        }
        // Only "no main model" can be filled in by this conversation's effective choice; all other preconditions are kept as they are.
        val check = withConversationMainModel(check)
        // With attachments: first copy them into this conversation's workspace, then dispatch a new task the desk follows (files are copied into the sub-conversation with it), whether or not a task is running;
        // when not going through the desk, start directly with the new task as before, and do not send while a task is running
        if (ui.attachments.isNotEmpty()) {
            if (desk == null && ui.composer != ComposerMode.Idle) return Routed.NotSent
            return if (sendWithAttachments(goal, ui.attachments, check)) Routed.Importing else Routed.NotSent
        }
        // A quote with no words is not sent
        if (words.isEmpty()) return Routed.NotSent
        if (!check.canStartTask) {
            _ui.update { it.copy(blocked = check.blockers) }
            return Routed.NotSent
        }
        val id = ui.conversationId ?: store.newConversation()
        if (ui.conversationId == null) vm.bindPendingMainModel(id)
        val accepted = deliver(id, goal, ui.composer)
        if (!accepted && desk != null && ui.conversationId == null) {
            vm.unbindPendingMainModel(id)
            vm.refreshMainModel()
        }
        return if (accepted) Routed.Sent else Routed.NotSent
    }

    /**
     * 不带新附件的一句 [goal] 交出去(输入框发送和编辑后重发共用):接了前台交给前台;
     * 不走前台时任务在跑就插给它(不另开),空着时开新任务。[editHistory] 是编辑重发时这句改前的版本。
     * 重发的 [beforeSend] 在入口确认接得下这句后才截断旧轮次。
     */
    private fun deliver(
        id: String,
        goal: String,
        composer: ComposerMode,
        editHistory: List<String> = emptyList(),
        beforeSend: (() -> Boolean)? = null,
    ): Boolean {
        val desk = vm.deskFor(id)
        if (desk != null) {
            claim(id)
            return desk.line(id).send(goal, editHistory, beforeSend)
        }
        if (composer == ComposerMode.Busy && beforeSend == null) return steer(id, goal)
        if (composer != ComposerMode.Idle || beforeSend?.invoke() == false) return false
        begin(goal, id, editHistory = editHistory)
        return true
    }

    /**
     * Interject words into the task running in this conversation: hang them under the current question-and-answer (shown first as "pending delivery") and hand them to the service.
     * Nothing is sent while the task is still waiting for the previous one to yield the service (it has not really started); the words stay in the input bar.
     */
    private fun steer(id: String, text: String): Boolean {
        if (liveIndex !in _ui.value.exchanges.indices) return false
        val note = SteerNote(java.util.UUID.randomUUID().toString(), text, SteerState.Pending)
        _ui.update { ui ->
            if (liveIndex !in ui.exchanges.indices) return@update ui
            val exchanges = ui.exchanges.toMutableList()
            exchanges[liveIndex] = exchanges[liveIndex].let { it.copy(steers = it.steers + note) }
            ui.copy(exchanges = exchanges)
        }
        actions.steer(id, note.id, text)
        return true
    }

    /** Sent: clear this message and the quote from the input bar; a system-shared draft with no attachments is dropped entirely, while one with attachments only has its text cleared. */
    private fun clearSent(ui: ChatUi, text: String) {
        val shared = ui.sharedDraft
        if (shared != null) {
            if (shared.attachments.isEmpty()) {
                vm.drafting.discardSharedDraft(shared)
            } else {
                val textCleared = shared.copy(text = "")
                sharedDrafts?.save(textCleared)
                _ui.update { if (it.sharedDraft == shared) it.copy(sharedDraft = textCleared) else it }
            }
        }
        _ui.update {
            it.copy(input = if (it.input == text) "" else it.input, quote = null)
        }
    }

    /** The id for this conversation is settled: bind the project chosen when the draft was attached and tell the floating capsule it is in this conversation now (a new conversation only gets an id at this point). */
    private fun claim(id: String) {
        val boundProject = (_ui.value.projectId ?: store.projectId(id))?.takeIf { projectStore == null || projectStore.get(it) != null }
        if (boundProject != null && store.projectId(id) != boundProject) {
            runCatching { store.setProject(id, boundProject) }
        }
        workspaceResolver?.setDraftProject(id, null)
        session.markCurrent(CurrentChat.Open(id))
    }

    /**
     * 带着附件发出去:先把附件复制进对话工作区的 inbox/(期间输入框上方显示正在添加),
     * 全部复制成功后,把每个附件写成一行「附件:<路径>(<大小>)」接在话后面,交给前台派成一件新任务
     * (见 [DeskChatOps.sendFiles]);没接前台时照旧在这条会话里开始任务。
     * 有附件没收下时保留草稿并列出失败项,由用户重试或移除后再发送。
     * 复制期间换了对话或开始了别的任务就不发了(复制进去的文件留在原对话的工作区里)。
     * 编辑后重发([fromDraft] 为 false)走同一条路:附件是这条会话工作区里已有的文件,不动输入框里的草稿;
     * 它把截掉旧轮次的 [commit] 留给这里:确定要发了(附件都收下了、还在这个对话里)才做,返回 false 就不发。
     */
    private fun sendWithAttachments(
        text: String,
        items: List<PendingAttachment>,
        check: Prerequisites.Check,
        fromDraft: Boolean = true,
        editHistory: List<String> = emptyList(),
        commit: () -> Boolean = { true },
    ): Boolean {
        if (!check.canStartTask) {
            _ui.update { it.copy(blocked = check.blockers) }
            return false
        }
        val id = session.draftConversation()
        val submitted = _ui.value.draft()
        val serialBefore = sharedDraftSerial
        val importingFileNames = if (fromDraft) submitted.sharedDraft?.attachments?.map { it.fileName }.orEmpty() else emptyList()
        sharedDrafts?.setImporting(importingFileNames, true)
        val importedUris = items.map { it.uri }.distinct()
        importedUris.forEach { uri -> libraryImports[uri] = (libraryImports[uri] ?: 0) + 1 }
        _ui.update { it.copy(importing = true, rejectedAttachments = emptyList(), overLimit = 0) }
        val desk = vm.deskFor(id)
        val preparing = scope.launch(start = if (desk != null) CoroutineStart.UNDISPATCHED else CoroutineStart.DEFAULT) {
            val r = try {
                val workspaceItems = items.filter { it.workspacePath != null }
                val checks = if (workspaceItems.all { it.workspaceConversationId == id }) {
                    branchWorkspace?.checkInboxAttachments(id, workspaceItems.map { it.workspacePath!! }).orEmpty()
                } else emptyList()
                if (workspaceItems.isEmpty()) {
                    importAttachments(id, items.map { it.uri })
                } else if (checks.size != workspaceItems.size || checks.any { it.status != RetryAttachmentStatus.COPIED || it.sizeBytes == null }) {
                    ImportResult(emptyList(), workspaceItems.map { it.name })
                } else {
                    var checked = 0
                    val added = mutableListOf<Pair<String, Long>>()
                    val rejected = mutableListOf<String>()
                    val failures = mutableListOf<AttachmentFailure>()
                    for (item in items) {
                        if (item.workspacePath != null) {
                            val result = checks[checked++]
                            added += result.path to result.sizeBytes!!
                        } else {
                            val result = importAttachments(id, listOf(item.uri))
                            added += result.added
                            rejected += result.rejected
                            failures += result.failures
                        }
                    }
                    ImportResult(added, rejected, failures)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ImportResult(emptyList(), items.map { it.name })
            } finally {
                sharedDrafts?.setImporting(importingFileNames, false)
                importedUris.forEach { uri ->
                    val count = (libraryImports[uri] ?: 1) - 1
                    if (count == 0) libraryImports.remove(uri) else libraryImports[uri] = count
                }
                session.updateDraft(id) { it.copy(importing = false) }
                session.releaseUnusedLibraryCopies()
            }
            session.updateDraft(id) { it.copy(importing = false, rejected = r.failures) }
            if (r.rejected.isNotEmpty()) return@launch
            val goal = withAttachments(text, r.added)
            val now = _ui.value
            if (goal.isEmpty() || now.conversationId != id || id in _deleted.value) return@launch
            // 交给前台时不看有没有任务在跑;不走前台时照旧:复制期间开始了别的任务就不发了,草稿和附件留着
            val accepted = desk != null || now.composer == ComposerMode.Idle
            // 编辑后重发到这里才截掉旧轮次,编辑前输入框里的草稿也在那一步放回来:当前的附件等它做完再读
            if (accepted && !commit()) return@launch
            val currentAttachments = _ui.value.attachments
            val draftReplaced = !fromDraft || sharedDraftSerial != serialBefore
            val keepNewerAttachments = draftReplaced || currentAttachments != submitted.attachments
            if (accepted && desk != null) {
                if (!keepNewerAttachments) vm.drafting.discardSharedDraft()
                claim(id)
                desk.line(id).sendFiles(text, goal, r.added, deskTitle(text, items), editHistory)
            } else if (accepted) {
                begin(goal, id, clearDraftAttachments = !keepNewerAttachments, editHistory = editHistory)
            }
            if (accepted) {
                vm.flushPendingMainModel(id)
                if (!draftReplaced) vm.drafting.discardSharedDraft()
                _ui.update {
                    it.copy(
                        input = if (!draftReplaced && it.input == submitted.input) "" else it.input,
                        quote = if (!draftReplaced && it.quote == submitted.quote) null else it.quote,
                        attachments = if (keepNewerAttachments) currentAttachments else emptyList(),
                    )
                }
                session.releaseUnusedLibraryCopies()
            }
        }
        desk?.line(id)?.trackAttachmentImport(preparing)
        return true
    }

    /** The title on the task card for an attachment send: the user's words (without the quote); when only files were sent, the file names. */
    private fun deskTitle(text: String, items: List<PendingAttachment>): String =
        QuoteMessage.words(text).trim().ifBlank { items.joinToString("、") { it.name } }

    /** 在对话 [id] 里开始新任务 [goal]:界面上加一问一答,交给服务。 */
    private fun begin(
        goal: String,
        id: String,
        clearDraftAttachments: Boolean = true,
        editHistory: List<String> = emptyList(),
    ) {
        lingerJob?.cancel()
        // Once the task has really started, the draft attachments are already in the workspace, so the private staging copies can be cleared.
        if (clearDraftAttachments) vm.drafting.discardSharedDraft()
        claim(id)
        // When the previous task wrapped up it cleared the screen before reporting the end, so what is read here is the state before the new task started;
        // in parallel mode that is another conversation's task screen, and the new task has no screen yet
        // A new message must not inherit the previous run's screen; once this run's screen is really created, screenOpen opens the small window.
        screenSeen = false
        pipClosed = false
        _ui.update {
            liveIndex = it.exchanges.size
            val nextAttachments = if (clearDraftAttachments) emptyList() else it.attachments
            it.copy(
                conversationId = id,
                exchanges = it.exchanges + Exchange(
                    goal,
                    emptyList(),
                    ExchangeStatus.Working,
                    live = true,
                    startedAt = clock(),
                    editHistory = editHistory,
                ),
                blocked = null,
                attachments = nextAttachments,
                pip = session.gated(PipUi(visible = true)),
                composer = ComposerMode.Busy,
                // If this message was already shown optimistically on the queue row and has now started, it must not be shown again as a row
                queued = it.queued.filterNot { q -> q.text == goal },
            )
        }
        // In parallel mode, hand it over directly even if the service is busy (another conversation's task is running)
        actions.start(goal, id)
    }

    /** When no task is running, start the first queued item ("start now" on the queue row). */
    fun startQueued() {
        val id = _ui.value.conversationId ?: return
        actions.drainFollowUps(id)
    }

    /** Cancels one persistent queued item that has not started; returns false once its turn has come. */
    fun cancelQueued(id: String): Boolean {
        val conversationId = _ui.value.conversationId ?: return false
        if (!actions.cancelFollowUp(conversationId, id)) return false
        _ui.update { it.copy(queued = it.queued.filterNot { q -> q.id == id }) }
        return true
    }

    /**
     * Pulls back a queued item: cancel it first, and only on success put the text back into the input field (the quote is
     * parsed as usual). Ones carrying screen/page markers can only be cancelled, not edited.
     */
    fun editQueued(id: String): String? {
        val ui = _ui.value
        if (ui.input.isNotBlank() || ui.quote != null || ui.attachments.isNotEmpty() || ui.importing) return null
        val item = ui.queued.firstOrNull { it.id == id } ?: return null
        if (!editableSteer(item.text)) return null
        if (!cancelQueued(id)) return null
        val parsed = QuoteMessage.parse(item.text)
        _ui.update { it.copy(input = parsed.words, quote = parsed.quote) }
        return parsed.words
    }

    fun withdrawSteer(messageId: String): Boolean {
        val ui = _ui.value
        val id = ui.conversationId ?: return false
        val note = ui.exchanges.getOrNull(liveIndex)?.steers?.firstOrNull { it.id == messageId } ?: return false
        if (!note.state.unconsumed || note.remote) return false
        if (!actions.withdrawSteer(id, messageId)) return false
        _ui.update { now -> now.copy(exchanges = now.exchanges.map { ex ->
            ex.copy(steers = ex.steers.map { if (it.id == messageId) it.copy(state = SteerState.Withdrawn) else it })
        }) }
        return true
    }

    fun editSteer(messageId: String): String? {
        val ui = _ui.value
        if (ui.input.isNotBlank() || ui.quote != null || ui.attachments.isNotEmpty() || ui.importing) return null
        val note = ui.exchanges.getOrNull(liveIndex)?.steers?.firstOrNull { it.id == messageId } ?: return null
        if (!editableSteer(note.text) || !withdrawSteer(messageId)) return null
        val parsed = QuoteMessage.parse(note.text)
        _ui.update { it.copy(input = parsed.words, quote = parsed.quote) }
        return parsed.words
    }

    fun editBlocked(): Boolean {
        val ui = _ui.value
        val id = ui.conversationId ?: return true
        if (id in activeConversations.value || id in _deleted.value || id in session.deleting) return true
        if (session.busy() || ui.importing || ui.queued.isNotEmpty()) return true
        if (ui.deskTasks.any { it.inProgress } || ui.exchanges.any { it.deskReply != null && it.status == ExchangeStatus.Working }) return true
        return false
    }

    fun editableTurn(key: String): Int? =
        retryableTurn(_ui.value.exchanges, key, editBlocked())

    fun startEditMessage(turnIndex: Int): Boolean {
        if (editBlocked()) return false
        val ui = _ui.value
        if (!canRetryAt(ui.exchanges, turnIndex, false)) return false
        val ex = ui.exchanges[turnIndex]
        val parts = EditableMessageParts.parse(ex.goal)
        val stashed = ui.editing?.stashedDraft ?: ui.draft()
        val hasReply = when (val st = ex.status) {
            is ExchangeStatus.Done -> st.answer.isNotBlank()
            is ExchangeStatus.Failed -> true
            is ExchangeStatus.Cancelled -> st.summary != null
            else -> false
        } || ex.deskReply?.isNotBlank() == true || ex.deskTasks.isNotEmpty()
        val preview = parts.words.ifBlank { parts.quote?.text.orEmpty() }.trim()
        val editing = EditingMessage(
            turnIndex = turnIndex,
            originalGoal = ex.goal,
            previewText = preview,
            hasLaterTurns = turnIndex < ui.exchanges.lastIndex,
            hasReply = hasReply,
            hasNonTextPayload = parts.hasNonTextPayload,
            stashedDraft = stashed,
        )
        _ui.update {
            it.copy(
                editing = editing,
                input = parts.words,
                quote = parts.quote,
                attachments = emptyList(),
                sharedDraft = null,
                rejectedAttachments = emptyList(),
                overLimit = 0,
                blocked = null,
            )
        }
        return true
    }

    fun cancelEditMessage() {
        val ui = _ui.value
        val editing = ui.editing ?: return
        _ui.update {
            editing.stashedDraft.applyTo(it).copy(editing = null, blocked = null)
        }
    }

    fun hasPendingEditChanges(): Boolean {
        val ui = _ui.value
        val editing = ui.editing ?: return false
        val parts = EditableMessageParts.parse(editing.originalGoal)
        if (!parts.canSave(ui.input)) return false
        return parts.compose(ui.input, ui.quote) != editing.originalGoal
    }

    fun saveEditOnly(): Boolean {
        if (editBlocked()) return false
        val ui = _ui.value
        val id = ui.conversationId ?: return false
        val editing = ui.editing ?: return false
        if (editing.turnIndex !in ui.exchanges.indices) return false
        val parts = EditableMessageParts.parse(editing.originalGoal)
        if (!parts.canSave(ui.input)) return false
        val newGoal = parts.compose(ui.input, ui.quote)
        val changed = newGoal != editing.originalGoal
        if (changed && !store.editTurnUserText(id, editing.turnIndex, newGoal)) {
            return false
        }
        _ui.update { now ->
            val updatedExchanges = if (editing.turnIndex in now.exchanges.indices) {
                now.exchanges.toMutableList().also { list ->
                    val current = list[editing.turnIndex]
                    list[editing.turnIndex] = current.copy(
                        goal = newGoal,
                        edited = current.edited || changed,
                        editHistory = if (changed) (current.editHistory + current.goal).takeLast(ConversationStore.MAX_EDIT_HISTORY) else current.editHistory,
                    )
                }
            } else now.exchanges
            editing.stashedDraft.applyTo(now).copy(
                exchanges = updatedExchanges,
                editing = null,
                blocked = null,
            )
        }
        return true
    }

    /** 气泡下的「重发」:把编辑过、还没重发的第 [turnIndex] 轮按现在的样子重新发出去。 */
    fun resendEditedTurn(turnIndex: Int, check: Prerequisites.Check): Boolean {
        val ex = _ui.value.exchanges.getOrNull(turnIndex) ?: return false
        return resend(turnIndex, ex.goal, ex.editHistory, check) { it }
    }

    /** 编辑框里点「保存并重发」:改好的话替换这一轮,丢掉它的回复和之后的轮次,重新发出去。 */
    fun saveEditAndResend(check: Prerequisites.Check): Boolean {
        val ui = _ui.value
        val editing = ui.editing ?: return false
        val current = ui.exchanges.getOrNull(editing.turnIndex) ?: return false
        val parts = EditableMessageParts.parse(editing.originalGoal)
        if (!parts.canSave(ui.input)) return false
        val newGoal = parts.compose(ui.input, ui.quote)
        val history = if (newGoal != editing.originalGoal) (current.editHistory + editing.originalGoal).takeLast(ConversationStore.MAX_EDIT_HISTORY)
            else current.editHistory
        return resend(editing.turnIndex, newGoal, history, check) { editing.stashedDraft.applyTo(it) }
    }

    /**
     * 两个重发入口共用:截掉第 [turnIndex] 轮及以后,再把 [goal] 交给和输入框发送同一套分发([dispatchResend])。
     * 截断跟着分发走:带附件时要等文件核对过、确定要发了才截,不然附件已经不在工作区时这一轮和后面的轮次就白删了。
     * 重发后这一轮不再是「编辑过还没重发」,改前的版本 [history] 跟着新的一轮留下。[restore] 放回编辑前的输入框草稿。
     */
    private fun resend(turnIndex: Int, goal: String, history: List<String>, check: Prerequisites.Check, restore: (ChatUi) -> ChatUi): Boolean {
        if (paused()) {
            vm.onPausedBlocked()
            return false
        }
        if (teaching()) {
            onTeachingBlocked()
            return false
        }
        if (editBlocked()) return false
        val ui = _ui.value
        val id = ui.conversationId ?: return false
        if (!canRetryAt(ui.exchanges, turnIndex, false)) return false
        val effectiveCheck = withConversationMainModel(check)
        if (!effectiveCheck.canStartTask) {
            _ui.update { it.copy(blocked = effectiveCheck.blockers) }
            return false
        }
        fun commit(): Boolean {
            if (!store.truncateFrom(id, turnIndex)) return false
            store.carryEditHistory(id, goal, history)
            _ui.update { now ->
                restore(now).copy(exchanges = now.exchanges.take(turnIndex), editing = null, blocked = null)
            }
            vm.flushPendingMainModel(id)
            return true
        }
        return dispatchResend(id, goal, history, effectiveCheck, commit = ::commit)
    }

    /**
     * 重发和输入框发送走同一条分发:原话带着这条会话工作区里的附件时照带附件发送([sendWithAttachments]:
     * 接了前台时派成带文件的后台任务,文件复制进子会话),否则照普通一句([deliver])。
     * 带附件时文件要先核对,截掉旧轮次的 [commit] 跟着交给 [sendWithAttachments]:附件已经不在工作区时
     * 这一轮和后面的轮次都留着,不发,停在编辑状态并列出没收下的文件。
     */
    private fun dispatchResend(id: String, goal: String, history: List<String>, check: Prerequisites.Check, commit: () -> Boolean): Boolean {
        val parts = EditableMessageParts.parse(goal)
        if (parts.files.isEmpty()) return deliver(id, goal, _ui.value.composer, history, beforeSend = commit)
        val items = parts.files.map { (path, _) ->
            PendingAttachment("workspace:$id:$path", path.substringAfterLast('/'), 0L, workspaceConversationId = id, workspacePath = path)
        }
        return sendWithAttachments(parts.withoutFiles(), items, check, fromDraft = false, editHistory = history, commit = commit)
    }

    fun dismissBlocked() = _ui.update { it.copy(blocked = null) }

    /** Stop: discards the task together with any steers not yet handed to it (those steers are no longer treated as the next item). */
    fun cancel() {
        _ui.update { ui ->
            val exchanges = ui.exchanges.toMutableList()
            if (liveIndex in exchanges.indices) exchanges[liveIndex] = exchanges[liveIndex].let { ex ->
                ex.copy(steers = ex.steers.map { if (it.state.unconsumed) it.copy(state = SteerState.Cancelled) else it })
            }
            ui.copy(exchanges = exchanges)
        }
        // If this conversation has a task in the service (running or queued), stop only it; otherwise send nothing
        act { actions.cancelIn(it) }
    }

    fun resume() = act { actions.resumeIn(it) }

    fun takeOver() = act { actions.takeOverIn(it) }

    fun handBack() = act { actions.handBackIn(it) }

    fun finishedMyself() = act { actions.finishedMyselfIn(it) }

    fun skip() = act { actions.skipIn(it) }

    fun answer(text: String) = act { actions.answerIn(it, text) }

    fun approve(key: Int) = act { actions.approveIn(it, key) }

    fun decline(key: Int) = act { actions.declineIn(it, key) }

    /** In-app buttons: carry the conversation that was on screen at the moment of the press and act only on its task; nothing is sent if that conversation has no task. */
    private inline fun act(scoped: (String) -> Unit) {
        val id = _ui.value.conversationId ?: return
        if (id in activeConversations.value) scoped(id)
    }

    fun expandPip() = _ui.update { if (it.pip.visible) it.copy(pip = it.pip.copy(expanded = true)) else it }

    /** Tapping picture-in-picture when it needs you: collapse it and let the UI scroll to the card that needs you. */
    fun attendPip() = collapsePip()

    fun collapsePip() = _ui.update { it.copy(pip = it.pip.copy(expanded = false)) }

    /** The user closes this task's small window: only the small button in the bottom-right is left, and the window does not pop up on its own again until the task ends. */
    fun closePip() {
        if (liveIndex < 0) return
        pipClosed = true
        _ui.update { it.copy(pip = session.gated(it.pip)) }
    }

    /** Tapping the small button: reopens this task's small window. */
    fun reopenPip() {
        pipClosed = false
        _ui.update { it.copy(pip = session.gated(it.pip)) }
    }

    /** The overlay's sound toggle: it only sends a real audio action and the direction is determined by the real record in the task rather than faking the toggle state in the UI. */
    fun togglePipSound() {
        val id = _ui.value.conversationId ?: return
        actions.togglePipSoundIn(id)
    }
}
