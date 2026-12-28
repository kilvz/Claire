package com.wangzan101.mika.ui

import com.wangzan101.mika.core.assembly.knownTools
import com.wangzan101.mika.core.tool.ToolIndex
import com.wangzan101.mika.core.tool.ToolInfo
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.i18n.ChineseTexts
import com.wangzan101.mika.i18n.ResFileTexts
import com.wangzan101.mika.i18n.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class ToolLabelsTest {
    @get:Rule val texts = ChineseTexts()

    /** Every tool that declares a label is looked up by code (verb or tool name) and the Chinese text matches the declaration word for word; English has its own copy. */
    @Test
    fun everyDeclaredLabelIsLocalized() {
        val tools = knownTools()
        val labels = ToolLabels(tools)
        val declared = tools.names.mapNotNull { n -> tools[n]?.label?.let { n to it } }
        assertTrue(declared.size > 40)
        UiText.source = ResFileTexts.english
        for ((name, label) in declared) {
            val info = tools[name]!!
            assertTrue("$name: $label", name in ToolLabels.BY_NAME || info.verb in ToolLabels.BY_VERB)
            val shown = labels.label(name)
            assertTrue("$name: $shown", shown.isNotBlank())
            assertTrue("$name: $shown", shown.none { it in '\u3400'..'\u9fff' })
        }
        assertEquals("Tap", labels.label("tap"))
        assertEquals("Open web page", labels.label("browser_navigate"))
        assertEquals("Browse device files", labels.label("list_device_files"))
        assertEquals("Copy device file", labels.label("copy_device_file"))
    }

    /** Not looked up by the Chinese source text: a renamed declared label still gets the UI text by code; only unrecognized tools show the declared label or tool name. */
    @Test
    fun toolWithoutDeclaredLabelIsLocalizedByName() {
        val labels = ToolLabels(knownTools())
        assertEquals("发送到我的渠道", labels.label("channel_send_owner"))
        assertEquals("unknown_tool_name", labels.label("unknown_tool_name"))
        val renamed = object : ToolInfo {
            override val name = "phone_tap"
            override val verb = Verb.Tap
            override val capability: String? = null
            override val batchable = true
            override val routable = true
            override val label = "改过字的点击"
        }
        val plugin = object : ToolInfo {
            override val name = "plugin_x"
            override val verb = Verb.PluginScript
            override val capability = "plugin"
            override val batchable = false
            override val routable = false
            override val label = "插件自己的说法"
        }
        val custom = ToolLabels(ToolIndex(listOf(renamed, plugin)))
        assertEquals("插件自己的说法", custom.label("plugin_x"))
        UiText.source = ResFileTexts.english
        assertEquals("Send to my chat", labels.label("channel_send_owner"))
        assertEquals("Tap", custom.label("phone_tap"))
        assertEquals("Wait for page change", labels.label("web_wait_for"))
    }

    /** Built-in tools without a declared label also get UI text by code, so step lists and run timelines never show the tool name; plugin tools carry their own label and are not covered here. */
    @Test
    fun builtInToolsWithoutDeclaredLabelAreLocalized() {
        val tools = knownTools()
        val labels = ToolLabels(knownTools())
        val names = listOf(
            "phone_open_link", "spawn_agent", "schedule_task", "profile_edit", "do_each", "history_read", "notices_read",
            "view_user_screen", "view_past_screens", "phone_describe", "web_describe", "phone_find_visually", "web_find_visually",
            "web_script", "web_interact", "task_memory_search", "task_memory_timeline", "task_memory_step",
            "update_device_directory_description",
        )
        for (name in names) {
            assertTrue(name, name in tools.names)
            assertNotEquals(name, name, labels.label(name))
        }
        for (name in tools.names) {
            assertTrue(name, name in ToolLabels.BY_NAME || tools[name]!!.verb in ToolLabels.BY_VERB)
        }
    }

    /** Building ToolLabels does not build the tool declarations (startup and opening a conversation only hold them in reserve); they are built on the first label lookup and only once. */
    @Test
    fun toolDeclarationsAreBuiltOnFirstLabelOnly() {
        var built = 0
        val labels = ToolLabels({ built++; knownTools() })
        assertEquals(0, built)
        labels.label("phone_tap")
        labels.label("web_wait_for")
        assertEquals(1, built)
    }
}
