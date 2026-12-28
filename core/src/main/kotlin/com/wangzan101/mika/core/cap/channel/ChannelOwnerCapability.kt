package com.wangzan101.mika.core.cap.channel

import com.wangzan101.mika.core.capability.Capability
import com.wangzan101.mika.core.capability.CapabilityKey
import com.wangzan101.mika.core.capability.CapabilityStatus
import com.wangzan101.mika.core.capability.PromptEnv
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.tool.AgentTool
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.Risk
import com.wangzan101.mika.core.tool.ToolContext
import com.wangzan101.mika.core.tool.ToolDef
import com.wangzan101.mika.core.tool.ToolExecution
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.core.tool.str
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Outlet that delivers task results to the owner's bound messaging channels (WeChat, Telegram, Discord, Slack);
 * Binding checks, dedup and actual sending all live on the app side; core only knows this interface.
 */
interface ChannelOwnerPort {
    /** Channel ids the owner has bound and that can receive messages now; the first is the default target when no channel is given. */
    fun channels(): List<String>

    /** When [channel] is null, send to the default channel; a channel that isn't bound is reported as unavailable, truthfully. */
    suspend fun send(text: String, channel: String? = null): ChannelOwnerResult
}

/**
 * Outcome of one push. [Uncertain] means "handed to the channel but no confirmation received"; like failure it is reported to the model truthfully, and neither may be auto-resent;
 * [message] is the plain truth for the model (failure reason, why unavailable) and goes into the result as-is.
 */
data class ChannelOwnerResult(val status: Status, val message: String? = null) {
    enum class Status { Delivered, Uncertain, Failed, Unavailable }
}

/**
 * Owner channel push capability: when the owner has bound channels and the app side has a delivery outlet, give the model channel_send_owner; whether to send is decided by the model from the user's words.
 * When the port is null, no tool and no section are emitted (the assembly layer decides whether to install it; see the anonymous Provider wrapping it in TaskTools).
 */
internal class ChannelOwnerCapability(private val port: ChannelOwnerPort?) : Capability {
    override val id: String = CHANNEL_OWNER

    override fun status(): CapabilityStatus =
        if (port != null) CapabilityStatus.Available else CapabilityStatus.Unavailable("owner push channel not bound")

    override fun tools(): List<AgentTool> = if (port == null) emptyList() else channelOwnerAgentTools

    override fun sections(env: PromptEnv): List<String> {
        if (port == null || !env.isOpen(id) || SEND_OWNER !in env.offered) return emptyList()
        val bound = port.channels()
        val where = if (bound.isEmpty()) "No channel is bound right now; a send will report unavailable. "
            else "Bound channels: ${bound.joinToString()} (default: ${bound.first()}). "
        return listOf(SECTION_HEAD + where + SECTION_TAIL)
    }

    override fun onTaskStart(ctx: ToolContext) {
        port?.let { ctx[KEY] = it }
    }

    companion object {
        const val CHANNEL_OWNER = "channel_owner"
        const val SEND_OWNER = "channel_send_owner"
        /** Max length (chars) of one push body. Per-message length limits are split by each channel itself. */
        const val TEXT_MAX = 4000
        val KEY = CapabilityKey<ChannelOwnerPort>(CHANNEL_OWNER)

        /** Behavior rules: given with the system prompt when the tool is supplied. */
        private const val SECTION_HEAD = "Owner channel push: the owner's messaging chat (WeChat, Telegram, Discord or Slack) can receive this task's result. " +
            "Use it only when the user asked to get the result or be told there, in any wording or turn. "
        private const val SECTION_TAIL =
            "Call channel_send_owner once, when the task is done, with only the final result and any honest uncertainty; " +
            "pass channel only when the user named one. " +
            "A delivered status means the channel accepted the text, not that the owner has read it. " +
            "If delivery fails or is uncertain, report exactly that and never resend on your own. " +
            "Never use a messaging app or a browser chat as a substitute for this tool."
    }
}

/** All tools of this capability; stateless, the port enters the tool context at task start via [ChannelOwnerCapability.KEY]. */
internal val channelOwnerAgentTools: List<AgentTool> = listOf(ChannelSendOwner())

private class ChannelSendOwner : AgentTool {
    override val capability = ChannelOwnerCapability.CHANNEL_OWNER
    override val verb = Verb.ChannelSendOwner
    override val risk = Risk.Write
    override val offScreen = true
    override val logged = true
    override val def = ToolDef(
        ChannelOwnerCapability.SEND_OWNER,
        Prompts.tool(ChannelOwnerCapability.SEND_OWNER),
        mapOf(
            "text" to str("Final result text to deliver to the owner's bound chat."),
            "channel" to str("Which bound channel to use; omit for the default.", listOf("wechat", "telegram", "discord", "slack")),
        ),
        listOf("text"),
    )

    /** The tool is absent when the capability isn't assembled (no outlet); double check. */
    override fun available(ctx: ToolContext) = ctx[ChannelOwnerCapability.KEY] != null

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val port = ctx[ChannelOwnerCapability.KEY]
            ?: return ToolExecution(buildJsonObject {
                put("ok", false)
                put("error", "channel_owner_unavailable")
                put("status", ChannelOwnerResult.Status.Unavailable.name.lowercase())
            })
        val text = a.str("text", min = 1, max = ChannelOwnerCapability.TEXT_MAX)!!
        val result = port.send(text, a.str("channel"))
        return ToolExecution(buildJsonObject {
            put("ok", result.status == ChannelOwnerResult.Status.Delivered)
            put("status", result.status.name.lowercase())
            result.message?.let { put("text", it) }
        })
    }
}
