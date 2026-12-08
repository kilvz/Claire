package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.net.scalar
import com.wangzan101.mika.core.agent.QuoteMessage
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.model.wholeEnd
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/** Dispatching the same words again within this time counts as a duplicate and returns the first task. */
const val DISPATCH_DEDUPE_MS = 30_000L

/**
 * Execute front-end tool calls. All four tools carry the user’s original words (words), go through [words] (the code checks that this is indeed what the user said) first, and reject if they don’t match;
 *What is handed over to the backend and recorded in the ledger is the entire sentence in which this paragraph is located, not the fragments picked up by the frontend. Cancel to only recognize the user’s original words for this round。
 *The task number only recognizes those sent in this conversation in [ledger]. The dispatched task is hung under [conversationId] and handed over to [onDispatched] after being started or queued. [DeskTools.ASK_OWNER] is handled by the phone adaptation layer itself and is not accepted here.;
 *All other unknown tool names (including removed query tools) will be returned as unsupported。
 *
 * The task results seen at the front desk are truncated ([clipForDesk]): [DeskTools.READ_RESULT] Read the full text section by section according to the offset; bring orders and supplementary messages with you
 *[DeskTools.RESULT_OF], the complete result of that task is submitted as the quoted "your previous answer" in front of the original sentence without being copied by the front desk.。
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

    /**
   *The result of a completed task, a period starting from offset: together with JSON packaging, no more than [DESK_RESULT_MAX_CHARS](real-time call has total length limit on tool results),
     *Give next_offset when reading is not finished. The offset and truncation marks are the same as what is written (both are calculated as the full text with the leading and trailing blanks removed)。
     */
    private fun readResult(args: JsonObject): JsonObject {
        val id = knownTask(args) ?: return status("unknown_task")
        val full = result(id) ?: return status("no_result")
        val offset = args.scalar("offset")?.trim()?.toIntOrNull()?.coerceIn(0, full.length) ?: 0
        var end = full.wholeEnd(offset, DESK_RESULT_MAX_CHARS)
        while (true) {
            val part = buildJsonObject {
                put("status", "ok")
                put("total_chars", full.length)
                put("offset", offset)
                put("text", full.substring(offset, end))
                if (end < full.length) put("next_offset", end)
            }
            val over = part.toString().length - DESK_RESULT_MAX_CHARS
            if (over <= 0 || end <= offset + 1) return part
            end = full.wholeEnd(offset, (end - offset - over).coerceAtLeast(1))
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
        val title = args.scalar("title")?.ifBlank { null } ?: fragment.take(DESK_LINE_MAX_CHARS)
        // Dedupe looks at which task the front desk means (the pick, note and title): one message can dispatch several tasks, each carrying the same whole sentence
        val asked = listOf(fragment.trim(), note.trim(), title.trim()).joinToString("\n")
        return dispatching.withLock {
            val now = clock()
            // When the previous identical task has ended (or the port no longer knows it), it is not a duplicate and is dispatched as new.
            ledger.find(asked, since = now - DISPATCH_DEDUPE_MS)?.takeIf { isUnfinished(it.taskId) }?.let {
                return@withLock buildJsonObject { put("status", "already_dispatched"); put("task_id", it.taskId) }
            }
            val passed = withResult(words, args)
            val outcome = try {
                tasks.dispatch(passed.first, note, conversationId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                DispatchOutcome.Failed(e.message ?: e::class.simpleName ?: "dispatch_error")
            }
            when (outcome) {
                is DispatchOutcome.Started -> {
                    record(DeskTaskEntry(outcome.taskId, title, words, now), asked)
                    withResultStatus(buildJsonObject { put("status", "started"); put("task_id", outcome.taskId) }, passed.second)
                }
                is DispatchOutcome.Queued -> {
                    record(DeskTaskEntry(outcome.taskId, title, words, now), asked)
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
        val name = title.trim().ifBlank { words }.take(DESK_LINE_MAX_CHARS)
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

    private fun record(entry: DeskTaskEntry, asked: String = entry.words) {
        ledger.add(entry, asked)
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
