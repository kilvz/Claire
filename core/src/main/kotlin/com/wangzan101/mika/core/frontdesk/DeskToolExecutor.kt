package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.model.ModelName
import com.wangzan101.mika.core.net.scalar
import com.wangzan101.mika.core.agent.QuoteMessage
import com.wangzan101.mika.core.agent.TaskState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** The same original words (the verified full sentence) dispatched again within this window count as a duplicate and return the first task. */
const val DISPATCH_DEDUPE_MS = 30_000L

/**
 * Execute front-end tool calls. All four tools carry the user’s original words (words), go through [words] (the code checks that this is indeed what the user said) first, and reject if they don’t match;
 * What is handed to the background and recorded in the ledger is the whole sentence this fragment sits in, not the fragment the front desk picked. So one sentence dispatches only one task: the background gets the whole sentence and handles everything in it,
 * dispatching another task for the same sentence (even if the front desk picked a different fragment or a different title) would only redo the whole sentence, so the first task is returned. Cancellation only recognizes the user's original words in this turn.
 *The task number only recognizes those sent in this conversation in [ledger]. The dispatched task is hung under [conversationId] and handed over to [onDispatched] after being started or queued. [DeskTools.ASK_OWNER] is handled by the phone adaptation layer itself and is not accepted here.;
 *All other unknown tool names (including removed query tools) will be returned as unsupported。
 *
 * Task results are not truncated: the front desk sees the answer the task wrote for the user (conclusions and key points), long material lives in the documents it handed to the user; [DeskTools.READ_RESULT]
 * gives the result and documents in full. When dispatch or follow-up carries [DeskTools.RESULT_OF], that task's result is placed before the original words as a quoted "your previous answer"
 * and handed over without the front desk copying it; on dispatch, the files it handed to the user are also placed in the new task's workspace.
 */
