package com.wangzan101.mika.core.screen.user

import com.wangzan101.mika.core.screen.uistate.ScreenSnapshot
import com.wangzan101.mika.core.screen.uistate.UiElement
import com.wangzan101.mika.core.screen.uistate.VisibleTextLine
import com.wangzan101.mika.core.screen.uistate.normalize

/**
 *A paragraph of text in the interface obtained by the default digital assistant (Android hands over the interface structure of the front-end App to the assistant and flattens it into a paragraph of text):
 *[left]..[bottom] is its pixel position on the screen; [secret] is a password box or the like, not included。
 */
data class AssistText(val text: String, val left: Int, val top: Int, val right: Int, val bottom: Int, val secret: Boolean = false)

/**
 *The interface structure obtained by the assistant is replaced by the words on the screen: the same set as the capsule screenshot ([UserScreenText.lines]), except that the source of the words is changed from the accessibility tree to the interface structure handed over to the assistant by the system。
 *Those whose center point falls outside the screen (rolled-out list items, other pages) are not counted; [ocr] is the word recognized when there is no word in the structure (0-999), just like the screenshot, only the words that are not in the structure are added.。
 */
object AssistScreenText {
    fun lines(texts: List<AssistText>, width: Int, height: Int, ocr: List<VisibleTextLine>? = null): Pair<List<ScreenLine>, Boolean> {
        val elements = texts.mapIndexedNotNull { i, t ->
            val name = t.text.trim()
            val cx = (t.left + t.right) / 2
            val cy = (t.top + t.bottom) / 2
            if (name.isEmpty() || cx !in 0 until width || cy !in 0 until height) return@mapIndexedNotNull null
            UiElement(
                ref = "@a$i", role = "text", name = name, centerX = cx, centerY = cy,
                bounds = listOf(normalize(t.left, width), normalize(t.top, height), normalize(t.right, width), normalize(t.bottom, height)),
                resourceId = null, clickable = false, editable = false, scrollable = false, secret = t.secret,
            )
        }
        return UserScreenText.lines(ScreenSnapshot("assist", null, elements, width, height), ocr)
    }
}
