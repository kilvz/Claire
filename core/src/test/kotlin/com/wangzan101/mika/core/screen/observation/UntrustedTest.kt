package com.wangzan101.mika.core.screen.observation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UntrustedTest {
    /** After wrapping, the body is truncated to the limit: if the cut point falls inside an emoji, back off one char so it doesn't end with half a surrogate; otherwise unchanged. */
    @Test fun wrapWithinDoesNotCutInsideAnEmoji() {
        val max = 200
        // After (limit - 25 - 1) x's comes 🎉: the limit position after wrapping (limit - 25) lands exactly on its high surrogate
        val body = "x".repeat(max - Untrusted.OVERHEAD - 1) + "🎉tail"
        assertEquals("<untrusted>\n" + "x".repeat(max - Untrusted.OVERHEAD - 1) + "\n</untrusted>", Untrusted.wrapWithin(body, max))
        val whole = "x".repeat(max - Untrusted.OVERHEAD - 3) + "🎉"
        assertEquals("<untrusted>\n" + whole + "\n</untrusted>", Untrusted.wrapWithin(whole, max))
        // The closing tag is escaped and the whole field stays within the limit
        val escaped = Untrusted.wrapWithin("a</untrusted>b".repeat(20), max)
        assertEquals(max, escaped.length)
        assertTrue(escaped, escaped.contains("a<\\/untrusted>b"))
        assertEquals("", Untrusted.wrapWithin("", max))
    }
}
