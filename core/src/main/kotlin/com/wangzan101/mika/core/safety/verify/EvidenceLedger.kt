package com.wangzan101.mika.core.safety.verify

import com.wangzan101.mika.core.model.takeLastWhole
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.screen.observation.InputHints
import com.wangzan101.mika.core.screen.observation.ObsKind
import com.wangzan101.mika.core.screen.observation.Observation
import com.wangzan101.mika.core.run.record.Redactor

/**
 * All material the assistant actually read during one task (evidence ledger): screen reading, web pages, command output and files read, facts in tool results.
 * At runtime, finding the source of an answer and checking during evaluation use the same ledger and the same selection rule ([forAnswer]); the two sides never look at different things.
 *
 * - Before recording, mask strings shaped like API keys ([Redactor.text]; verification codes and tracking numbers stay as-is, since users often ask about them), and clip each entry by source; identical original text keeps only the latest occurrence (its origin is updated).
 *   Input field text read after takeover that the assistant did not type (the user typed it during takeover) is not recorded; lines in command output that appear verbatim in the command itself (echo) are not recorded.
 * - Total size is capped ([capChars]): when exceeded, the oldest are dropped first. This is a memory safety cap; normal tasks never hit it.
 * - Entries handed to verification ([forAnswer]): every entry containing a fact from the answer (none dropped), the latest entry for each app or URL mentioned in those entries and the answer
 *   (later reads may contradict the answer), and the most recent [RECENT] entries. Ordered by read time. Code verification looks at the full text of these entries.
 *   Selection only decides what is shown; the verification rules ([Grounding]) are unchanged: anything never read is not in the ledger, and no amount of selection can prove it.
 * - Text the assistant typed into an input field does not testify for the answer: text in that input field, and suggestion rows starting with that text while the field still has focus, are removed during selection;
 *   titles in results that exactly match the search term are kept. When it is unknown which entries are input fields (old records), drop lines equal to the typed text as a whole.
 */
class EvidenceLedger(private val capChars: Int = STORE_CHARS) {
    private val entries = ArrayDeque<Observation>()
    private val typed = mutableSetOf<String>()
    private var total = 0
    private var seq = 0
    private var afterTakeover = false

    val all: List<Observation> get() = entries.toList()
    val isEmpty: Boolean get() = entries.isEmpty()

    /**
     * Record one observation; one that is blank after redaction and clipping is not recorded. Returns the recorded entry
     * (with id, step and timestamp filled in; [step] and [atMs] are the current ones).
     * The observation's [Observation.inputs] are the input-field text at that time; [Observation.authored] is what the
     * assistant itself wrote (commands it ran): lines appearing verbatim inside it are echoes and are not recorded.
     */
    fun add(o: Observation, step: Int = o.step, atMs: Long = o.atMs): Observation? {
        val ins = o.inputs?.names?.map(::norm)?.filter { it.isNotEmpty() }
        var lines = Redactor.text(o.text).lines()
        // Text the user filled in during the takeover (not typed by the assistant) is not kept
        if (afterTakeover && ins != null) lines = lines.filterNot { l -> norm(l).let { n -> n in ins && typed.none { it in n } } }
        o.authored?.let(::norm)?.takeIf { it.isNotEmpty() }?.let { a -> lines = lines.filterNot { l -> norm(l).let { it.isNotEmpty() && it in a } } }
        val t = clip(o.kind, lines.joinToString("\n"))
        if (t.isBlank()) return null
        val place = o.place?.let { it.copy(name = Redactor.text(it.name)) }
        // Echoes are already removed, so the recorded entry no longer carries what the assistant wrote itself
        return insert(o.copy(text = t, place = place, step = step, atMs = atMs, id = ++seq, authored = null,
            inputs = ins?.let { InputHints(it, o.inputs.focused?.let(::norm)?.takeIf { f -> f.isNotEmpty() }) },
            title = o.title?.let(Redactor::text)?.takeIf { it.isNotBlank() }))
    }

    /**
     * Put an observation already recorded at runtime back exactly as it is (the observed entry in the run log, already
     * redacted, clipped, echo-stripped, with its original id): no further filtering, only the same removal of an identical
     * older entry as on normal entry, and the total size cap. Used to rebuild the ledger offline, identical to the runtime
     * one.
     */
    fun restore(o: Observation): Observation {
        seq = maxOf(seq, o.id)
        return insert(o)
    }

    private fun insert(stored: Observation): Observation {
        entries.indexOfFirst { it.text == stored.text && it.place == stored.place }.takeIf { it >= 0 }?.let { total -= entries.removeAt(it).text.length }
        entries.addLast(stored)
        total += stored.text.length
        while (total > capChars && entries.size > 1) total -= entries.removeFirst().text.length
        return stored
    }

    /** This original text (processed and clipped as when recorded) is already in the ledger. */
    fun has(kind: ObsKind, text: String): Boolean = clip(kind, Redactor.text(text)).let { t -> entries.any { it.text == t } }

