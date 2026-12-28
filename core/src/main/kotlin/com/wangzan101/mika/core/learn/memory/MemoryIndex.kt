package com.wangzan101.mika.core.learn.memory

import java.util.Locale
import kotlin.math.ln
import kotlin.math.max

/**
 *Native lexical word segmentation: Chinese characters are taken from two adjacent characters (single characters are retained when a single Chinese character is formed into a word), other characters (Latin, Cyrillic, Arabic, Korean、
 *Text with combined additional symbols, etc.) and numbers by word, lowercase. Chinese characters do not branch into words, and they will not be merged into adjacent words when mixed.。
 *[withUnigrams] In addition, the single word of each Chinese character is given (for query, so that single-word search terms such as "spicy" can be matched)。
 */
object Tokenize {
    //Chinese characters are processed by the han branch above; Han is excluded here to prevent the mixed arrangement of "use DiDi to take a taxi" from being regarded as one word in the entire paragraph
    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}&&[^\\p{IsHan}]]+")

    fun terms(text: String, withUnigrams: Boolean = false): List<String> {
        val out = mutableListOf<String>()
        val han = StringBuilder()
        fun flushHan() {
            if (han.length == 1) out += han.toString()
            else {
                for (i in 0 until han.length - 1) out += han.substring(i, i + 2)
                if (withUnigrams) han.forEach { out += it.toString() }
            }
            han.clear()
        }
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (isHan(c)) {
                han.append(c); i++; continue
            }
            flushHan()
            val m = WORD.matchAt(text, i)
            if (m != null) { out += m.value.lowercase(Locale.ROOT); i = m.range.last + 1 } else i++
        }
        flushHan()
        return out
    }

    internal fun isHan(c: Char) = Character.UnicodeScript.of(c.code) == Character.UnicodeScript.HAN

    internal fun isUnigram(term: String) = term.length == 1 && isHan(term[0])
}

/**
 * Build an inverted index from content + keywords, BM25 scoring (k1=1.2, b=0.75; keyword tf counts double).
 * With few memories, IDF is smoothed as if there were at least [MIN_CORPUS] docs; otherwise with one or two memories nothing passes the threshold.
 * [search] only returns "relevant" items: a keyword matched, or at least two distinct query terms (two-char/word) hit,
 * or the only hit term appears in this item alone and is one of its keywords.
 * Single characters only contribute to scoring and do not count toward these three checks.
 * [lookup] is an explicit user search: anything whose content or keywords contain the query terms counts, even if the same term appears in several items.
 */
class MemoryIndex(private val items: List<MemoryItem>) {
    private val docs: List<Map<String, Int>> = items.map { item ->
        val counts = HashMap<String, Int>()
        Tokenize.terms(item.content).forEach { counts.merge(it, 1, Int::plus) }
        // a single-character search term is already tokenized into single characters; multi-character search terms are
        // not additionally split into single characters, so single-character noise does not drown out two-character hits
        item.keywords.flatMap { Tokenize.terms(it) }.forEach { counts.merge(it, KEYWORD_TF, Int::plus) }
        counts
    }
    private val lengths = docs.map { d -> d.values.sum() }
    private val keywordTerms: List<Set<String>> = items.map { it.keywords.flatMap { k -> Tokenize.terms(k.lowercase(Locale.ROOT)) }.toSet() }

    /** Sorted by score, highest first. */
    fun search(query: String, limit: Int, includePending: Boolean = false): List<Pair<MemoryItem, Double>> =
        rank(query, limit, includePending, literal = false)

    /**
     * Explicit user search (the search box in settings, finding the item to edit or delete by the user's own words): on top of [search],
     * items whose content or keywords contain the query terms are also returned — whether the same term appears in several items or this item does not list it as a keyword makes no difference.
     * The query is split on whitespace; every term must match somewhere in the content or in one of the keywords.
     * Ordered by score descending; matches that only occur as substrings without tokenizing (e.g. English inflections) score 0 and come last.
     */
    fun lookup(query: String, limit: Int, includePending: Boolean = false): List<Pair<MemoryItem, Double>> =
        rank(query, limit, includePending, literal = true)

    private fun rank(query: String, limit: Int, includePending: Boolean, literal: Boolean): List<Pair<MemoryItem, Double>> {
        val eligible = items.indices.filter { includePending || items[it].status == MemoryStatus.active }
        if (eligible.isEmpty() || limit <= 0) return emptyList()
        val q = query.lowercase(Locale.ROOT)
        val words = if (literal) q.split(SPACE).filter { it.isNotEmpty() }.distinct() else emptyList()
        val terms = Tokenize.terms(q, withUnigrams = true).distinct().filter { it !in STOP_TERMS }
        if (words.isEmpty() && terms.isEmpty()) return emptyList()
        val termSet = terms.toSet()
        val corpus = max(eligible.size, MIN_CORPUS).toDouble()
        val avgLen = eligible.sumOf { lengths[it] }.toDouble() / eligible.size
        val df = terms.associateWith { t -> eligible.count { t in docs[it] } }
        val idf = df.mapValues { (_, n) -> ln(1 + (corpus - n + 0.5) / (n + 0.5)) }

        return eligible.mapNotNull { i ->
            val item = items[i]
            val doc = docs[i]
            val matched = terms.filter { it in doc }
            val multi = matched.filterNot(Tokenize::isUnigram)
            val keywordHit = item.keywords.any { kw ->
                val k = kw.lowercase(Locale.ROOT)
                val kt = Tokenize.terms(k)
                q.contains(k) || (kt.isNotEmpty() && kt.all { it in termSet })
            }
            // only one term hit: that term must occur in this item alone and be one of its keywords (a hit on a common
            // word such as a generic time adverb does not count)
            val relevant = keywordHit || multi.size >= 2 ||
                (multi.size == 1 && df.getValue(multi.single()) == 1 && multi.single() in keywordTerms[i])
            // On explicit lookup, also list items whose content or keywords contain the searched terms, regardless of rarity or whether it is a keyword
            val contains = words.isNotEmpty() && words.all { w ->
                item.content.contains(w, ignoreCase = true) || item.keywords.any { it.contains(w, ignoreCase = true) }
            }
            if (!contains && !(matched.isNotEmpty() && relevant)) return@mapNotNull null
            val norm = K1 * (1 - B + B * lengths[i] / avgLen.coerceAtLeast(1.0))
            val score = matched.sumOf { t ->
                val tf = doc.getValue(t)
                idf.getValue(t) * tf * (K1 + 1) / (tf + norm)
            }
            item to score
        }.sortedByDescending { it.second }.take(limit)
    }

    private companion object {
        const val K1 = 1.2
        const val B = 0.75
        const val KEYWORD_TF = 2
        const val MIN_CORPUS = 50
        // Query is split on whitespace: full-width spaces from Chinese IMEs and pasted NBSP also count as separators
        val SPACE = Regex("[\\s\\u3000\\u00A0]+")
        // Applies to query terms only: two-character spoken function-word combos appear in almost every sentence and must not alone make an item relevant
        val STOP_TERMS = setOf(
            "帮我", "给我", "一下", "我的", "不要", "这个", "那个", "可以", "一个", "用户",
            "今天", "这次", "现在", "什么", "怎么", "我们", "一些", "看看",
        )
    }
}
