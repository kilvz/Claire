package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.screen.observation.Untrusted
import kotlinx.serialization.json.JsonPrimitive

/**
 *Claire took the initiative to propose improvements (design draft §11.5): small applications and tools were used to record signals in tasks where the user was present (`rejected_params` parameters were rejected、
 *After `raw_sql` used read-only SQL), after handing in the answer, a lightweight model was used to draft a suggestion in the background. Just the rules here：
 *Which signals should be drafted, tips for the model, how to receive replies, and how many messages should be left in the registration。
 */
object Suggestions {
    /**Each small application can leave at most a few unprocessed suggestions.*/
    const val MAX = 3

    /**How long does it take for the same signal to be drafted again?*/
    const val WINDOW_MS = 7 * 24 * 60 * 60 * 1000L

    /**The sentence you read to others should only contain a few words at most.*/
    const val TEXT_MAX = 40

    /**When iterating the target, the sentence should contain at most a few words.*/
    const val GOAL_MAX = 120

    /**
     *What should be drafted this time in [signals]: The unprocessed ones have reached [MAX] and no one is drafted.；
     *Delete the same signal that has been drafted within 7 days - see [MiniAppEntry.drafted] (the suggestion is still remembered after being deleted as "unused") and the suggestions that are still there。
     */
    fun shouldDraft(entry: MiniAppEntry, signals: Set<String>, nowMs: Long): Set<String> {
        if (entry.suggestions.size >= MAX) return emptySet()
        fun recent(atMs: Long) = nowMs - atMs < WINDOW_MS
        return signals.filterTo(linkedSetOf()) { signal ->
            entry.drafted[signal]?.let(::recent) != true && entry.suggestions.none { it.signal == signal && recent(it.atMs) }
        }
    }

    /**
     *Tips for lightweight models (`roles/miniapp_suggest.md`): signal, business card of the small application [card], user’s words this time [userWords]。
     *The business card and the user's words are included in untrusted; when the business card is empty (the port is not retrieved), the name and description of the list [m] are used on top.。
     */
    fun prompt(m: MiniAppManifest, card: String, signals: Set<String>, userWords: String): String {
        val shown = card.trim().ifEmpty { listOf(m.name, m.description).filter { it.isNotBlank() }.joinToString("\n") }
        return Prompts.fill(
            Prompts.role("miniapp_suggest"),
            mapOf(
                "signals" to signals.sorted().joinToString(", "),
                "card" to Untrusted.wrap(shown, "miniapp"),
                "words" to Untrusted.wrap(userWords.trim(), "user"),
                "text_max" to TEXT_MAX,
                "goal_max" to GOAL_MAX,
            ),
        )
    }

    /**
     *`{"text":"…","goal":"…"}` in the model reply (possibly wrapped in a description or code block) becomes a suggestion；
     *After removing the leading and trailing blanks, text is empty or exceeds [TEXT_MAX] words, goal is empty or exceeds [GOAL_MAX] words, and is not a string, all are null.。
     */
    fun parse(reply: String, signal: String, nowMs: Long, id: String): Suggestion? {
        val obj = firstJsonObject(reply) ?: return null
        fun field(name: String, max: Int): String? =
            (obj[name] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() && it.length <= max }
        val text = field("text", TEXT_MAX) ?: return null
        val goal = field("goal", GOAL_MAX) ?: return null
        return Suggestion(id, text, goal, signal, nowMs)
    }

    /**Add [s] to the registration: only keep the latest [MAX] entries according to time, the latest first (replacement with the same id); [MiniAppEntry.drafted] record the time when this signal was drafted (only move back).*/
    fun add(entry: MiniAppEntry, s: Suggestion): MiniAppEntry {
        val kept = (entry.suggestions.filter { it.id != s.id } + s).sortedByDescending { it.atMs }.take(MAX)
        val at = maxOf(entry.drafted[s.signal] ?: s.atMs, s.atMs)
        return entry.copy(suggestions = kept, drafted = entry.drafted + (s.signal to at))
    }
}
