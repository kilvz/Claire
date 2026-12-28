package com.wangzan101.mika.core.cap.phone.skydive

import com.wangzan101.mika.core.screen.visual.Shots
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.EvidenceLog
import com.wangzan101.mika.core.tool.FakeScreen
import com.wangzan101.mika.core.tool.ToolConfig
import com.wangzan101.mika.core.tool.ToolContext
import com.wangzan101.mika.core.tool.ToolIndex
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkydiveOperateTest {
    /** The hint given to the model when sign-in expires: the Skydive page is in the ⋯ menu at the top-right of the chat page; there is no entry in settings. */
    @Test fun signInNeededHintPointsToTheChatMenu() = runBlocking {
        val port = object : SkydivePort {
            override val http = OkHttpClient()
            override suspend fun credentials(fresh: Boolean): SkydiveCredentials = throw SkydiveSignInNeeded("token http_401")
            override suspend fun open(): SkydiveLink = throw AssertionError("must not open a session")
        }
        val capability = SkydiveCapability(port, FakeScreen())
        val ctx = ToolContext(
            ToolConfig(false, null, false, null, false, false, null, null, null, null, null),
            EvidenceLog(), ToolIndex(capability.tools()), null, Shots(),
        )
        capability.onTaskStart(ctx)
        val tool = capability.tools().single()
        val r = tool.execute(Args(tool.def, buildJsonObject { put("goal", "open settings") }), ctx)
        val next = r.content["next"]!!.jsonPrimitive.content
        // ⋯ menu at the top-right of the chat page → "Skydive real-time control" → sign in with ChatGPT
        assertTrue(next, next.contains("⋯") && next.contains("chat"))
        assertFalse(next, next.contains("Settings ›"))
    }
}
