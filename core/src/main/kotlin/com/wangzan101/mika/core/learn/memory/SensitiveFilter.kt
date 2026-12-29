package com.wangzan101.mika.core.learn.memory

import com.wangzan101.mika.core.run.record.Redactor
import com.wangzan101.mika.core.screen.words.UiText
import com.wangzan101.mika.core.screen.words.UiWord
import com.wangzan101.mika.core.screen.words.UiWords
import java.text.Normalizer
import java.time.DateTimeException
import java.time.LocalDate

/**
 * The sensitive-information gate for memories and skill drafts: if it hits, the text is not stored.
 * Phone numbers, addresses, birthdays and family terms of address are not on the list — they are facts commonly used
 * for getting things done.
 */
object SensitiveFilter {
    private val KEYWORDS =
        "支付密码|密码|口令|验证码|校验码|动态码|安全码|安全问题|" +
            "(?<![A-Za-z])(?:password|passcode|passwd|cvv|cvc|verification code|security code|security question|one-time code)(?![A-Za-z])|" +
            // Non-English/Chinese words for "password" come from the word list (UiWords.PASSWORD): space-separated languages match whole words ("parole" doesn't count), CJK counts on containment
            UiWords.beyond(UiWord.PASSWORD).joinToString("|") { word ->
                if (UiWords.unspaced(word)) Regex.escape(word) else "(?<!\\p{L})${Regex.escape(word)}(?!\\p{L})"
            }
    // These two words are too short and common in plain English (pinned, hotpot), so they only count when followed by digits
    private const val DIGIT_KEYWORDS = "(?<![A-Za-z])(?:pin|otp)(?![A-Za-z])"
    private const val GAP = "[\\s:：=,，是为叫]{0,4}(?:(?:is|was|are)\\s+)?"
    private const val OWNER = "\\s*(?:就是|是|为)(?:我的|我|用户的)?\\s*"
    //There is a layer of quotation marks between the keyword and the password.
    private const val OPEN_QUOTE = "[\"'“‘「『]"
    private const val CLOSE_QUOTE = "[\"'”’」』]"
    //Symbols in the password: ASCII visible characters, except letters, numbers and quotation marks (the apostrophe is part of the English abbreviation don't / can't and does not count)
    private const val SYMBOL = "[!#-&(-/:-@\\[-`{-~]"
    /**
     *A password with symbols: starting with letters or numbers, sandwiched by symbols, the total number of letters and numbers must be at least 4 and at least 1 letter (P@ssw0rd, Abc@1234, my_pass123)。
     *Those that do not start with letters and numbers are not counted (`$DB_PASSWORD`, `<your-password>` are variables and placeholders); those without letters are not counted ("Password is 12-32 characters")。
     *All items are looked forward to, and the ontology only recognizes the first letter and number.。
     */
    private const val SYMBOL_SECRET =
        "(?=(?:$SYMBOL*[A-Za-z0-9]){4})(?=[A-Za-z0-9$SYMBOL]*[A-Za-z])[A-Za-z0-9](?=[A-Za-z0-9]*$SYMBOL)"

    // only a very short connector ("is", ":", " is ") is allowed between a keyword and a run of 4+ digits/letters, so
    // digits in an ordinary sentence are not misjudged
    private val KEYWORD_RULES = listOf(
        Regex("(?:$KEYWORDS)$GAP[A-Za-z0-9]{4,}", RegexOption.IGNORE_CASE),
        Regex("(?<![A-Za-z0-9])[A-Za-z0-9]{4,}$OWNER(?:$KEYWORDS)", RegexOption.IGNORE_CASE),
        Regex("$DIGIT_KEYWORDS$GAP[0-9]{4,}", RegexOption.IGNORE_CASE),
        Regex("(?<![A-Za-z0-9])[0-9]{4,}$OWNER$DIGIT_KEYWORDS", RegexOption.IGNORE_CASE),
        //A signed password enclosed in quotation marks: the first two above only recognize the consecutive letters and numbers immediately following the keyword, and these two writing methods will be missed.
        Regex("(?:$KEYWORDS)$GAP$OPEN_QUOTE[A-Za-z0-9]{4,}", RegexOption.IGNORE_CASE),
        Regex("(?<![A-Za-z0-9])[A-Za-z0-9]{4,}$CLOSE_QUOTE$OWNER(?:$KEYWORDS)", RegexOption.IGNORE_CASE),
        Regex("(?:$KEYWORDS)$GAP$OPEN_QUOTE?$SYMBOL_SECRET", RegexOption.IGNORE_CASE),
        Regex("(?<![A-Za-z0-9])(?=(?:$SYMBOL*[A-Za-z0-9]){4})(?=[A-Za-z0-9$SYMBOL]*[A-Za-z])[A-Za-z0-9](?:[A-Za-z0-9]*$SYMBOL)+[A-Za-z0-9$SYMBOL]*$CLOSE_QUOTE?$OWNER(?:$KEYWORDS)", RegexOption.IGNORE_CASE),
    )
    private val ID_NUMBER = Regex("(?<![0-9])[1-9][0-9]{16}[0-9Xx](?![0-9A-Za-z])")
    // a single space or hyphen is allowed between digits (card numbers are often written in groups)
    private val CARD_LIKE = Regex("(?<![0-9])[0-9](?:[ -]?[0-9]){12,18}(?![0-9])")
    private val SPACES = Regex("\\s+")
    private val ID_WEIGHTS = intArrayOf(7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2)
    private const val ID_CHECK = "10X98765432"

    /** The category name of the hit (`api_key`|`id_number`|`card_number`|`password`); null when nothing hits. */
    fun hit(text: String): String? {
        // normalize full-width digits and letters and compatibility characters first; then run the keyword rules once
        // more on the whitespace-stripped text (e.g. a verification code written with spaces between its digits)
        val t = Normalizer.normalize(text, Normalizer.Form.NFKC)
        val compact = SPACES.replace(t, "")
        // Keyword rules also check the normalized text: in other languages "password" is often capitalized at sentence start ("Senha:", "Şifre:"), and JVM case-insensitive matching only covers ASCII
        val folded = UiText.fold(t)
        return when {
            Redactor.text(t) != t -> "api_key"
            ID_NUMBER.findAll(t).any { validId(it.value) } -> "id_number"
            CARD_LIKE.findAll(t).any { luhn(it.value.filter(Char::isDigit)) } -> "card_number"
            KEYWORD_RULES.any { it.containsMatchIn(t) || it.containsMatchIn(compact) || it.containsMatchIn(folded) } -> "password"
            else -> null
        }
    }

    /** The birth-date segment is a real date and the last character satisfies ISO 7064 MOD 11-2. */
    private fun validId(id: String): Boolean {
        val birth = try {
            LocalDate.of(id.substring(6, 10).toInt(), id.substring(10, 12).toInt(), id.substring(12, 14).toInt())
        } catch (e: DateTimeException) {
            return false
        }
        if (birth.year < 1900) return false
        val sum = (0 until 17).sumOf { (id[it] - '0') * ID_WEIGHTS[it] }
        return ID_CHECK[sum % 11] == id[17].uppercaseChar()
    }

    private fun luhn(digits: String): Boolean {
        if (digits.length !in 13..19) return false
        var sum = 0
        digits.reversed().forEachIndexed { i, c ->
            var d = c - '0'
            if (i % 2 == 1) { d *= 2; if (d > 9) d -= 9 }
            sum += d
        }
        return sum % 10 == 0
    }
}
