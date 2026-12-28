package com.wangzan101.mika.frontdesk

import com.wangzan101.mika.cap.sandbox.SharedFile
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.FailureCode
import com.wangzan101.mika.core.agent.FailureTexts
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.core.agent.UserWords
import com.wangzan101.mika.core.frontdesk.DeskBrain
import com.wangzan101.mika.core.frontdesk.DeskToolExecutor
import com.wangzan101.mika.core.frontdesk.DeskTools
import com.wangzan101.mika.core.frontdesk.DeskWords
import com.wangzan101.mika.core.frontdesk.ReplyContext
import com.wangzan101.mika.core.model.ModelError
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext

/**
 * The UI-independent part of a front desk turn, one [DeskLine] per conversation: the chat page and external entries (words handed over by another AI via MCP) use the same one,
 * so a conversation has only one reply queue, and what was said and whether a title was made are recorded once. UI matters (bubbles, cards, stop button) are each entry's own job,
 * and they learn where the turn got to and what it dispatched via [DeskTurnSink].
 * When a conversation is deleted its line is dropped too; when an id is reused after deletion, a new line is used even if the deletion notice has not arrived yet.
 */
class DeskTurns(
    private val store: ConversationStore,
    /** Front desk tool executor for this conversation; [DeskWords] is given here (checks the fragment was really said by the user in this conversation, hands back the whole sentence it is in). */
    private val executor: (conversationId: String, words: DeskWords) -> DeskToolExecutor,
    /** Titles a conversation that has no title and no stored turn yet, from its first sentence. */
    private val title: suspend (conversationId: String, first: String) -> Unit,
    private val scope: CoroutineScope,
    private val io: CoroutineContext,
) {
    private val lines = HashMap<String, DeskLine>()

    init {
        scope.launch {
            store.deletions.collect { id ->
                val line = synchronized(lines) { lines[id] }
                if (line != null && line.epoch != store.epoch(id)) synchronized(lines) { if (lines[id] === line) lines.remove(id) }
            }
        }
    }

    /** Shared by one generation of a conversation. When an id is reused after deletion, the old entry is not reused even if the deletion notice has not arrived yet. */
    fun line(conversationId: String): DeskLine {
        val epoch = store.epoch(conversationId)
        return synchronized(lines) {
            lines[conversationId]?.takeIf { it.epoch == epoch }
                ?: DeskLine(conversationId, epoch, store, executor, title, scope, io).also { lines[conversationId] = it }
        }
    }
}

/** What an entry needs to know during a front desk turn; implement only what you use. */
interface DeskTurnSink {
    /** The reply said another stretch: [now] is everything said so far. */
    suspend fun said(now: String) {}

    /** A task was dispatched. */
    fun dispatched(taskId: String) {}

    /** Adding words to, replying to, or cancelling an existing task succeeded ([tool] is which front desk tool). */
    fun handled(tool: String, taskId: String?) {}

    /** The turn finished speaking, before it is stored. [stopped]: was stopped (the spoken part is kept anyway); [failure]: why it failed. */
    fun finished(spoken: String, failure: String?, stopped: Boolean) {}
}

/** Result of a finished turn: what was said, why it failed, and the tasks dispatched in this turn. */
data class DeskTurnOutcome(val spoken: String, val failure: String?, val tasks: List<String>)

/**
 * A front desk turn of one conversation. Replies and reports come one at a time: all queue in [queue], the next only after the previous one is done.
 * Words the front desk hands to the back end are checked: only accepted if the user said them in this conversation (this sentence or an earlier one, whole or a part), and the whole sentence is handed over;
 * Cancellation only accepts the sentence the user is currently replying to. A report turn was not started by the user, so front desk tools accept no words at all.
 *
 * The front desk follows the conversation: each turn builds a fresh front desk from the current model, primed with the turns stored for this conversation ([prepare]),
 * so turns written by other entries, reports written by the fallback, and a model changed in settings are all already counted by the next sentence; words said elsewhere also count as the user's words.
 */
