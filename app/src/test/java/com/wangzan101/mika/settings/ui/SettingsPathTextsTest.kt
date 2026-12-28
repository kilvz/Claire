package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.ResFileTexts
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The "Settings › … › …" written in UI text must be a real path in settings: each segment is a page name in that language,
 * in the same order as registered in [SettingsSearchIndex] (group names on the home page don't count as a level and are omitted).
 * If settings change groups or names while the hint text lags behind, this test fails. All 15 languages are checked.
 */
class SettingsPathTextsTest {
    @Test
    fun settingsPathsInUiTextsLeadToRealPages() {
        val problems = mutableListOf<String>()
        for ((folder, locale) in LANGUAGES) {
            val texts = ResFileTexts(folder, locale)
            val label = { id: Int -> texts.string(id, emptyArray()) }
            val pageTitles = SettingsSearchIndex.entries.map { it.title }.toSet()
            // page names passed through when tapping into each entry from the settings home page (group names aren't pages, skip them)
            val routes = SettingsSearchIndex.entries.map { e -> (e.path.filter { it in pageTitles } + e.title).map(label) }.toSet()
            val known = routes.flatten().toSet().sortedByDescending { it.length }
            val root = label(R.string.settings_title) + SEP
            val spaced = folder !in GLUED_LANGUAGES
            for ((name, text) in texts.strings) {
                if (name in SYSTEM_SETTINGS_PATHS) continue
                var start = text.indexOf(root)
                while (start >= 0) {
                    var pos = start + root.length
                    val segments = mutableListOf<String>()
                    var problem: String? = null
                    while (true) {
                        if (text.startsWith("%", pos)) { segments.clear(); break } // names filled in by code, not looked up here
                        val hit = known.firstOrNull { text.startsWith(it, pos) }
                        if (hit == null) { problem = "「${text.substring(pos).take(20)}」不是设置里的页面名"; break }
                        segments += hit
                        pos += hit.length
                        if (text.startsWith(SEP, pos)) pos += SEP.length else break
                    }
                    if (problem == null && spaced && pos < text.length && text[pos].isLetterOrDigit()) {
                        problem = "「${segments.last()}${text.substring(pos).takeWhile { it.isLetterOrDigit() }}」不是设置里的页面名"
                    }
                    if (problem == null && segments.isNotEmpty() && segments !in routes) {
                        problem = "${segments.joinToString(SEP)} 不是设置里的路径"
                    }
                    if (problem != null) problems += "$folder/$name: $problem"
                    start = text.indexOf(root, pos)
                }
            }
        }
        assertTrue("提示文字里的设置路径和设置不一致:\n" + problems.joinToString("\n"), problems.isEmpty())
    }

    private companion object {
        const val SEP = " › "

        /** These describe paths in the Android system "Settings", not Claire's settings. */
        val SYSTEM_SETTINGS_PATHS = setOf("notif_footer", "heads_up_path", "phone_step_dev_body", "phone_trouble_dev")

        /** Languages where text can follow the page name directly: Chinese and Japanese use no space between words, while Korean and Turkish attach particles/endings right after the name. */
        val GLUED_LANGUAGES = setOf("values-zh", "values-b+zh+Hant", "values-ja", "values-ko", "values-tr")

        val LANGUAGES = listOf(
            "values" to Locale.ENGLISH,
            "values-zh" to Locale.SIMPLIFIED_CHINESE,
            "values-b+zh+Hant" to Locale.TRADITIONAL_CHINESE,
            "values-ja" to Locale.JAPANESE,
            "values-ko" to Locale.KOREAN,
            "values-es" to Locale("es"),
            "values-pt" to Locale("pt"),
            "values-ru" to Locale("ru"),
            "values-tr" to Locale("tr"),
            "values-vi" to Locale("vi"),
            "values-in" to Locale("in"),
            "values-ar" to Locale("ar"),
            "values-fa" to Locale("fa"),
            "values-ug" to Locale("ug"),
            "values-b+ug+Latn" to Locale.forLanguageTag("ug-Latn"),
        )
    }
}
