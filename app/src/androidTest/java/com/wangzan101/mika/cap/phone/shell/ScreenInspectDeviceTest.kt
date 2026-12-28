package com.wangzan101.mika.cap.phone.shell

import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** When a real AccessibilityNodeInfo is written out through the adapter layer, password field text and description do not appear; ordinary text is preserved as usual. */
@RunWith(AndroidJUnit4::class)
class ScreenInspectDeviceTest {
    @Suppress("DEPRECATION") // obtain() has a constructor replacement since API 30, but min API 29 still uses it
    private fun node(): AccessibilityNodeInfo = AccessibilityNodeInfo.obtain()

    @Test fun passwordFieldTextNeverLeavesTheAdapter() {
        val field = node().apply {
            isPassword = true
            text = "secret-value"
            contentDescription = "secret-description"
            className = "android.widget.EditText"
        }
        val json = ScreenInspectTree.node(A11yInspectNode(field), InspectBudget())!!
        assertFalse(json.toString().contains("secret-"))
        assertEquals(JsonNull, json["text"])
        assertEquals(JsonNull, json["description"])
        assertTrue(json.getValue("password").jsonPrimitive.boolean)
        assertEquals("android.widget.EditText", json.getValue("class").jsonPrimitive.content)
    }

    @Test fun readableTextIsKept() {
        val label = node().apply { text = "Example" }
        val budget = InspectBudget()
        val json = ScreenInspectTree.node(A11yInspectNode(label), budget)!!
        assertEquals("Example", json.getValue("text").jsonPrimitive.content)
        assertEquals(1, budget.nodes)
        assertFalse(budget.truncated)
    }
}
