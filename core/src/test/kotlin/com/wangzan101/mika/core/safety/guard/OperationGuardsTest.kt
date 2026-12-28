package com.wangzan101.mika.core.safety.guard

import com.wangzan101.mika.core.safety.guard.GuardCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull

import org.junit.Assert.assertTrue
import org.junit.Test

class OperationGuardsTest {
    private fun obj(s: String) = Json.parseToJsonElement(s).jsonObject

    @Test fun coordinateBucketing() {
        // Coordinates are bucketed to 50, reason and key order are ignored, and a swipe only records its direction.
        assertEquals(
            actionSignature("phone_tap", obj("""{"x":101,"y":149,"reason":"one"}""")),
            actionSignature("phone_tap", obj("""{"reason":"two","y":145,"x":105}""")),
        )
        assertEquals(
            actionSignature("phone_swipe", obj("""{"startX":10,"startY":90,"endX":15,"endY":10}""")),
            actionSignature("phone_swipe", obj("""{"startX":30,"startY":70,"endX":31,"endY":20}""")),
        )
        assertNotEquals(
            actionSignature("phone_tap", obj("""{"x":149,"y":100}""")),
            actionSignature("phone_tap", obj("""{"x":150,"y":100}""")),
        )
        assertNotEquals(
            actionSignature("phone_swipe", obj("""{"startX":10,"startY":90,"endX":15,"endY":10}""")),
            actionSignature("phone_swipe", obj("""{"startX":10,"startY":10,"endX":15,"endY":90}""")),
        )
    }

    @Test fun lookingWithoutActingIsNotNoProgress() {
        val g = OperationGuards()
        g.frame("initial", 0L)
        repeat(20) { g.frame("look-$it", 0L) }
        assertEquals(0, g.unchangedFrames)
        g.noteAction()
        g.frame("after-action", 0L)
        assertEquals(1, g.unchangedFrames)
    }

    @Test fun unchangedScreenNudgesAt3_6_9StopsAt12() {
        val g = OperationGuards()
        g.frame("f0", 42L)
        val perAction = (1..12).map { g.noteAction(); g.frame("f$it", 42L) }
        assertEquals(listOf(3, 6, 9, 12), perAction.withIndex().filter { it.value.any { v -> v.code == GuardCode.NoProgress } }.map { it.index + 1 })
        val v = perAction.flatten().filter { it.code == GuardCode.NoProgress }
        assertEquals(listOf(Severity.Warn, Severity.Warn, Severity.Warn, Severity.Stop), v.map { it.severity })
        assertEquals(12, v.last().evidence["unchanged"]!!.jsonPrimitive.int)
    }

    @Test fun reportedNoEffectCountsOnceNotAgainForTheFrame() {
        val g = OperationGuards()
        g.frame("f0", 42L)
        val perAction = (1..3).map { g.noteAction(); g.effect("no_effect") + g.frame("f$it", 42L) }
        assertEquals(3, g.unchangedFrames)
        assertEquals(GuardCode.NoProgress, perAction.last().single().code)
        // A small local change is progress too and must reset the count
        g.noteAction(); g.effect("small_change"); assertEquals(0, g.unchangedFrames)
        g.noteAction(); g.effect("done"); assertEquals(0, g.unchangedFrames)
    }

    @Test fun treeBlindNoVisibleEffectWarnsAtTwoAndStopsAtThree() {
        val g = OperationGuards()
        assertTrue(g.effect("no_effect", treeBlind = true).isEmpty())
        val warned = g.effect("no_effect", treeBlind = true).single()
        assertEquals(Severity.Warn, warned.severity)
        assertEquals(GuardCode.NoProgress, warned.code)
        val stopped = g.effect("no_effect", treeBlind = true).single()
        assertEquals(Severity.Stop, stopped.severity)
        assertEquals(3, stopped.evidence["unchanged"]!!.jsonPrimitive.int)
        assertEquals("true", stopped.evidence["treeBlind"]!!.jsonPrimitive.content)
        assertEquals(GuardCode.NoProgress, g.stop?.code)

        val recovered = OperationGuards()
        repeat(2) { recovered.effect("no_effect", treeBlind = true) }
        assertTrue(recovered.effect("done", treeBlind = true).isEmpty())
        assertTrue(recovered.effect("no_effect", treeBlind = true).isEmpty())
        assertNull(recovered.stop)
    }

