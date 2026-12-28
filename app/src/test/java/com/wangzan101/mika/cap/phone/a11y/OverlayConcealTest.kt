package com.wangzan101.mika.cap.phone.a11y

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The host's temporary concealment and the window owner's own show/hide are layered separately: restoring only removes the temporary concealment and does not overwrite changes the owner made while hidden. */
class OverlayConcealTest {
    private fun window(): Pair<OverlayShow, MutableList<Boolean>> {
        val frames = mutableListOf<Boolean>()
        return OverlayShow { frames += it } to frames
    }

    @Test fun concealHidesEveryWindowAndRestoreShowsThemAgain() {
        val (a, _) = window()
        val (b, _) = window()
        val conceal = OverlayConceal(listOf(a, b))
        assertFalse(a.visible)
        assertFalse(b.visible)
        conceal.restore()
        assertTrue(a.visible)
        assertTrue(b.visible)
    }

    @Test fun ownerChangesWhileConcealedSurviveTheRestore() {
        val (progress, _) = window()
        val (panel, _) = window()
        panel.want(false)
        val conceal = OverlayConceal(listOf(progress, panel))
        // While concealed: the task ends and the owner hides the progress bar; another window's owner wants it shown
        progress.want(false)
        panel.want(true)
        assertFalse(progress.visible)
        assertFalse(panel.visible)
        conceal.restore()
        assertFalse(progress.visible)
        assertTrue(panel.visible)
    }

    @Test fun ownerHiddenWindowStaysHiddenAndRestoreOnlyCountsOnce() {
        val (w, frames) = window()
        w.want(false)
        val conceal = OverlayConceal(listOf(w))
        conceal.restore()
        assertFalse(w.visible)
        val c2 = OverlayConceal(listOf(w))
        w.want(true)
        conceal.restore()
        assertFalse(w.visible)
        c2.restore()
        assertTrue(w.visible)
        assertEquals(true, frames.last())
    }
}
