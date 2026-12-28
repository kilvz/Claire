package com.wangzan101.mika.cap.phone.a11y

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.core.screen.uistate.ActionResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** On-device test: a control whose node has no text and reports text only via events — the screen reader can read it, it updates as it changes, and after clearing no stale text remains. Requires the built-in assistant to be running and Claire accessibility to be enabled. */
@RunWith(AndroidJUnit4::class)
class EventOnlyTextDeviceTest {
    @Test fun textReportedOnlyByEventsIsReadAndCleared() = runBlocking<Unit> {
        val agent = DeviceSupport.newAgent()
        try {
            DeviceSupport.startTestActivity(agent.display.displayId, EventOnlyTextActivity::class.java)
            suspend fun digits() = agent.screen.snapshot().elements.map { it.name }.filter { n -> n.isNotEmpty() && n.all { it == '7' } }
            suspend fun awaitDigits(want: List<String>) {
                repeat(20) { if (digits() == want) return; delay(150) }
                assertEquals(want, digits())
            }
            repeat(20) { if (agent.screen.snapshot().elements.none { it.clickable }) delay(200) }
            awaitDigits(emptyList())
            assertTrue(agent.screen.tapXY(360, 250) is ActionResult.Ok)
            awaitDigits(listOf("7"))
            agent.screen.tapXY(360, 250)
            awaitDigits(listOf("77"))
            agent.screen.longPressXY(360, 250, 900)
            awaitDigits(emptyList())
        } finally { agent.release() }
    }
}