    @Test fun treeBlindStopNeedsItsOwnEvidenceWithinTheNoEffectRun() {
        val unrelated = OperationGuards()
        repeat(2) { assertTrue(unrelated.effect("no_effect").isEmpty()) }
        val ordinary = unrelated.effect("no_effect", treeBlind = true).single()
        assertEquals(Severity.Warn, ordinary.severity)
        assertNull(ordinary.evidence["treeBlind"])
        assertNull(unrelated.stop)

        // With two tree-blind taps already in the same no-effect run, a scroll with no effect right after may stop on the third;
        // a bare scroll to the bottom still follows the ordinary ladder and is not taken as the app ignoring injected input.
        val mixed = OperationGuards()
        assertTrue(mixed.effect("no_effect", treeBlind = true).isEmpty())
        assertEquals(Severity.Warn, mixed.effect("no_effect", treeBlind = true).single().severity)
        val stopped = mixed.effect("no_effect").single()
        assertEquals(Severity.Stop, stopped.severity)
        assertEquals(2, stopped.evidence["treeBlindActions"]!!.jsonPrimitive.int)
    }

    @Test fun backAndForthBetweenTwoStatesDoesNotStopProgress() {
        val g = OperationGuards()
        g.frame("s0", 1L)
        val v = listOf(2L, 1L, 2L).mapIndexed { i, h -> g.noteAction(); g.frame("s${i + 1}", h) }.flatten()
        assertTrue(v.isEmpty())
    }

    @Test fun threeStateLoopIsCaught() {
        val g = OperationGuards()
        g.frame("s0", 1L)
        // Circling 1→2→3 for three full laps (the trail reaches 9) nudges; a periodic loop never produces same_state (the cycle channel reports it separately)
        val seq = listOf(2L, 3L, 1L, 2L, 3L, 1L, 2L, 3L)
        val verdicts = seq.mapIndexed { i, h -> g.noteAction(); g.frame("s${i + 1}", h) }
        assertTrue(verdicts.dropLast(1).flatten().none { it.code == GuardCode.StateCycle || it.code == GuardCode.SameState })
        assertEquals(listOf(GuardCode.StateCycle), verdicts.last().map { it.code })
        assertEquals(Severity.Warn, verdicts.last().single().severity)
    }

    @Test fun revisitingKnownScreensWithoutNewContentPromptsReassessment() {
        val g = OperationGuards()
        g.frame("initial", 1L)
        g.noteAction(); g.effect("done"); g.frame("new", 2L)
        val warnings = (1..10).flatMap { i ->
            g.noteAction()
            g.effect("done") + g.frame("repeat-$i", if (i % 2 == 0) 2L else 1L)
        }
        assertTrue(warnings.toString(), warnings.any { it.code == GuardCode.NoNewState && it.severity == Severity.Warn })
        assertNull(g.stop)
    }

    @Test fun rereadingTheSameContentAfterNavigationDoesNotResetTaskProgress() {
        val g = OperationGuards()
        g.frame("initial", 1L)
        g.read("phone_observe", g.firstSeen(100L), fingerprint = 100L)
        g.noteAction(); g.effect("done"); g.frame("other", 2L)
        val warnings = (1..10).flatMap { i ->
            g.noteAction(); g.effect("done")
            val frame = g.frame("back-$i", if (i % 2 == 0) 2L else 1L)
            val fp = if (i % 2 == 0) 200L else 100L
            frame + g.read("phone_observe", g.firstSeen(fp), fingerprint = fp)
        }
        assertTrue(warnings.toString(), warnings.any { it.code == GuardCode.NoNewState })
    }

    @Test fun freshContentDuringLongScrollKeepsResettingTaskProgress() {
        val g = OperationGuards()
        g.frame("initial", 1L)
        val warnings = (1..40).flatMap { i ->
            g.noteAction(); g.effect("done")
            val frame = g.frame("scroll-$i", 1L)
            frame + g.read("phone_observe", g.firstSeen(1000L + i), fingerprint = 1000L + i)
        }
        assertTrue(warnings.toString(), warnings.none { it.code == GuardCode.NoNewState })
        assertNull(g.stop)
    }

