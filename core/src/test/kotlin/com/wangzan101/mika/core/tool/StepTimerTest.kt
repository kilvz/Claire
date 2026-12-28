package com.wangzan101.mika.core.tool

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Test

class StepTimerTest {
    /** Manually advanced clock: how many milliseconds [pass] has elapsed. */
    private class Clock {
        var nanos = 0L
        fun pass(ms: Long) { nanos += ms * 1_000_000 }
    }

    /** Nested settle only measures the outer one; without a timer it runs as usual and records nothing; a child step with its own timer is not recorded into the outer one. */
    @Test fun nestedSettleCountedOnceAndInnerTimerShadowsOuter() = runBlocking {
        val clock = Clock()
        val outer = StepTimer { clock.nanos }
        val inner = StepTimer { clock.nanos }
        assertEquals(7, StepTimer.settle { 7 })
        withContext(outer) {
            StepTimer.settle { clock.pass(30); StepTimer.settle { clock.pass(30) } }
            StepTimer.typing { clock.pass(20) }
            withContext(inner) { StepTimer.settle { clock.pass(40) } }
        }
        assertEquals(60L, outer.settleMs)
        assertEquals(20L, outer.typeMs)
        assertEquals(40L, inner.settleMs)
        assertEquals(0L, inner.typeMs)
    }

    /** Parts do not overlap: screen reading inside waiting-for-UI counts only as waiting-for-UI; standalone screen reading, screenshot, OCR, and action are each recorded separately. */
    @Test fun partsDoNotOverlap() = runBlocking {
        val clock = Clock()
        val t = StepTimer { clock.nanos }
        withContext(t) {
            StepTimer.settle { clock.pass(30); StepTimer.measure(StepTimer.Part.Read) { clock.pass(30) } }
            StepTimer.measure(StepTimer.Part.Read) { clock.pass(20) }
            StepTimer.measure(StepTimer.Part.Shot) { clock.pass(21) }
            StepTimer.measure(StepTimer.Part.Ocr) { clock.pass(22) }
            StepTimer.measure(StepTimer.Part.Gesture) { clock.pass(23) }
        }
        assertEquals(60L, t.settleMs)
        assertEquals(20L, t.ms(StepTimer.Part.Read))
        assertEquals(21L, t.ms(StepTimer.Part.Shot))
        assertEquals(22L, t.ms(StepTimer.Part.Ocr))
        assertEquals(23L, t.ms(StepTimer.Part.Gesture))
    }
}
