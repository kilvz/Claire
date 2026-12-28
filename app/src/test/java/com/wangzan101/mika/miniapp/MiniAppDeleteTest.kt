package com.wangzan101.mika.miniapp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Steps to delete a mini app: first withdraw the feeds; if that fails, skip the whole delete; if the capsule cell can't be removed, just log it and delete anyway. */
class MiniAppDeleteTest {
    @Test fun stepsRunInOrder() {
        val done = mutableListOf<String>()
        val err = MiniApps.deleteSteps({ done += "feeds" }, { done += "shortcut" }, { done += "capsule" }, { done += "store" })
        assertEquals(listOf("feeds", "shortcut", "capsule", "store"), done)
        assertNull(err)
    }

    @Test fun feedsThatCannotBeRemovedStopTheDelete() {
        // If the feeds can't be withdrawn and storage is still deleted, the feeds would keep running for a mini app that is "gone": skip the whole delete and rethrow
        val done = mutableListOf<String>()
        val thrown = runCatching {
            MiniApps.deleteSteps({ error("triggers file locked") }, { done += "shortcut" }, { done += "capsule" }, { done += "store" })
        }.exceptionOrNull()
        assertEquals("triggers file locked", thrown?.message)
        assertEquals(emptyList<String>(), done)
    }

    @Test fun capsuleFailureStillDeletes() {
        // Tapping the capsule cell already falls back to "gone": failing to remove it doesn't block the delete, just hand it back for logging
        val done = mutableListOf<String>()
        val err = MiniApps.deleteSteps({ done += "feeds" }, { done += "shortcut" }, { error("prefs") }, { done += "store" })
        assertEquals(listOf("feeds", "shortcut", "store"), done)
        assertTrue(err is IllegalStateException)
    }
}
