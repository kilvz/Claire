package com.wangzan101.mika.cap.phone.a11y

import android.accessibilityservice.AccessibilityServiceInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.core.screen.uistate.ScreenJson
import com.wangzan101.mika.core.screen.uistate.ScreenSnapshot
import com.wangzan101.mika.core.screen.uistate.UiTreeJson
import com.wangzan101.mika.core.screen.uistate.UiTreeNode
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Device test: a row that can only be long-pressed (it has no text of its own; the text lives on a child node) still gets an index when read by the screen reader, and it also shows up as a row in the element table.
 * Runs the screen reader over the window tree provided by the system, without relying on the phone assistant or the App's accessibility service.
 */
@RunWith(AndroidJUnit4::class)
class LongClickableRowDeviceTest {
    @Test fun longClickableRowsStayInTheElementTable() = runBlocking<Unit> {
        val instr = InstrumentationRegistry.getInstrumentation()
        val automation = instr.uiAutomation
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        val pkg = instr.context.packageName
        val out = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("am start -W -n $pkg/${LongClickableRowActivity::class.java.name}"),
        ).use { it.readBytes().toString(Charsets.UTF_8) }
        check("Status: ok" in out) { out }
        val metrics = instr.targetContext.resources.displayMetrics
        val read = withTimeout(15_000) {
            var result: ScreenRead? = null
            while (result == null) {
                val windows = automation.windows.filter { it.root?.packageName?.toString() == pkg }
                val candidate = ScreenReader.read(windows, metrics.widthPixels, metrics.heightPixels)
                // Both text segments were read, so the page is laid out
                if (candidate.entries.count { it.element.name == "第一行" || it.element.name == "第二行" } == 2) result = candidate else delay(200)
            }
            result
        }
        val snap = ScreenSnapshot("t", pkg, read.entries.map { it.element }, metrics.widthPixels, metrics.heightPixels, windows = read.windows)

        val tableRefs = ScreenJson.elements(snap, 1000).first.map { it.jsonObject["ref"]!!.jsonPrimitive.content }.toSet()
        val treeRefs = mutableListOf<String>()
        fun walk(n: UiTreeNode) {
            n.ref?.let(treeRefs::add)
            n.children.forEach(::walk)
        }
        read.windows.forEach { w -> w.nodes.forEach(::walk) }
        // Precondition: both rows (long-press only) and both text segments got refs
        assertTrue("tree refs: $treeRefs", treeRefs.size >= 4)
        assertEquals("树里带 ref 的节点,元素表里都要有一行", emptySet<String>(), treeRefs.toSet() - tableRefs)
        assertTrue(UiTreeJson.windows(snap).toString().contains("\"longClickable\":true"))
    }
}
