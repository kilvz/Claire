package com.wangzan101.mika.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** MIME lookup by extension lives in one place: the system table has the final say first, and anything the system doesn't recognize is covered by the same supplementary table, identically for every caller. */
class MimesTest {
    private val system: (String) -> String? = { mapOf("png" to "image/png", "mp3" to "audio/mpeg")[it] }

    @Test fun systemTableWinsAndTheSharedTableFillsWhatItLacks() {
        assertEquals("image/png", Mimes.ofName("a/b/shot.PNG", system))
        assertEquals("audio/mpeg", Mimes.ofExtension("Mp3", system))
        assertEquals("text/markdown", Mimes.ofName("notes.md", system))
        assertEquals("application/json", Mimes.ofName("data.JSON", system))
        // If the system recognizes it, the system's answer wins
        assertEquals("text/x-markdown", Mimes.ofName("notes.md") { "text/x-markdown" })
    }

    @Test fun unknownOrMissingExtensionIsNull() {
        assertNull(Mimes.ofName("README", system))
        assertNull(Mimes.ofName("archive.zzz", system))
        assertNull(Mimes.ofExtension("", system))
    }
}
