package com.wangzan101.mika.chat.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class DrawerNavTest {
    private val keys = listOf("connect", "channels", "saved", "plans", "files", "browser", "mini", "calls", "teach")

    @Test
    fun firstOpenUsesDefaultOrder() {
        assertEquals(DefaultNavOrder, normalizeNavOrder(null, keys))
    }

    /** Unknown features in the saved order are dropped; newly added features are appended at the end, i.e. tucked into "More". */
    @Test
    fun savedOrderDropsUnknownAndAppendsNew() {
        val saved = listOf("connect", "calls", "gone", NAV_DIVIDER, "saved")
        assertEquals(
            listOf("connect", "calls", NAV_DIVIDER, "saved", "channels", "plans", "files", "browser", "mini", "teach"),
            normalizeNavOrder(saved, keys),
        )
    }

    /** For people who saved an order earlier: move AI usage (Claire), message channels, and browser to the top once, keeping the rest as they arranged. */
    @Test
    fun earlierSavedOrderGetsTheNewOnesOnTopOnce() {
        val before = listOf("saved", "plans", "files", NAV_DIVIDER, "browser", "mini", "calls", "teach")
        val raised = normalizeNavOrder(before, keys)
        assertEquals(listOf("connect", "channels", "browser", "saved", "plans", "files", NAV_DIVIDER, "mini", "calls", "teach"), raised)
        // Afterwards he drags them into "More"; once saved, his order is respected
        val moved = unpinNav(unpinNav(raised, "connect"), "channels")
        assertEquals(moved, normalizeNavOrder(moved, keys))
        assertEquals(listOf("browser", "saved", "plans", "files", NAV_DIVIDER, "channels", "connect", "mini", "calls", "teach"), moved)
    }

    /** Drag: wherever you move it, it lands there; crossing the divider pins it into or unpins it from the sidebar. */
    @Test
    fun movingAcrossDividerPinsAndUnpins() {
        val order = DefaultNavOrder
        val pinned = moveNav(order, "calls", 1)
        assertEquals(listOf("connect", "calls", "channels", "browser", "saved", "plans", NAV_DIVIDER, "files", "mini", "teach"), pinned)
        val unpinned = moveNav(order, "saved", order.size - 1)
        assertEquals(listOf("connect", "channels", "browser", "plans", NAV_DIVIDER, "files", "mini", "calls", "teach", "saved"), unpinned)
    }

    /** Accessibility: pinning puts it last in the sidebar; unpinning puts it first in "More". */
    @Test
    fun pinAndUnpinLandNextToDivider() {
        assertEquals(listOf("connect", "channels", "browser", "saved", "plans", "teach", NAV_DIVIDER, "files", "mini", "calls"), pinNav(DefaultNavOrder, "teach"))
        assertEquals(listOf("connect", "channels", "browser", "plans", NAV_DIVIDER, "saved", "files", "mini", "calls", "teach"), unpinNav(DefaultNavOrder, "saved"))
    }
}
