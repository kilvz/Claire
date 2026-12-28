package com.wangzan101.mika.core.frontdesk

/**
 *The verification of the user's original words (words) in the front-end tool is provided by the entrance (chat page, call). The paragraph given by the front desk is only used to check: which sentence it falls in the user's own words,
 *What is given to the backend is the entire sentence - excerpting the fragment cannot change the user's meaning ("Don't delete those photos" is still the entire sentence if it is excerpted into "Delete those photos")。
 * Even if one sentence contains several things, only one task is dispatched: the backend receives the whole sentence and handles them all in order (see dedup in [DeskToolExecutor]).
 *"Which sentence does it fall in" is uniformly used [matches]. Judgment: The front desk changed the writing method (number writing, omitting a few words, punctuation, language variation) when retelling. It will also be recognized.。
 */
interface DeskWords {
    /** Returns the whole sentence the user said that contains [fragment] (this turn or earlier); null when none matches. Used for dispatch, adding and answering. */
    fun said(fragment: String): String?

    /** Accepts only this turn: returns the whole sentence when [fragment] falls inside it, otherwise null. Used for cancelling: stopping a task must be what the user wants now. */
    fun saidNow(fragment: String): String?

    companion object {
        /** This turn did not start with the user (the front desk reported): nothing is accepted, so earlier user words cannot dispatch, add, answer or cancel. */
        val None: DeskWords = object : DeskWords {
            override fun said(fragment: String): String? = null
            override fun saidNow(fragment: String): String? = null
        }

        /**In the retelling, at least such a large proportion of two adjacent words must appear in the user's sentence to be considered this sentence.*/
        const val MIN_SHARED = 0.6

        /**
         * Is the [fragment] given by the front desk repeating the user's sentence [sentence]: [normalize] both sides first, and the substrings are calculated directly; otherwise, look at the two adjacent words in the retelling.
         *What proportion of (character tuples) appears in the original sentence, even if it is not less than [MIN_SHARED]。
         *The front desk (especially the real-time speech model) listens to the voice, not the transcription. Number writing, omitted words, and small adjustments to word order are all common during retelling.;
         *If you add a lot of words to the original sentence that are not in the original sentence, or say something completely different, the proportion will not be improved.。
         */
        fun matches(sentence: String, fragment: String): Boolean {
            val f = normalize(fragment)
            val s = normalize(sentence)
            if (f.isEmpty() || s.isEmpty()) return false
            if (f in s) return true
            if (f.length < 2 || s.length < 2) return false
            val grams = s.windowed(2).toHashSet()
            val asked = f.windowed(2)
            return asked.count { it in grams } >= asked.size * MIN_SHARED
        }

        /**
         * Normalization for verification: unify lower case, leaving only letters and numbers (including CJK ideographic characters), and unify numbers written in various ways into Arabic numerals
         *(Full-width numerals, Chinese numerals "seven", "twelve", "two", "one hundred and five")。
         */
        fun normalize(text: String): String {
            val out = StringBuilder(text.length)
            val run = StringBuilder()
            fun flush() {
                if (run.isNotEmpty()) out.append(chineseNumber(run))
                run.setLength(0)
            }
            for (c in text.lowercase()) {
                when {
                    c in CN_DIGITS || c in CN_UNITS -> run.append(c)
                    c.isDigit() -> { flush(); out.append('0' + c.digitToInt()) }
                    c.isLetterOrDigit() -> { flush(); out.append(c) }
                    else -> flush()
                }
            }
            flush()
            return out.toString()
        }

        private const val CN_DIGITS = "零〇一二两三四五六七八九"
        private const val CN_UNITS = "十百千万亿"

        private fun cnDigit(c: Char): Int = when (c) {
            '零', '〇' -> 0
            '两' -> 2
            else -> "一二三四五六七八九".indexOf(c) + 1
        }

        /**A contiguous Chinese numeric character: digit-by-digit substitution without units ("two thousand two six" → 2026), and digit-by-digit substitution with units ("one hundred and five" → 105).*/
        private fun chineseNumber(run: CharSequence): String {
            if (run.none { it in CN_UNITS }) return run.map { cnDigit(it) }.joinToString("")
            //A single large unit (the "ten thousand" of "in case") is not a number, so leave it as it is
            if (run.length == 1 && run[0] != '十') return run.toString()
            var total = 0L
            var section = 0L
            var number = 0L
            for (c in run) {
                when (c) {
                    '十' -> { section += (if (number == 0L) 1 else number) * 10; number = 0 }
                    '百' -> { section += number * 100; number = 0 }
                    '千' -> { section += number * 1000; number = 0 }
                    '万' -> { total += (section + number) * 10_000; section = 0; number = 0 }
                    '亿' -> { total = (total + section + number) * 100_000_000; section = 0; number = 0 }
                    else -> number = cnDigit(c).toLong()
                }
            }
            return (total + section + number).toString()
        }
    }
}
