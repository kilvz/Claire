package com.wangzan101.mika.core.screen.words

import com.wangzan101.mika.core.model.digitsToAscii
import com.wangzan101.mika.core.screen.uistate.Hant
import java.text.Normalizer

/**
 * Normalizes text from the UI (button names, prompts, web text, SMS) before comparing it with the word list; used only for comparison, never for display.
 * No place builds its own "strip whitespace + lowercase" anymore: differing normalization means the same word matches here but not there (e.g. the Chinese "back", "limit reached", and full-width "OK").
 * Words in [UiWords] go through the same function when registered, so both sides always match.
 */
object UiText {
    /**
     * Compose/decompose normalization (Vietnamese tone marks may be written separately) → full-width alphanumerics and punctuation to half-width → traditional to simplified Chinese → digits of all scripts to ASCII →
     * lowercase → merge multiple forms of the same letter into one → collapse whitespace to a single space and trim.
     */
    fun fold(text: String): String {
        if (text.isEmpty()) return text
        val nfc = if (Normalizer.isNormalized(text, Normalizer.Form.NFC)) text else Normalizer.normalize(text, Normalizer.Form.NFC)
        val lowered = Hant.fold(nfc).digitsToAscii().lowercase()
        val out = StringBuilder(lowered.length)
        var space = false
        for (c in lowered) {
            val x = letter(c) ?: continue
            if (x.isWhitespace()) { space = out.isNotEmpty(); continue }
            if (space) { out.append(' '); space = false }
            out.append(x)
        }
        return out.toString()
    }

    /** After [fold], also strip all whitespace: the Chinese "please download the App to continue" matches with or without spaces. */
    fun compact(text: String): String = fold(text).filterNot(Char::isWhitespace)

    /** What a character normalizes to; null = drop it (invisible formatting marks, Arabic vowel marks and tatweel). */
    private fun letter(c: Char): Char? = when {
        c in '\uFF01'..'\uFF5E' -> (c - 0xFEE0).lowercaseChar()
        c == '\u3000' -> ' '
        // Turkish: drop the extra dot above after lowercasing İ, and treat ı and i as the same (so uppercase KALDIR matches lowercase kaldır)
        c == '\u0307' -> null
        c == 'ı' -> 'i'
        c == 'ё' -> 'е'
        // Multiple code points for the same letter in Arabic, Persian and Uyghur
        c == 'ي' || c == 'ى' -> 'ی'
        c == 'ك' -> 'ک'
        c == 'أ' || c == 'إ' || c == 'آ' -> 'ا'
        c == '\u0640' || c in '\u064B'..'\u0652' -> null
        Character.getType(c) == Character.FORMAT.toInt() -> null
        else -> c
    }
}
