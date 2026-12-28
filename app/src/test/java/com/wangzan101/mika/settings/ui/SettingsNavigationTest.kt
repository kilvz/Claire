package com.wangzan101.mika.settings.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Parent of settings sub-pages: the top bar back button and the system back key share the same [parent] table.
 * Previously the two places each had their own copy, so plugins, lists and workflows skipped the parent level on back and returned straight to the settings home.
 */
class SettingsNavigationTest {
    /** Pages opened directly from elsewhere (frequent tasks in the sidebar, phone ops in repair): back returns to where it was opened from instead of first going to the settings home; deeper pages still go back one level at a time. */
    @Test
    fun aPageOpenedDirectlyReturnsToWhereItWasOpenedFrom() {
        for (page in listOf(SettingsPage.Recommendations, SettingsPage.PhoneOps)) {
            assertEquals("$page 直接打开时返回离开设置", null, page.backTo(page))
            assertEquals("$page 从设置首页进来时回首页", SettingsPage.Home, page.backTo(null))
        }
    }

    /** Pages jumped to across branches in settings (phone ops › root → advanced › root): back returns to the page the jump started from, not to the parent branch. */
    @Test
    fun aPageJumpedToReturnsToWhereTheJumpStarted() {
        val jump = SettingsJump(SettingsPage.PhoneOps, SettingsPage.Root)
        assertEquals(SettingsPage.PhoneOps, SettingsPage.Root.backTo(null, jump))
        assertEquals(SettingsPage.Advanced, SettingsPage.Root.backTo(null))
        // The missing-permission prompt on a feature page jumps to the permissions page; back returns to the feature page
        assertEquals(SettingsPage.Proactive, SettingsPage.Permissions.backTo(null, SettingsJump(SettingsPage.Proactive, SettingsPage.Permissions)))
    }

    @Test
    fun subPagesReturnToThePageTheyCameFrom() {
        assertEquals(SettingsPage.Home, SettingsPage.Home.parent())

        for (page in listOf(
            SettingsPage.Advanced, SettingsPage.PhoneOps,
            SettingsPage.MessagingChannels, SettingsPage.Capsule,
            SettingsPage.Language, SettingsPage.Recommendations,
            SettingsPage.Proactive, SettingsPage.Backup, SettingsPage.Permissions,
        )) assertEquals("$page 应返回设置首页", SettingsPage.Home, page.parent())

        for (page in listOf(
            SettingsPage.Wechat, SettingsPage.Telegram, SettingsPage.Discord, SettingsPage.Slack,
        )) assertEquals("$page 应返回消息渠道", SettingsPage.MessagingChannels, page.parent())

        assertEquals(SettingsPage.PhoneOps, SettingsPage.AppPace.parent())
        assertEquals(SettingsPage.Capsule, SettingsPage.CapsuleEntries.parent())

        for (page in listOf(
            SettingsPage.Sandbox, SettingsPage.Plugins,
            SettingsPage.Root, SettingsPage.Developer,
        )) assertEquals("$page 应返回高级", SettingsPage.Advanced, page.parent())
        // Connect to computer (remote) and MCP servers (capabilities) are both on the settings home page, so they return to the settings home page
        assertEquals(SettingsPage.PhoneOps, SettingsPage.SelfCheck.parent())
        assertEquals(SettingsPage.Home, SettingsPage.ComputerAccess.parent())
        assertEquals(SettingsPage.Home, SettingsPage.McpServers.parent())

        // Items users look for go back to their own pages: web search on the home page, folders and app access under phone ops, environment variables under plugins
        assertEquals(SettingsPage.Home, SettingsPage.WebSearch.parent())
        assertEquals(SettingsPage.PhoneOps, SettingsPage.DeviceDirectories.parent())
        assertEquals(SettingsPage.PhoneOps, SettingsPage.AppAccess.parent())
        assertEquals(SettingsPage.Plugins, SettingsPage.EnvVars.parent())
        assertEquals(SettingsPage.Developer, SettingsPage.RunStats.parent())
    }

    /** Every page can follow its parent chain back to the settings home page, with no cycles and no dead ends in between. */
    @Test
    fun everyPageReachesHomeWithoutCycles() {
        for (page in SettingsPage.entries) {
            var current = page
            val seen = mutableSetOf<SettingsPage>()
            while (current != SettingsPage.Home) {
                assertTrue("$page 的返回链有环:$seen", seen.add(current))
                current = current.parent()
            }
        }
    }
}
