package com.wangzan101.mika.calls.persona

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.voice.cascade.PlannedTurn
import com.wangzan101.mika.voice.cascade.TurnPlanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A prepared line: [whenText] is what the decision service sees as "when the other party says this". */
data class PlanLine(val id: String, val whenText: String, val say: String)

/**
 * Prepared lines and line selection for outbound persona calls that carry a task.
 *
 * - On dialing, [prep] has the thinking model write two JSONs in parallel: the purpose plus the other party's likely responses after hearing it, and details that may be asked about throughout the call (standing Q&A);
 *   Once written, hand them to the conversation to synthesize first (see [bind]). Before they are ready, or if they can't be written, let the model improvise each turn.
 * - After the other party finishes a line ([turn]): the decision service picks one of the prepared responses, the standing Q&A, the card's common lines, "just acknowledge" and "unrelated to this" (when focus is on)
 *   and "respond otherwise"; if the probability is high enough ([threshold]) play the prepared line directly, otherwise pad with a line first (if the other party is asking, pad with the "think about it" line) then let the model improvise.
 *   The decision service is time-limited to [decideTimeoutMs]; on timeout treat as nothing selected.
 * - After each segment is spoken, the background predicts another round of the other party's likely responses from the transcript ([next]).
 *
 * Only decides what to say, never touches voice; model-written lines are used verbatim, and speaking requirements live in the prompt (see [PersonaPrompt]).
 */
