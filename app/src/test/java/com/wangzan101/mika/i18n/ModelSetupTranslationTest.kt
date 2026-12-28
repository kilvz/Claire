package com.wangzan101.mika.i18n

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Copy for the setup page (`strings_setup.xml`) and the lock-screen credential page (`strings_device_access.xml`) must have translations in every non-English language:
 * When the entry counts and placeholders match but the content is still the original English, [StringResourcesTest] cannot catch it; the Arabic directory once kept an entire page in English this way.
 * Entries that are naturally spelled the same in each language are listed in [sameSpelling].
 */
class ModelSetupTranslationTest {
    private val files = listOf("strings_setup.xml", "strings_device_access.xml")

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

    /** Entry name to language folders where the spelling may match English; an empty set means the same for every language. */
    private val sameSpelling = mapOf(
        // Abbreviations shared across all languages
        "device_access_pin" to emptySet(),
        // "Key %1$d": Chinese keeps the "Key" wording
        "model_key_number" to setOf("values-zh", "values-b+zh+Hant"),
    )

    private val en = ResFileTexts.english

    @Test
    fun setupAndCredentialTextsAreTranslatedEverywhere() {
        val names = files.flatMap(::englishNames)
        assertTrue(names.size > 100)
        val leftInEnglish = others.flatMap { (folder, locale) ->
            val texts = ResFileTexts(folder, locale)
            names.filter { name -> !mayMatchEnglish(folder, name) && texts.strings[name] == en.strings[name] }
                .map { name -> "$folder/$name" }
        }
        assertEquals(emptyList<String>(), leftInEnglish)
    }

    private fun mayMatchEnglish(folder: String, name: String): Boolean {
        val folders = sameSpelling[name] ?: return false
        return folders.isEmpty() || folder in folders
    }

    /** Names of entries to translate in the English file; untranslated entries exist only in the default file. */
    private fun englishNames(file: String): List<String> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/values/$file")).getElementsByTagName("string")
        return (0 until nodes.length).map { nodes.item(it) as Element }
            .filter { it.getAttribute("translatable") != "false" }
            .map { it.getAttribute("name") }
    }
}