class DeskToolExecutor(
    private val tasks: DeskTaskPort,
    private val ledger: DeskLedger,
    private val words: DeskWords,
    private val clock: () -> Long,
    private val conversationId: String,
    private val onDispatched: (DeskTaskEntry) -> Unit = {},
) {
    /** Dedupe and recording must happen together, otherwise concurrent dispatches of the same message both go out. */
    private val dispatching = Mutex()

    suspend fun execute(name: String, args: JsonObject): JsonObject = when (name) {
        DeskTools.DISPATCH -> dispatch(args)
        DeskTools.ADD -> withVerifiedTask(args) { id, words ->
            val passed = withResult(words, args)
            withResultStatus(accepted(tasks.steer(id, passed.first)), passed.second)
        }
        DeskTools.ANSWER -> withVerifiedTask(args) { id, words -> accepted(tasks.answer(id, words)) }
        DeskTools.CANCEL -> cancel(args)
        DeskTools.READ_RESULT -> readResult(args)
        else -> status("unsupported")
    }

    /** The full result of a finished task and the files it handed to the user (text documents with full text), given whole, not in parts. */
    private suspend fun readResult(args: JsonObject): JsonObject {
        val id = knownTask(args) ?: return status("unknown_task")
        val full = result(id)
        val documents = withContext(Dispatchers.IO) { tasks.documents(id) }
        if (full == null && documents.isEmpty()) return status("no_result")
        return buildJsonObject {
            put("status", "ok")
            full?.let { put("text", it) }
            if (documents.isNotEmpty()) put("documents", buildJsonArray {
                documents.forEach { d -> add(buildJsonObject { put("name", d.name); d.text?.let { put("text", it) } }) }
            })
        }
    }

    /**The complete result after the task [id] assigned by this conversation is completed (remove the leading and trailing blanks, the same as the line written back to the session); it is null when it is not completed and there is no result.*/
    private fun result(id: String): String? =
        (tasks.state(id)?.value as? TaskState.Succeeded)?.answer?.trim()?.ifEmpty { null }

    /**
     *When [DeskTools.RESULT_OF] is provided, the complete result of the task is quoted in front of the original sentence; the second item is the processing result of this item (when not provided, it is null,
     *If you bring it but don’t know it and there is no result, it is called not_found. In this case, just submit the original words as usual)。
     */
    private fun withResult(words: String, args: JsonObject): Pair<String, String?> {
        val ref = args.scalar(DeskTools.RESULT_OF)?.trim()?.ifEmpty { null } ?: return words to null
        val full = ref.takeIf { ledger.get(it) != null }?.let(::result) ?: return words to "not_found"
        return QuoteMessage.compose(QuoteMessage.Quote(QuoteMessage.From.Mika, full), words, max = Int.MAX_VALUE) to "attached"
    }

    private fun withResultStatus(result: JsonObject, passed: String?): JsonObject =
        if (passed == null) result else JsonObject(result + (DeskTools.RESULT_OF to JsonPrimitive(passed)))

    private suspend fun dispatch(args: JsonObject): JsonObject {
        val fragment = args.scalar("words").orEmpty()
        val words = verifiedWords(args) ?: return wordsRejected()
        val note = args.scalar("note").orEmpty()
        // The name is accepted per [ModelName]: if it doesn't look like a name (too long, answering or explaining), reject it and fall back to the user's original words rather than clipping a piece of the model's text
        val title = ModelName.accept(args.scalar("title"), ModelName.Task) ?: fragment.trim()
        return dispatching.withLock {
            val now = clock()
            // Dedupe looks at the whole sentence handed to the background: if one task for the same sentence is already running, it is already handling everything in that sentence.
            // If the previous task has finished (or the port no longer knows it), it doesn't count as a duplicate; dispatch as a new task.
            ledger.find(words, since = now - DISPATCH_DEDUPE_MS)?.takeIf { isUnfinished(it.taskId) }?.let {
                return@withLock buildJsonObject { put("status", "already_dispatched"); put("task_id", it.taskId) }
            }
            val passed = withResult(words, args)
            val outcome = try {
                tasks.dispatch(passed.first, note, conversationId, resultOf = args.scalar(DeskTools.RESULT_OF)?.trim()?.takeIf { passed.second == "attached" })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "dispatch_error")
            }
            when (outcome) {
                is DispatchOutcome.Started -> {
                    record(DeskTaskEntry(outcome.taskId, title, words, now))
                    withResultStatus(buildJsonObject { put("status", "started"); put("task_id", outcome.taskId) }, passed.second)
                }
                is DispatchOutcome.Queued -> {
                    record(DeskTaskEntry(outcome.taskId, title, words, now))
                    withResultStatus(buildJsonObject { put("status", "queued"); put("task_id", outcome.taskId); put("position", outcome.position) }, passed.second)
                }
                is DispatchOutcome.Failed -> buildJsonObject { put("status", "failed"); put("reason", outcome.reason) }
            }
        }
    }

    /**
     * A message the user sent with files from the input field: dispatched straight as a new task, without the front-desk model (front-desk tools do not take files). [typed] is the whole sentence the user typed;
     * when not blank it still has to pass verification (with files only and no text, the background gets only the file lines the code writes); [prepare] is [DeskTaskPort.dispatchWithFiles].
     * The result has the same shape as dispatch_task. No dedupe: the files differ each time. Placing files does not hold the dispatch lock, so the front desk can dispatch other tasks meanwhile.
     */
    suspend fun dispatchWithFiles(typed: String, title: String, prepare: suspend (child: String) -> String?): JsonObject {
        val words = if (typed.isBlank()) typed else this.words.said(typed) ?: return wordsRejected()
        val outcome = try {
            tasks.dispatchWithFiles(conversationId, prepare)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "dispatch_error")
        }
        val name = title.trim().ifBlank { words }
        return when (outcome) {
            is DispatchOutcome.Started -> {
                record(DeskTaskEntry(outcome.taskId, name, words, clock()))
                buildJsonObject { put("status", "started"); put("task_id", outcome.taskId) }
            }
            is DispatchOutcome.Queued -> {
                record(DeskTaskEntry(outcome.taskId, name, words, clock()))
                buildJsonObject { put("status", "queued"); put("task_id", outcome.taskId); put("position", outcome.position) }
            }
            is DispatchOutcome.Failed -> buildJsonObject { put("status", "failed"); put("reason", outcome.reason) }
        }
    }

    private fun record(entry: DeskTaskEntry) {
        ledger.add(entry)
        // Save the name used at dispatch: after reopening the conversation or restarting, this task keeps this name instead of getting a new one
        tasks.named(entry.taskId, entry.title)
        onDispatched(entry)
    }

    private fun isUnfinished(taskId: String): Boolean = tasks.state(taskId)?.value?.let { it !is TaskState.Terminal } ?: false

    private inline fun withVerifiedTask(args: JsonObject, action: (String, String) -> JsonObject): JsonObject {
        val id = knownTask(args) ?: return status("unknown_task")
        val words = verifiedWords(args) ?: return wordsRejected()
        return action(id, words)
    }

    /** Stop a task: the id must have been dispatched and the words must be the user's from this turn (reports and task-board text cannot stop it). */
    private fun cancel(args: JsonObject): JsonObject {
        val id = knownTask(args) ?: return status("unknown_task")
        args.scalar("words")?.takeIf { it.isNotBlank() }?.let(words::saidNow) ?: return wordsRejected()
        return accepted(tasks.cancel(id))
    }

    private fun knownTask(args: JsonObject): String? = args.scalar("task_id")?.takeIf { ledger.get(it) != null }

    /** The whole verified sentence: whichever sentence the user said contains the front desk's passage is the one handed over. */
    private fun verifiedWords(args: JsonObject): String? = args.scalar("words")?.takeIf { it.isNotBlank() }?.let(words::said)

    private fun accepted(ok: Boolean) = status(if (ok) "ok" else "not_accepted")

    private fun wordsRejected() = buildJsonObject { put("status", "rejected"); put("reason", "words_not_verified") }

    private fun status(value: String) = buildJsonObject { put("status", value) }
}
