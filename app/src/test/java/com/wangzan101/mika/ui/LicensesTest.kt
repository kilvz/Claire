package com.wangzan101.mika.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import com.wangzan101.mika.i18n.UiText
import com.wangzan101.mika.i18n.ResFileTexts
import java.io.File
import com.wangzan101.mika.about.ui.Licenses

class LicensesTest {
    @Before fun chinese() { UiText.source = ResFileTexts.chinese }
    @After fun reset() { UiText.source = null }

    /** The unit test working directory is app/; the repository root is one level up. */
    private val notices = File("../licenses/THIRD_PARTY_NOTICES.md").takeIf { it.isFile } ?: File("licenses/THIRD_PARTY_NOTICES.md")

    @Test
    fun everyNoticeEntryShown() {
        val headings = notices.readLines().filter { it.startsWith("## ") }.map { it.removePrefix("## ").trim() }
        assertTrue("notices has headings", headings.size >= 16)
        val shown = Licenses.ENTRIES.map { it.name }
        headings.forEach { assertTrue("missing on licenses screen: $it", it in shown) }
        assertEquals("Claire", shown.first())
    }

    @Test
    fun gplSourceOfferPresent() {
        val byName = Licenses.ENTRIES.associateBy { it.name }
        assertEquals("Apache-2.0", byName.getValue("Claire").license)
        assertEquals("GPL-2.0-or-later", byName.getValue("PRoot").license)
        assertEquals("LGPL-3.0-or-later", byName.getValue("talloc").license)
        assertEquals("Apache-2.0", byName.getValue("Apache Commons Compress").license)
        listOf("OkHttp", "Okio", "kotlinx.coroutines", "kotlinx.serialization", "Kotlin standard library", "AndroidX (including Jetpack Compose)")
            .forEach { assertEquals(it, "Apache-2.0", byName.getValue(it).license) }
        assertTrue(Licenses.GPL_SOURCE_OFFER.contains("gpl-sources.tar.gz"))
        assertTrue(Licenses.GPL_SOURCE_OFFER.contains("PRoot") && Licenses.GPL_SOURCE_OFFER.contains("talloc"))
        assertTrue(byName.getValue("Alpine Linux").note.contains("gpl-sources.tar.gz"))
        assertEquals("0BSD", byName.getValue("XZ for Java").license)
    }

    /** Notes follow the UI language; version numbers and URLs are included as-is. */
    @Test
    fun notesFollowUiLanguage() {
        UiText.source = ResFileTexts.english
        val byName = Licenses.ENTRIES.associateBy { it.name }
        assertEquals("Version 1.9.0. https://github.com/Kotlin/kotlinx.coroutines", byName.getValue("kotlinx.coroutines").note)
        assertTrue(byName.getValue("PRoot").note.contains("5.4.0") && byName.getValue("PRoot").note.contains("gpl-sources.tar.gz"))
        assertTrue(Licenses.ENTRIES.none { e -> e.note.any { it in '\u4e00'..'\u9fff' } })
    }

    /** The "Open source licenses" page lists each package in the bundled runtime, each with a license. */
    @Test
    fun runtimePackagesListed() {
        UiText.source = ResFileTexts.english
        val manifest = File("src/main/assets/runtime/packages.json")
        val entries = Licenses.runtimePackages(manifest.readText())
        assertTrue(entries.size > 40)
        listOf("busybox", "musl", "python3", "nodejs", "py3-pillow", "py3-pypdf").forEach { n -> assertTrue(n, entries.any { it.name == n }) }
        entries.forEach { assertTrue(it.name, it.license.isNotBlank() && it.note.startsWith("Version ")) }
    }
}
