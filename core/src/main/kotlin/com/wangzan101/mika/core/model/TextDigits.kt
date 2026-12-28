package com.wangzan101.mika.core.model

/**
 * Normalizes any decimal digit variant to ASCII digits: Arabic-Indic digits (٠-٩), extended Arabic-Indic digits (۰-۹), full-width digits, etc.
 * The system and other apps in languages such as Arabic give digits in local form (screen reading text, SMS bodies), while code recognizes ASCII digits;
 * pass through here before recognizing digits, instead of writing `[0-9]` or `in '0'..'9'` everywhere to only accept ASCII.
 */
fun String.digitsToAscii(): String = buildString(length) {
    for (c in this@digitsToAscii) {
        val d = Character.digit(c, 10)
        append(if (d >= 0) ('0' + d) else c)
    }
}