class CallPlanner(
    private val cfg: CallPersonaConfig,
    /** Task text handed to the model (goal, must-asks, background, boundaries). */
    private val task: String,
    /** Things the other party often asks on this kind of call (from the scenario template); null if none. */
    private val commonAsks: String?,
    private val chat: suspend (system: String, user: String) -> String?,
    private val decide: suspend (state: Map<String, String>, instructions: String, options: Map<String, String>) -> Pair<String, Double>?,
    private val threshold: Double,
    private val log: (String) -> Unit = {},
    private val decideTimeoutMs: Long = DECIDE_TIMEOUT_MS,
    private val prepTimeoutMs: Long = PREP_TIMEOUT_MS,
    dispatcher: kotlinx.coroutines.CoroutineDispatcher = Dispatchers.IO,
) : TurnPlanner {
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val card = cfg.card
    private val thinking = PersonaPrompt.spoken(card.thinking, cfg).orEmpty()
    private val okay = PersonaPrompt.spoken(card.okay, cfg).orEmpty()
    /** Common lines on the card: id → (when to use, what to say); unfilled or unspeakable ones are left out. */
    private val kit: Map<String, PlanLine> = listOfNotNull(
        PersonaPrompt.spoken(card.hear, cfg)?.let { PlanLine(KIT_HEAR, PersonaPrompt.HEAR, it) },
        PersonaPrompt.spoken(card.wait, cfg)?.let { PlanLine(KIT_WAIT, PersonaPrompt.WAIT, it) },
        PersonaPrompt.spoken(card.whoami, cfg)?.let { PlanLine(KIT_WHO, PersonaPrompt.WHOAMI, it) },
    ).associateBy { it.id }

    @Volatile private var purpose: String? = null
    @Volatile private var replies: List<PlanLine> = emptyList()
    @Volatile private var faq: List<PlanLine> = emptyList()
    @Volatile private var opening = true
    @Volatile private var prepare: ((String) -> Unit)? = null
    private val transcript = java.util.Collections.synchronizedList(mutableListOf<Pair<Boolean, String>>())
    private var nextJob: Job? = null // guarded by this

    /** Starts preparing lines in the background on dialing; [close] stops it when the call ends. */
    fun start() {
        scope.launch {
            try {
                prep()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log("prep failed: ${e::class.simpleName}")
            }
        }
    }

    /** Writes the purpose, responses and standing Q&A. Returns false if nothing was written; the call improvises as usual. */
    suspend fun prep(): Boolean = coroutineScope {
        val user = buildString {
            append("Task:\n").append(task)
            if (commonAsks != null) append("\n\n").append(commonAsks)
            append("\n\nOwner profile:\n").append(PersonaPrompt.profile(cfg))
        }
        val t0 = System.currentTimeMillis()
        val faqJob = async { ask(PersonaPrompt.FAQ, user) }
        val plan = ask(PersonaPrompt.PLAN, user)
        val faqJson = faqJob.await()
        purpose = (plan?.get("purpose") as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
        replies = lines(plan?.get("replies"), REPLY_PREFIX)
        faq = lines(faqJson?.get("faq"), FAQ_PREFIX)
        log("prep purpose=${purpose != null} replies=${replies.size} faq=${faq.size} +${System.currentTimeMillis() - t0}ms")
        offer(listOfNotNull(purpose) + replies.map { it.say } + faq.map { it.say })
        purpose != null || replies.isNotEmpty() || faq.isNotEmpty()
    }

    override fun bind(prepare: (String) -> Unit) {
        this.prepare = prepare
        offer(listOf(thinking, okay) + kit.values.map { it.say } + listOfNotNull(purpose) + replies.map { it.say } + faq.map { it.say })
    }

    private fun offer(texts: List<String>) {
        val p = prepare ?: return
        texts.filter { it.isNotBlank() }.distinct().forEach(p)
    }

    override fun said(text: String) {
        if (text.isBlank()) return
        transcript += true to text
        // The opening and the responses after the purpose were already prepared on dialing
        if (opening || text == purpose) return
        synchronized(this) {
            nextJob?.cancel()
            nextJob = scope.launch { next() }
        }
    }

    override suspend fun turn(heard: String): PlannedTurn {
        transcript += false to heard
        val recent = recent()
        if (opening) {
            opening = false
            val p = purpose ?: return PlannedTurn.Live(okay)
            val r = timed { decide(mapOf("Recent conversation" to recent, "Other party just said" to heard), PersonaPrompt.OPENING_INTRO, PersonaPrompt.OPENING_OPTIONS) }
            log("opening choice=${r?.first} p=${r?.second}")
            return if (r != null && r.first == "go" && r.second >= threshold) PlannedTurn.Say(p) else PlannedTurn.Live(okay)
        }
        val lines = LinkedHashMap<String, PlanLine>()
        (replies + faq + kit.values).forEach { if (it.whenText.isNotBlank() && it.say.isNotBlank()) lines.putIfAbsent(it.id, it) }
        val options = LinkedHashMap<String, String>()
        options[NOISE] = PersonaPrompt.NOISE
        options[BACKCHANNEL] = PersonaPrompt.BACKCHANNEL
        lines.values.forEach { options[it.id] = it.whenText }
        if (lastLine() != null) options[REPEAT] = PersonaPrompt.REPEAT
        options[ASK] = PersonaPrompt.ASK
        options[OTHER] = PersonaPrompt.OTHER
        val r = timed { decide(mapOf("Task" to task, "Recent conversation" to recent, "Other party just said" to heard), PersonaPrompt.TURN_INTRO, options) }
        log("turn choice=${r?.first} p=${r?.second}")
        if (r == null || r.second < threshold) return PlannedTurn.Live(okay)
        return when (val id = r.first) {
            NOISE, BACKCHANNEL -> PlannedTurn.Quiet
            REPEAT -> lastLine()?.let { PlannedTurn.Say(it) } ?: PlannedTurn.Live(okay)
            ASK -> PlannedTurn.Live(thinking)
            else -> lines[id]?.let { PlannedTurn.Say(it.say) } ?: PlannedTurn.Live(okay)
        }
    }

    /** Predict in the background what the other party will say next turn, replacing the previous turn's replies; new sentences are handed to the conversation to synthesize first. */
    private suspend fun next() {
        val known = faq.joinToString("\n") { "- " + it.whenText }
        val user = buildString {
            append("Task:\n").append(task)
            if (known.isNotEmpty()) append("\n\nPrepared Q&A:\n").append(known)
            append("\n\nCall transcript:\n").append(recent(limit = 20))
        }
        val got = lines(ask(PersonaPrompt.NEXT, user)?.get("replies"), REPLY_PREFIX)
        if (got.isEmpty()) return
        replies = got
        offer(got.map { it.say })
    }

    /** The last real thing we said (not counting filler). */
    private fun lastLine(): String? = synchronized(transcript) {
        transcript.lastOrNull { (us, text) -> us && text != thinking && text != okay }?.second
    }

    private fun recent(limit: Int = 6): String = synchronized(transcript) {
        transcript.takeLast(limit).joinToString("\n") { (us, text) -> (if (us) "Us: " else "Them: ") + text }
    }

    private suspend fun ask(head: String, user: String): JsonObject? {
        val text = try {
            withTimeoutOrNull(prepTimeoutMs) { chat(PersonaPrompt.planSystem(head, cfg), user) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("plan request failed: ${e::class.simpleName}")
            null
        }
        return parseJson(text)
    }

    /** Call the decision service once with a time limit; null on timeout or error. Its network request may not respond to cancellation, so wait in a separate coroutine and ignore it once the time is up. */
    private suspend fun timed(call: suspend () -> Pair<String, Double>?): Pair<String, Double>? {
        val job = scope.async { runCatching { call() }.getOrNull() }
        val r = try {
            withTimeoutOrNull(decideTimeoutMs) { job.await() }
        } catch (e: CancellationException) {
            // The planner is already closed (call ended): treat as nothing selected; if the caller itself was cancelled, rethrow as usual
            if (job.isCancelled && currentCoroutineContext().isActive) null else throw e
        }
        if (!job.isCompleted) job.cancel()
        return r
    }

    override fun close() {
        scope.cancel()
    }

    companion object {
        /** Each prepared line waits at most this long; if it isn't ready when the other party speaks after the opening, improvise on the spot. */
        const val PREP_TIMEOUT_MS = 30_000L
        /** Selecting a line waits at most this long; on timeout, insert a filler and let the model improvise. */
        const val DECIDE_TIMEOUT_MS = 2_000L

        private const val REPLY_PREFIX = "r_"
        private const val FAQ_PREFIX = "f_"
        private const val KIT_HEAR = "k_hear"
        private const val KIT_WAIT = "k_wait"
        private const val KIT_WHO = "k_who"
        private const val NOISE = "noise"
        private const val BACKCHANNEL = "ack"
        private const val REPEAT = "repeat"
        private const val ASK = "ask"
        private const val OTHER = "other"

        internal fun parseJson(text: String?): JsonObject? {
            if (text.isNullOrBlank()) return null
            val m = Regex("\\{.*\\}", RegexOption.DOT_MATCHES_ALL).find(text) ?: return null
            return runCatching { Json.parseToJsonElement(m.value) as? JsonObject }.getOrNull()
        }

        /** A set of sentences written by the model; ids get a prefix, keep only alphanumerics and underscores, and are deduplicated so they never collide with fixed options. */
        internal fun lines(e: kotlinx.serialization.json.JsonElement?, prefix: String): List<PlanLine> {
            val seen = HashSet<String>()
            return (e as? JsonArray).orEmpty().mapNotNull { x ->
                val o = x as? JsonObject ?: return@mapNotNull null
                fun str(key: String) = (o[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
                val say = str("say")
                val whenText = str("when")
                if (say.isEmpty() || whenText.isEmpty()) return@mapNotNull null
                var id = prefix + str("id").replace(Regex("[^A-Za-z0-9_]"), "_").takeWhole(40).ifEmpty { "x" }
                while (!seen.add(id)) id += "_"
                PlanLine(id, whenText, say)
            }
        }
    }
}
