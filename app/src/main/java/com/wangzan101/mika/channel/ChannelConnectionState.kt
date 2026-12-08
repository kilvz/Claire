package com.wangzan101.mika.channel

/**
 *The connection status of the robot channel (Discord, and later Slack), click it on the settings page to display。
 *WeChat and Telegram each have the same five status types, which are still used.。
 */
sealed interface ChannelConnectionState {
    data object Off : ChannelConnectionState
    /** Not bound, or the certificate has been revoked/invalidated: You must rebind to receive messages again.*/
    data object NeedsBinding : ChannelConnectionState
    data object Connecting : ChannelConnectionState
    data object Connected : ChannelConnectionState
    data class Failed(val message: String) : ChannelConnectionState
}
