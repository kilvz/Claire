package com.wangzan101.mika.browser

import com.wangzan101.mika.cap.web.WebDownloads
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadNamesTest {
    /** Browser-handled system downloads, in-page download clicks, and Agent downloads share the same cleaning rule. */
    @Test
    fun oneCleaningRuleForEveryDownloadPath() {
        assertEquals("c.txt", WebDownloads.cleanName("a/b\\c.txt"))
        assertEquals("a_b_c_d_e.txt", WebDownloads.cleanName("a:b*c?d\"e.txt"))
        assertEquals("hello.txt", WebDownloads.cleanName("  hello.txt.  "))
        assertEquals("evilfdp.exe", WebDownloads.cleanName("evil‮fdp.exe"))
        assertEquals("download", WebDownloads.cleanName("   "))
        assertEquals("download", WebDownloads.cleanName("..."))
        // The path that takes the name from the response header follows the same rule
        assertEquals("a_b.pdf", WebDownloads.fileName("attachment; filename=\"a:b.pdf.\"", "https://a/b", null))
        assertEquals("a_b.pdf", PageDownloads.name("attachment; filename=\"a:b.pdf.\"", null, null))
    }

    @Test
    fun uniqueAddsACounterBeforeTheExtension() {
        assertEquals("a.txt", DownloadNames.unique("a.txt", emptySet()))
        assertEquals("a (2).txt", DownloadNames.unique("a.txt", setOf("a.txt")))
        assertEquals("a (3).txt", DownloadNames.unique("a.txt", setOf("a.txt", "a (2).txt")))
        assertEquals("README (2)", DownloadNames.unique("README", setOf("README")))
    }

    @Test
    fun longNamesKeepTheExtension() {
        val name = WebDownloads.cleanName("a".repeat(200) + ".pdf")
        assertTrue(name.length <= WebDownloads.MAX_NAME_CHARS)
        assertTrue(name.endsWith(".pdf"))
    }
}
