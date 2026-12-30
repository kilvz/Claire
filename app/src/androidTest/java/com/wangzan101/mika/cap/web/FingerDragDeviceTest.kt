package com.wangzan101.mika.cap.web

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewAssetLoader
import com.wangzan101.mika.cap.phone.PhoneServices
import com.wangzan101.mika.cap.web.cdp.WebDevtools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.coroutines.resume

/**
 * Real-device test: a user's finger on a desktop-mode web page. Desktop-mode pages consider themselves non-touch and only listen to the mouse,
 * so finger drags must become mouse drags for the page to receive them; in directions the page can scroll, the finger still scrolls the page as before; on mobile-mode pages, the finger stays a touch.
 */
@RunWith(AndroidJUnit4::class)
class FingerDragDeviceTest {
    private val instr = InstrumentationRegistry.getInstrumentation()
    private val ctx = instr.targetContext
    private val devtools = WebDevtools(PhoneServices.of(InstrumentationRegistry.getInstrumentation().targetContext).hub::openDevtoolsSocket)
    private lateinit var host: WebHost
    private lateinit var tab: WebTab

    @Before
    fun setUp() {
        val bounds = ctx.getSystemService(WindowManager::class.java).currentWindowMetrics.bounds
        instr.runOnMainSync {
            host = WebHost(ctx, bounds.width(), bounds.height(), ctx.resources.displayMetrics.densityDpi)
            val assets = WebViewAssetLoader.AssetsPathHandler(instr.context)
            val main = WebViewAssetLoader.Builder().addPathHandler("/assets/", assets).build()
            tab = WebTab(ctx, "t1", "task-1", listOf(main), devtools = devtools)
            host.attach(tab)
        }
    }

    @After
    fun tearDown() {
        instr.runOnMainSync {
            tab.destroy()
            host.close()
        }
        devtools.setSiteMode(HOST, mobile = false)
    }

    private fun open(query: String = "") {
        runBlocking { assertTrue(tab.load("https://$HOST/assets/web-fixtures/fingerdrag.html$query")) }
        assertNotNull("no devtools session", runBlocking { devtools.awaitSession(tab, 5_000) })
    }

    private fun js(script: String): String = runBlocking(Dispatchers.Main) {
        suspendCancellableCoroutine { c -> tab.view.evaluateJavascript(script) { c.resume(it) } }
    }

    /** The knob center's pixel position in the view, and the view pixels per CSS pixel. */
    private fun knob(): Triple<Float, Float, Float> {
        val raw = js("(function(){var r=document.getElementById('knob').getBoundingClientRect();return JSON.stringify({x:r.left+r.width/2,y:r.top+r.height/2,w:visualViewport.width})})()")
        val o = Json.parseToJsonElement(Json.parseToJsonElement(raw).jsonPrimitive.content).jsonObject
        val k = runBlocking(Dispatchers.Main) { tab.view.width } / o.getValue("w").jsonPrimitive.double
        return Triple((o.getValue("x").jsonPrimitive.double * k).toFloat(), (o.getValue("y").jsonPrimitive.double * k).toFloat(), k.toFloat())
    }

    /** Like a user's finger: touch events enter through the view's entry point. */
    private fun finger(x1: Float, y1: Float, x2: Float, y2: Float) = runBlocking {
        val down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, x1, y1)
        val steps = 20
        for (i in 1..steps) {
            kotlinx.coroutines.delay(16)
            val f = i.toFloat() / steps
            touch(down, MotionEvent.ACTION_MOVE, x1 + (x2 - x1) * f, y1 + (y2 - y1) * f)
        }
        kotlinx.coroutines.delay(50)
        touch(down, MotionEvent.ACTION_UP, x2, y2)
        kotlinx.coroutines.delay(500)
    }

    private suspend fun touch(down: Long, action: Int, x: Float, y: Float) =
        touch(down, action, y, 0 to x)

    private suspend fun touch(down: Long, action: Int, y: Float, vararg fingers: Pair<Int, Float>) = withContext(Dispatchers.Main) {
        val props = fingers.map { (pointerId, _) ->
            MotionEvent.PointerProperties().apply { id = pointerId; toolType = MotionEvent.TOOL_TYPE_FINGER }
        }.toTypedArray()
        val coords = fingers.map { (_, px) ->
            MotionEvent.PointerCoords().apply { x = px; this.y = y; pressure = 1f; size = 1f }
        }.toTypedArray()
        val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, fingers.size, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        try {
            tab.view.dispatchTouchEvent(e)
        } finally {
            e.recycle()
        }
    }

    @Test
    fun fingerDragsAMouseOnlySliderOnDesktopPages() {
        open()
        assertEquals("false", js("window.touchCapable"))
        val (x, y, k) = knob()
        finger(x, y, x + 300 * k, y + 4 * k)
        val slid = js("window.slideX").toDouble()
        assertTrue("slider moved $slid css px", slid in 250.0..350.0)
        assertEquals("true", js("window.slideDone"))
    }

    @Test
    fun secondFingerCannotTakeOverAnActiveMouseDrag() {
        open()
        val (x, y, k) = knob()
        runBlocking {
            val down = SystemClock.uptimeMillis()
            touch(down, MotionEvent.ACTION_DOWN, y, 3 to x)
            kotlinx.coroutines.delay(150)
            touch(down, MotionEvent.ACTION_MOVE, y, 3 to x + 120 * k)
            // The finger pressed later is at index 0, the original dragging finger moves to index 1 and lifts first.
            val other = 5 to x + 390 * k
            touch(down, MotionEvent.ACTION_POINTER_DOWN, y, other, 3 to x + 120 * k)
            touch(down, MotionEvent.ACTION_MOVE, y, other, 3 to x + 160 * k)
            val up = MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
            touch(down, up, y, other, 3 to x + 180 * k)
            touch(down, MotionEvent.ACTION_MOVE, y, 5 to x + 420 * k)
            touch(down, MotionEvent.ACTION_UP, y, 5 to x + 420 * k)
            kotlinx.coroutines.delay(500)
        }
        val slid = js("window.slideX").toDouble()
        assertTrue("slider moved $slid css px", slid in 170.0..190.0)
        assertEquals("true", js("window.slideDone"))
        assertEquals("1", js("window.mouseDowns"))
    }

    @Test
    fun fingerStillScrollsWhereThePageScrolls() {
        open("?tall")
        val (x, y, k) = knob()
        finger(x, y + 500 * k, x, y + 100 * k)
        assertTrue("page scrolled ${js("window.scrollY")}", js("window.scrollY").toDouble() > 100)
        assertEquals("0", js("window.mouseDowns"))
        assertEquals("0", js("window.slideX"))
    }

    @Test
    fun fingerStaysTouchOnMobilePages() {
        devtools.setSiteMode(HOST, mobile = true)
        open()
        assertEquals("true", js("window.touchCapable"))
        val (x, y, k) = knob()
        finger(x, y, x + 300 * k, y + 4 * k)
        assertTrue("slider moved ${js("window.slideX")}", js("window.slideX").toDouble() in 250.0..350.0)
        assertEquals("0", js("window.mouseDowns"))
    }

    private companion object {
        const val HOST = "appassets.androidplatform.net"
    }
}
