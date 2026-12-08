package com.wangzan101.mika.settings.ui

/** 设置里能进入的子页面;[Home] 是设置首页,[Advanced] 集中放置连接、维护和工程能力。 */
internal enum class SettingsPage { Home, Advanced, AppAccess, SmsLogin, PhoneOps, Calls, MessagingChannels, Wechat, Telegram, Discord, Slack, DuringWork, AppPace, Capsule, CapsuleEntries, Language, Notifications, Recommendations, Checklists, Workflows, Sandbox, Plugins, EnvVars, Recovery, SelfCheck, ComputerAccess, McpServers, Root, Developer, DeviceDirectories, RunStats, Proactive, Backup, Pause }

/**
 * The parent of each subpage. The top bar's back button and the system back key both follow this table, so do not repeat it per subpage:
 * two separate copies drift and send Back straight to the settings home. [Home] has no parent and returns to itself.
 */
internal fun SettingsPage.parent(): SettingsPage = when (this) {
    SettingsPage.Home -> SettingsPage.Home
    SettingsPage.Advanced, SettingsPage.AppAccess, SettingsPage.SmsLogin, SettingsPage.PhoneOps,
    SettingsPage.Calls, SettingsPage.MessagingChannels, SettingsPage.DuringWork, SettingsPage.Capsule,
    SettingsPage.Language, SettingsPage.Notifications, SettingsPage.Recommendations,
    SettingsPage.Proactive, SettingsPage.Backup, SettingsPage.Pause -> SettingsPage.Home
    SettingsPage.Wechat, SettingsPage.Telegram, SettingsPage.Discord, SettingsPage.Slack -> SettingsPage.MessagingChannels
    SettingsPage.AppPace -> SettingsPage.DuringWork
    SettingsPage.CapsuleEntries -> SettingsPage.Capsule
    SettingsPage.Checklists, SettingsPage.Workflows -> SettingsPage.Recommendations
    SettingsPage.Sandbox, SettingsPage.Plugins, SettingsPage.EnvVars, SettingsPage.Recovery,
    SettingsPage.ComputerAccess, SettingsPage.McpServers, SettingsPage.Root, SettingsPage.Developer -> SettingsPage.Advanced
    SettingsPage.SelfCheck -> SettingsPage.Recovery
    SettingsPage.DeviceDirectories, SettingsPage.RunStats -> SettingsPage.Developer
}

/** Depth in the settings hierarchy for directional NavSlide transitions. */
internal fun SettingsPage.depth(): Int = when (this) {
    SettingsPage.Home -> 0
    else -> 1 + parent().depth()
}
