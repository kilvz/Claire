package com.wangzan101.mika.core.trigger

import java.lang.reflect.Modifier
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** A plan's configuration and runtime state are kept separate: editing only swaps the configuration, while state is preserved by the structure rather than each path having to recover it on its own. */
class TriggerSpecTest {
    private fun fields(type: Class<*>): Set<String> =
        type.declaredFields.filter { !Modifier.isStatic(it.modifiers) && !it.isSynthetic }.map { it.name }.toSet()

    private val identity = setOf("id", "threadId", "source", "miniappId", "miniappFeed", "channelPeer")

    /** As soon as the check rule changes, old check results can no longer serve as a comparison baseline; apart from that, editing does not touch state. */
    private val checkRule = setOf("conditionGoal", "reminderText", "notifyWhen", "cooldownMs")

    private val zone = "Asia/Shanghai"
    private val due = Instant.parse("2026-11-10T00:00:30.500Z").toEpochMilli()

    /** Every state field is non-default: paused, next time carries seconds and milliseconds, and check results are complete. */
    private val stored = TriggerDefinition(
        "plan", "thread", "goal", due, conditionGoal = "condition", enabled = false,
        lastConditionMet = true, calendarTime = "08:00", calendarZone = zone, calendarDays = listOf(1),
        cooldownMs = 60_000, lastValue = "seen", baselineValue = "base", baselineAtMs = 7, lastFiredAtMs = 9,
        calendarTimes = listOf("08:00", "20:00"), source = TriggerSource.User, preauthorizedCallNumber = "+12025550123",
        executionWindowZone = zone, executionWindows = listOf(customExecutionWindow("22:00", "02:00")),
        miniappId = "app", miniappFeed = "feed", followsDevice = true, executionWindowFollowsDevice = true,
    )

    /** Each config field is changed once; where fields constrain each other (interval and time-of-day are mutually exclusive, first time-of-day), related fields are changed to stay valid. */
    private val changes: Map<String, (TriggerSpec) -> TriggerSpec> = mapOf(
        "goal" to { it.copy(goal = "other goal") },
        "conditionGoal" to { it.copy(conditionGoal = "other condition") },
        "reminderText" to { it.copy(reminderText = "reminder") },
        "idleOnly" to { it.copy(idleOnly = true) },
        "intervalMs" to { it.copy(intervalMs = 60_000, calendarTime = null, calendarTimes = emptyList()) },
        "calendarTime" to { it.copy(calendarTime = "09:00", calendarTimes = listOf("09:00", "20:00")) },
        "calendarTimes" to { it.copy(calendarTimes = listOf("08:00", "21:00")) },
        "calendarZone" to { it.copy(calendarZone = "UTC") },
        "calendarDays" to { it.copy(calendarDays = listOf(2)) },
        "followsDevice" to { it.copy(followsDevice = false) },
        "notifyWhen" to { it.copy(notifyWhen = ConditionNotify.EachTimeMet) },
        "cooldownMs" to { it.copy(cooldownMs = 120_000) },
        "executionWindowZone" to { it.copy(executionWindowZone = "UTC") },
        "executionWindows" to { it.copy(executionWindows = listOf(customExecutionWindow("01:00", "03:00"))) },
        "executionWindowFollowsDevice" to { it.copy(executionWindowFollowsDevice = false) },
        "preauthorizedCallNumber" to { it.copy(preauthorizedCallNumber = null) },
    )

    @Test fun everyPlanFieldIsIdentityConfigurationOrRuntimeState() {
        val spec = fields(TriggerSpec::class.java)
        val state = fields(TriggerState::class.java)
        assertEquals(emptySet<String>(), spec intersect state)
        assertEquals(fields(TriggerDefinition::class.java), identity + spec + state)
        assertEquals(stored, stored.withSpec(stored.spec).withState(stored.state))
        assertEquals(spec, changes.keys)
    }

    @Test fun editingAnyConfigurationFieldKeepsEveryRuntimeStateField() {
        val ledger = listOf(TriggerWindow(stored.id, due, due, state = TriggerWindowState.Delivered))
        for ((field, change) in changes) {
            val spec = change(stored.spec)
            assertNotEquals(field, stored.spec, spec)
            val store = MemoryTriggerStore(TriggerSnapshot(listOf(stored), ledger))
            val saved = store.edit(stored.id, TriggerEdit(spec))!!

            assertEquals(field, spec, saved.spec)
            assertEquals(field, if (field in checkRule) stored.state.withoutConditionHistory() else stored.state, saved.state)
            assertEquals(field, stored.withSpec(spec).withState(saved.state), saved)
            assertEquals(field, saved, store.get(stored.id))
        }
    }