class DeskLine internal constructor(
    val conversationId: String,
    /** The conversation's generation at creation: a late write-back from an old entry carries it and is checked and dropped by runEpoch in [ConversationStore.append]. */
    val epoch: Long,
    private val store: ConversationStore,
    private val executorOf: (String, DeskWords) -> DeskToolExecutor,
    private val title: suspend (String, String) -> Unit,
    private val scope: CoroutineScope,
    private val io: CoroutineContext,
) {
    /** Reply queue: every reply, report and attachment dispatch store of this conversation lines up here. */
    val queue = Mutex()

    private var executor: DeskToolExecutor? = null

    /** Executor for a report turn: accepts no words (see [DeskWords.None]). */
    private var reportExecutor: DeskToolExecutor? = null

    /** Words the user said in this conversation: stored ones (re-read before each turn, including those from other entries) and those sent in this process. */
    private val said = CopyOnWriteArrayList<String>()

    /** The sentence the front desk is replying to (the user's own part); null when not replying. Cancellation only accepts it. */
    @Volatile private var current: String? = null

    /** Whether titling has been attempted. */
    @Volatile private var named = false

    /** Word check: which sentence the user said it falls in (first the one being replied to, then from recent to old, by [DeskWords.matches]), hands back that whole sentence. */
    val words = object : DeskWords {
        override fun said(fragment: String): String? {
            current?.takeIf { DeskWords.matches(it, fragment) }?.let { return it }
            return said.lastOrNull { DeskWords.matches(it, fragment) }
        }

        override fun saidNow(fragment: String): String? = current?.takeIf { DeskWords.matches(it, fragment) }
    }

    /**
     * Records what the user himself said in this sentence ([UserWords.saidToDesk]): quoted Claire answers, screen and page descriptions, and attachment lines are not recorded,
     * the front desk cannot pass the check with them when dispatching. Returns what was recorded (may be empty).
     */
    fun remember(text: String): String =
        UserWords.saidToDesk(text).also { if (it.isNotBlank()) said += it }

    /**
     * The conversation's first sentence: asks the model to title the conversation (ensure itself skips ones with a title or stored turns).
     * Runs in parallel with the reply; "no stored turns yet" was already checked before this turn is stored; tried only once, later sentences do not title again.
     */
    fun name(first: String) {
        if (named) return
        named = true
        scope.launch(io) {
            try {
                title(conversationId, first)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // If no title can be made, record nothing; the UI keeps using the first sentence
            }
        }
    }

    /**
     * A sentence [text] the user said (quotes included) is handed to the front desk [brain]; the reply comes out stretch by stretch via [sink], and when done is stored as a turn with `status = desk`,
     * with the tasks dispatched in this turn. The caller has already queued in [queue]. When stopped, the spoken part is stored anyway, then cancellation is thrown.
     * [via]: which other AI this sentence was forwarded from (null when said in Claire), recorded in this turn.
     */
    suspend fun reply(brain: DeskBrain, text: String, runId: String, startedAt: Long, sink: DeskTurnSink, via: String? = null): DeskTurnOutcome {
        val reply = StringBuilder()
        val tasks = mutableListOf<String>()
        var failure: String? = null
        try {
            prepare(brain)
            current = UserWords.saidToDesk(text).ifBlank { null }
            withContext(store.meter(conversationId)) {
                brain.reply(text, context(reply, tasks, executor(words), sink))
            }
        } catch (e: CancellationException) {
            current = null
            // Stopped: keep what was already said, wrap up this turn
            val spoken = reply.toString()
            sink.finished(spoken, null, stopped = true)
            // Dispatched tasks must be recorded in this turn so they can be picked up next time the conversation is opened
            withContext(NonCancellable) { persist(Turn(text, spoken, DeskTurn.STATUS, runId = runId, atMs = startedAt, deskTasks = tasks, via = via)) }
            throw e
        } catch (e: Exception) {
            failure = (e as? ModelError)?.let { FailureTexts.text(FailureCode.of(it)) } ?: e.message ?: e::class.simpleName ?: "error"
        }
        current = null
        val spoken = reply.toString()
        sink.finished(spoken, failure, stopped = false)
        persist(Turn(text, spoken, DeskTurn.STATUS, note = failure, runId = runId, atMs = startedAt, deskTasks = tasks, via = via))
        return DeskTurnOutcome(spoken, failure, tasks.toList())
    }

    /**
     * Front desk says a report [notice] (about task [taskId]): tools in a report turn don't accept raw words. The reply goes out via [sink]; returns what was said and the tasks involved in this turn
     * (the first is [taskId], any extra ones the front desk dispatched follow). Not persisted: whether it was said and whether to store it is up to the entry point. The caller has already queued it in [queue].
     */
    suspend fun notice(brain: DeskBrain, notice: String, taskId: String, reply: StringBuilder, tasks: MutableList<String>, sink: DeskTurnSink) {
        if (taskId !in tasks) tasks.add(0, taskId)
        prepare(brain)
        withContext(store.meter(conversationId)) {
            brain.notice(notice, context(reply, tasks, executor(DeskWords.None), sink))
        }
    }

    /**
     * A sentence with attachments skips the front desk model and is dispatched directly as a new background task: [attach] puts the files into the sub-conversation and returns the sentence handed to it (null if it can't be placed, nothing is dispatched).
     * Returns the dispatched tasks (empty if none) and the reason it failed.
     */
    suspend fun dispatchFiles(typed: String, title: String, attach: suspend (child: String) -> String?): Pair<List<String>, String?> {
        val result = try {
            executor(words).dispatchWithFiles(typed, title, attach)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        val status = result?.string("status")
        val taskId = result?.string("task_id")?.takeIf { status == "started" || status == "queued" }
        val failure = if (taskId == null) result?.string("reason") ?: status ?: "dispatch_error" else null
        return listOfNotNull(taskId) to failure
    }

    /** Files and mini apps from the latest turn of background task [taskId] (its sub-conversation): the report line comes with file cards and mini app cards. */
    suspend fun taskOutput(taskId: String): TaskOutput = withContext(io) { DeskNotifier.taskOutput(store, taskId) }

    /**
     * The chat page already has a live reply, so a failed save doesn't throw (next reload uses what was saved); external entry points can only read the persisted conversation,
     * so a write failure or a deleted conversation (epoch expired, nothing written) must throw to the caller, which reports it back to the external AI.
     */
    suspend fun persist(turn: Turn, files: List<SharedFile> = emptyList()) {
        // A queued reply may only start after deletion; wrap-up still uses the epoch from when it was sent.
        withContext(io) {
            try {
                val saved = store.append(conversationId, turn, files, runEpoch = epoch)
                if (!saved && turn.via != null) throw java.io.IOException("Conversation was deleted before the reply could be saved")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (turn.via != null) throw e as? java.io.IOException ?: java.io.IOException("Could not save the external reply", e)
            }
        }
    }

    private fun context(reply: StringBuilder, tasks: MutableList<String>, exec: DeskToolExecutor, sink: DeskTurnSink) = object : ReplyContext {
        /** A new step started and hasn't spoken yet: once it speaks it replaces what earlier steps said (one reply per turn, see [ReplyContext.nextRound]). */
        private var fresh = false

        override suspend fun nextRound() {
            fresh = reply.isNotEmpty()
        }

        override suspend fun say(delta: String) {
            if (fresh && delta.isNotBlank()) {
                reply.setLength(0)
                fresh = false
            }
            if (fresh) return
            reply.append(delta)
            sink.said(reply.toString())
        }

        override suspend fun callTool(name: String, arguments: JsonObject): JsonObject {
            val result = exec.execute(name, arguments)
            val status = result.string("status")
            val taskId = result.string("task_id")
            if (name == DeskTools.DISPATCH && taskId != null && (status == "started" || status == "queued")) {
                tasks += taskId
                sink.dispatched(taskId)
            } else if (name != DeskTools.DISPATCH && status == "ok") {
                sink.handled(name, arguments.string("task_id"))
            }
            return result
        }
    }

    /** Before each reply or report turn: re-read the turns saved for this conversation (including ones written by other entry points), seed them into the freshly built front desk for this turn, and record what the user said in them. */
    private suspend fun prepare(brain: DeskBrain) {
        val prior = withContext(io) { runCatching { store.turns(conversationId) }.getOrDefault(emptyList()) }
        said.addAllAbsent(prior.map { UserWords.saidToDesk(it.userText) }.filter { it.isNotBlank() })
        brain.seed(prior)
    }

    /** Tool executor sharing the ledger with the front desk: [check] is the [words] for a user-initiated turn, or [DeskWords.None] for a report turn; each is built once. */
    private suspend fun executor(check: DeskWords): DeskToolExecutor {
        val report = check === DeskWords.None
        synchronized(this) { if (report) reportExecutor else executor }?.let { return it }
        val made = withContext(io) { executorOf(conversationId, check) }
        return synchronized(this) {
            if (report) reportExecutor ?: made.also { reportExecutor = it } else executor ?: made.also { executor = it }
        }
    }

    private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
}
