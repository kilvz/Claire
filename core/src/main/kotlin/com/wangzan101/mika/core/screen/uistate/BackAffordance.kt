package com.wangzan101.mika.core.screen.uistate

import com.wangzan101.mika.core.screen.words.UiText
import com.wangzan101.mika.core.screen.words.UiWord
import com.wangzan101.mika.core.screen.words.UiWords

/**
 * Recognizes a "back" control among a screen's interactive elements, used as a fallback when injecting back fails.
 *
 * Recognition order (earlier = more reliable): name exactly matches a back word → name contains a back word → unnamed icon control at the top start side
 * (start side: top-left for left-to-right layouts, top-right for right-to-left ones like Arabic and Persian).
 * Returns null when nothing is recognized, leaving the decision to force-tap to the caller — no blind tapping here.
 */
object BackAffordance {
    // Back words in every language live in the word list; names are compared after UiText.fold (the traditional Chinese word for "back", case, full/half width all match)
    private val EXACT = (UiWords.of(UiWord.BACK) + UiWords.of(UiWord.NAVIGATE_UP)).toSet()
    private val SYMBOLS = setOf("←", "↩", "‹", "＜")
    // Chinese and English: a name containing the word counts; "back" is excluded: its substring would wrongly hit feedback/backup/background
    private val CONTAINS = (UiWords.of(UiWord.BACK, "zh", "en") + UiWords.of(UiWord.NAVIGATE_UP, "zh", "en")) - "back"
    // Other languages: the Chinese word for "back" only matches the whole name (EXACT above); the system's back-arrow description matches by whole-word containment
    private val CONTAINS_BEYOND = UiWords.beyond(UiWord.NAVIGATE_UP)
    private val ICON_ROLES = setOf("ImageButton", "AppCompatImageButton", "ImageView", "Image")
    // Trailing segments of back controls' resource IDs (with the package name and /id/ prefix removed)
    private val RESOURCE_SEGMENTS = setOf("back", "navigate_up", "arrow_back", "btn_back", "toolbar_back", "action_bar_up")

    /** [rtl]: the screen is laid out right-to-left (the layout direction is supplied by the app from the system language). */
    fun find(elements: List<UiElement>, screenWidth: Int, screenHeight: Int, rtl: Boolean = false): UiElement? {
        if (screenWidth <= 0 || screenHeight <= 0) return null
        val clickable = elements.filter { it.clickable }
        clickable.firstOrNull { isExact(it.name) }?.let { return it }
        clickable.firstOrNull { isBackResource(it.resourceId) }?.let { return it }
        clickable.firstOrNull { isBackLike(it.name) }?.let { return it }
        return clickable.firstOrNull { it.name.isBlank() && isTopStartIcon(it, screenWidth, screenHeight, rtl) }
    }

    private fun isExact(name: String): Boolean {
        val n = UiText.fold(name)
        return n.isNotEmpty() && (n in EXACT || name.trim() in SYMBOLS)
    }

    private fun isBackLike(name: String): Boolean {
        val n = UiText.fold(name)
        return n.isNotEmpty() && (CONTAINS.any { n.contains(it) } || UiWords.mentioned(n, CONTAINS_BEYOND) != null)
    }

    private fun isBackResource(id: String?): Boolean {
        if (id == null) return false
        return id.substringAfterLast('/').lowercase() in RESOURCE_SEGMENTS
    }

    private fun isTopStartIcon(e: UiElement, screenWidth: Int, screenHeight: Int, rtl: Boolean): Boolean =
        e.role in ICON_ROLES &&
            (if (rtl) e.centerX >= screenWidth * (1 - TOP_START_X) else e.centerX <= screenWidth * TOP_START_X) &&
            e.centerY <= screenHeight * TOP_START_Y

    private const val TOP_START_X = 0.2
    private const val TOP_START_Y = 0.15
}
