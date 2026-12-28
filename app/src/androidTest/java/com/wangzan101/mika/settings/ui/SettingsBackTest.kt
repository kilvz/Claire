package com.wangzan101.mika.settings.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.core.device.shell.BuiltinShellStatus
import com.wangzan101.mika.settings.AccessibilityState
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.SystemStatus
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/** Back navigation from a settings subpage: return to the level you came from, rather than jumping straight back to the settings home page. */
@RunWith(AndroidJUnit4::class)
class SettingsBackTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val tmp = TemporaryFolder()

    private val status = SystemStatus(34, BuiltinShellStatus.Running, AccessibilityState.On, notificationsAllowed = true)

    /** [openPage] is a subpage opened directly from elsewhere, e.g. the sidebar's "Frequent tasks" opening [SettingsPage.Recommendations]. */
    private fun settings(openPage: SettingsPage? = null) {
        val store = ProviderStore(tmp.root, TrivialCipher())
        compose.setContent {
            SettingsScreen(store, status, androidRelease = "14", onFix = {}, onBack = {}, onOpenModels = {}, openPage = openPage)
        }
    }

    /** Click a row: a group header with the same name has no click action, so skip it. */
    private fun open(text: String) {
        compose.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()
    }

    @Test
    fun pluginBackReturnsToAdvanced() {
        settings()
        open("高级")
        open("插件")
        compose.onNodeWithText("安装插件").assertIsDisplayed()

        Espresso.pressBack()
        compose.onNodeWithText("安装插件").assertDoesNotExist()
        compose.onNodeWithText("高级").assertIsDisplayed()
    }

    @Test
    fun screenOffSettingsLiveInPhoneOpsOnly() {
        // Screen-off and lock-screen settings (auto-unlock, battery, exact alarms) live in Phone Ops
        settings(openPage = SettingsPage.PhoneOps)
        compose.onNodeWithText("熄屏和锁屏时").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("亮屏和解锁").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("电池用量").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("精确闹钟").performScrollTo().assertIsDisplayed()
    }


    private class TrivialCipher : KeyCipher {
        override fun encrypt(plain: ByteArray) = plain
        override fun decrypt(data: ByteArray) = data
    }
}
