package com.wangzan101.mika.chat.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.wangzan101.mika.R
import androidx.compose.ui.semantics.Role
import com.wangzan101.mika.ui.components.SegmentedControl
import com.wangzan101.mika.ui.components.keepsKeyboard
import com.wangzan101.mika.ui.theme.MikaIcons
import com.wangzan101.mika.ui.theme.MikaTheme
import com.wangzan101.mika.ui.theme.MikaType

/** Filter by archive state when searching: [All] everything (archived ones carry the marker), [Active] only unarchived, [Archived] only archived. */
enum class SearchArchiveFilter { All, Active, Archived }

/** Drawer search results: the title and hit snippet are already in the form the row displays; [searching] is true while the search has not finished. */
data class DrawerSearch(
    val hits: List<DrawerConversation>,
    val searching: Boolean,
    val truncated: Boolean = false,
)

/**
 * Search field at the bottom of the drawer: a 50-high capsule holding an icon, a text field and a clear button; the background (glass or light gray) is supplied by the outer [modifier].
 * Focus changes go to [onFocusChange]: on focus the drawer enters search, and the keyboard shows "Search". Presses go to [interactionSource], which the outside uses to shrink on press.
 */
@Composable
internal fun DrawerSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    onFocusChange: (Boolean) -> Unit = {},
    interactionSource: MutableInteractionSource? = null,
) {
    val c = MikaTheme.colors
    val clear = stringResource(R.string.drawer_search_clear)
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    val source = interactionSource ?: remember { MutableInteractionSource() }
    Row(
        modifier
            .height(DrawerBottomHeight)
            .keepsKeyboard()
            // Tapping anywhere on the capsule (icon, empty space) enters the text field
            .clickable(interactionSource = source, indication = null) { requester.requestFocus() }
            // The search field starts at 12: the magnifier sits in the icon column, the hint text on the second line
            .padding(start = DrawerRowInner, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(DrawerIconGap),
    ) {
        Box(Modifier.size(DrawerIconColumn), contentAlignment = Alignment.Center) {
            Icon(MikaIcons.Search, null, Modifier.size(18.dp), tint = c.ink2)
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (query.isEmpty()) {
                Text(stringResource(R.string.drawer_search_hint), style = SearchText, color = c.ink3, maxLines = 1)
            }
            BasicTextField(
                query, onQueryChange,
                Modifier.fillMaxWidth().testTag("drawer-search").focusRequester(requester)
                    .onFocusChanged { onFocusChange(it.isFocused) },
                singleLine = true,
                textStyle = SearchText.copy(color = c.ink),
                cursorBrush = SolidColor(c.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                interactionSource = source,
            )
        }
        if (query.isNotEmpty()) {
            Box(
                Modifier.size(38.dp).clip(CircleShape)
                    .clickable(role = Role.Button, onClickLabel = clear) { onQueryChange("") }
                    .testTag("drawer-search-clear"),
                contentAlignment = Alignment.Center,
            ) { Icon(MikaIcons.Close, clear, Modifier.size(16.dp), tint = c.ink3) }
        }
    }
}

/** Three-segment archive-state filter below the search box; shown only when there is a search term. */
@Composable
internal fun SearchArchiveFilterRow(selected: SearchArchiveFilter, onSelect: (SearchArchiveFilter) -> Unit) {
    SegmentedControl(
        options = listOf(
            stringResource(R.string.drawer_search_filter_all),
            stringResource(R.string.drawer_search_filter_active),
            stringResource(R.string.drawer_search_filter_archived),
        ),
        selected = SearchArchiveFilter.entries.indexOf(selected),
        onSelect = { onSelect(SearchArchiveFilter.entries[it]) },
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
        tags = listOf("drawer-search-filter-all", "drawer-search-filter-active", "drawer-search-filter-archived"),
    )
}

/** One-line hint in the search results: searching, or too many results so only the first few are shown. */
@Composable
internal fun SearchHint(text: String) {
    Text(
        text, Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 6.dp, bottom = 4.dp),
        style = MikaType.Hint, color = MikaTheme.colors.ink3,
    )
}

/** No conversation matched: say what was searched so people do not think the feature is broken. */
@Composable
internal fun SearchEmpty(query: String) {
    val c = MikaTheme.colors
    Column(
        Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 22.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(MikaIcons.Search, null, Modifier.size(22.dp), tint = c.ink3)
        Text(
            stringResource(R.string.drawer_search_empty, query), style = MikaType.Body, color = c.ink2,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(R.string.drawer_search_empty_hint), style = MikaType.Hint, color = c.ink3,
            textAlign = TextAlign.Center,
        )
    }
}

/** Marks the parts of [text] that appear in [terms] with the accent color; returns it unchanged when nothing matches. */
internal fun highlighted(text: String, terms: List<String>, color: Color): AnnotatedString {
    val ranges = matchRanges(text, terms)
    if (ranges.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        ranges.forEach { addStyle(SpanStyle(color = color, fontWeight = FontWeight.Medium), it.first, it.last + 1) }
    }
}

/** Every position where [terms] occur in [text] (case-insensitive), with overlapping or adjacent ranges merged. */
internal fun matchRanges(text: String, terms: List<String>): List<IntRange> {
    if (text.isEmpty() || terms.isEmpty()) return emptyList()
    val found = ArrayList<IntRange>()
    for (term in terms) {
        if (term.isEmpty()) continue
        var from = 0
        while (from <= text.length - term.length) {
            val i = text.indexOf(term, from, ignoreCase = true)
            if (i < 0) break
            found += i until i + term.length
            from = i + term.length
        }
    }
    if (found.isEmpty()) return emptyList()
    found.sortBy { it.first }
    val merged = ArrayList<IntRange>(found.size)
    for (range in found) {
        val last = merged.lastOrNull()
        if (last != null && range.first <= last.last + 1) {
            merged[merged.lastIndex] = last.first..maxOf(last.last, range.last)
        } else {
            merged += range
        }
    }
    return merged
}

private val SearchText = ConversationTitle
