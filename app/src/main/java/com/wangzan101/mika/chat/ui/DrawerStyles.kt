package com.wangzan101.mika.chat.ui


import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.foundation.layout.size

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import com.wangzan101.mika.ui.theme.MikaType
import com.wangzan101.mika.ui.theme.MikaShapes

internal const val MENU_IN_MS = 200
internal const val MENU_OUT_MS = 140
internal val DrawerWidth = 360.dp

/** The card shrinks vertically first while the outline stays circular on screen, so the top and bottom corners are not squashed into ellipses. */
internal class DrawerCardShape(private val progress: Float) : Shape {
    override fun createOutline(size: androidx.compose.ui.geometry.Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val radius = with(density) { 32.dp.toPx() } * progress
        return Outline.Rounded(RoundRect(
            rect = Rect(Offset.Zero, size),
            cornerRadius = CornerRadius(radius, radius / (1f - 0.04f * progress)),
        ))
    }
}
internal val NavShape = MikaShapes.Chip

// All drawer dimensions come from here. Two lines on the left: 24 for the icon column, section titles, normal conversations; 60 for nav text, project names, conversations inside projects, search hint.
// One line on the right: 24 from the right edge; gear, ›, new, +, time all end here.
internal val DrawerEdge = 24.dp
internal val DrawerTextLine = 60.dp
/** Icon column width; icons sit in the column starting at [DrawerEdge], text starts at [DrawerTextLine]. */
internal val DrawerIconColumn = 20.dp
internal val DrawerIconGap = DrawerTextLine - DrawerEdge - DrawerIconColumn
// A row's light gray background is 12 from the drawer edge, with 12 padding inside, so content lands exactly at 24
internal val DrawerRowOuter = 12.dp
internal val DrawerRowInner = DrawerEdge - DrawerRowOuter
// Spacing within a row must be clearly smaller than between sections, so a section reads as one block
internal val DrawerRowHeight = 36.dp
// Nav rows are tighter than conversation rows: tight top, loose bottom, distinguishable at a glance
internal val DrawerNavRowHeight = 32.dp
internal val DrawerSectionTop = 24.dp
internal val DrawerBottomHeight = 48.dp
/** Conversations inside a project are indented by this much, so the title aligns with the project name; "No conversations" aligns to this line too. */
internal val ProjectRowIndent = DrawerTextLine - DrawerEdge
internal val ProjectContentStart = DrawerTextLine
internal val SectionText = MikaType.Hint.copy(fontWeight = FontWeight.Medium)
// Titles use regular weight so a column does not look heavy; only the current conversation is bold
internal val ConversationTitle = MikaType.Body.copy(fontSize = 15.sp, letterSpacing = 0.1.sp)
internal val ConversationTitleCurrent = ConversationTitle.copy(fontWeight = FontWeight.Medium)
internal val ConversationTime = MikaType.Hint
internal val ConversationTag = MikaType.Micro.copy(fontWeight = FontWeight.Medium)
