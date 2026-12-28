package com.wangzan101.mika.core.model

import com.wangzan101.mika.core.model.ModelJson.field
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Different models return JSON in different shapes: one tolerant reader (if it can't be read, ask again for JSON only — see RoleCallTest). */
class ModelJsonTest {
    private val verdict = """{"checks": [{"criterion": "电量", "status": "met", "quote": "86%"}], "verdict": "pass", "reason": "屏上有"}"""

    // Arrays and "strip code fences only" share the same tolerance: surrounding chatter, wrapped code blocks, and brackets inside strings all parse
    @Test fun readsArraysAndFencedTextInTheSameShapes() {
        val rows = """[{"goal": "查 [余票]", "label": "查询"}, {"goal": "比价"}]"""
        for (shape in listOf(rows, "```json\n$rows\n```", "好的,计划如下:\n$rows\n以上。", "按 [goal, label] 的格式:$rows")) {
            assertEquals(shape, kotlinx.serialization.json.Json.parseToJsonElement(rows), ModelJson.firstArray(shape))
        }
        assertNull(ModelJson.firstArray("没有计划 [未完"))
        for (shape in listOf("[1, 2, 3, 4]", " [1, 2, 3, 4] ", "```json\n[1, 2, 3, 4]\n```", "```\n[1, 2, 3, 4]\n```", "框在这里:\n```json\n[1, 2, 3, 4]\n```\n以上", "```json\n[1, 2, 3, 4]")) {
            assertEquals(shape, "[1, 2, 3, 4]", ModelJson.unfenced(shape))
        }
    }

    @Test fun readsObjectsInTheShapesModelsReplyIn() {
        val shapes = listOf(
            verdict,
            "```json\n$verdict\n```",
            "好的,核对结果如下:\n$verdict\n以上。",
            // A note with braces follows the object: you must not take everything from the first { to the last }
            "$verdict\n注:引用格式为 {原文}。",
            // A brace that is not JSON comes first
            "按 {checks, verdict} 的格式回答:$verdict",
            // Braces inside strings do not upset the balancing
            """{"checks": [{"criterion": "标题含 } 和 {", "status": "met", "quote": "a}b{"}], "verdict": "pass", "reason": "x"}""",
        )
        for (s in shapes) assertEquals(s, "pass", ModelJson.firstObject(s)?.field("verdict")?.jsonPrimitive?.content)
        assertNull(ModelJson.firstObject("没有 JSON"))
        assertNull(ModelJson.firstObject("{坏的"))
    }

    @Test fun keyVariantsAreAccepted() {
        val o = ModelJson.firstObject("""{"Final_Verdict": "x", "VERDICT": "pass"}""")!!
        assertEquals("pass", o.field("verdict")!!.jsonPrimitive.content)
        val v = ModelJson.firstObject("""{"Checks": [], "Verdict": "Pass", "Reason": "ok"}""")!!
        assertEquals("Pass", v.field("verdict")!!.jsonPrimitive.content)
        assertEquals("ok", v.field("reason")!!.jsonPrimitive.content)
    }
}
