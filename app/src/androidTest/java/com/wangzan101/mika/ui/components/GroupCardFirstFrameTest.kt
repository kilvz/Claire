package com.wangzan101.mika.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Grouped cards in the compact list: the whole card's result is determined by what each row in the group submits (icon, description); the first frame is already the final look.
 * The clock does not advance automatically, so the assertion sees the first-frame layout: the recomposition triggered after each row submits has not run yet.
 */
@RunWith(AndroidJUnit4::class)
class GroupCardFirstFrameTest {
    @get:Rule val compose = createComposeRule()

    private fun firstFrame(content: @androidx.compose.runtime.Composable () -> Unit) {
        compose.mainClock.autoAdvance = false
        compose.setContent { MikaTheme { PlainListTheme { Column { content() } } } }
    }

    /** How far the title is from the card's left edge: 60dp with an icon, 16dp without. */
    private fun textStart(card: String, title: String): Dp {
        val cardLeft = compose.onNodeWithTag(card).getUnclippedBoundsInRoot().left
        val titleLeft = compose.onNodeWithText(title).getUnclippedBoundsInRoot().left
        return titleLeft - cardLeft
    }

    @Test
    fun iconsTheRuleDropsAreNeverLaidOutOnFirstFrame() {
        firstFrame {
            // some rows have icons, some don't
            GroupCard(Modifier.testTag("mixed")) {
                ListRow(MikaIcons.Info, "mixed-a", first = true)
                ListRow(null, "mixed-b")
            }
            // the same icon appears three times
            GroupCard(Modifier.testTag("repeated")) {
                ListRow(MikaIcons.Info, "rep-a", first = true)
                ListRow(MikaIcons.Info, "rep-b")
                ListRow(MikaIcons.Info, "rep-c")
            }
        }
        listOf("mixed" to "mixed-a", "mixed" to "mixed-b", "repeated" to "rep-a", "repeated" to "rep-c").forEach { (card, title) ->
            assertEquals("$title 第一帧就不该留图标位", 16f, textStart(card, title).value, 1f)
        }
    }

    @Test
    fun iconsThatHelpAreShownOnFirstFrame() {
        firstFrame {
            GroupCard(Modifier.testTag("distinct")) {
                ListRow(MikaIcons.Info, "dist-a", first = true)
                ListRow(MikaIcons.Check, "dist-b")
                ListRow(MikaIcons.Info, "dist-c")
            }
        }
        listOf("dist-a", "dist-b", "dist-c").forEach { title ->
            assertEquals("$title 应该带图标", 60f, textStart("distinct", title).value, 1f)
        }
    }

    @Test
    fun rowNotesBecomeTheCardFootnoteOnFirstFrame() {
        firstFrame {
            GroupCard {
                ListRow(null, "row", first = true, note = "row-note")
            }
            GroupCard {
                RadioRow("one", selected = false, onClick = {}, first = true, note = "one-note")
                RadioRow("two", selected = true, onClick = {}, note = "two-note")
            }
        }
        compose.onNodeWithText("row-note").assertIsDisplayed()
        compose.onNodeWithText("two-note").assertIsDisplayed()
        compose.onNodeWithText("one-note").assertDoesNotExist()
    }
}
