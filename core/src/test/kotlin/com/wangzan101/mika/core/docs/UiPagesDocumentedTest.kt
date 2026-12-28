package com.wangzan101.mika.core.docs

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Every page the user can open must be mentioned somewhere under docs/dev: in-app pages are entries of the `Route` enum (`app/ui/Navigation.kt`),
 * pages that are their own window are activities registered in the manifest (`AndroidManifest.xml`; an activity-alias is just an alias of the same page and doesn't count).
 *
 * [DocsConsistencyTest] checks "does what the docs mention exist"; this test goes the other way: is every page in the code documented.
 * Adding a page without documenting it fails here; just write a line in docs/dev/ui.md (or whichever doc the page belongs to).
 * If the docs refer to it by another name (`Route.Plans` written as "scheduled tasks"), register it in [NAMED]; entries not shown to the user (they just forward and finish without drawing UI) go in [NOT_A_PAGE].
 * Pages in either table that no longer exist in the code also fail, so the tables don't grow stale.
 */
class UiPagesDocumentedTest {
    private val root = File("..").canonicalFile

    /** The concatenated text of all docs under docs/dev; which doc a page lives in depends on its category (UI in ui.md, web takeover and the like in capabilities.md). */
    private val docs by lazy {
        File(root, "docs/dev").listFiles()?.filter { it.extension == "md" }.orEmpty().joinToString("\n") { it.readText() }
    }

    /** In-app pages: `enum class Route { Chat, Settings, … }`. */
    private val routes by lazy {
        val text = File(root, "app/src/main/java/com/wangzan101/mika/ui/Navigation.kt").readText()
        ENUM.find(text)?.groupValues?.get(1).orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
    }

    /** Pages that are their own window: the `<activity android:name=".ui.terminal.TerminalActivity">` entries in the manifest; take the last segment of the class name. */
    private val activities by lazy {
        val manifest = File(root, "app/src/main/AndroidManifest.xml").readText()
        ACTIVITY.findAll(manifest).map { it.groupValues[1].substringAfterLast('.') }.toList()
    }

    private val pages by lazy { routes + activities }

    @Test fun pagesAreFound() {
        assertTrue("没读到 Route 枚举(`app/ui/Navigation.kt` 改了写法?)", routes.size >= 20)
        assertTrue("没读到清单里的 activity", activities.size >= 5)
        assertTrue("没读到 docs/dev 下的文档", docs.length > 10_000)
    }

    @Test fun everyPageIsWrittenDownInTheDevDocs() {
        val missing = pages.filter { it !in NOT_A_PAGE }.filterNot { page ->
            page in docs || NAMED[page]?.let { it in docs } == true
        }
        assertTrue(
            "这些页面 docs/dev 里一个字都没写(写一句到 ui.md 或它该归的那份文档;文档里用别的说法指它就登记进 NAMED):\n" +
                missing.joinToString("\n") { "  $it" },
            missing.isEmpty(),
        )
    }

    @Test fun theTablesDoNotOutliveTheirPages() {
        val gone = (NAMED.keys + NOT_A_PAGE) - pages.toSet()
        assertTrue("NAMED / NOT_A_PAGE 里这些页面代码里已经没有了,删掉这几行:\n" + gone.joinToString("\n") { "  $it" }, gone.isEmpty())
    }

    @Test fun everyRegisteredWordingIsActuallyInTheDocs() {
        // A wording is registered but nobody wrote it — that page still has no docs
        val unwritten = NAMED.filterValues { it !in docs }
        assertTrue("NAMED 里这些说法 docs/dev 里找不到:\n" + unwritten.entries.joinToString("\n") { "  ${it.key} → ${it.value}" }, unwritten.isEmpty())
    }

    private companion object {
        private val ENUM = Regex("""enum class Route \{([^}]*)}""")

        /** activity-alias gives another name for the same page (`<activity-alias` doesn't match `<activity` plus whitespace here). */
        private val ACTIVITY = Regex("""<activity\s[^>]*?android:name="\.([\w.]+)"""", RegexOption.DOT_MATCHES_ALL)

        /** Pages the docs refer to by this wording instead of the class name. */
        private val NAMED = mapOf(
            "RealtimeVoice" to "real-time voice",
            "MiniAppImportActivity" to "mini app",
            "MikaAssistActivity" to "default digital assistant",
        )

        /** Entries that draw no UI: they just hand off and finish, so there is no page to document. */
        private val NOT_A_PAGE = setOf(
            // Landing point for the notification's PendingIntent; it just receives and finishes
            "SelfNotificationActivity",
        )
    }
}
