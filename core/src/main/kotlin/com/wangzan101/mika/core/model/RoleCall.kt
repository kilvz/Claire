package com.wangzan101.mika.core.model

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Shared approach for auxiliary roles (titling, judging outcome, stop summary, summarizing notifications, image reading...) to ask the model once: call once without tools, take the text from the reply,
 *  handed to the caller's parse to read; if this model errors, times out, or its reply can't be read, move to the next one, and only fail when none work.
 *
 * Failure doesn't throw: the caller gets [Reply.Failed] (or null from [ask]) and falls back by its own rules (no title, rule-based summary...).
 * Every failure leaves one line via [log] (which role, which model, why), no longer silently becoming null.
 * When the caller itself is cancelled it propagates as usual; cancellation arising inside the model (connection interrupted etc.) counts as a failure of this attempt.
 *
 * [timeoutMs] is the per-model limit; when [sharedTimeout] is true it is the combined limit across models (where the user is waiting).
 * [onSwitch] is called once before switching to the next model after one fails.
 */
class RoleCall(
    private val models: List<ChatModel>,
    private val timeoutMs: Long? = null,
    private val sharedTimeout: Boolean = false,
    private val onSwitch: ((from: ChatModel, to: ChatModel, error: Exception) -> Unit)? = null,
    private val log: (String) -> Unit = { RoleCall.log(it) },
) {
    constructor(
        model: ChatModel,
        fallback: ChatModel? = null,
        timeoutMs: Long? = null,
        sharedTimeout: Boolean = false,
        log: (String) -> Unit = { RoleCall.log(it) },
    ) : this(listOfNotNull(model, fallback?.takeUnless { it === model }), timeoutMs, sharedTimeout, null, log)

    enum class Why { Timeout, Error, Unreadable }

    sealed interface Reply<out T> {
        /** [model] is the one that answered. */
        class Ok<T>(val value: T, val model: ChatModel) : Reply<T>
        /** Why the last model failed; [error] is only present for [Why.Error]. */
        class Failed(val why: Why, val error: Exception? = null) : Reply<Nothing>
    }

    /**
     * [role] is only used for logging. [parse] reads the reply text and returns null if unreadable (throw directly to count it as a model error).
     * When [reaskJson] is true, if unreadable, ask the same model once more explicitly requesting JSON only (see [ModelJson.completeParsed]).
     */
    suspend fun <T : Any> call(
        role: String, system: String, messages: List<Message>, reaskJson: Boolean = false, parse: (String) -> T?,
    ): Reply<T> {
        if (!sharedTimeout || timeoutMs == null) return each(role, system, messages, reaskJson, timeoutMs, parse)
        return withTimeoutOrNull(timeoutMs) { each(role, system, messages, reaskJson, null, parse) }
            ?: Reply.Failed(Why.Timeout).also { log("role call $role failed: no answer within $timeoutMs ms") }
    }

    /** Ask with a single user text; null on failure. */
    suspend fun <T : Any> ask(role: String, system: String, input: String, author: Author = Author.User, parse: (String) -> T?): T? =
        (call(role, system, listOf(Message(Role.User, listOf(Part.Text(input)), author)), parse = parse) as? Reply.Ok)?.value

    private suspend fun <T : Any> each(
        role: String, system: String, messages: List<Message>, reaskJson: Boolean, perModelMs: Long?, parse: (String) -> T?,
    ): Reply<T> {
        var last = Reply.Failed(Why.Error)
        for ((i, model) in models.withIndex()) {
            val reply = once(model, system, messages, reaskJson, perModelMs, parse)
            if (reply is Reply.Failed) {
                last = reply
                log("role call $role failed on ${model.name.ifBlank { "model ${i + 1}" }}: " + when (reply.why) {
                    Why.Timeout -> "no answer within $perModelMs ms"
                    Why.Unreadable -> "the reply could not be read"
                    Why.Error -> reply.error?.let { "${it::class.simpleName}: ${it.message}" } ?: "error"
                })
                val next = models.getOrNull(i + 1)
                if (next != null && reply.error != null) onSwitch?.invoke(model, next, reply.error)
                continue
            }
            return reply
        }
        return last
    }

    private suspend fun <T : Any> once(
        model: ChatModel, system: String, messages: List<Message>, reaskJson: Boolean, perModelMs: Long?, parse: (String) -> T?,
    ): Reply<T> = try {
        val asked: suspend () -> Reply<T> = {
            val value = if (reaskJson) ModelJson.completeParsed(model, system, messages, parse)
            else parse(model.complete(system, messages, emptyList()).text())
            if (value != null) Reply.Ok(value, model) else Reply.Failed(Why.Unreadable)
        }
        if (perModelMs == null) asked() else withTimeoutOrNull(perModelMs) { asked() } ?: Reply.Failed(Why.Timeout)
    } catch (e: CancellationException) {
        // The caller itself was cancelled (or the shared timeout hit): propagate as usual
        currentCoroutineContext().ensureActive()
        Reply.Failed(Why.Error, e)
    } catch (e: Exception) {
        // When the caller is cancelled, cancellation may also surface as another exception (connection interrupted etc.)
        currentCoroutineContext().ensureActive()
        Reply.Failed(Why.Error, e)
    }

    companion object {
        /** Where failures are logged; the app hooks up its own log at startup. */
        @Volatile var log: (String) -> Unit = { System.err.println(it) }
    }
}

/** The text in a reply, with several parts joined together. */
fun ModelReply.text(): String = parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
