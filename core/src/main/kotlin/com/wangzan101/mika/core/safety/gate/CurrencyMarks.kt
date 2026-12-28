package com.wangzan101.mika.core.safety.gate

/**
 * The single place that recognises "this is money": currency symbols are matched by Unicode's currency symbol class (¥ ￥ $ ＄ € £ ₩ ₹ ₽ ...), not listed one by one.
 * The payment gate, amount review, answer check and redaction all use this definition; to recognise another form, change it here instead of writing another `[¥$]` elsewhere.
 */
object CurrencyMarks {
    /** One currency symbol for regexes (usable inside a character class). */
    const val SYMBOL = "\\p{Sc}"

    /**
     * An amount with a currency: symbol first (¥39.90, $ 5), symbol after (the "90 €" in 39,90 €, 5₽), or a number followed by the Chinese yuan character.
     * When a number follows the symbol, the symbol belongs to that later number ("×3 ¥25" is 25, not 3).
     * The number is in group 1 or group 2; get it with [value].
     */
    val AMOUNT = Regex("$SYMBOL\\s*(\\d+(?:\\.\\d+)?)|(\\d+(?:\\.\\d+)?)\\s*(?:$SYMBOL(?!\\s*\\d)|元)")

    /** The number from one [AMOUNT] match. */
    fun value(m: MatchResult): String = m.groupValues[1].ifEmpty { m.groupValues[2] }
}