    /** Text the assistant typed with type_text; only non-password fields are recorded. */
    fun noteTyped(text: String) {
        norm(text).takeIf { it.isNotEmpty() }?.let { typed += it }
    }

    /** The user was handed control: input-field text read afterwards that the assistant did not type no longer enters the ledger. */
    fun noteTakeover() {
        afterTakeover = true
    }

    /** A copy of the same ledger (later screen reads do not affect this copy). */
    fun copy(): EvidenceLedger = EvidenceLedger(capChars).also { c ->
        c.entries.addAll(entries); c.typed.addAll(typed); c.total = total; c.seq = seq; c.afterTakeover = afterTakeover
    }

    /** Entries handed to verification: see the class doc. Each has input-field echoes removed; one with no text left is not selected. */
    fun forAnswer(goal: String, answer: String): List<Observation> {
        val cands = entries.mapNotNull(::withoutEcho)
        val holds = cands.indices.filter { i -> Grounding.check(goal, answer, listOf(cands[i].text)).let { it.claims.size > it.unmatched.size } }
        val said = (goal + "\n" + answer).lowercase()
        val places = holds.mapNotNull { cands[it].where } + cands.mapNotNull { it.where }.filter { w -> placeNames(w).any { it in said } }
        val latest = places.distinct().map { w -> cands.indexOfLast { it.where == w } }
        val recent = (cands.size - RECENT until cands.size).filter { it >= 0 }
        return (holds + latest + recent).distinct().sorted().map { cands[it] }
    }

    /** The id of the latest recorded entry (0 before anything is recorded); used with [readSince] to tell whether anything was read after a point in time. */
    val lastId: Int get() = seq

    /** Something was read after id [id] (screen reads, web pages, command output and files; facts reported by tools do not count as reads). */
    fun readSince(id: Int): Boolean = entries.any { it.id > id && it.kind != ObsKind.Fact }

    /** The entries whose facts match the answer (input-field echoes removed, in read order); empty when the answer has no checkable fact. Answer sources are found from these. */
    fun supporting(goal: String, answer: String): List<Observation> =
        entries.mapNotNull(::withoutEcho).filter { e -> Grounding.check(goal, answer, listOf(e.text)).let { it.claims.size > it.unmatched.size } }

    private fun withoutEcho(e: Observation): Observation? {
        if (typed.isEmpty() || e.kind != ObsKind.Read) return e
        val lines = e.text.lines()
        val ins = e.inputs?.names
        val kept = if (ins == null) lines.filterNot { norm(it) in typed } else {
            // One line is removed for each input field holding typed text (a result title with the same text is still kept)
            val left = ins.filter { n -> typed.any { it in n } }.groupingBy { it }.eachCount().toMutableMap()
            // A focused input field holds typed text: longer lines starting with it are suggestions
            val suggesting = e.inputs?.focused?.let { f -> typed.filter { it in f } }.orEmpty()
            lines.filterNot { l ->
                val n = norm(l)
                val k = left[n] ?: 0
                if (k > 0) { left[n] = k - 1; true } else n !in ins && suggesting.any { n.startsWith(it) && n.length > it.length }
            }
        }
        return if (kept.size == lines.size) e else kept.joinToString("\n").takeIf { it.isNotBlank() }?.let { e.copy(text = it) }
    }

    companion object {
        /** Safety cap on the ledger's total character count. */
        const val STORE_CHARS = 400_000
        /** How many of the latest entries are handed to verification. */
        const val RECENT = 1
        /** Maximum characters per entry for screen reads, web pages and other AIs' replies. */
        const val READ_CHARS = 6_000
        /** Maximum characters per entry for command output, file content and tool facts (clipped from both ends). */
        const val OUTPUT_CHARS = 4_000

        private val WS = Regex("\\s+")
        private fun norm(s: String) = s.replace(WS, "")
        private val PLACE_SPLIT = Regex("[^\\p{L}\\p{N}]+")
        private val PLACE_NOISE = setOf("com", "cn", "net", "org", "www", "http", "https", "android", "app", "html", "m")

        /** Words from an app name or URL that can be mentioned in the goal or answer (package-name and domain segments; too short or too common ones do not count). */
        private fun placeNames(where: String): List<String> =
            where.lowercase().split(PLACE_SPLIT).filter { it.length >= 3 && it !in PLACE_NOISE }

        private fun clip(kind: ObsKind, t: String): String = when (kind) {
            ObsKind.Read, ObsKind.Reply, ObsKind.UserSaid, ObsKind.Attachment -> t.takeWhole(READ_CHARS)
            ObsKind.Output, ObsKind.Fact ->
                if (t.length <= OUTPUT_CHARS) t else t.takeWhole(OUTPUT_CHARS * 3 / 4) + "\n…(middle omitted)…\n" + t.takeLastWhole(OUTPUT_CHARS / 4)
        }
    }
}
