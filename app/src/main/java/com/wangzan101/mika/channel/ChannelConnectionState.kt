package com.wangzan101.mika.channel

/** Connection state of remote channels (WeChat, Telegram, Discord, Slack), maintained by [ChannelLinkRuntime] and displayed on the settings page. */
sealed interface ChannelConnectionState {
    data object Off : ChannelConnectionState
    /** Not bound, or the certificate has been revoked/invalidated: You must rebind to receive messages again.*/
    data object NeedsBinding : ChannelConnectionState
    data object Connecting : ChannelConnectionState
    data object Connected : ChannelConnectionState
    data class Failed(val message: String) : ChannelConnectionState
}
