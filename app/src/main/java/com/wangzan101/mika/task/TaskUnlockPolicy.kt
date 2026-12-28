package com.wangzan101.mika.task

import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.RunOrigin

/**
 * Decides at run start whether this task may unlock the screen by itself: scheduled tasks always can; UI tasks, tasks from desktop and web AI (MCP),
 * and tasks from chat apps all follow the single switch "Phone operation › When locked › Wake and unlock" ([unlockEnabled]). Re-read at actual unlock time.
 * Subtasks never get unlock authorization.
 *
 * Channel tasks additionally require the channel to recognize the person: [channelUnlock] returns, by channel id, that channel's peer verification verdict (only the bound owner in a private chat),
 *Returns null if the channel does not support unlocking (or is not recognized). Do not write down each channel ID one by one.。
 */
internal fun taskUnlockAuthorization(
    origin: RunOrigin,
    peer: ChannelPeer?,
    unlockEnabled: () -> Boolean = { false },
    channelUnlock: (channelId: String) -> ((ChannelPeer) -> Boolean)?,
): (() -> Boolean)? = when {
    origin == RunOrigin.Trigger -> ({ true })
    origin == RunOrigin.Channel -> peer?.takeIf { unlockEnabled() }?.let { p ->
        channelUnlock(p.channelId)?.takeIf { it(p) }?.let { canUnlock -> { unlockEnabled() && canUnlock(p) } }
    }
    (origin == RunOrigin.Ui || origin == RunOrigin.Mcp) && unlockEnabled() -> ({ unlockEnabled() })
    else -> null
}
