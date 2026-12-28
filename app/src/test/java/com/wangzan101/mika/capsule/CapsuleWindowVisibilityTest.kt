package com.wangzan101.mika.capsule

import org.junit.Assert.assertEquals
import org.junit.Test

class CapsuleWindowVisibilityTest {
    @Test fun finishingCloseHidesTheCardRegardlessOfAnimationProgress() {
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = false),
            capsuleWindowVisibility(expanded = false, cardOut = false, closing = false, arcOpen = false),
        )
    }

    @Test fun capsuleStaysVisibleUntilTheCardStartsOpening() {
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = false, closing = false, arcOpen = false),
        )
        assertEquals(
            CapsuleWindowVisibility(capsule = false, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = true, closing = false, arcOpen = false),
        )
    }

    @Test fun capsuleReturnsWhileTheCardIsClosing() {
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = true, closing = true, arcOpen = false),
        )
    }

    @Test fun capsuleHidesWhileArcIsOpen() {
        assertEquals(false, capsuleWindowVisibility(false, false, false, arcOpen = true).capsule)
        // Arc collapsed: capsule returns
        assertEquals(true, capsuleWindowVisibility(false, false, false, arcOpen = false).capsule)
    }

    @Test fun capsuleReturnsAsSoonAsTheArcStartsClosing() {
        // Collapse animation still playing (arc window still shown): capsule is already back, button retracts into it
        assertEquals(true, capsuleWindowVisibility(false, false, false, arcOpen = true, arcClosing = true).capsule)
        // Tapped the status entry from the arc: capsule stays as before until the card appears
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = false, closing = false, arcOpen = true, arcClosing = true),
        )
    }

    @Test fun capsuleStaysHiddenFromAnEntryTapUntilTheCardIsOut() {
        // Tapped the entry that opens the card: arc has collapsed, card not out yet (reading disk, laying out), capsule doesn't come back to flash
        assertEquals(
            CapsuleWindowVisibility(capsule = false, card = false),
            capsuleWindowVisibility(expanded = false, cardOut = false, closing = false, arcOpen = false, launching = true),
        )
        assertEquals(
            CapsuleWindowVisibility(capsule = false, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = false, closing = false, arcOpen = false, launching = true),
        )
        // After the card appears, things work as usual; when it shrinks back, the capsule returns as usual
        assertEquals(
            CapsuleWindowVisibility(capsule = true, card = true),
            capsuleWindowVisibility(expanded = true, cardOut = true, closing = true, arcOpen = false, launching = false),
        )
    }
}
