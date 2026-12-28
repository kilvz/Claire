package com.wangzan101.mika.core.cap.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Runs [WheelSteps] against several simulated wheels: a one-step number wheel (wrapping, non-wrapping, decreasing forward), a list that moves several steps per action, and a text list. */
class WheelStepsTest {
    /** Simulates a wheel: [values] from top to bottom, [index] selected, [perAction] steps per action, [wrap] wraps around. */
    private class Wheel(val values: List<String>, var index: Int, val wrap: Boolean, val perAction: Int = 1, val forwardIsNext: Boolean = true) {
        fun step(forward: Boolean) {
            val d = (if (forward == forwardIsNext) 1 else -1) * perAction
            index = if (wrap) Math.floorMod(index + d, values.size) else (index + d).coerceIn(0, values.size - 1)
        }
        val current get() = values[index]
        fun visible(): List<String> = (-2..2).mapNotNull { o ->
            val i = index + o
            if (wrap) values[Math.floorMod(i, values.size)] else values.getOrNull(i)
        }
    }

    /** Runs until it stops and returns the last step and how many scroll actions were performed in total. */
    private fun run(w: Wheel, target: String, cap: Int = 80): Pair<WheelSteps.Step, Int> {
        val s = WheelSteps(target, cap)
        var guard = 0
        while (guard++ < 500) {
            when (val step = s.next(w.current, w.visible())) {
                is WheelSteps.Step.Act -> repeat(step.count) { w.step(step.forward) }
                else -> return step to s.actions
            }
        }
        error("did not stop")
    }

    private val minutes = (0..59).map { "%02d".format(it) }

    @Test fun numberPickerReaches40From0TheShortWayRound() {
        val w = Wheel(minutes, 0, wrap = true)
        val (step, actions) = run(w, "40")
        assertEquals(WheelSteps.Step.Done, step)
        assertEquals("40", w.current)
        assertEquals(20, actions)
    }

    @Test fun nonWrappingWheelGoesTheLongWay() {
        val w = Wheel(minutes, 0, wrap = false)
        val (step, actions) = run(w, "40")
        assertEquals(WheelSteps.Step.Done, step)
        assertEquals(40, actions)
    }

    @Test fun alreadyThereDoesNothing() {
        val w = Wheel(minutes, 9, wrap = true)
        assertEquals(WheelSteps.Step.Done to 0, run(w, "9"))
    }

    @Test fun wheelWhoseForwardDecreasesIsCalibrated() {
        val w = Wheel(minutes, 10, wrap = false, forwardIsNext = false)
        val (step, actions) = run(w, "15")
        assertEquals(WheelSteps.Step.Done, step)
        assertEquals("15", w.current)
        assertTrue("$actions", actions <= 15)
    }

    /** A wrapping wheel has no end: if scrolling leaves the value unchanged that turn had no effect, so report not_moving (leave it to dragging) rather than at_end. */
    @Test fun stuckWrappingWheelIsNotAtItsEnd() {
        val s = WheelSteps("40")
        val visible = listOf("58", "59", "00", "01", "02")
        assertTrue(s.next("00", visible) is WheelSteps.Step.Act)
        assertEquals(WheelSteps.Step.Stop("not_moving"), s.next("00", visible))
    }

    @Test fun valueBeyondTheEndStops() {
        val hours = (0..23).map { "$it" }
        val w = Wheel(hours, 20, wrap = false)
        val (step, _) = run(w, "30")
        assertEquals(WheelSteps.Step.Stop("at_end"), step)
        assertEquals("23", w.current)
    }

    @Test fun pageSizedStepsThatOvershootStop() {
        val w = Wheel(minutes, 0, wrap = false, perAction = 7)
        val (step, _) = run(w, "40")
        // seven steps at a time cannot land on 40 (only multiples of 7 are reachable): it stops after overshooting back and forth a few times and leaves it to dragging
        assertEquals(WheelSteps.Step.Stop("overshoot"), step)
    }

    @Test fun textListScansThenReverses() {
        val cities = listOf("北京", "天津", "上海", "重庆", "广州", "深圳", "杭州", "成都")
        val w = Wheel(cities, 5, wrap = false)
        val (step, _) = run(w, "北京")
        assertEquals(WheelSteps.Step.Done, step)
        assertEquals("北京", w.current)
    }

    @Test fun textMissingFromBothEndsStops() {
        val w = Wheel(listOf("上午", "下午"), 0, wrap = false)
        val (step, _) = run(w, "晚上")
        assertEquals(WheelSteps.Step.Stop("at_end"), step)
    }

    @Test fun capLimitsTheActions() {
        val w = Wheel((0..2000).map { "$it" }, 0, wrap = false)
        val (step, actions) = run(w, "1500", cap = 80)
        assertEquals(WheelSteps.Step.Stop("cap"), step)
        assertEquals(80, actions)
    }

    @Test fun unreadableValueStops() {
        assertEquals(WheelSteps.Step.Stop("unknown_value"), WheelSteps("9").next(null))
    }

    /** A wheel that only moves 1 step when scrolled 5 times in a row (each scroll cancels the previous one): once detected, scroll one at a time so the count isn't wasted. */
    @Test fun aWheelThatSwallowsQuickStepsIsTurnedOneByOne() {
        val w = Wheel(minutes, 0, wrap = true)
        val s = WheelSteps("40")
        var guard = 0
        while (guard++ < 200) {
            when (val step = s.next(w.current, w.visible())) {
                is WheelSteps.Step.Act -> w.step(step.forward)
                else -> { assertEquals(WheelSteps.Step.Done, step); break }
            }
        }
        assertEquals("40", w.current)
        // The first batch of 5 moved only 1 step; the remaining 19 steps each took one scroll
        assertEquals(24, s.actions)
    }
}
