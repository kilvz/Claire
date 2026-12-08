package com.wangzan101.mika.core.cap.phone

import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.Entry
import com.wangzan101.mika.core.tool.Risk
import com.wangzan101.mika.core.tool.ToolContext
import com.wangzan101.mika.core.tool.ToolDef
import com.wangzan101.mika.core.tool.ToolExecution
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.core.screen.uistate.action
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 *Take over the open App on the user's screen: move the entire task to the Agent's screen, stop on the user's page and continue working; when it cannot be moved, return and open the same App on the Agent's screen as usual。
 */
internal object TakeUserApp : PhoneTool {
    override val verb = Verb.TakeUserApp
    override val label = "Take over the apps on your screen"
    override val risk = Risk.Write
    override val entry = Entry.Opens
    override val showsScreenAfter = true
    override val logged = true
    override val def = ToolDef("phone_take_user_app", Prompts.tool("phone_take_user_app"), emptyMap(), emptyList())

    /**I don’t know the app I want to connect to in advance, so I don’t need to switch screens first.*/
    override fun aimAt(o: JsonObject): String? = null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        ctx.refusedPay = null
        val r = ctx.action(ctx.phone.screen.takeUserApp())
        if (r.content["ok"] == JsonPrimitive(true)) ctx.appOpened = true
        return r
    }
}

/**Move the App currently being used on the Agent screen to the top of the user screen and return it to the user.*/
internal object PresentToUser : PhoneTool {
    override val verb = Verb.PresentToUser
    override val label = "Put the app back on your screen"
    override val risk = Risk.Write
    override val logged = true
    override val def = ToolDef("phone_present_to_user", Prompts.tool("phone_present_to_user"), emptyMap(), emptyList())

    override fun aimAt(o: JsonObject): String? = null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = ctx.action(ctx.phone.screen.presentToUser())
}
