package com.wangzan101.mika.cap.phone.a11y

import android.view.Display
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.cap.phone.display.AgentDisplay
import com.wangzan101.mika.core.cap.phone.SplashAd
import com.wangzan101.mika.core.cap.phone.SplashAdSkipper
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Real device: cold-launch several apps that commonly show splash ads on Claire's screen, then run [SplashAdSkipper] after opening to check whether the ad was dismissed and whether we're still on the ad page after tapping.
 * Ads don't appear every time, so we only require that all apps that did show an ad had it dismissed. Skip apps under test that aren't installed.
 */
@RunWith(AndroidJUnit4::class)
class SplashAdDeviceTest {
    private val apps = (InstrumentationRegistry.getArguments().getString("apps") ?: "com.moji.mjweather,com.baidu.searchbox,com.cubic.autohome")
        .split(',').filter(String::isNotBlank)

    private val agent = run {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val m = android.util.DisplayMetrics().also {
            @Suppress("DEPRECATION")
            ctx.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(it)
        }
        val shell = DeviceSupport.shell()
        val d = AgentDisplay(shell, m.widthPixels, m.heightPixels, m.densityDpi, ctx.getSystemService(android.hardware.display.DisplayManager::class.java))
        DeviceSupport.Agent(d, AndroidScreen(DeviceSupport.service(), shell, DeviceSupport.ready(d)))
    }

    @After fun tearDown() = agent.release()

    @Test fun splashAdsAreSkippedRightAfterLaunch() = runBlocking {
        val installed = apps.filter { DeviceSupport.sh("pm path $it").isNotBlank() }
        assumeTrue("none of $apps installed", installed.isNotEmpty())
        val stuck = mutableListOf<String>()
        for (pkg in installed) {
            DeviceSupport.sh("am force-stop $pkg")
            val t0 = System.currentTimeMillis()
            val opened = agent.screen.openApp(pkg, cold = true)
            val t1 = System.currentTimeMillis()
            val taps = SplashAdSkipper.run(agent.screen, pkg) { println("SplashPoll $pkg $it") }.tapped
            val t2 = System.currentTimeMillis()
            // Background watch after handing over the screen, same as in the open tool; after watching, check one more second — if it is still on a page with "Skip", it was not dismissed
            val late = mutableListOf<String>()
            SplashAdSkipper.watch(this, agent.screen, pkg) { late += "$it at ${System.currentTimeMillis() - t1}" }.join()
            println("SplashWatch $pkg late=$late")
            var left: com.wangzan101.mika.core.screen.uistate.SkipNode? = null
            repeat(2) { kotlinx.coroutines.delay(500); left = left ?: agent.screen.skipScan()?.let { SplashAd.pick(it, pkg) } }
            val after = agent.screen.peek()
            println("SplashAd $pkg opened=$opened openMs=${t1 - t0} skipMs=${t2 - t1} taps=$taps " +
                "after: pkg=${after.packageName} elements=${after.elements.count { it.meaningful }} stillSkip=$left")
            if (left != null) stuck += "$pkg $left"
            DeviceSupport.sh("am force-stop $pkg")
        }
        assertTrue("still on a splash ad: $stuck", stuck.isEmpty())
    }

    /** Comparison: how long the whole open step (open, skip ad, wait for stability then read one screen for the model) takes with and without skipping, and whether the final screen is still on the ad. Run manually, no assertions. */
    @Test fun launchTimeWithAndWithoutSkip() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("abRounds") != null)
        val rounds = InstrumentationRegistry.getArguments().getString("abRounds")!!.toInt()
        for (pkg in apps.filter { DeviceSupport.sh("pm path $it").isNotBlank() }) repeat(rounds) { round ->
            for (skip in listOf(false, true)) {
                DeviceSupport.sh("am force-stop $pkg")
                kotlinx.coroutines.delay(500)
                val t0 = System.currentTimeMillis()
                agent.screen.openApp(pkg, cold = true)
                val r = if (skip) SplashAdSkipper.run(agent.screen, pkg) { println("SplashPoll $pkg $it") } else null
                val taps = r?.tapped?.size ?: 0
                agent.screen.waitStable(1_500)
                val s = agent.screen.snapshot()
                val ms = System.currentTimeMillis() - t0
                println("SplashAB $pkg round=$round skip=$skip ms=$ms taps=$taps adLeft=${agent.screen.skipScan()?.let { SplashAd.pick(it, pkg) } != null} elements=${s.elements.count { it.meaningful }}")
            }
            DeviceSupport.sh("am force-stop $pkg")
        }
    }
}
