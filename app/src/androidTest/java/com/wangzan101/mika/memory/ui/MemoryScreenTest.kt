package com.wangzan101.mika.memory.ui

import com.wangzan101.mika.ChineseUi
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.core.learn.memory.MemoryItem
import com.wangzan101.mika.core.learn.memory.MemoryKind
import com.wangzan101.mika.core.learn.memory.MemoryPersistence
import com.wangzan101.mika.core.learn.memory.MemorySource
import com.wangzan101.mika.core.learn.memory.MemoryStatus
import com.wangzan101.mika.core.learn.memory.MemoryStore
import com.wangzan101.mika.skills.PersonalSkillFiles
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import com.wangzan101.mika.settings.ui.models.use

@RunWith(AndroidJUnit4::class)
class MemoryScreenTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()

    @get:Rule val compose = createComposeRule()

    private val store = MemoryStore(object : MemoryPersistence {
        override fun load() = emptyList<MemoryItem>()
        override fun save(items: List<MemoryItem>) {}
    }, System::currentTimeMillis, { java.util.UUID.randomUUID().toString() })

    private fun vm(skills: PersonalSkillFiles? = null): MemoryViewModel {
        return MemoryViewModel(store, skills, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))
    }

    /** Memory page. */
    private fun show() {
        val vm = vm()
        compose.setContent {
            MemoryScreen(vm, onBack = {})
        }
    }

    /** Skills page. */
    private fun showSkills(skills: PersonalSkillFiles? = null, onTeach: (() -> Unit)? = null) {
        val vm = vm(skills)
        compose.setContent {
            SkillsScreen(vm, onBack = {}, onTeach = onTeach)
        }
    }

    @Test fun addEditDeleteRoundTrip() {
        show()
        compose.onNodeWithText("手写一条").performClick()
        compose.onNodeWithTag("memory-content").performTextInput("用户住在张江")
        compose.onNodeWithTag("memory-save").performClick()
        // Tapping a row raises the action panel; pick the edit action
        compose.onNodeWithText("用户住在张江").performClick()
        compose.onNodeWithText("改一改").performClick()
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("用户住在张江高科")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        assertEquals("用户住在张江高科", store.items.value.single().content)
        compose.onNodeWithText("用户住在张江高科").performClick()
        compose.onNodeWithText("删除").performClick()
        compose.waitForIdle()
        assertTrue(store.items.value.isEmpty())
    }

    /** When saving fails, the dialog stays open, the typed text remains, and the reason is shown inside the dialog; only after fixing it does it save and close. */
    @Test fun invalidSaveKeepsDialogOpenWithText() {
        show()
        compose.onNodeWithText("手写一条").performClick()
        compose.onNodeWithTag("memory-content").performTextInput("字".repeat(205))
        // Before save is even clicked, the over-length count is already reported below the input field
        compose.onNodeWithTag("memory-length").assertTextContains("205 / 200", substring = true)
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        // No separate prompt on the page: the reason appears only once, inside the dialog
        compose.onNodeWithTag("memory-problem").assertExists()
        compose.onNodeWithTag("memory-content").assertTextContains("字".repeat(205))
        assertTrue(store.items.value.isEmpty())
        // Delete down to within 200 characters and save again: it saves and the dialog closes
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("用户住在张江")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("memory-content").assertDoesNotExist()
        assertEquals("用户住在张江", store.items.value.single().content)
    }

    /** Blank content can't be saved: the dialog stays open, the text isn't lost, and the original content is untouched; text the user wrote themselves is saved as written, not blocked by sensitive-word filters. */
    @Test fun blankSaveKeepsDialogOpenAndOwnTextSavesAsWritten() {
        store.add(MemoryKind.fact, "用户住在张江", emptyList(), MemorySource("manual", atMs = 1)).getOrThrow()
        show()
        compose.onNodeWithText("用户住在张江").performClick()
        compose.onNodeWithText("改一改").performClick()
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("   ")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("memory-problem").assertTextContains("一条记忆要写 1 到 200 个字")
        compose.onNodeWithTag("memory-content").assertTextContains("   ")
        assertEquals("用户住在张江", store.items.value.single().content)
        // What the user writes is what they want to remember: even text mentioning a password is saved as written, and the dialog closes
        compose.onNodeWithTag("memory-content").performTextClearance()
        compose.onNodeWithTag("memory-content").performTextInput("我的支付密码是123456")
        compose.onNodeWithTag("memory-save").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("memory-content").assertDoesNotExist()
        assertEquals("我的支付密码是123456", store.items.value.single().content)
    }

    /** Procedures are explicitly requested by the user: record them directly and list them under "Procedures" on the memory page, without waiting for approval. */
    @Test fun procedureListedOnMemoryPageWithoutApproval() {
        store.add(MemoryKind.procedure, "点外卖先比价", emptyList(), MemorySource("user_said", "以后点外卖先比价", atMs = 1)).getOrThrow()
        show()
        compose.onNodeWithText("做法").performScrollTo().assertExists()
        compose.onNodeWithText("点外卖先比价").assertExists()
        compose.onAllNodesWithText("好").assertCountEquals(0)
    }

    /** The skills page only has My Skills and Import; procedures, app knowledge, operation routes, and awaiting-confirmation items are not here. */
    @Test fun skillsPageOnlyListsSkillsAndImport() {
        store.add(MemoryKind.procedure, "点外卖先比价", emptyList(), MemorySource("user_said", "以后点外卖先比价", atMs = 1)).getOrThrow()
        showSkills()
        compose.onNodeWithText("我的技能").assertExists()
        compose.onNodeWithTag("skills-import").assertExists()
        listOf("点外卖先比价", "做法", "App 知识", "记住的操作路线", "技能市场", "开关").forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }
    }

    /** "Teach Claire" and "Import skill" are both in the My Skills card; tapping either opens the teaching page. */
    @Test fun skillsPageOffersTeach() {
        var taught = 0
        showSkills(onTeach = { taught++ })
        compose.onNodeWithTag("skills-teach").performScrollTo().performClick()
        compose.onNodeWithTag("skills-import").assertExists()
        org.junit.Assert.assertEquals(1, taught)
    }

    /** The memory page has only three memory types and a manual add: no toggles, clear-all, completed tasks, notification entry, or website login; manual add does not fill in a search term. */
    @Test fun memoryPageHasOnlyMemoriesAndAdd() {
        show()
        listOf("使用记忆", "自动记住我说过的事", "让 Claire 自己归纳着记", "记住办过的任务", "清除记忆", "办过的任务", "从通知里认识的", "网站登录").forEach {
            compose.onAllNodesWithText(it).assertCountEquals(0)
        }
        compose.onNodeWithText("手写一条").performClick()
        compose.onNodeWithTag("memory-content").assertExists()
        compose.onNodeWithTag("memory-keywords").assertDoesNotExist()
    }
}
