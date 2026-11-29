package com.wangzan101.mika.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The audio card a turn produces in chat (`chat_audio`, `chat_audio_play`, `chat_audio_stop`) and the stop button while a voice preview
 * or test is running (which reuses `chat_audio_stop`) must be translated in every non-English language. [StringResourcesTest] cannot catch
 * entries whose count and placeholders match but whose text is still the English original, so nine language folders once kept Audio / Play / Stop.
 * Entries that are spelled the same in English anyway are listed in [sameSpelling].
 */
class ChatAudioCardTranslationTest {
    private val names = listOf("chat_audio", "chat_audio_play", "chat_audio_stop")

    private val others = listOf(
        "values-zh" to Locale.SIMPLIFIED_CHINESE,
        "values-b+zh+Hant" to Locale.TRADITIONAL_CHINESE,
        "values-ja" to Locale.JAPANESE,
        "values-ko" to Locale.KOREAN,
        "values-es" to Locale.forLanguageTag("es"),
        "values-pt" to Locale.forLanguageTag("pt"),
        "values-ru" to Locale.forLanguageTag("ru"),
        "values-tr" to Locale.forLanguageTag("tr"),
        "values-ar" to Locale.forLanguageTag("ar"),
        "values-fa" to Locale.forLanguageTag("fa"),
        // The Indonesian resources keep Android's old language code, in.
        "values-in" to Locale.forLanguageTag("id"),
        "values-vi" to Locale.forLanguageTag("vi"),
    )

    /** Language folder / entry name pairs whose spelling is the same as English (Audio in Spanish and Indonesian). */
    private val sameSpelling = setOf(
        "values-es/chat_audio",
        "values-in/chat_audio",
    )

    private val en = ResFileTexts.english

    @Test
    fun chatAudioCardTextsAreTranslatedEverywhere() {
        assertTrue(names.all { it in en.strings })
        val leftInEnglish = others.flatMap { (folder, locale) ->
            val texts = ResFileTexts(folder, locale)
            names.filter { name -> "$folder/$name" !in sameSpelling && texts.strings[name] == en.strings[name] }
                .map { name -> "$folder/$name" }
        }
        assertEquals(emptyList<String>(), leftInEnglish)
    }
}
