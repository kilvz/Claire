package com.wangzan101.mika.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ApprovalStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun unreadableFileFallsBackToTheDefault() {
        val f = tmp.root.resolve("a.json").apply { writeText("{not json") }
        assertTrue(ApprovalStore(f).autonomous.value)
    }

    @Test fun olderFilesKeepTheirAutonomousSwitch() {
        // Older versions' files still hold an approval mode and long-term grants: these are no longer recognized, only ask / autonomous is read
        val f = tmp.root.resolve("a.json").apply {
            writeText("""{"mode":"AUTO","autonomous":true,"grants":[{"action":"send","app":"com.chat","target":"张三","element":"发送"}]}""")
        }
        assertTrue(ApprovalStore(f).autonomous.value)
        ApprovalStore(f).setAutonomous(false)
        assertFalse("mode" in f.readText() || "grants" in f.readText())
    }

    /** A control starting from ask mode (default is autonomous; these tests check how each task follows when the switch is toggled). */
    private fun control() = ApprovalControl(ApprovalStore(tmp.root.resolve("a.json"))).also { it.setAutonomous(false) }

    @Test fun autonomousIsOnByDefaultAndAChoiceSurvivesARestart() {
        val f = tmp.root.resolve("a.json")
        assertTrue(ApprovalStore(f).autonomous.value)
        ApprovalControl(ApprovalStore(f)).setAutonomous(false)
        val again = ApprovalStore(f)
        assertFalse(again.autonomous.value)
        assertFalse(tmp.root.resolve("a.json.tmp").exists())
        ApprovalControl(again).setAutonomous(true)
        assertTrue(ApprovalStore(f).autonomous.value)
    }

    @Test fun runsInAskHaveAGateAndRunsInAutonomousDoNot() {
        val c = control()
        val ask = c.start()
        assertFalse(ask.startedAutonomous)
        assertFalse(ask.autonomous())
        assertNotNull(ask.gate())
        c.setAutonomous(true)
        val auto = c.start()
        assertTrue(auto.startedAutonomous)
        assertTrue(auto.autonomous())
        assertNull(auto.gate())
    }

    @Test fun remoteRunsAlwaysAskAndIgnoreTheSwitch() {
        val c = control()
        c.setAutonomous(true)
        // Tasks handed over from the computer via MCP: they start in ask mode even with the switch on, and toggling the switch mid-run does not affect them
        val remote = c.start(alwaysAsk = true)
        assertFalse(remote.startedAutonomous)
        assertFalse(remote.autonomous())
        assertNotNull(remote.gate())
        c.setAutonomous(false)
        c.setAutonomous(true)
        assertFalse(remote.autonomous())
    }

    @Test fun switchingFollowsEveryRunningTask() {
        val c = control()
        val a = c.start()
        val b = c.start()
        c.setAutonomous(true)
        // Running tasks stop asking for payment from the next step on; they had a gate when they started, and that does not change
        assertTrue(a.autonomous())
        assertTrue(b.autonomous())
        assertFalse(a.startedAutonomous)
        c.setAutonomous(false)
        assertFalse(a.autonomous())
        assertFalse(b.autonomous())
        // Toggling after it ends no longer touches that task; the next task starts according to the new switch
        c.end(a)
        c.setAutonomous(true)
        assertFalse(a.autonomous())
        assertTrue(b.autonomous())
        assertTrue(c.start().startedAutonomous)
    }
}
