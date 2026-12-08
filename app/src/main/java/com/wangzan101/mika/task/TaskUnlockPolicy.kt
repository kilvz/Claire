package com.wangzan101.mika.task

import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.run.RunOrigin

/**
 *When running, unlocking is provided for scheduled tasks, authorized remote channel tasks, interface tasks with the local switch turned on, or computer tasks (MCP) with "Allow remote screen brightening and unlocking" turned on.；
 *The corresponding authorization will still be re-read when actually unlocking. Subtasks can never be unlocked.。
 *
 *The channel task asks "Can this channel be unlocked?": [channelUnlock] Return to the channel according to the channel id to review the determination of peer authorization.,
 *Returns null if the channel does not support unlocking (or is not recognized). Do not write down each channel ID one by one.。
 */
internal fun taskUnlockAuthorization(
    origin: RunOrigin,
    peer: ChannelPeer?,
    localUnlockEnabled: () -> Boolean = { false },
    remoteUnlockEnabled: () -> Boolean = { false },
    channelUnlock: (channelId: String) -> ((ChannelPeer) -> Boolean)?,
): (() -> Boolean)? = when {
    origin == RunOrigin.Trigger -> ({ true })
    origin == RunOrigin.Channel -> peer?.let { p ->
        channelUnlock(p.channelId)?.takeIf { it(p) }?.let { canUnlock -> { canUnlock(p) } }
    }
    origin == RunOrigin.Ui && localUnlockEnabled() -> ({ localUnlockEnabled() })
    //The computer can originally be unlocked using mika_unlock_device by pressing the same switch; when the handed-in task is locked, it will be unlocked by itself, and will no longer stop at "waiting to be unlocked"
    origin == RunOrigin.Mcp && remoteUnlockEnabled() -> ({ remoteUnlockEnabled() })
    else -> null
}