    @Test fun cycleStopFollowsTheStepBudget() {
        val g = OperationGuards(stepBudget = 30)
        g.frame("s0", 1L)
        // budget 30 → ladder [3, 4, max(6, 30/5)=6]: warns on frame 5 (rounds 3) and frame 7 (rounds 4), stops on frame 11 (rounds 6)
        var stopAt = 0
        val warnAt = mutableListOf<Int>()
        for (i in 1..11) {
            g.noteAction()
            val v = g.frame("s$i", if (i % 2 == 1) 2L else 1L)
            if (v.any { it.code == GuardCode.StateCycle && it.severity == Severity.Warn }) warnAt += i
            if (g.stop != null) { stopAt = i; break }
        }
        assertEquals(listOf(5, 7), warnAt)
        assertEquals(11, stopAt)
        assertEquals(GuardCode.StateCycle, g.stop?.code)
    }

    @Test fun returningToTheSameScreenWithoutAnythingNewNudgesAtThree() {
        val g = OperationGuards()
        g.frame("s0", 1L)
        // Each time it returns to the same screen through a different new page (irregular revisits, not a cycle): the second arrival at 1 does not nudge, the third does
        val out1 = listOf(2L, 3L, 4L, 1L).mapIndexed { i, h -> g.noteAction(); g.frame("a$i", h) }.flatten()
        assertTrue(out1.toString(), out1.none { it.code == GuardCode.SameState || it.code == GuardCode.StateCycle })
        val out2 = listOf(5L, 6L, 7L).mapIndexed { i, h -> g.noteAction(); g.frame("b$i", h) }.flatten()
        assertTrue(out2.toString(), out2.isEmpty())
        g.noteAction()
        val last = g.frame("b3", 1L)
        assertEquals(listOf(GuardCode.SameState), last.map { it.code })
        assertEquals(Severity.Warn, last.single().severity)
        assertTrue(last.single().nudge!!.contains("do_each"))
    }

    @Test fun manyActionsWithoutANewScreenNudgeThenStopLate() {
        val g = OperationGuards()
        g.frame("s0", 1L)
        g.noteAction(); g.frame("s1", 2L)
        val v = (1..30).map { i -> g.noteAction(); g.effect("small_change") + g.frame("x$i", 2L) }
            .withIndex().filter { (_, l) -> l.any { it.code == GuardCode.NoNewState } }.map { it.index + 1 }
        assertEquals(listOf(8, 16, 30), v)
        assertNull(g.stop)
        // With a high step budget the safety net moves further out
        val big = OperationGuards(stepBudget = 100)
        big.frame("s0", 1L); big.noteAction(); big.frame("s1", 2L)
        repeat(49) { i -> big.noteAction(); big.effect("small_change"); big.frame("y$i", 2L) }
        assertNull(big.stop)
        big.noteAction(); big.frame("y-last", 2L)
        assertNull(big.stop)
    }

    @Test fun changedScreenResetsNoProgress() {
        val g = OperationGuards()
        g.frame("f0", 1L)
        repeat(2) { g.noteAction(); g.frame("a$it", 1L) }
        g.noteAction(); assertTrue(g.frame("b", 2L).isEmpty())
        assertEquals(0, g.unchangedFrames)
        // Re-reporting the same id does not count.
        g.noteAction(); g.frame("b", 2L)
        assertEquals(0, g.unchangedFrames)
    }

    @Test fun freshContentKeepsLongScrollAliveEvenWhenActionReportsNoEffect() {
        val g = OperationGuards()
        g.frame("initial", 1L)
        repeat(80) { i ->
            g.noteAction()
            g.effect("no_effect")
            assertTrue(g.read("web_read_page", g.firstSeen(1000L + i)).isEmpty())
        }
        assertNull(g.stop)
        assertEquals(0, g.unchangedFrames)
    }

    @Test fun changedFrameCancelsProvisionalNoProgressStop() {
        val g = OperationGuards()
        g.frame("initial", 1L)
        repeat(11) { i -> g.noteAction(); g.effect("no_effect"); g.frame("same-$i", 1L) }
        g.noteAction()
        assertEquals(Severity.Stop, g.effect("no_effect").single().severity)
        g.frame("changed", 2L)
        assertNull(g.stop)
        assertEquals(0, g.unchangedFrames)
    }

