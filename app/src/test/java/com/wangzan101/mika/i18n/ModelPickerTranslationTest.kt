package com.wangzan101.mika.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * Text for the "main model for this conversation" panel (`chat_model_*`), the "model groups" page (`models_group*`), and fallback models (`main_fallback_*`),
 * must have translations in every non-English language: when the entry count and placeholders match but the content is still the English original, [StringResourcesTest] cannot catch it,
 * The Turkish and Persian catalogs once kept whole blocks in English. Entries that are already spelled the same as English are listed in [sameSpelling].
 */
class ModelPickerTranslationTest {
    private val prefixes = listOf("chat_model_", "models_group", "main_fallback_")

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
        // The Indonesian resource folder keeps Android's legacy language code "in"
        "values-in" to Locale.forLanguageTag("id"),
        "values-vi" to Locale.forLanguageTag("vi"),
    )

    /** Language folder/entry name: the spelling in this language is already identical to English. */
    private val sameSpelling = setOf(
        "values-in/models_group_edit",
    )

    private val en = ResFileTexts.english

    @Test
    fun modelPickerTextsAreTranslatedEverywhere() {
        val names = en.strings.keys.filter { name -> prefixes.any { name.startsWith(it) } }
        assertTrue(names.size > 40)
        val leftInEnglish = others.flatMap { (folder, locale) ->
            val texts = ResFileTexts(folder, locale)
            names.filter { name -> "$folder/$name" !in sameSpelling && texts.strings[name] == en.strings[name] }
                .map { name -> "$folder/$name" }
        }
        assertEquals(emptyList<String>(), leftInEnglish)
    }
}
