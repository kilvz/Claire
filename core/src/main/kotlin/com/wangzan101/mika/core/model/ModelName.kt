package com.wangzan101.mika.core.model

import java.lang.Character.UnicodeScript

/**
 * Every name the model gives (conversation titles, dispatched task names, personal assistant task names...) goes through this gate: if it doesn't look like a name, reject it; never truncate a piece to make do.
 *
 * Sometimes the model doesn't name anything but answers, explains or refuses ("Sorry, I can't directly open Settings on your device..."); storing such a reply truncated to the limit
 * turns the name into half a reply, stuck on lists and cards forever. So: take the first non-empty line, strip quotes at both ends, the "Title:" prefix and trailing punctuation,
 * reject anything over the limit (a name isn't this long; this long means it isn't naming). On rejection the caller falls back: for titles try the next model, if none work don't record it
 * (the UI uses the first sentence); task names fall back to the user's own words.
 */
object ModelName {
    /** Conversation title: 16 chars for CJK, 40 characters otherwise (any CJK text counts as 16). */
    val Title = Limit(16, 40)

    /** Name of a dispatched task: fits on one line of a card or report. */
    val Task = Limit(24, 60)

    data class Limit(val cjk: Int, val alphabetic: Int) {
        fun of(name: String): Int = if (hasCjk(name)) cjk else alphabetic
    }

    private val PREFIX = Regex("^(标题|名称|任务名|title|name)\\s*[:：]\\s*", RegexOption.IGNORE_CASE)
    private val WRAP = "\"'“”‘’「」『』《》`*#".toSet()
    private val TAIL = "。.!！?？,，;；:：、 ".toSet()

    /** Accept [raw] as a name; null if empty or over [limit]. */
    fun accept(raw: String?, limit: Limit): String? {
        var t = raw?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() } ?: return null
        t = t.replace(PREFIX, "")
        t = t.trim { it in WRAP || it.isWhitespace() }.trimEnd { it in TAIL }.trim { it in WRAP || it.isWhitespace() }
        if (t.isBlank() || t.length > limit.of(t)) return null
        return t
    }

    /** Detect script by code point, including compatibility ideographs and ideographs beyond the BMP. */
    private fun hasCjk(text: String): Boolean {
        var index = 0
        while (index < text.length) {
            val codePoint = Character.codePointAt(text, index)
            when (UnicodeScript.of(codePoint)) {
                UnicodeScript.HAN, UnicodeScript.HIRAGANA, UnicodeScript.KATAKANA, UnicodeScript.HANGUL -> return true
                else -> Unit
            }
            index += Character.charCount(codePoint)
        }
        return false
    }
}
