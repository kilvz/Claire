package com.wangzan101.mika.chat.ui
import com.wangzan101.mika.core.miniapp.PageValues
import com.wangzan101.mika.chat.RetryAttachmentStatus
import com.wangzan101.mika.chat.CurrentChat
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.cap.sandbox.ImportResult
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
    private val onTeachingBlocked = vm.onTeachingBlocked
    private val projectStore = vm.projectStore
    private val workspaceResolver = vm.workspaceResolver

    /** Swipe a message or long-press to pick "Quote": the quoted content is appended to the pending list above the input field and sent with the next message. Empty quotes are not added. */
    fun quote(from: QuoteMessage.From, text: String) = addAnnotated(from, text)

    /** Select text and pick "Quote and annotate": the selected passage and the note are appended to the pending list; empty text is not appended. */
    fun addAnnotated(from: QuoteMessage.From, text: String, note: String = "") {
        val t = text.trim()
        if (t.isEmpty()) return
        session.draftConversation()
        _ui.update { it.copy(quote = it.quote.append(from, t, note.trim())) }
    }

    fun removeQuote(index: Int) {
        _ui.update { ui ->
            val q = ui.quote ?: return@update ui
            val items = q.items.filterIndexed { i, _ -> i != index }
            ui.copy(quote = if (items.isEmpty()) null else q.copy(items = items))
        }
    }

    /** Called on every keystroke in the note field: [note] is stored as-is — trimming on input would make the controlled input field delete a just-typed space on the spot; it is trimmed only when composed into the message (see [QuoteMessage.compose]). */
    fun updateNote(index: Int, note: String) {
        _ui.update { ui ->
            val q = ui.quote ?: return@update ui
            if (index !in q.items.indices) return@update ui
            ui.copy(quote = q.copy(items = q.items.mapIndexed { i, it -> if (i == index) it.withNote(note) else it }))
        }
    }

    fun clearQuote() = _ui.update { it.copy(quote = null) }

    /** Append a passage; when the quote and the existing list are not from the same message (different source), the whole list is replaced by this passage from the new source. */
    private fun QuoteMessage.Quotes?.append(from: QuoteMessage.From, text: String, note: String): QuoteMessage.Quotes =
        if (this == null || this.from != from) QuoteMessage.Quotes(from, listOf(QuoteMessage.AnnotatedQuote(text, note)))
        else copy(items = items + QuoteMessage.AnnotatedQuote(text, note))

    /**
     * Sends the text in the input field; when there is a quote, the quote goes before the text (see [QuoteMessage]) and is cleared after sending. Returns false when it was not sent (conditions not met).
     * Destination in order: hand it to the call when a call is waiting for the owner's reply; when a task is waiting for an answer it is the answer; with attachments, dispatch it as a new task the desk follows along (without going through the desk model);
     * Everything else goes to this conversation's front desk (it can still be sent while the front desk is replying, without becoming "task running"). Nothing is sent while learning from the user.
     * Conversations of subtasks dispatched by the desk do not go through the desk (see [ChatDesk.handles]): while a task is running the message is inserted into it, when idle a new one is started, and with attachments the new task starts with them.
     */
    fun send(text: String, check: Prerequisites.Check): Boolean {
        val ui = _ui.value
        if (ui.editing != null) return false
        if (teaching()) {
            onTeachingBlocked()
            return false
        }
        if (ui.importing) return false
        // Words in the input box (typed, spoken, pasted): remove the mark of the page value of the mini application, see PageValues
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

    /** Quotes go before the words; with no quote or an empty list it is just the words. */
    private fun composeGoal(quotes: QuoteMessage.Quotes?, words: String): String =
        if (quotes == null || quotes.items.isEmpty()) words else QuoteMessage.compose(quotes, words)

    private fun route(words: String, ui: ChatUi, check: Prerequisites.Check): Routed {
        val goal = composeGoal(ui.quote, words)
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
   * Asentence without a new attachment [goal] Hand it over (shared between sending in the input box and re-sending after editing): Accept it and hand it over to the front desk;
   * When you are not in the foreground, if the task is running, insert it (do not open another one), and start a new task when it is empty. [editHistory] is the revised version of this sentence when the editor reposted it。
   * The re-sent [beforeSend] truncates the old round after confirming that the sentence can be received at the entrance. times。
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
   * Send the attachment with the attachment: first copy the attachment into inbox/ in the conversation workspace (during this time, the top of the input box displays Adding),
     * After all are copied successfully, write each attachment as one line "Attachment: <path> (<size>)" followed by the words, and give it to the front desk to assign it as a new task
   * (See [DeskChatOps.sendFiles]); still start any task in this session when not connected to the front desk task。
   * When an attachment is confiscated, the draft will be retained and the failed items will be listed. The user will retry or remove them before sending them again.send。
     * If the conversation changed, was deleted, or another task started during copying, don't send; keep the draft and attachment selection;
     * On any path where copying succeeded but sending didn't happen, delete the copies created this time ([ImportResult.discard]) so the user won't get a duplicate when resending.
   * After editing and resending ([fromDraft] is false), take the same path: the attachment is an existing file in the session workspace, and the grass in the input box is not moved.draft;
     * It leaves the [commit] that truncates the old round here: do it only after you are sure to send it (the attachments have been accepted and are still in this conversation), and do not send it if it returns false.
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
                    val uris = items.filter { it.workspacePath == null }.map { it.uri }
                    val imported = if (uris.isEmpty()) ImportResult(emptyList(), emptyList()) else importAttachments(id, uris)
                    if (imported.rejected.isNotEmpty()) {
                        imported
                    } else {
                        val checked = checks.iterator()
                        val added = imported.added.iterator()
                        imported.copy(added = items.map { item ->
                            if (item.workspacePath == null) added.next()
                            else checked.next().let { it.path to it.sizeBytes!! }
                        })
                    }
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
            // Every path that doesn't send ends up with sent = false: keep the draft, delete the copies created this time
            val sent = run send@{
                if (r.rejected.isNotEmpty()) return@send false
                val goal = withAttachments(text, r.added)
                val now = _ui.value
                if (goal.isEmpty() || now.conversationId != id || id in _deleted.value) return@send false
                // When handing to the front desk, don't check whether a task is running; otherwise as before: if another task started during copying, don't send, keep the draft and attachments
                if (desk == null && now.composer != ComposerMode.Idle) return@send false
                // Only here, on resend after editing, is the old turn truncated; the draft in the input box before editing is also restored at that step: read the current attachments after it finishes
                if (!commit()) return@send false
                val currentAttachments = _ui.value.attachments
                val draftReplaced = !fromDraft || sharedDraftSerial != serialBefore
                val keepNewerAttachments = draftReplaced || currentAttachments != submitted.attachments
                if (desk != null) {
                    if (!keepNewerAttachments) vm.drafting.discardSharedDraft()
                    claim(id)
                    desk.line(id).sendFiles(text, goal, r.added, deskTitle(text, items), editHistory)
                } else {
                    begin(goal, id, clearDraftAttachments = !keepNewerAttachments, editHistory = editHistory)
                }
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
                true
            }
            if (!sent) r.discard()
        }
        desk?.line(id)?.trackAttachmentImport(preparing)
        return true
    }

    /** The title on the task card for an attachment send: the user's words (without the quote); when only files were sent, the file names. */
    private fun deskTitle(text: String, items: List<PendingAttachment>): String =
        QuoteMessage.words(text).trim().ifBlank { items.joinToString("、") { it.name } }

    /** Start a new task [goal] in the conversation [id]: Add a question and answer to the interface and hand it over to the service.*/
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
        val parsed = QuoteMessage.parseQuotes(item.text)
        _ui.update { it.copy(input = parsed.words, quote = parsed.quotes) }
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
        val parsed = QuoteMessage.parseQuotes(note.text)
        _ui.update { it.copy(input = parsed.words, quote = parsed.quotes) }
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
        val preview = parts.words.ifBlank { parts.quote?.items?.firstOrNull()?.text.orEmpty() }.trim()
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

    /** "Resend" under the bubble: Resend the edited [turnIndex] round as it is now.*/
    fun resendEditedTurn(turnIndex: Int, check: Prerequisites.Check): Boolean {
        val ex = _ui.value.exchanges.getOrNull(turnIndex) ?: return false
        return resend(turnIndex, ex.goal, ex.editHistory, check) { it }
    }

    /** Click "Save and Resend" in the edit box: If you make changes, replace this round, discard its reply and subsequent rounds, and resend.*/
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
   * Shared by two resend entrances: cut off the [turnIndex] round and later, and then give [goal] to the same set of distribution as the input box to send ([dispatchResend])。
   * Truncate and distribute: When bringing attachments, you must wait until the file has been checked and confirmed to be sent before cutting, otherwise this round and subsequent rounds will be deleted in vain when the attachment is no longer in the workspace.。
   * After re-issuing, this round is no longer “edited but not re-posted”, and the [history] of the previous version will remain with the new round. [restore] Put back the input box grass before editing manuscript。
     */
    private fun resend(turnIndex: Int, goal: String, history: List<String>, check: Prerequisites.Check, restore: (ChatUi) -> ChatUi): Boolean {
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
   * The same distribution is used for resending and input box sending: the original message is sent with the attachment in the session workspace ([sendWithAttachments]:
   * When the front desk is connected, it will be dispatched as a background task with files, and the files will be copied into the sub-session), otherwise the same sentence will be used ([deliver])。
     * When adding attachments, the file must be checked first, and the old round of [commit] should be cut off and then handed over to [sendWithAttachments]: when the attachment is no longer in the workspace
   * This round and subsequent rounds will be kept and will not be published. They will stay in the editing state and list the confiscated documents.。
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

    fun approveForTask(key: Int) = act { actions.approveForTaskIn(it, key) }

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
