package com.wangzan101.mika.wechat

import com.wangzan101.mika.R
import com.wangzan101.mika.channel.ChannelKeepAliveService

/**Only WeChat long polling is kept alive; task execution is still managed by TaskService. For start and stop rules, see [ChannelKeepAliveService].*/
class WechatService : ChannelKeepAliveService() {
    override val channelId = WechatChannel.ID
    override val notificationId = NOTIFICATION_ID
    override val turnOffAction = ACTION_TURN_OFF
    override val titleRes = R.string.wechat_notif_title
    override val bodyRes = R.string.wechat_notif_body
    override val turnOffRes = R.string.wechat_turn_off

    companion object {
        const val ACTION_TURN_OFF = "com.wangzan101.mika.wechat.TURN_OFF"
        /**The foreground notifications of [com.wangzan101.mika.mcp.McpService](30_001) and [com.wangzan101.mika.settings.ChatGptSignInService](30_002) are staggered: they may be open at the same time.*/
        internal const val NOTIFICATION_ID = 30_003
    }
}
