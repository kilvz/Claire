package com.wangzan101.mika.settings.ui

import com.wangzan101.mika.core.device.shell.HelperRestart
import com.wangzan101.mika.ChineseUi
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performTextInput
import com.wangzan101.mika.core.search.WebSearchProvider
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.capsule.CapsuleMode
import com.wangzan101.mika.core.agent.SpeedFlags
import com.wangzan101.mika.core.cap.sandbox.SandboxStatus
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.core.device.shell.ShizukuPlatformState
import com.wangzan101.mika.settings.AccessibilityState
import com.wangzan101.mika.settings.Problem
import com.wangzan101.mika.settings.SystemStatus
import com.wangzan101.mika.settings.WebSearchConfig
import com.wangzan101.mika.task.ParallelCapability
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import androidx.compose.ui.Modifier
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import org.junit.runner.RunWith
import com.wangzan101.mika.core.cap.phone.OperatingPace
import com.wangzan101.mika.capsule.ui.CapsuleScreen
import com.wangzan101.mika.ui.awaitOne
import com.wangzan101.mika.ui.clickInDialog

@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val ready = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)

    private fun home(
        status: SystemStatus = ready,
        mainModel: String? = "DeepSeek",
        onProblem: (Problem) -> Unit = {},
        opened: MutableList<String> = mutableListOf(),
    ) {
        compose.setContent {
            SettingsContent(
                status = status, androidRelease = "14", mainModel = mainModel, onBack = {}, onProblem = onProblem,
                onOpenModels = { opened += "models" }, onOpenPhoneOps = { opened += "phone" },
                onOpenMessagingChannels = { opened += "messaging" }, onOpenProactive = { opened += "proactive" },
                capsuleMode = CapsuleMode.DuringTasks, onOpenCapsule = { opened += "capsule" },
                onOpenLanguage = { opened += "language" },
                computerAccess = false, onOpenComputerAccess = { opened += "computer" },
                mcpServersCount = 0, onOpenMcpServers = { opened += "mcp" },
                memorySummary = com.wangzan101.mika.memory.ui.MemorySummary(memories = 12, skills = 3),
                onOpenMemory = { opened += "memory" }, onOpenSkills = { opened += "skills" },
                onOpenAdvanced = { opened += "advanced" },
                versionName = "0.1.0", onOpenAbout = { opened += "about" },
            )
        }
    }

    /** The page is a single scrolling column: scroll this row into the viewport before asserting or clicking. */
    private fun scrollTo(text: String) {
        compose.awaitOne(text).performScrollTo()
        compose.waitForIdle()
    }

    /** Home rows: the group name and row name may be the same text ("Model"), and the row is always below the group name, so take the last one. */
    private fun homeRow(text: String) = compose.onAllNodesWithText(text).onLast().performScrollTo()

    @Test
    fun homeShowsGroupsStatusAndValues() {
        home()
        // When everything is fine, no status card is shown at the top
        compose.onNodeWithTag("settings-status").assertDoesNotExist()
        // The home page doesn't show group names ("Model" is only the row itself), and has no auto-archive or save-action-screenshot entries
        compose.onAllNodesWithText("模型").assertCountEquals(1)
        for (gone in listOf("能力", "远程", "偏好", "系统", "数据与隐私", "自动归档对话", "保存操作截图")) compose.onAllNodesWithText(gone).assertCountEquals(0)
        // The home page only shows common status such as model, phone actions, permissions and version; whether notifications are on lives on the permissions page
        for (v in listOf("DeepSeek", "可用", "0.1.0")) {
            scrollTo(v)
            compose.onNodeWithText(v).assertIsDisplayed()
        }
    }

    @Test
    fun homeOmitsStaticEntrySubtitles() {
        compose.setContent {
            SettingsContent(
                status = ready, androidRelease = "14", mainModel = "DeepSeek", onBack = {}, onProblem = {}, onOpenModels = {},
                onOpenMessagingChannels = {}, onOpenProactive = {},
                capsuleMode = CapsuleMode.Always, onOpenCapsule = {},
                onOpenBackup = {}, onOpenPersonas = {}, onOpenAdvanced = {},
                versionName = "0.1.0", onOpenAbout = {},
            )
        }
        val staticCopy = listOf(
            "模型已配置 · 手机操作可用",
            "模型、服务商与 Token 用量",
            "实时语音 · 运营商电话",
            "在微信里给 Claire 安排任务",
            "读取所选 App 的通知",
            "自主模式、操作节奏、步数上限与声音",
            "用别的 App 时，在屏幕上看任务进展",
            "选择 Claire 和你说话的方式",
            "什么时候弹出、去系统里改",
            "把个人助手设为 Claire 首屏",
            "记忆、技能、操作路线与网站登录",
            "把全部数据导出成一个 ZIP 文件，或从 ZIP 恢复",
            "管理常用任务的名称和内容",
            "按应用设置禁用和屏幕分享许可",
            "默认关闭 · 本机可信配置",
            "扩展、网络、运行环境与维护",
        )
        for (text in staticCopy) compose.onAllNodesWithText(text).assertCountEquals(0)
        for (value in listOf("DeepSeek", "可用", "0.1.0")) {
            scrollTo(value)
            compose.onNodeWithText(value).assertIsDisplayed()
        }
    }

    @Test
    fun homeRowsOpenTheirPages() {
        val opened = mutableListOf<String>()
        home(opened = opened)
        // Home: capabilities, remote, preferences, system; scheduled tasks and files, which open to do things, live in the sidebar
        // Skills at the end of "Capabilities" (after MCP servers), memory under persona in "Preferences"; connect computer in "Remote" after messaging channels; notifications are on the permissions page, not a row on home
        for (t in listOf("模型", "手机操作", "读取通知", "MCP 服务器", "技能", "消息渠道", "连接电脑", "悬浮胶囊", "语言与外观", "记忆", "高级", "关于 Claire")) {
            homeRow(t).performClick()
        }
        assertEquals(listOf("models", "phone", "proactive", "mcp", "skills", "messaging", "computer", "capsule", "language", "memory", "advanced", "about"), opened)
        compose.onAllNodesWithTag("settings-notifications").assertCountEquals(0)
        // Skills shows how many, memory shows how many entries
        compose.onNodeWithText("3 个").assertExists()
        compose.onNodeWithText("12 条").assertExists()
        // App access is inside the phone control page, no longer a separate row on home
        for (t in listOf("定时任务", "文件", "小应用", "记忆与技能", "常用任务", "应用访问", "任务运行")) compose.onAllNodesWithText(t).assertCountEquals(0)
    }

    /** Advanced keeps only two groups: extensions (plugins, runtime) and other (network proxy, developer options); each row opens its original subpage; compatibility self-check and script-created scheduled tasks are not here. */
    @Test
    fun advancedRowsOpenTheirPages() {
        val opened = mutableListOf<String>()
        compose.setContent {
            AdvancedSettingsContent(
                onBack = {}, proxy = "", onOpenProxy = { opened += "proxy" },
                sandbox = SandboxStatus.Ready(network = false), onOpenSandbox = { opened += "sandbox" },
                pluginsCount = 0, onOpenPlugins = { opened += "plugins" },
                showDeveloper = true, onOpenDeveloper = { opened += "dev" },
            )
        }
        for (t in listOf("恢复与修复", "环境变量", "网页搜索", "手机目录", "兼容性自检", "允许脚本创建定时任务")) compose.onAllNodesWithText(t).assertCountEquals(0)
        for (t in listOf("插件", "运行环境", "网络代理", "开发者选项")) {
            scrollTo(t)
            compose.onNodeWithText(t).performClick()
        }
        assertEquals(listOf("plugins", "sandbox", "proxy", "dev"), opened)
    }

    /** In release builds, Advanced & Other has no developer options. */
    @Test
    fun developerRowHiddenInRelease() {
        compose.setContent { AdvancedSettingsContent(onBack = {}, showDeveloper = false) }
        compose.onAllNodesWithText("开发者选项").assertCountEquals(0)
    }

    /** When there is a problem, the status card turns into a prompt and the button hands the problem to onProblem. */
    @Test
    fun statusCardTurnsIntoFixPrompt() {
        val clicked = mutableListOf<Problem>()
        home(
            SystemStatus(34, BuiltinShellStatus.WirelessDebuggingOff, AccessibilityState.On, notificationsAllowed = true),
            onProblem = { clicked += it },
        )
        compose.onNodeWithText("无线调试关着").assertIsDisplayed()
        compose.onAllNodesWithText("一切就绪").assertCountEquals(0)
        compose.onNodeWithText("需要处理").assertIsDisplayed()
        compose.awaitOne("去打开").performClick()
        assertEquals(listOf<Problem>(Problem.PhoneHelper(BuiltinShellStatus.WirelessDebuggingOff)), clicked)
    }

    @Test
    fun noModelAndOldSystem() {
        home(SystemStatus(30, BuiltinShellStatus.Running, AccessibilityState.EnabledNotRunning, notificationsAllowed = false), mainModel = null)
        compose.onNodeWithText("手机操作不可用").assertIsDisplayed()
        compose.onNodeWithText("未设置").assertIsDisplayed()
        compose.onNodeWithText("不支持").assertIsDisplayed()
    }

    /** "Autonomous mode" lives under Phone operation > "While working"; tapping the switch or the whole row toggles it (the default-on state is handled by ApprovalStore; here we only check the row and switch). */
    @Test
    fun autonomousSwitchToggles() {
        val toggled = mutableListOf<Boolean>()
        var on by mutableStateOf(true)
        compose.setContent {
            PhoneOpsScreen(ready, "14", onProblem = {}, onBack = {}, autonomous = on, onAutonomous = { toggled += it; on = it })
        }
        val title = "自主模式"
        compose.onNodeWithText(title).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("work-autonomous").assertIsOn().performClick()
        compose.onNodeWithTag("work-autonomous").assertIsOff()
        compose.onNodeWithText(title).performClick()
        compose.onNodeWithTag("work-autonomous").assertIsOn()
        assertEquals(listOf(false, true), toggled)
    }

    /** Phone operation › Operating pace while working: a single row with the global level on the right; tapping it opens the operating pace page. */
    @Test
    fun operatingPaceIsOneRowOpeningItsPage() {
        var opened = 0
        compose.setContent {
            PhoneOpsScreen(ready, "14", onProblem = {}, onBack = {}, operatingPace = OperatingPace.HUMAN, onOpenPace = { opened++ })
        }
        compose.onNodeWithText("做事时").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("work-pace").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("像人").assertIsDisplayed()
        compose.onNodeWithTag("work-pace").performClick()
        assertEquals(1, opened)
    }

    /** The "Floating capsule" row on the home page shows the current choice. */
    @Test
    fun capsuleRowShowsCurrentChoice() {
        compose.setContent {
            SettingsContent(status = ready, androidRelease = "14", mainModel = "m", onBack = {}, onProblem = {}, onOpenModels = {}, capsuleMode = CapsuleMode.Always)
        }
        compose.awaitOne("一直显示").assertIsDisplayed()
    }

    /** The floating capsule subpage offers three choices; selecting one reports the new value; after closing, the style settings collapse. */
    @Test
    fun capsulePageOffersThreeChoices() {
        var mode by mutableStateOf(CapsuleMode.DuringTasks)
        val picked = mutableListOf<CapsuleMode>()
        compose.setContent { CapsuleScreen(mode, onMode = { picked += it; mode = it }, onBack = {}) }
        compose.awaitOne("有任务时显示").assertIsDisplayed()
        compose.onNodeWithText("关闭").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("贴边自动隐藏").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("全屏时隐藏胶囊").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("允许添加到快捷设置").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("几秒没碰后的显示程度", substring = true).assertDoesNotExist()
        compose.onNodeWithText("前台应用铺满屏幕", substring = true).assertDoesNotExist()
        // The footnote sits below the three options; on short screens or with large fonts you have to scroll to see it
        compose.onNodeWithText("胶囊不见了", substring = true).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("一直显示").performScrollTo().performClick()
        compose.onNodeWithText("关闭").performScrollTo().performClick()
        assertEquals(listOf(CapsuleMode.Always, CapsuleMode.Off), picked)
        // When off, style and behavior settings are collapsed, leaving only "you can still summon Claire without the capsule"
        compose.onNodeWithText("贴边自动隐藏").assertDoesNotExist()
        compose.onNodeWithTag("capsule-idle-opacity").assertDoesNotExist()
        compose.onNodeWithText("不用胶囊也能叫出 Claire").performScrollTo().assertIsDisplayed()
    }

    /** Developer options: the experimental group only has direct-open page (plus image locating when an image model is present); the graduated speed-up and load-template options are gone. */
    @Test
    fun developerOptionsKeepsOnlyUnsettledSwitches() {
        val changed = mutableListOf<SpeedFlags>()
        var flags by mutableStateOf(SpeedFlags.OFF)
        compose.setContent {
            DeveloperOptionsScreen(
                flags, onSpeed = { flags = it; changed += it }, onBack = {},
                grounding = GroundingSetting("qwen-vl", verified = false), onMiniAppSelfTest = { emptyList() },
            )
        }
        compose.onNodeWithText("实验").assertIsDisplayed()
        compose.onNodeWithText("看图定位已验证").assertIsDisplayed()
        for (gone in listOf("速度", "先读元素，必要时看图", "操作后带回屏幕变化", "有把握时连做几步", "简单步骤交给轻量模型",
            "照着上次的做法做", "新屏幕元素表格", "装入样板小应用")) compose.onAllNodesWithText(gone).assertCountEquals(0)
        compose.onNodeWithText("直接打开要去的页面").performClick()
        assertEquals(listOf(SpeedFlags(deepLinks = true)), changed)
        scrollTo("小应用库自检")
        compose.onNodeWithText("小应用库自检").assertIsDisplayed()
    }

    /** "Vision grounding verified" moved to developer options: shown only when a vision model is available, toggles on tap. */
    @Test
    fun groundingSwitchShowsOnlyWithVisionModel() {
        val toggled = mutableListOf<Boolean>()
        var grounding by mutableStateOf<GroundingSetting?>(null)
        compose.setContent {
            DeveloperOptionsScreen(SpeedFlags.OFF, onSpeed = {}, onBack = {}, grounding = grounding, onGrounding = { toggled += it })
        }
        compose.onNodeWithText(GroundingCopy.TITLE).assertDoesNotExist()
        grounding = GroundingSetting("qwen-vl-max", verified = false)
        scrollTo(GroundingCopy.TITLE)
        compose.onNodeWithText(GroundingCopy.TITLE).performClick()
        assertEquals(listOf(true), toggled)
    }

    private class Calls { var reset = 0; val network = mutableListOf<Boolean>() }

    private fun advanced(status: SandboxStatus, network: Boolean = false, isolationIssue: Boolean = false): Calls {
        val c = Calls()
        compose.setContent {
            Column {
                AdvancedSection(
                    status = status, networkAllowed = network, isolationIssue = isolationIssue,
                    onNetworkChange = { c.network += it }, onReset = { c.reset++ },
                )
            }
        }
        return c
    }

    @Test
    fun unsupportedHidesAdvanced() {
        advanced(SandboxStatus.Unsupported("此设备不支持（需要 arm64）"))
        compose.onAllNodesWithText(SandboxCopy.NETWORK_TITLE).assertCountEquals(0)
        compose.onAllNodesWithText("重置运行环境").assertCountEquals(0)
    }

    @Test
    fun advancedHasNoInstallOrSandboxWording() {
        advanced(SandboxStatus.NotInstalled)
        compose.onNodeWithText(SandboxCopy.NETWORK_TITLE).assertIsDisplayed()
        compose.onNodeWithText("重置运行环境").assertIsDisplayed()
        for (t in listOf("沙箱", "安装沙箱", "软件源", "清空工作区")) compose.onAllNodesWithText(t, substring = true).assertCountEquals(0)
    }

    @Test
    fun resetAsksFirst() {
        val c = advanced(SandboxStatus.Ready(network = false))
        compose.onNodeWithText("重置运行环境").performClick()
        assertEquals(0, c.reset)
        compose.onNodeWithText(SandboxCopy.RESET_BODY).assertIsDisplayed()
        compose.onNodeWithText("取消").performClick()
        assertEquals(0, c.reset)
        compose.onNodeWithText("重置运行环境").performClick()
        compose.onNodeWithText("重置").performClick()
        assertEquals(1, c.reset)
    }

    @Test
    fun isolationIssueShown() {
        advanced(SandboxStatus.Ready(network = true), network = true, isolationIssue = true)
        compose.onNodeWithText(SandboxCopy.NETWORK_SUBTITLE).assertIsDisplayed()
        compose.onNodeWithText(SandboxCopy.ISOLATION_UNAVAILABLE).assertIsDisplayed()
    }

    @Test
    fun networkToggleReportsChange() {
        val c = advanced(SandboxStatus.Ready(network = false))
        compose.onNodeWithTag("sandbox-network").performClick()
        assertTrue(c.network == listOf(true))
    }

    /** Used space: one row per conversation workspace; tapping it pops up what can be done; if a task is running, state that it can't be cleared and don't clear it; clearing asks for confirmation first, and only calls back after confirmation. */
    @Test
    fun usageClearsAWorkspaceOnlyAfterConfirming() {
        val usage = com.wangzan101.mika.cap.sandbox.SandboxUsage(
            runtime = 300L shl 20, skills = 2L shl 20,
            workspaces = listOf(
                com.wangzan101.mika.cap.sandbox.WorkspaceUsage("c-a", "a", "查快递", 5L shl 20, busy = true),
                com.wangzan101.mika.cap.sandbox.WorkspaceUsage("c-b", "b", "整理表格", 1L shl 20, busy = false),
                com.wangzan101.mika.cap.sandbox.WorkspaceUsage("c-gone", null, null, 1024, busy = false),
            ),
        )
        val cleared = mutableListOf<String>()
        var all = 0
        compose.setContent {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AdvancedSection(
                    status = SandboxStatus.Ready(network = false), networkAllowed = false, isolationIssue = false,
                    onNetworkChange = {}, onReset = {}, usage = usage,
                    onClearWorkspace = { cleared += it.dirName }, onClearAll = { all++ },
                )
            }
        }
        compose.onNodeWithText(SandboxCopy.USAGE_TITLE).assertExists()
        compose.onNodeWithText("已删除的对话").assertExists()
        compose.onNodeWithText("这个对话有任务在跑，暂时不能清理").assertExists()
        compose.onNodeWithText("查快递").performScrollTo().performClick()
        compose.onAllNodesWithText(SandboxCopy.CLEAR).assertCountEquals(0)
        compose.onNodeWithText("取消").performClick()
        compose.onNodeWithText("整理表格").performScrollTo().performClick()
        compose.onNodeWithText(SandboxCopy.clearBody(usage.workspaces[1])).assertIsDisplayed()
        assertEquals(emptyList<String>(), cleared)
        compose.onNodeWithText(SandboxCopy.CLEAR).performClick()
        assertEquals(listOf("c-b"), cleared)
        compose.onNodeWithText(SandboxCopy.CLEAR_ALL).performScrollTo().performClick()
        compose.onNodeWithText(SandboxCopy.CLEAR_ALL_BODY).assertIsDisplayed()
        compose.onNodeWithText(SandboxCopy.CLEAR).performClick()
        assertEquals(1, all)
    }

    /** Phone ops: drop the jargon subtitle and the directory note for fixing connections; when the system version is fine, don't take up a row. */
    @Test
    fun phoneOpsOmitsRedundantSubtitles() {
        compose.setContent { PhoneOpsScreen(ready, "14", onProblem = {}, onBack = {}) }
        compose.onAllNodesWithText("读取和操作", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("换了手机设置", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("满足").assertCountEquals(0)
        compose.onAllNodesWithText("安卓 14").assertCountEquals(0)
    }

    /**
     * Phone ops page says it all on one page: status card, connection method (collapses to one row when connected, expands in place on tap; root only appears when present), app access, one card at the bottom;
     * no secondary pages, no disconnect; old rows like accessibility no longer take up space.
     */
    @Test
    fun phoneOpsShowsStatusConnectionSplashAndFolders() {
        var opened = 0
        var status by mutableStateOf(
            ready.copy(shizuku = ShizukuPlatformState(installed = false, running = false, permissionGranted = false), wirelessPaired = true),
        )
        compose.setContent {
            PhoneOpsScreen(
                status, "14", onProblem = { opened += 1000 }, onBack = {},
                onRepair = { opened++ }, usbCommand = "adb shell sh /x",
                onGrantShizuku = { opened += 100 }, onOpenShizukuGuide = { opened += 10 },
                splashSkip = true, onSplashSkip = {}, folders = listOf("Download"), onOpenFolders = { opened += 10000 },
                blockedApps = 2, onOpenAppAccess = { opened += 100000 },
                onOpenSelfCheck = { opened += 1000000 },
            )
        }
        compose.onNodeWithText("可以操作这台手机").assertIsDisplayed()
        for (gone in listOf("无障碍服务", "手机数据", "高级设置", "保持在线", "断开并收回授权", "已就绪")) {
            compose.onAllNodesWithText(gone).assertCountEquals(0)
        }
        // When connected, collapse to one row showing which route is used; routes appear only when expanded; phones without root don't list root
        compose.onAllNodesWithTag("phone-wireless").assertCountEquals(0)
        compose.onNodeWithTag("phone-connection").performScrollTo().performClick()
        compose.onNodeWithTag("phone-wireless").performScrollTo().performClick()
        compose.onNodeWithTag("phone-shizuku-status").performScrollTo().performClick()
        compose.onAllNodesWithTag("helper-start-root").assertCountEquals(0)
        compose.onNodeWithTag("helper-start-usb").performScrollTo().performClick()
        compose.onNodeWithText("adb shell sh /x").assertExists()
        compose.onNodeWithText("自动跳过开屏广告").performScrollTo().assertExists()
        // Folder access is in the "Doing things" group (together with app access), showing how many are selected
        compose.onNodeWithText("1 个").performScrollTo().assertExists()
        compose.onNodeWithTag("phone-folders").performScrollTo().performClick()
        // App access is in the "Doing things" group, showing how many are disabled; tapping opens the app access page
        compose.onNodeWithText("已禁用 2 个").performScrollTo().assertExists()
        compose.onNodeWithTag("phone-app-access").performScrollTo().performClick()
        // Compatibility self-check at the page bottom; tapping opens the self-check page
        compose.onNodeWithTag("phone-self-check").performScrollTo().performClick()
        assertEquals(1110011, opened)
        // Shizuku running but not authorized: tapping goes to authorize; no more switch to choose startup method
        status = status.copy(shizuku = ShizukuPlatformState(installed = true, running = true, permissionGranted = false))
        compose.onNodeWithText("运行中 · 待授权", substring = true).assertExists()
        compose.onAllNodesWithTag("helper-start-prefer").assertCountEquals(0)
        compose.onNodeWithTag("phone-shizuku-status").performScrollTo().performClick()
        assertEquals(1110111, opened)
        // Accessibility off: the status card reports the problem
        status = ready.copy(accessibility = AccessibilityState.Off)
        compose.onAllNodesWithText("可以操作这台手机").assertCountEquals(0)
        compose.onNodeWithTag("phone-ops-status").performScrollTo().assertIsDisplayed()
    }

    /** The permissions page lists the permissions needed for work and those used by features, one per line. */
    @Test
    fun permissionsPageListsBothGroups() {
        compose.setContent { PermissionsScreen(ready, onBack = {}) }
        for (tag in listOf("perm-notifications", "perm-battery", "perm-exactalarm", "perm-notificationaccess", "perm-phone", "perm-contacts")) {
            compose.onNodeWithTag(tag).performScrollTo().assertIsDisplayed()
        }
    }

    /** When the built-in helper isn't connected, connection methods are expanded by default; phones with root list root. */
    @Test
    fun connectionOpensWhenHelperIsDown() {
        compose.setContent {
            PhoneOpsScreen(ready.copy(builtinShell = BuiltinShellStatus.WirelessDebuggingOff), "14", onProblem = {}, onBack = {}, rootPresent = true)
        }
        compose.onNodeWithTag("phone-wireless").performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag("helper-start-root").performScrollTo().assertIsDisplayed()
    }

    /**
     * "While working" only has app access and operation pace: autonomous mode is removed (payments always ask first), pocket mode is always on and only mentioned in one line below;
     * screen-on, mute, parallel, and step count are still not exposed; on phones below Android 12 the operation feature is unavailable, so the whole "While working" group is hidden.
     */
    @Test
    fun workRowsLiveInPhoneOps() {
        var status by mutableStateOf(ready)
        compose.setContent {
            PhoneOpsScreen(status, "14", onProblem = {}, onBack = {}, blockedApps = 0, operatingPace = OperatingPace.FAST, pocketAvailable = true)
        }
        for (t in listOf("屏幕保持常亮", "被操作的 App 静音", "同时操作手机", "每个任务的步数上限", "任务做完自动锁屏", "每个任务的 Token 预算", "自主模式", "口袋模式")) {
            compose.onAllNodesWithText(t).assertCountEquals(0)
        }
        compose.onNodeWithTag("work-pace").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("放进口袋自动黑屏防误触", substring = true).performScrollTo().assertIsDisplayed()
        status = ready.copy(sdkInt = 30)
        compose.onAllNodesWithText("做事时").assertCountEquals(0)
        compose.onAllNodesWithTag("work-pace").assertCountEquals(0)
    }

    /** Floating capsule: the two slider descriptions are removed, the three-mode difference description is kept. */
    @Test
    fun capsuleOmitsSliderDetails() {
        compose.setContent { CapsuleScreen(CapsuleMode.DuringTasks, onMode = {}, onBack = {}) }
        compose.onAllNodesWithText("几秒没碰后", substring = true).assertCountEquals(0)
        compose.onAllNodesWithText("整体缩放", substring = true).assertCountEquals(0)
        compose.onNodeWithText("有任务时显示").assertIsDisplayed()
    }

    /** The web search entry has moved into the "Models" page, so the settings home no longer has this row. */
    @Test
    fun webSearchRowIsNotOnHome() {
        compose.setContent {
            SettingsContent(status = ready, androidRelease = "14", mainModel = "DeepSeek", onBack = {}, onProblem = {}, onOpenModels = {})
        }
        compose.onNodeWithText("网页搜索").assertDoesNotExist()
    }

    /** Web search subpage: when off, only the toggle; when on, it lists providers. If a required key is missing, it says so and does not save; once filled in, it saves. */
    @Test
    fun webSearchPageSavesOnlyWhatIsComplete() {
        val saved = mutableListOf<WebSearchConfig>()
        compose.setContent { WebSearchScreen(WebSearchConfig(), onSave = { saved += it }, onBack = {}) }
        compose.onAllNodesWithText("Jina").assertCountEquals(0)
        compose.onNodeWithTag("web-search-enabled").performClick()
        compose.waitForIdle()
        assertEquals(true, saved.last().enabled)
        compose.onNodeWithTag("web-search-provider-jina").performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Jina 需要 API 密钥才能使用。").performScrollTo().assertIsDisplayed()
        assertEquals(WebSearchProvider.You, saved.last().provider)
        compose.onNodeWithTag("web-search-key").performScrollTo().performTextInput("k1")
        compose.waitForIdle()
        assertEquals(WebSearchProvider.Jina, saved.last().provider)
        assertEquals("k1", saved.last().current.apiKey)
    }
}