    /** The plan page form only shows down to the minute and has no toggle: a save that leaves the time untouched carries no time, while schedules and toggles advanced elsewhere in storage are kept. */
    @Test fun aFormSaveThatLeavesTheTimeAloneCarriesNoRuntimeState() {
        val edits: List<(PlanDraft) -> PlanDraft> = listOf(
            { it.copy(content = "new goal") },
            { it.copy(whenIdle = true) },
            { it.copy(notifyWhen = ConditionNotify.EachTimeMet) },
            { it.copy(cooldownMinutes = "5") },
            { it.copy(condition = "") },
            { it.copy(executionWindow = PlanExecutionWindow.DeepSeekOffPeak) },
            { it.copy(preauthorizedCallNumber = "") },
            { it.copy(enabled = true) },
        )
        val interval = TriggerDefinition("plan", "thread", "goal", due, intervalMs = 3_600_000, conditionGoal = "condition")
        val daily = stored.copy(enabled = true)
        for (opened in listOf(interval, daily)) for (change in edits) {
            // While the editor is open: it ran once when due, the check left a result, and the user paused it again
            val current = opened.copy(nextAtMs = opened.nextAtMs + 3_600_000, enabled = false, lastConditionMet = true, lastValue = "v")
            val store = MemoryTriggerStore(TriggerSnapshot(listOf(current), emptyList()))
            val edit = planEdit(change(opened.toPlanDraft()), opened, due - 1_000)

            assertNull(edit.startAtMs)
            val saved = store.edit(opened.id, edit)!!
            assertEquals(current.nextAtMs, saved.nextAtMs)
            assertEquals(false, saved.enabled)
            if (edit.spec.sameCheckAs(opened.spec)) assertEquals(current.state, saved.state)
        }
        val moved = planEdit(interval.toPlanDraft().copy(firstAt = "2030-01-01 09:00"), interval, due - 1_000)
        assertNotNull(moved.startAtMs)
    }

    @Test fun aZoneIsJudgedAgainstTheDeviceOnceWhenItIsSetAndThenKept() {
        val daily = TriggerSpec("goal", calendarTime = "09:00", calendarZone = zone,
            executionWindowZone = zone, executionWindows = listOf(customExecutionWindow("22:00", "02:00")))
        val following = daily.withZoneFollowing(null, deviceZone = zone)
        assertEquals(true to true, following.followsDevice to following.executionWindowFollowsDevice)
        val pinned = daily.withZoneFollowing(null, deviceZone = "Europe/Paris")
        assertEquals(false to false, pinned.followsDevice to pinned.executionWindowFollowsDevice)

        // Zone unchanged: keep the stored answer, even if the device later happens to be in that zone; old data that never stored it stays null
        assertEquals(false, daily.withZoneFollowing(pinned, deviceZone = zone).followsDevice)
        assertEquals(false, daily.withZoneFollowing(pinned, deviceZone = zone).executionWindowFollowsDevice)
        assertNull(daily.withZoneFollowing(daily, deviceZone = zone).followsDevice)
        // Zone changed: re-evaluate against the device's current zone
        assertEquals(true, daily.copy(calendarZone = "UTC").withZoneFollowing(pinned, deviceZone = "UTC").followsDevice)

        // No local clock time, or off-peak windows pinned to UTC: there is no zone to follow
        val none = TriggerSpec("goal", intervalMs = 60_000, executionWindowZone = DEEPSEEK_OFF_PEAK_ZONE,
            executionWindows = DEEPSEEK_OFF_PEAK_WINDOWS).withZoneFollowing(null, deviceZone = "UTC")
        assertEquals(null to null, none.followsDevice to none.executionWindowFollowsDevice)
    }

    @Test fun rezoneInfersFollowingOnceForOldPlansAndThenGoesByTheStoredAnswer() {
        val store = MemoryTriggerStore()
        // Old data: neither plan stored whether it follows. Device is in Shanghai; one uses Shanghai clock time, the other is pinned to Tokyo
        store.upsert(TriggerDefinition("local", "t", "do", 5_000, calendarTime = "09:00", calendarZone = zone))
        store.upsert(TriggerDefinition("tokyo", "t", "do", 5_000, calendarTime = "09:00", calendarZone = "Asia/Tokyo"))
        val engine = TriggerEngine(store, {}) { _, _ -> }

        engine.rezone(6_000, zone, ZoneId.of("Asia/Tokyo"))
        assertEquals("Asia/Tokyo" to true, store.get("local")!!.let { it.calendarZone to it.followsDevice })
        assertEquals("Asia/Tokyo" to false, store.get("tokyo")!!.let { it.calendarZone to it.followsDevice })

        // Device visited Tokyo then left: the one pinned to Tokyo is not moved just because its zone happens to equal the old device zone
        engine.rezone(7_000, "Asia/Tokyo", ZoneId.of("America/New_York"))
        assertEquals("America/New_York", store.get("local")!!.calendarZone)
        assertEquals("Asia/Tokyo", store.get("tokyo")!!.calendarZone)
        assertEquals(5_000L, store.get("tokyo")!!.nextAtMs)
    }

    @Test fun rezoneGoesByTheStoredFlagNotByTheZoneString() {
        val store = MemoryTriggerStore()
        val window = listOf(customExecutionWindow("22:00", "02:00"))
        store.upsert(TriggerDefinition("pinned", "t", "do", 5_000, calendarTime = "09:00", calendarZone = zone,
            executionWindowZone = zone, executionWindows = window, followsDevice = false, executionWindowFollowsDevice = false))
        store.upsert(TriggerDefinition("following", "t", "do", 5_000, calendarTime = "09:00", calendarZone = "Asia/Tokyo",
            executionWindowZone = "Asia/Tokyo", executionWindows = window, followsDevice = true, executionWindowFollowsDevice = true))

        TriggerEngine(store, {}) { _, _ -> }.rezone(6_000, zone, ZoneId.of("America/New_York"))
        assertEquals(zone to zone, store.get("pinned")!!.let { it.calendarZone to it.executionWindowZone })
        assertEquals("America/New_York" to "America/New_York",
            store.get("following")!!.let { it.calendarZone to it.executionWindowZone })
    }
}
