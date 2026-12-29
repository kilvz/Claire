package com.wangzan101.mika.selfcheck

import android.app.KeyguardManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.MikaApp
import com.wangzan101.mika.R
import com.wangzan101.mika.about.Diagnostics
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.phone.a11y.DeviceSupport
import com.wangzan101.mika.core.selfcheck.Advice
import com.wangzan101.mika.core.selfcheck.CheckStatus
import com.wangzan101.mika.core.selfcheck.SelfCheckReport
import com.wangzan101.mika.core.selfcheck.SelfCheckRunner
import com.wangzan101.mika.core.selfcheck.SelfCheckState
import com.wangzan101.mika.device.MainScreen
import com.wangzan101.mika.settings.SystemStatusMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On a real device: run the compatibility self-check end to end, through the same [AndroidSelfCheck] used by the start-self-check action in settings.
 * Requires the built-in assistant to be running and Claire's accessibility service to be on; the report is written to logcat (tag MikaSelfCheck). By default it only requires the run to finish with a conclusion for every item;
 * with `-e selfcheck.strict true` it additionally requires that no item failed.
 */
@RunWith(AndroidJUnit4::class)
class SelfCheckDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val strict = InstrumentationRegistry.getArguments().getString("selfcheck.strict") == "true"

    @Test
    fun wholeSelfCheckCompletes() = runBlocking<Unit> {
        // Like the other device tests, first claim the shared assistant connection and force an accessibility rebind (starting the test force-stops the app)
        DeviceSupport.shell()
        DeviceSupport.service()
        val monitor = SystemStatusMonitor(context, PhoneServices.of(context).shellControl)
        val runner = SelfCheckRunner(AndroidSelfCheck(context) { monitor.refresh(); monitor.status.value })
        val s = withContext(Dispatchers.Default) { runner.run() }
        val report = SelfCheckReport.render(s, Diagnostics::sanitize)
        report.lines().forEach { Log.i(TAG, it) }

        assertEquals(SelfCheckState.Phase.Done, s.phase)
        assertTrue(report, s.results.all { it.status.final })
        assertTrue(report, s.elapsedMs < SelfCheckRunner.TOTAL_BUDGET_MS + 30_000)
        if (strict) assertTrue(report, s.results.none { it.status == CheckStatus.Fail })
    }

    /** Run explicitly with -e selfcheck.screenOff true on a test device without a secure lock. Only restores the screen to on if it was originally on. */
    @Test fun screenOffWithoutCredentialReachesHelper() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("selfcheck.screenOff") == "true")
        assumeTrue(!context.getSystemService(KeyguardManager::class.java).isDeviceSecure)
        DeviceSupport.shell()
        DeviceSupport.service()
        val monitor = SystemStatusMonitor(context, PhoneServices.of(context).shellControl)
        val check = AndroidSelfCheck(context) { monitor.refresh(); monitor.status.value }
        val wasOn = MainScreen(context).on
        val stages = mutableMapOf<Int, CheckStatus>()
        var interrupted = false
        try {
            if (wasOn) DeviceSupport.sh("input keyevent KEYCODE_SLEEP")
            withContext(Dispatchers.Default) {
                check.checkScreenOff({ false }) { label, result ->
                    stages[label] = result.status
                    if (label == R.string.selfcheck_screen_off_start && result.advice == Advice.MainScreenChanged) interrupted = true
                    Log.i(TAG, "${context.getString(label)}: ${result.status} ${result.advice}")
                }
            }
            assertEquals(CheckStatus.Pass, stages[R.string.selfcheck_screen_off_no_lock])
            assertTrue(R.string.selfcheck_screen_off_lock !in stages)
            assertEquals(CheckStatus.Pass, stages[R.string.selfcheck_check_helper])
            assertEquals(CheckStatus.Pass, stages[R.string.selfcheck_check_display])
            assertEquals(CheckStatus.Pass, stages[R.string.selfcheck_check_reading])
            assertEquals(CheckStatus.Pass, stages[R.string.selfcheck_screen_off_capture])
            assertTrue("创建虚拟屏不应被当作主屏亮起", !interrupted)
            assertTrue(!MainScreen(context).on)
        } finally {
            if (wasOn) DeviceSupport.sh("input keyevent KEYCODE_WAKEUP")
        }
    }

    /** Regular tasks and self-check share the same display-creation path. When the screen turns on before the task ends, focus must also return to the main display. */
    @Test fun taskDisplayRemainsReadableWithoutHoldingFocusAfterWake() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("selfcheck.screenOff") == "true")
        assumeTrue(Build.VERSION.SDK_INT >= 34)
        assumeTrue(!context.getSystemService(KeyguardManager::class.java).isDeviceSecure)
        val shell = DeviceSupport.shell()
        DeviceSupport.service()
        val main = MainScreen(context)
        assumeTrue(main.on)
        val manager = context.getSystemService(DisplayManager::class.java)
        fun hasFocusDisplay() = manager.displays.any { it.name == "mika-screen-off-focus" }
        val agent = DeviceSupport.newAgent()
        try {
            assertTrue(!hasFocusDisplay())
            DeviceSupport.sleepScreen()
            assertEquals(true, DeviceSupport.pollUntil(5000) { true.takeIf { !main.on } })
            agent.screen.openApp(DeviceSupport.SETTINGS, cold = false)
            withTimeout(5000) {
                var page = selfCheckWindowContent(agent.screen.peek(), DeviceSupport.SETTINGS)
                while (page == null || page.elements.isEmpty()) {
                    delay(100)
                    page = selfCheckWindowContent(agent.screen.peek(), DeviceSupport.SETTINGS)
                }
            }
            assertTrue(!(context.applicationContext as MikaApp).foreground.visible.value)
            assertTrue(!main.on)
            DeviceSupport.sh("input keyevent KEYCODE_WAKEUP")
            // After DisplayManager removes the display, WindowManager still needs to complete the focus switch.
            assertEquals(true, DeviceSupport.pollUntil(5000) {
                true.takeIf { main.on && !hasFocusDisplay() &&
                    DeviceSupport.mainScreenState(shell).startsWith("mTopFocusedDisplayId=0 ") }
            })
            assertTrue(agent.screen.snapshot().elements.isNotEmpty())
        } finally {
            agent.release()
            if (!main.on) DeviceSupport.sh("input keyevent KEYCODE_WAKEUP")
        }
    }

    private companion object {
        const val TAG = "MikaSelfCheck"
    }
}
