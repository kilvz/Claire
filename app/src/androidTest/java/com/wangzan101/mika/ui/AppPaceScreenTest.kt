package com.wangzan101.mika.ui

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.core.cap.phone.OperatingPace
import com.wangzan101.mika.settings.FeatureFlags
import com.wangzan101.mika.settings.ui.AppPaceScreen
import com.wangzan101.mika.ui.components.PlainListTheme
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class AppPaceScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    private val createdPrefs = mutableListOf<String>()
    private val globalPicked = mutableListOf<OperatingPace>()

    private fun testFlags(initial: Map<String, OperatingPace> = emptyMap()): FeatureFlags {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "app_pace_ui_test_${UUID.randomUUID()}"
        createdPrefs.add(name)
        return FeatureFlags(context.getSharedPreferences(name, Context.MODE_PRIVATE)).also {
            it.setAppPaceOverrides(initial)
        }
    }

    @After
    fun tearDown() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        createdPrefs.forEach { context.deleteSharedPreferences(it) }
        createdPrefs.clear()
    }

    private fun show(flags: FeatureFlags, loadApps: suspend () -> List<Pair<String, String>>) {
        compose.setContent {
            MikaTheme { PlainListTheme { AppPaceScreen(OperatingPace.FAST, onGlobal = { globalPicked += it }, flags, onBack = {}, loadApps = loadApps) } }
        }
    }

    /** The top of the page is the global three-level setting for all apps; tapping it reports the new value via callback; per-app settings come below. */
    @Test
    fun globalPaceIsOneChoiceOfThreeOnTop() {
        show(testFlags()) { emptyList() }
        compose.onNodeWithText("所有 App").assertIsDisplayed()
        compose.onNodeWithTag("pace-global-human").performClick()
        compose.onNodeWithTag("pace-global-fast").performClick()
        assertEquals(listOf(OperatingPace.HUMAN, OperatingPace.FAST), globalPicked)
    }

    /** Shows "Loading" before the read completes; once loaded, lists every app installed on the phone and omits those not installed (even if they are in the table). */
    @Test
    fun listsInstalledAppsOnly() {
        val flags = testFlags(mapOf("com.example.alpha" to OperatingPace.HUMAN, "com.example.gone" to OperatingPace.HUMAN))
        val gate = CompletableDeferred<List<Pair<String, String>>>()
        show(flags) { gate.await() }
        compose.onNodeWithTag("app-pace-loading").assertIsDisplayed()

        gate.complete(listOf("com.example.alpha" to "AlphaApp", "com.example.zeta" to "ZetaApp"))
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("app-pace-row-com.example.zeta").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("单独设置 · 1").assertIsDisplayed()
        compose.onNodeWithTag("app-pace-row-com.example.alpha").assertIsDisplayed()
        compose.onNodeWithText("其他 App · 跟随全局（快）").assertIsDisplayed()
        compose.onNodeWithTag("app-pace-row-com.example.gone").assertDoesNotExist()
    }

    /** Tapping a row in the four-way choice: picking a pace saves it; picking "Follow global" removes it from the table. */
    @Test
    fun pickingAPaceSavesAndFollowGlobalRemoves() {
        val flags = testFlags(emptyMap())
        show(flags) { listOf("com.example.alpha" to "AlphaApp") }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("app-pace-row-com.example.alpha").fetchSemanticsNodes().isNotEmpty() }

        compose.onNodeWithTag("app-pace-row-com.example.alpha").performClick()
        compose.onNodeWithTag("app-pace-option-human").performClick()
        compose.waitUntil(5_000) { flags.appPaceOverrides() == mapOf("com.example.alpha" to OperatingPace.HUMAN) }

        compose.onNodeWithTag("app-pace-row-com.example.alpha").performClick()
        compose.onNodeWithTag("app-pace-option-global").performClick()
        compose.waitUntil(5_000) { flags.appPaceOverrides().isEmpty() }
    }

    /** Search filters by name. */
    @Test
    fun searchFiltersByName() {
        val flags = testFlags(emptyMap())
        show(flags) { listOf("com.example.alpha" to "AlphaApp", "com.example.zeta" to "ZetaApp") }
        compose.waitUntil(5_000) { compose.onAllNodesWithTag("app-pace-row-com.example.zeta").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("app-pace-search").performTextInput("Alpha")
        compose.waitForIdle()
        compose.onNodeWithTag("app-pace-row-com.example.zeta").assertDoesNotExist()
        compose.onNodeWithTag("app-pace-row-com.example.alpha").assertIsDisplayed()
    }
}
