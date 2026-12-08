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
 * 执行前台的工具调用。四个工具都带用户原话(words),先过 [words](代码核对这段确实是用户说过的),对不上就拒绝;
 * 交给后台、记进账本的是这段所在的整句,不是前台摘的片段。取消只认用户这一轮的原话。
 * 任务编号只认 [ledger] 里这次对话派过的。派出的任务挂在 [conversationId] 下,开始或排上队后交给 [onDispatched]。[DeskTools.ASK_OWNER] 由电话适配层自己处理,这里不接;
 * 其他不认识的工具名(包括已去掉的查询类工具)一律回 unsupported。
 *
 * 前台看到的任务结果是截过的([clipForDesk]):[DeskTools.READ_RESULT] 按偏移一段段读全文;派单、补话带上
 * [DeskTools.RESULT_OF] 时,那件任务的完整结果作为引用的「你之前的回答」放在原话前面交过去,不经前台转抄。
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
     * 一件已办完的任务的结果,从 offset 起的一段:连同 JSON 包装不超过 [DESK_RESULT_MAX_CHARS](实时通话对工具结果有总长度限制),
     * 没读完时给 next_offset。偏移和截断标记里写的一致(都按去掉首尾空白的全文算)。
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

    /** 这次对话派过的任务 [id] 办完后的完整结果(去掉首尾空白,和写回会话的那一行一样);没办完、没有结果时为 null。 */
    private fun result(id: String): String? =
        (tasks.state(id)?.value as? TaskState.Succeeded)?.answer?.trim()?.ifEmpty { null }

    /**
     * 带了 [DeskTools.RESULT_OF] 时把那件任务的完整结果引在原话前面;第二项是这一项的处理结果(没带时为 null,
     * 带了但不认识、没有结果时为 not_found,这时照常只交原话)。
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
