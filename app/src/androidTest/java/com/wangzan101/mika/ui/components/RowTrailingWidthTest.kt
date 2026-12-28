package com.wangzan101.mika.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * How wide the trailing value gets: when the title needs little, the value gets as much as it wants (the "0.1.62 update available" next to "About Claire" isn't truncated at all);
 * When both the title and the value are long and don't fit on one line, the value falls back to the proportional cap and the title takes the rest.
 */
@RunWith(AndroidJUnit4::class)
class RowTrailingWidthTest {
    @get:Rule val compose = createComposeRule()

    private val value = "0.1.62 可更新"

    private fun row(title: String) {
        compose.setContent {
            MikaTheme {
                Column(Modifier.width(360.dp)) {
                    ListRow(null, title, modifier = Modifier.testTag("row")) {
                        RowValue(value, modifier = Modifier.testTag("value"))
                        RowChevron()
                    }
                    // Measure once separately at the same font size: when it fits, the value in the row should be just as wide
                    Text(value, Modifier.testTag("ruler"), style = MikaType.Value, maxLines = 1)
                }
            }
        }
    }

    private fun width(tag: String) = compose.onNodeWithTag(tag).getUnclippedBoundsInRoot().let { (it.right - it.left).value }

    @Test
    fun shortTitleLeavesTheValueAllTheRoomItNeeds() {
        row("关于 Claire")
        assertEquals("「$value」应该一个字都不省", width("ruler"), width("value"), 1f)
    }

    @Test
    fun longTitleAndLongValueEachGiveWay() {
        val title = "这是一个很长很长的设置项标题,长到一行放不下"
        row(title)
        val rowWidth = width("row")
        val titleWidth = compose.onNodeWithText(title).getUnclippedBoundsInRoot().let { (it.right - it.left).value }
        assertTrue("值不该占到半行以上:${width("value")} / $rowWidth", width("value") <= rowWidth * 0.52f)
        assertTrue("标题不该被挤没:$titleWidth / $rowWidth", titleWidth >= rowWidth * 0.4f)
    }
}
