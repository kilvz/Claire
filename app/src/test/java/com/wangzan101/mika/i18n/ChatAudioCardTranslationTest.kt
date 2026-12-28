package com.wangzan101.mika.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The audio card generated in this turn of the chat (`chat_audio`, `chat_audio_play`, `chat_audio_stop`) and the stop button shown while previewing / testing on the voice page
 * (which reuses `chat_audio_stop`) must have translations in every non-English language: when the entry count and placeholders match but the content is still the original English,
 * [StringResourcesTest] cannot catch it, and 9 language folders once kept Audio / Play / Stop. Entries that are inherently spelled the same as English are listed in [sameSpelling].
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
        // The Indonesian resource folder keeps Android's legacy language code in
        "values-in" to Locale.forLanguageTag("id"),
        "values-vi" to Locale.forLanguageTag("vi"),
    )

    /** Language folder/entry name: the spelling in this language is already the same as English (Audio in Spanish and Indonesian). */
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
