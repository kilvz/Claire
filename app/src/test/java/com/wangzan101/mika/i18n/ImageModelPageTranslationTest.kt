package com.wangzan101.mika.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

/**
 * The copy on the "Image model" page (`role_image*`, `image_*`, `tool_image*`, `tool_share_image`) must have a translation in every non-English language:
 * When the entry count and placeholders match but the content is still the original English, [StringResourcesTest] cannot catch it; 9 language directories once kept an entire page in English.
 * Entries that are spelled the same in each language anyway are listed in [sameSpelling].
 */
class ImageModelPageTranslationTest {
    /** Entries to translate on the image model page (including the "Works / Failed" and "Add provider" subtitles shared with the video page). */
    private val names = setOf(
        "role_image", "image_hint", "image_none", "image_none_sub", "image_service_delete",
        "image_try", "image_trying", "image_test_failed", "image_none_connected",
        "media_test_ok", "media_test_failed", "media_add_provider_sub",
        "tool_image_generate", "tool_image_edit", "tool_image_save", "tool_share_image",
    )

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
        // Indonesian resource folder uses Android's legacy language code "in"
        "values-in" to Locale.forLanguageTag("id"),
        "values-vi" to Locale.forLanguageTag("vi"),
    )

    /** Maps entry names to language folders whose spelling may be identical to English. */
    private val sameSpelling = mapOf<String, Set<String>>()

    private val en = ResFileTexts.english

    @Test
    fun imageModelPageTextsAreTranslatedEverywhere() {
        assertTrue(names.all { it in en.strings })
        val leftInEnglish = others.flatMap { (folder, locale) ->
            val texts = ResFileTexts(folder, locale)
            names.filter { name -> folder !in sameSpelling.getOrElse(name) { emptySet() } && texts.strings[name] == en.strings[name] }
                .map { name -> "$folder/$name" }
        }
        assertEquals(emptyList<String>(), leftInEnglish)
    }
}
