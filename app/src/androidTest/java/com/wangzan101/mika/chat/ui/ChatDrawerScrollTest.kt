package com.wangzan101.mika.chat.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wangzan101.mika.ChineseUi
import com.wangzan101.mika.chat.ConversationStore
import com.wangzan101.mika.chat.ConversationSummary
import com.wangzan101.mika.core.agent.TaskState
import com.wangzan101.mika.core.agent.Turn
import com.wangzan101.mika.settings.Prerequisites
import com.wangzan101.mika.takeover.Takeover
import com.wangzan101.mika.ui.theme.MikaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

/** Drawer scroll position: preserves history position after reopening, stays at top on first empty-to-non-empty transition, and starts at top when switching to search and archive without disturbing the normal list position. */
@RunWith(AndroidJUnit4::class)
class ChatDrawerScrollTest {
    @get:Rule(order = Int.MIN_VALUE) val chinese = ChineseUi()
    @get:Rule val compose = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "drawer-scroll-" + UUID.randomUUID())
    private val store = ConversationStore(dir)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val actions = object : TaskActions {
        override fun start(goal: String, conversationId: String) {}
        override fun cancelIn(conversationId: String) {}
        override fun resumeIn(conversationId: String) {}
        override fun takeOverIn(conversationId: String) {}
        override fun handBackIn(conversationId: String) {}
        override fun finishedMyselfIn(conversationId: String) {}
        override fun skipIn(conversationId: String) {}
        override fun answerIn(conversationId: String, text: String) {}
        override fun approveIn(conversationId: String, key: Int) {}
        override fun declineIn(conversationId: String, key: Int) {}
    }

    // Whether sidebar feature groups are expanded and their order are stored locally; other tests may have expanded "More", pushing conversations down, so start from the default state here
    @Before fun resetDrawerNav() {
        context.getSharedPreferences("drawer_nav", android.content.Context.MODE_PRIVATE).edit().clear().commit()
    }

    @After
    fun cleanUp() {
        scope.cancel()
        dir.deleteRecursively()
    }

    private fun seedConversations(activeCount: Int, archivedCount: Int = 0): List<ConversationSummary> {
        val baseTime = 1_700_000_000_000L
        val active = (1..activeCount).map { i ->
            val id = "c-%02d".format(i)
            val title = "历史对话 %02d".format(i)
            store.append(id, Turn(title, "回复 $i", "succeeded"))
            store.setTitle(id, title)
            ConversationSummary(id = id, title = title, updatedAt = baseTime - i * 60_000L)
        }
        val archived = (1..archivedCount).map { i ->
            val id = "a-%02d".format(i)
            val title = "归档对话 %02d".format(i)
            store.append(id, Turn(title, "归档回复 $i", "succeeded"))
            store.setTitle(id, title)
            store.setArchived(id, true)
            ConversationSummary(
                id = id,
                title = title,
                updatedAt = baseTime - (activeCount + i) * 60_000L,
                archivedAt = baseTime - i * 60_000L,
            )
        }
        return active + archived
    }

    /**
     * Scroll to the bottom-most "Archived" entry and open it. Scrolling only guarantees it enters the list's visible range; it may end up right under the floating glass bottom bar,
     * so tapping by coordinates would hit the bottom bar; here we trigger its click directly, like a screen reader does.
     */
    private fun openArchiveEntry() {
        drawerList().performScrollToNode(hasTestTag("drawer-archive"))
        compose.onNodeWithTag("drawer-archive").performSemanticsAction(SemanticsActions.OnClick)
    }

    private fun drawerList() = compose.onNode(hasScrollAction() and hasAnyAncestor(hasTestTag("drawer")))

    @Test
    fun reopeningDrawerAfterOpeningOldConversationKeepsScrollPosition() {
        val summaries = seedConversations(activeCount = 30)
        val vm = ChatViewModel(
            scope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions, store,
            io = Dispatchers.Main.immediate,
        )
        var resetKey by mutableIntStateOf(0)
        compose.setContent {
            MikaTheme {
                Box(Modifier.width(360.dp).height(640.dp)) {
                    ChatWithDrawer(
                        vm, Prerequisites.Check(emptyList()), reduceMotion = true,
                        conversations = { summaries }, conversationChanges = store.changes,
                        conversationTitle = store::title,
                        onSettings = {},
                        onRegularChat = { resetKey++ },
                        resetKey = resetKey,
                    ) { open ->
                        Button(open, Modifier.testTag("open-drawer")) { Text("菜单") }
                    }
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithTag("open-drawer").performClick()
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("conversation-row") and hasText("历史对话 01")).fetchSemanticsNodes().isNotEmpty()
        }
        drawerList().performScrollToNode(hasText("历史对话 22"))
        compose.onNode(hasTestTag("conversation-row") and hasText("历史对话 22")).assertIsDisplayed()
        compose.onNode(hasTestTag("conversation-row") and hasText("历史对话 01")).assertDoesNotExist()

        // The row scrolled to may sit right under the floating search box at the bottom, so a tap would hit the search box; this test checks scroll position, so trigger the row's click directly
        compose.onNode(hasTestTag("conversation-row") and hasText("历史对话 22")).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitUntil(5_000) { vm.ui.value.conversationId == "c-22" }
        compose.onNodeWithTag("drawer").assertIsNotDisplayed()

        compose.onNodeWithTag("open-drawer").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("drawer").assertIsDisplayed()
        compose.onNode(hasTestTag("conversation-row") and hasText("历史对话 22")).assertIsDisplayed()
        compose.onNode(hasTestTag("conversation-row") and hasText("历史对话 01")).assertDoesNotExist()
        assertEquals("c-22", vm.ui.value.conversationId)
    }

    @Test
    fun initialLoadFromEmptyStartsAtTop() {
        var sections by mutableStateOf(DrawerSections(emptyList(), emptyList()))
        compose.setContent {
            MikaTheme {
                Box(Modifier.width(320.dp).height(480.dp)) {
                    ChatDrawer(
                        check = Prerequisites.Check(emptyList()),
                        sections = sections,
                        showProjectsSection = false,
                        onNew = {},
                        onSettings = {},
                        onOpen = {},
                    )
                }
            }
        }
        compose.waitForIdle()

        val rows = (1..30).map { i ->
            DrawerConversation(
                id = "c-%02d".format(i),
                title = "历史对话 %02d".format(i),
                subtitle = "",
                running = false,
                current = false,
                enabled = true,
            )
        }
        compose.runOnUiThread { sections = DrawerSections(emptyList(), rows) }
        compose.waitForIdle()

        compose.onNode(hasTestTag("conversation-row") and hasText("历史对话 01")).assertIsDisplayed()
        compose.onNode(hasTestTag("conversation-row") and hasText("历史对话 30")).assertDoesNotExist()
    }

    @Test
    fun switchingSearchAndArchiveStartsAtTopAndPreservesNormalScroll() {
        val summaries = seedConversations(activeCount = 30, archivedCount = 15)
        val vm = ChatViewModel(
            scope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions, store,
            io = Dispatchers.Main.immediate,
        )
        compose.setContent {
            MikaTheme {
                Box(Modifier.width(360.dp).height(640.dp)) {
                    ChatWithDrawer(
                        vm, Prerequisites.Check(emptyList()), reduceMotion = true,
                        conversations = { summaries }, conversationChanges = store.changes,
                        conversationTitle = store::title,
                        search = store.search,
                        onSettings = {},
                        reopen = true,
                    ) { open ->
                        Button(open, Modifier.testTag("open-drawer")) { Text("菜单") }
                    }
                }
            }
        }
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasTestTag("conversation-row") and hasText("历史对话 01")).fetchSemanticsNodes().isNotEmpty()
        }

        // First scroll to the middle; entering search should show results from the top, and clearing it returns to the original normal list position
        drawerList().performScrollToNode(hasText("历史对话 22"))
        compose.onNode(hasTestTag("conversation-row") and hasText("历史对话 22")).assertIsDisplayed()

        compose.onNodeWithTag("drawer-search").performClick().performTextInput("历史对话")
        compose.waitUntil(5_000) {
            compose.onAllNodes(hasText("搜索结果")).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("搜索结果").assertIsDisplayed()
        compose.onNodeWithTag("drawer-search-clear").performClick()
        compose.waitForIdle()
        compose.onNode(hasTestTag("conversation-row") and hasText("历史对话 22")).assertIsDisplayed()

        // Scroll to the bottom and enter the archive view: the archive page starts from the top, and after exiting, the normal list stays near the bottom
        openArchiveEntry()
        compose.waitForIdle()
        compose.onNodeWithTag("drawer-archive-back").assertIsDisplayed()
        compose.onNode(hasTestTag("conversation-row") and hasText("归档对话 01")).assertIsDisplayed()

        compose.onNodeWithTag("drawer-archive-back").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("drawer-archive").assertIsDisplayed()
        compose.onNode(hasTestTag("conversation-row") and hasText("历史对话 01")).assertDoesNotExist()
    }

    @Test
    fun searchMultiSelectKeepsHitsAndAppliesActionsToCheckedConversations() {
        val summaries = seedConversations(activeCount = 51, archivedCount = 2)
        val vm = ChatViewModel(
            scope, MutableStateFlow(TaskState.Idle), MutableStateFlow(Takeover.Stage.None), actions, store,
            io = Dispatchers.Main.immediate,
        )
        compose.runOnUiThread { vm.openConversation("c-01") }
        compose.waitUntil(5_000) { vm.ui.value.conversationId == "c-01" }
        compose.setContent {
            MikaTheme {
                ChatWithDrawer(
                    vm, Prerequisites.Check(emptyList()), reduceMotion = true,
                    conversations = {
                        val stored = store.list(includeArchived = true).associateBy { it.id }
                        summaries.mapNotNull { summary -> stored[summary.id]?.copy(updatedAt = summary.updatedAt) }
                    },
                    conversationChanges = store.changes, conversationTitle = store::title,
                    search = store.search, onSettings = {}, reopen = true,
                ) {}
            }
        }

        fun row(title: String) = compose.onNode(hasTestTag("conversation-row") and hasText(title))
        fun select(title: String) {
            compose.waitUntil(5_000) {
                compose.onAllNodes(hasTestTag("conversation-row") and hasText(title)).fetchSemanticsNodes().isNotEmpty()
            }
            row(title).performTouchInput { longClick() }
            compose.onNodeWithTag("drawer-menu-select").performClick()
        }
        fun assertCount(count: Int) {
            compose.onNode(hasText("已选 $count 条") and hasAnyAncestor(hasTestTag("drawer-select-bar"))).assertIsDisplayed()
        }
        fun archived(id: String) = store.list(includeArchived = true).single { it.id == id }.archivedAt != null

        select("历史对话 02")
        assertCount(1)
        compose.onNodeWithTag("drawer-archive-selected").assertIsEnabled()
        compose.onNodeWithTag("drawer-select-cancel").performClick()

        openArchiveEntry()
        select("归档对话 01")
        assertCount(1)
        compose.onNodeWithTag("drawer-unarchive-selected").assertIsEnabled()
        compose.onNodeWithTag("drawer-select-cancel").performClick()
        compose.onNodeWithTag("drawer-archive-back").performClick()

        compose.onNodeWithTag("drawer-search").performClick().performTextInput("归档对话")
        compose.onNodeWithTag("drawer-search-filter-archived").performClick()
        select("归档对话 01")
        row("归档对话 01").assertIsDisplayed().assertIsOn()
        assertCount(1)
        compose.onNodeWithTag("drawer-select-all").performClick()
        assertCount(2)
        row("归档对话 02").performClick()
        assertCount(1)
        compose.onNodeWithTag("drawer-select-cancel").performClick()
        compose.onNodeWithTag("drawer-search-filter-archived").assertIsDisplayed()
        row("归档对话 01").assertIsDisplayed()

        select("归档对话 01")
        compose.onNodeWithTag("drawer-unarchive-selected").performClick()
        compose.waitUntil(5_000) { !archived("a-01") }
        assertEquals(true, archived("a-02"))
        assertEquals("c-01", vm.ui.value.conversationId)

        compose.onNodeWithTag("drawer-search-clear").performClick()
        compose.onNodeWithTag("drawer-search").performClick().performTextInput("历史对话 51")
        compose.onNodeWithTag("drawer-search-filter-active").performClick()
        select("历史对话 51")
        row("历史对话 51").assertIsDisplayed().assertIsOn()
        assertCount(1)
        compose.onNodeWithTag("drawer-archive-selected").performClick()
        compose.waitUntil(5_000) { archived("c-51") }
        assertEquals(false, archived("c-01"))
        assertEquals("c-01", vm.ui.value.conversationId)
    }
}