    @Test fun failureCircuit() {
        val fail = obj("""{"ok":false,"error":"action_failed","recoverable":true}""")
        val g = OperationGuards()
        assertTrue(g.result("phone_tap", fail).isEmpty())
        val counts = (2..8).map { g.result("phone_tap", fail) }
        assertEquals(List(6) { Severity.Warn } + Severity.Stop, counts.map { it.single().severity })
        assertEquals(GuardCode.TooManyFailures, counts.last().single().code)
        assertEquals(8, counts.last().single().evidence["consecutive"]!!.jsonPrimitive.int)
        // From the fourth failure on, the nudge includes a way out
        assertFalse(counts[0].single().nudge!!.contains("ask the user"))
        assertTrue(counts[2].single().nudge!!.contains("ask the user"))

        // A success, or counts_as_failure=false, resets the count.
        val g2 = OperationGuards()
        g2.result("phone_tap", fail)
        g2.result("phone_tap", obj("""{"ok":true}"""))
        assertTrue(g2.result("phone_tap", fail).isEmpty())
        g2.result("end_not_done", obj("""{"ok":false,"counts_as_failure":false}"""))
        assertTrue(g2.result("phone_tap", fail).isEmpty())
    }
    @Test fun unrecoverableFailureWarnsOnceStopsAtThree() {
        val denied = obj("""{"ok":false,"error":"denied","recoverable":false}""")
        val g = OperationGuards()
        val v = (1..3).map { g.result("phone_tap", denied).single() }
        assertEquals(listOf(Severity.Warn, Severity.Warn, Severity.Stop), v.map { it.severity })
        assertEquals(3, v.last().evidence["unrecoverable"]!!.jsonPrimitive.int)
        assertEquals("denied", (v.last().evidence["recent"] as kotlinx.serialization.json.JsonArray).last().jsonObject["error"]!!.jsonPrimitive.content)
    }

    @Test fun verdictJsonForModel() {
        val v = GuardVerdict(GuardCode.NoProgress, Severity.Warn, JsonObject(emptyMap()))
        assertEquals("""{"code":"no_progress","severity":"warn","evidence":{}}""", v.toJson().toString())
        // Codes written into records round-trip as-is; unknown ones yield null
        assertEquals(GuardCode.entries, GuardCode.entries.map { GuardCode.of(it.wire) })
        assertNull(GuardCode.of("repeating_action"))
    }

    // The page stays the same and it keeps reading with varying tools and arguments: nothing new comes back, so it nudges at 5 and 8 and stops at 12; new content or a changed screen starts the count over
    @Test fun rereadingAnUnchangedPageWarnsThenStops() {
        val g = OperationGuards()
        assertTrue(g.firstSeen(1L))
        assertTrue(g.read("phone_observe", fresh = true).isEmpty())
        val verdicts = (1..12).map { i -> g.read(if (i % 2 == 0) "web_evaluate_js" else "web_read_page", g.firstSeen(1L)) }
        assertEquals(listOf(5, 8, 12), verdicts.withIndex().filter { it.value.isNotEmpty() }.map { it.index + 1 })
        assertEquals(listOf(Severity.Warn, Severity.Warn, Severity.Stop), verdicts.flatten().map { it.severity })
        assertTrue(verdicts.flatten().all { it.code == GuardCode.ReadLoop })
        assertEquals(GuardCode.ReadLoop, g.stop?.code)
    }

    @Test fun newContentOrChangedPageResetsRereads() {
        val g = OperationGuards()
        g.firstSeen(1L)
        repeat(4) { assertTrue(g.read("phone_observe", g.firstSeen(1L)).isEmpty()) }
        // Reading the whole page with a different starting point: new content, not a re-read
        repeat(10) { assertTrue(g.read("web_read_page", g.firstSeen(100L + it)).isEmpty()) }
        // The screen changed: what was read before no longer counts
        g.frame("f0", 5L); g.noteAction(); g.frame("f1", 6L)
        assertTrue(g.firstSeen(1L))
        repeat(4) { assertTrue(g.read("phone_observe", g.firstSeen(1L)).isEmpty()) }
        g.pageChanged()
        repeat(4) { assertTrue(g.read("phone_observe", g.firstSeen(1L)).isEmpty()) }
    }
}
