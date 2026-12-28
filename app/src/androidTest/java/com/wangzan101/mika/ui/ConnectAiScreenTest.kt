package com.wangzan101.mika.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.core.remote.OAuthClientInfo
import com.wangzan101.mika.core.remote.RelayState
import com.wangzan101.mika.core.remote.RemoteTransport
import com.wangzan101.mika.core.remote.TokenClientInfo
import com.wangzan101.mika.core.remote.TokenClients
import com.wangzan101.mika.core.remote.TokenKind
import com.wangzan101.mika.chat.ConversationSummary
import com.wangzan101.mika.core.remote.TailscaleNode
import com.wangzan101.mika.mcp.McpServerState
import com.wangzan101.mika.mcp.ui.ConnectActions
import com.wangzan101.mika.mcp.ui.ConnectAiPage
import com.wangzan101.mika.mcp.ui.ConnectAiUi
import com.wangzan101.mika.mcp.ui.ConnectPage
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Pages of "Let AI use Claire": one layer per page; the home page has a remote connection row at the top, followed by new, conversations, and connected AI; buttons only invoke callbacks and never touch the real connection logic. */
@RunWith(AndroidJUnit4::class)
class ConnectAiScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    private val off = ConnectAiUi(McpServerState.Off, usb = false, wifi = false, port = 8765, prompt = "PROMPT")
    private val ready = off.copy(tailscaleOn = true, tailscale = TailscaleNode.State.Ready("https://m.ts.net", "me@github"),
        publicBase = "https://m.ts.net", token = "example-ui-test-value", code = "482913",
        clients = listOf(OAuthClientInfo("c1", "Claude", "claude.ai", 1_700_000_000_000, null),
            OAuthClientInfo("c2", "Today", "api.today.ai", 1_700_000_000_000, null)), conversations = 8,
        tokenClients = listOf(
            TokenClientInfo("t1", "claude-code", RemoteTransport.Relay, 1_700_000_000_000, 1_800_000_000_000, TokenKind.Own, TokenClients.FROM_MESSAGE),
            TokenClientInfo("usb:mika-cli", "mika-cli", RemoteTransport.Usb, 1_700_000_000_000, 1_700_000_000_001, TokenKind.Usb)),
        conversationList = listOf(ConversationSummary("x1", "看懂车帝", 1_800_000_000_000, via = "claude-code"),
            ConversationSummary("x2", "小红书", 1_800_000_000_000, via = "Today")))
    private val ui = mutableStateOf(off)
    private val page = mutableStateOf(ConnectPage.Home)
    private val went = mutableListOf<ConnectPage>()
    private val copied = mutableListOf<String>()
    private val opened = mutableListOf<String>()
    private val usb = mutableListOf<Boolean>()
    private val wifi = mutableListOf<Boolean>()
    private val removed = mutableListOf<String>()
    private var started = 0
    private var home = 0
    private var fixPort = 0
    private var config = 0
    private var newCode = 0
    private val issued = mutableListOf<String>()
    private val openedAis = mutableListOf<String>()
    private var docs = 0
    private var loggedOut = 0

    private fun show(initial: ConnectAiUi, at: ConnectPage = ConnectPage.Home) {
        ui.value = initial; page.value = at
        val actions = ConnectActions(go = { went += it }, home = { home++ }, copy = { copied += it }, openUrl = { opened += it },
            startTailscale = { started++ }, logoutTailscale = { loggedOut++ }, usb = { usb += it }, wifi = { wifi += it },
            fixPort = { fixPort++ }, copyConfig = { config++ }, issue = { issued += it }, newCode = { newCode++ },
            openAi = { openedAis += it }, removeAi = { removed += it }, openDocs = { docs++ })
        compose.setContent { MikaTheme { ConnectAiPage(page.value, ui.value, actions, onBack = {}) } }
    }

    private fun tag(t: String) = compose.onNodeWithTag(t).performScrollTo()

    @Test fun firstVisitHasOnlySignIn() {
        show(off)
        compose.onNodeWithText("让 AI 用 Claire").assertIsDisplayed()
        compose.onNodeWithText("接上你在用的 AI").assertIsDisplayed()
        tag("ts-start").performClick()
        assertEquals(1, started)
        // Other paths, tokens, and switches are not on the home page
        compose.onNodeWithTag("mcp-usb").assertDoesNotExist()
        compose.onNodeWithText("访问令牌").assertDoesNotExist()
        // Not set up yet and no AI: only the guide card and other connection methods
        compose.onNodeWithTag("connect-add").assertDoesNotExist()
        compose.onNodeWithTag("connect-ais").assertDoesNotExist()
        tag("connect-other").performClick()
        assertEquals(listOf(ConnectPage.Other), went)
    }

    @Test fun readyHomeListsEveryAiWithHowItConnected() {
        show(ready)
        // Remote ready takes only one top row, with no address
        compose.onNodeWithText("远程连接").assertIsDisplayed()
        compose.onNodeWithText("已就绪").assertIsDisplayed()
        compose.onNodeWithText("https://m.ts.net/mcp").assertDoesNotExist()
        tag("connect-remote").performClick()
        tag("connect-add").performClick()
        compose.onNodeWithText("8 段").assertIsDisplayed()
        tag("external-conversations-open").performClick()
        assertEquals(listOf(ConnectPage.Remote, ConnectPage.Add, ConnectPage.Conversations), went)
        // Auth-code and token connections share one list, most recently used first, with the connection method after the name
        tag("connect-ai-0"); compose.onNodeWithText("Claude Code").assertIsDisplayed()
        compose.onAllNodes(hasText("远程")).assertCountEquals(3)
        tag("connect-ai-3"); compose.onNodeWithText("命令行").assertIsDisplayed()
        compose.onNodeWithText("USB").assertIsDisplayed()
        tag("connect-ai-0").performClick()
        assertEquals(listOf("token:t1"), openedAis)
        compose.onNodeWithText("访问令牌").assertDoesNotExist()
        compose.onNodeWithText("全部撤销").assertDoesNotExist()
    }

    @Test fun oneAiPageShowsItsConversationsAndRemovesIt() {
        show(ready.copy(selected = "token:t1"), ConnectPage.Ai)
        compose.onNodeWithText("经远程").assertIsDisplayed()
        compose.onNodeWithText("连接说明").assertIsDisplayed()
        // Only the segment it handed over
        compose.onNodeWithText("看懂车帝").assertIsDisplayed()
        compose.onNodeWithText("小红书").assertDoesNotExist()
        tag("connect-ai-remove").performClick()
        assertEquals(listOf("token:t1"), removed)
        // Those added via auth code can also be removed individually; those added via data cable cannot be removed
        compose.runOnIdle { ui.value = ready.copy(selected = "oauth:c2") }
        compose.onNodeWithText("小红书").assertIsDisplayed()
        tag("connect-ai-remove").performClick()
        compose.runOnIdle { ui.value = ready.copy(selected = "token:usb:mika-cli") }
        compose.onNodeWithTag("connect-ai-remove").assertDoesNotExist()
        compose.onNodeWithText("经数据线连着的，拔线就断。").performScrollTo().assertIsDisplayed()
        assertEquals(listOf("token:t1", "oauth:c2"), removed)
    }

    @Test fun signInStepsOpenTheirPagesInTheBrowser() {
        show(off.copy(tailscaleOn = true, tailscale = TailscaleNode.State.Starting))
        compose.onNodeWithText("正在连接 Tailscale…").assertIsDisplayed()
        compose.runOnIdle { ui.value = ui.value.copy(tailscale = TailscaleNode.State.Login("https://login.tailscale.com/a/x")) }
        tag("ts-login").performClick()
        compose.runOnIdle { ui.value = ui.value.copy(tailscale = TailscaleNode.State.Funnel("https://login.tailscale.com/f/x", "me@github")) }
        compose.onNodeWithText("已登录 me@github", substring = true).assertIsDisplayed()
        tag("ts-funnel").performClick()
        assertEquals(listOf("https://login.tailscale.com/a/x", "https://login.tailscale.com/f/x"), opened)
        compose.runOnIdle { ui.value = ui.value.copy(tailscale = TailscaleNode.State.Failed("x")) }
        compose.onNodeWithText("连接出错，正在重试").assertIsDisplayed()
    }

    @Test fun onlyNearbyLeadsBackToRemote() {
        show(off.copy(usb = true, server = McpServerState.Listening(8765)))
        compose.onNodeWithText("只在身边能连").assertIsDisplayed()
        tag("connect-open-remote").performClick()
        assertEquals(1, started)
        compose.runOnIdle { ui.value = ui.value.copy(server = McpServerState.Failed("port busy")) }
        compose.onNodeWithText("port busy", substring = true).assertIsDisplayed()
        compose.onNodeWithText("换个端口").performClick()
        assertEquals(1, fixPort)
    }

    @Test fun gatewayModeLeadsToTheGatewayPage() {
        show(off.copy(tailscaleMode = false))
        tag("connect-setup-gateway").performClick()
        compose.runOnIdle { ui.value = ui.value.copy(relayPaired = true, relayEnabled = true, relayState = RelayState.Unauthorized) }
        compose.onNodeWithText("配对已失效或被撤销，请重新配对网关").assertIsDisplayed()
        compose.runOnIdle { ui.value = ui.value.copy(relayState = RelayState.Online, publicBase = "https://relay.example") }
        compose.onNodeWithText("已就绪").assertIsDisplayed()
        tag("connect-remote").performClick()
        assertEquals(listOf(ConnectPage.Gateway, ConnectPage.Gateway), went)
    }

    /** One paragraph lists the AIs you can connect to; below, choose one of three ways: fill in address and token, fill in only URL plus auth code, or send a message, with "or" between them. */
    @Test fun addShowsAllThreeWaysOnOnePage() {
        show(ready, ConnectPage.Add)
        compose.onNodeWithText("豆包工作", substring = true).assertIsDisplayed()
        compose.onNodeWithText("填地址和令牌").assertIsDisplayed()
        compose.onNodeWithText("只填网址，授权页输授权码").assertExists()
        compose.onNodeWithText("发一段话，让它自己连").assertExists()
        compose.onAllNodesWithText("或").assertCountEquals(2)
        // The most-used "fill in address and token" comes first
        assertTrue(compose.onNodeWithTag("connect-way-config").fetchSemanticsNode().boundsInRoot.top <
            compose.onNodeWithTag("connect-way-url").fetchSemanticsNode().boundsInRoot.top)
        assertTrue(compose.onNodeWithTag("connect-way-url").fetchSemanticsNode().boundsInRoot.top <
            compose.onNodeWithTag("connect-way-text").fetchSemanticsNode().boundsInRoot.top)
        tag("connect-server-url-action").performClick()
        tag("connect-header-name-action").performClick()
        tag("connect-header-value-action").performClick()
        tag("connect-copy-config-action").performClick()
        tag("connect-web-address-action").performClick()
        compose.onNodeWithText("482 913").performScrollTo().assertIsDisplayed()
        tag("relay-web-code-action").performClick()
        tag("computer-copy-ai-action").performClick()
        assertEquals(listOf("https://m.ts.net/mcp", "Authorization", "Bearer example-ui-test-value",
            "https://m.ts.net/mcp", "PROMPT"), copied)
        assertEquals(1, newCode); assertEquals(1, config)
        // Only copies that include the token record it, one per AI
        assertEquals(listOf(TokenClients.FROM_HEADER, TokenClients.FROM_MESSAGE), issued)
        // Remote is off: the URL and config sections only prompt the user to enable remote first
        compose.runOnIdle { ui.value = off.copy(token = "t") }
        compose.onAllNodesWithTag("connect-web-address").assertCountEquals(0)
        compose.onAllNodes(hasText("去打开") and hasClickAction()).assertCountEquals(2)
        compose.onAllNodes(hasText("去打开") and hasClickAction()).onLast().performScrollTo().performClick()
        assertEquals(1, home)
    }

    @Test fun otherWaysHoldTheSwitchesGatewayAndCommandLine() {
        show(off.copy(wifi = true, server = McpServerState.Listening(8765), addresses = listOf("192.168.1.23")), ConnectPage.Other)
        tag("mcp-usb").performClick(); tag("mcp-enabled").performClick()
        assertEquals(listOf(true), usb); assertEquals(listOf(false), wifi)
        compose.onNodeWithText("http://192.168.1.23:8765").performScrollTo().assertIsDisplayed()
        tag("computer-address-action").performClick()
        assertEquals(listOf("http://192.168.1.23:8765"), copied)
        tag("connect-gateway").performClick(); tag("connect-cli").performClick()
        assertEquals(listOf(ConnectPage.Gateway, ConnectPage.Cli), went)
    }

    @Test fun commandLinePageGivesTheTokenAndDocs() {
        show(ready, ConnectPage.Cli)
        tag("connect-cli-token").performClick()
        tag("computer-manual").performClick()
        assertEquals(listOf("example-ui-test-value"), copied)
        assertEquals(listOf(TokenClients.FROM_CLI), issued)
        assertEquals(1, docs)
    }

    @Test fun remotePageShowsTheAddressAndSignsOutAfterConfirming() {
        show(ready, ConnectPage.Remote)
        compose.onNodeWithText("https://m.ts.net/mcp").assertIsDisplayed()
        tag("ts-logout").performClick()
        compose.onAllNodes(hasText("退出 Tailscale") and hasClickAction()).onLast().performClick()
        assertEquals(1, loggedOut)
        assertTrue(copied.isEmpty())
    }
}
