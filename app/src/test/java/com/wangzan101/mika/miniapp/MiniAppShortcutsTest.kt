package com.wangzan101.mika.miniapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Shortcut ID: the same mini app always gets the same one (adding it again updates that shortcut, and removing it can disable it by ID); different mini apps never collide. */
class MiniAppShortcutsTest {
    @Test fun shortcutIdIsStable() {
        assertEquals("miniapp:ledger-3f9a", MiniAppShortcuts.shortcutId("ledger-3f9a"))
        assertEquals(MiniAppShortcuts.shortcutId("ledger-3f9a"), MiniAppShortcuts.shortcutId("ledger-3f9a"))
        assertNotEquals(MiniAppShortcuts.shortcutId("ledger-3f9a"), MiniAppShortcuts.shortcutId("ledger-3f9b"))
    }

    @Test fun eachMiniAppIsItsOwnRecentsDocument() {
        // The system looks up an "existing document task" by the intent's data (documentLaunchMode=intoExisting), not by identifier:
        // When data is empty, opening a second mini app gets merged into the first task and still shows the first one. Each mini app's data must differ and stay the same every time
        assertEquals("mika-miniapp://app/ledger-3f9a", MiniAppActivity.documentData("ledger-3f9a"))
        assertEquals(MiniAppActivity.documentData("ledger-3f9a"), MiniAppActivity.documentData("ledger-3f9a"))
        assertNotEquals(MiniAppActivity.documentData("ledger-3f9a"), MiniAppActivity.documentData("price-9c12"))
    }

    @Test fun fallbackIconUsesTheFirstLetter() {
        // Without icon.png, draw the first character of the name; an empty name falls back to the character meaning "small"
        assertEquals("记", MiniAppShortcuts.letter("记账本"))
        assertEquals("L", MiniAppShortcuts.letter(" ledger"))
        assertEquals("S", MiniAppShortcuts.letter("  "))
        // Emoji and other characters made of two chars are not split
        assertEquals("📒", MiniAppShortcuts.letter("📒 账本"))
    }

    @Test fun iconDecodeRejectsAbsurdSizesAndSamplesDown() {
        // Don't decode when the size is unreadable or a side length is absurd (a small PNG can claim tens of thousands of pixels)
        assertNull(MiniAppShortcuts.sampleSize(0, 0))
        assertNull(MiniAppShortcuts.sampleSize(-1, 192))
        assertNull(MiniAppShortcuts.sampleSize(MiniAppShortcuts.MAX_ICON_SIDE + 1, 192))
        assertNull(MiniAppShortcuts.sampleSize(192, 50_000))
        // Normal sizes and anything smaller than the target decode as-is
        assertEquals(1, MiniAppShortcuts.sampleSize(192, 192))
        assertEquals(1, MiniAppShortcuts.sampleSize(64, 64))
        assertEquals(1, MiniAppShortcuts.sampleSize(383, 383))
        // Large ones are downsampled to the smallest step where both sides are at least 192
        assertEquals(2, MiniAppShortcuts.sampleSize(384, 384))
        assertEquals(2, MiniAppShortcuts.sampleSize(512, 512))
        assertEquals(16, MiniAppShortcuts.sampleSize(4096, 4096))
        // Elongated: the short side needs no downsampling, but the pixel count must stay under the cap
        val s = MiniAppShortcuts.sampleSize(4096, 300)!!
        assertTrue((4096L / s) * (300 / s) <= MiniAppShortcuts.MAX_DECODED_PIXELS)
        // Any size within bounds decodes to no more than the cap
        for (w in listOf(1, 191, 192, 1000, 2049, 4096)) for (h in listOf(1, 192, 777, 4096)) {
            val k = MiniAppShortcuts.sampleSize(w, h)!!
            assertTrue("$w x $h / $k", (w / k).toLong() * (h / k) <= MiniAppShortcuts.MAX_DECODED_PIXELS)
        }
    }
}
