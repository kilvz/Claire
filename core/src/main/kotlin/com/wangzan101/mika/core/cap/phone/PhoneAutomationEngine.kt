package com.wangzan101.mika.core.cap.phone

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.screen.uistate.ScreenSnapshot
import com.wangzan101.mika.core.screen.uistate.UiTreeNode
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Structured queries over the phone UI and cross-screen text merging. Tools and subsequent local calls share this same semantics. */
internal object PhoneAutomationEngine {
    data class Query(val text: String? = null, val resourceId: String? = null, val role: String? = null)

    fun find(screen: ScreenSnapshot, query: Query, limit: Int): JsonObject {
        val matches = mutableListOf<JsonObject>()
        var total = 0
        fun visit(node: UiTreeNode, parents: List<String>, clickableParent: String?, editableParent: String?) {
            val clickRef = if (node.clickable) node.ref ?: clickableParent else clickableParent
            val editRef = if (node.editable) node.ref ?: editableParent else editableParent
            val own = listOfNotNull(node.text.takeUnless { node.secret }, node.description, node.hintText).filter(String::isNotBlank).joinToString(" ")
            // Text matching only looks at the node's own text (leaf text nodes match, actionRef points at the clickable ancestor); only when resourceId/role match a container do descendants' text fill in name.
            val hit = (query.text == null || own.contains(query.text, ignoreCase = true)) &&
                (query.resourceId == null || node.resourceId?.contains(query.resourceId, ignoreCase = true) == true) &&
                (query.role == null || node.role.contains(query.role, ignoreCase = true))
            if (hit) {
                // Accessible name: the container being tapped (tile/list item) often holds the visible text on child nodes with its own text/description/hintText empty; consistent with the element table, take the name from descendants.
                val name = own.ifBlank { if (node.clickable) descendantLabel(node) else "" }
                total++
                if (matches.size < limit) matches += buildJsonObject {
                    node.ref?.let { put("ref", it) }
                    clickRef?.let { put("actionRef", it) }
                    editRef?.let { put("editRef", it) }
                    put("role", node.role)
                    if (name.isNotBlank() && !node.secret) put("name", name)
                    node.resourceId?.let { put("resourceId", it) }
                    put("bounds", JsonArray(node.bounds.map(::JsonPrimitive)))
                    put("parents", JsonArray(parents.map(::JsonPrimitive)))
                    if (node.clickable) put("clickable", true)
                    if (node.editable) put("editable", true)
                    if (node.scrollable) put("scrollable", true)
                    if (!node.enabled) put("enabled", false)
                }
            }
            val next = (parents + listOfNotNull(node.text.takeUnless { node.secret }, node.description, node.resourceId)
                .firstOrNull { it.isNotBlank() }?.takeWhole(100).orEmpty()).filter(String::isNotBlank).takeLast(8)
            node.children.forEach { visit(it, next, clickRef, editRef) }
        }
        screen.windows.forEach { window -> window.nodes.forEach { visit(it, listOfNotNull(window.title, window.packageName), null, null) } }
        if (screen.windows.isEmpty()) {
            screen.elements.forEach { e ->
                if ((query.text == null || (!e.secret && e.name.contains(query.text, true))) &&
                    (query.resourceId == null || e.resourceId?.contains(query.resourceId, true) == true) &&
                    (query.role == null || e.role.contains(query.role, true))) {
                    total++
                    if (matches.size < limit) matches += buildJsonObject {
                        put("ref", e.ref); put("role", e.role)
                        if (e.clickable) put("actionRef", e.ref)
                        if (e.editable) put("editRef", e.ref)
                        if (!e.secret) put("name", e.name)
                        e.resourceId?.let { put("resourceId", it) }
                        put("bounds", JsonArray(e.bounds.map(::JsonPrimitive)))
                        put("parents", JsonArray(emptyList()))
                        if (e.clickable) put("clickable", true)
                        if (e.editable) put("editable", true)
                    }
                }
            }
        }
        return buildJsonObject {
            put("snapshotId", screen.snapshotId)
            put("currentApp", screen.packageName ?: screen.unreadableApp)
            put("total", total)
            put("truncated", total > matches.size)
            put("matches", JsonArray(matches))
        }
    }

    /** When a node has no readable text of its own, use its descendants' text as its name (the same rule the element table uses to name clickable containers). */
    private fun descendantLabel(node: UiTreeNode): String {
        val parts = mutableListOf<String>()
        fun collect(n: UiTreeNode) {
            listOfNotNull(n.text?.takeUnless { n.secret }, n.description?.takeUnless { n.secret })
                .filter(String::isNotBlank)
                .forEach { if (it !in parts) parts += it }
            n.children.forEach(::collect)
        }
        node.children.forEach(::collect)
        return parts.joinToString(" ")
    }

    /** Overlapping regions are merged in whole-run order, so two independent messages with identical text can still be kept. */
    fun appendPage(accumulated: List<String>, page: List<String>, sticky: Set<String> = emptySet()): List<String> {
        if (page.isEmpty()) return accumulated
        val overlap = (minOf(accumulated.size, page.size) downTo 1).firstOrNull { n -> accumulated.takeLast(n) == page.take(n) } ?: 0
        if (overlap == 0) contentOverlapAppend(accumulated, page, sticky)?.let { return it }
        if (overlap == 0 && stalled(accumulated.takeLast(page.size + 2), page)) return accumulated
        return accumulated + page.drop(overlap)
    }

    fun prependPage(accumulated: List<String>, page: List<String>, sticky: Set<String> = emptySet()): List<String> {
        if (page.isEmpty()) return accumulated
        val overlap = (minOf(accumulated.size, page.size) downTo 1).firstOrNull { n -> page.takeLast(n) == accumulated.take(n) } ?: 0
        if (overlap == 0) contentOverlapPrepend(accumulated, page, sticky)?.let { return it }
        if (overlap == 0 && stalled(accumulated.take(page.size + 2), page)) return accumulated
        return page.dropLast(overlap) + accumulated
    }

    /**
     * Sticky bars at the top or bottom appear on every screen at the same height; after ordering by position into content rows they land on different rows per screen, so two screens share no two consecutive content rows and the whole screen is appended again.
     * A sticky row is a same-text row present on every screen that actually scrolled, at the same height (within [STICKY_TOL]) on each screen, and appearing once per screen. Overlap comparison skips it like a status row.
     * - Only look at screens that scrolled: the first screen, plus any screen where content other than [fixed] moved relative to the previous screen or new content appeared; with fewer than 2 such screens (short list, no scrolling, hit bottom), recognize no sticky rows,
     *   otherwise every same-position row on two screens (repeated time, "read", same-text message) would be treated as sticky and removed.
     * - Text appearing 2+ times on one screen is excluded; more than [MAX_STICKY] recognized rows are also rejected (a sticky bar would not have that many).
     * Text only on some screens, or same-text messages whose position follows scrolling, are not sticky. [pages] has one "text -> set of top positions" per screen.
     */
    fun stickyLines(pages: List<Map<String, Set<Int>>>): Set<String> {
        if (pages.size < 2) return emptySet()
        val loose = fixedLines(pages)
        val scrolled = pages.filterIndexed { i, p -> i == 0 || moved(pages[i - 1], p, loose) }
        if (scrolled.size < 2) return emptySet()
        return fixedLines(scrolled).takeIf { it.size <= MAX_STICKY }.orEmpty()
    }

    /** Text present on every screen, appearing once per screen, at the same height on every screen. */
    private fun fixedLines(pages: List<Map<String, Set<Int>>>): Set<String> {
        val first = pages.first()
        return first.keys.filterTo(HashSet()) { text ->
            pages.all { p -> p[text]?.size == 1 } &&
                first.getValue(text).any { y0 -> pages.all { p -> p[text]?.any { kotlin.math.abs(it - y0) <= STICKY_TOL } == true } }
        }
    }

    /** Whether this screen moved relative to the previous one: besides [fixed], some text is new or at a position different from the previous screen. */
    private fun moved(prev: Map<String, Set<Int>>, page: Map<String, Set<Int>>, fixed: Set<String>): Boolean =
        page.any { (text, tops) ->
            text !in fixed && (prev[text]?.let { before -> tops.all { y -> before.any { kotlin.math.abs(it - y) <= STICKY_TOL } } && tops.size == before.size } != true)
        }

    /** Keep only the first occurrence of a sticky row in the collected output; drop the same row carried in by later screens. */
    fun keepStickyOnce(lines: List<String>, sticky: Set<String>): List<String> {
        if (sticky.isEmpty()) return lines
        val seen = HashSet<String>()
        return lines.filter { l -> val t = l.trim(); t !in sticky || seen.add(t) }
    }

    private fun status(sticky: Set<String>): (String) -> Boolean = { s -> statusLine(s) || s.trim() in sticky }

    // The large title bar at the top expands/collapses while scrolling; when it expands the list is pushed down: this screen is a contiguous slice of the previous screen's range (e.g. the previous screen lacked the last row),
    // so the view did not advance. Head and tail do not line up, so the old rule appends the whole screen again and duplicates content.
    // Search only within the previous screen's range ([recent]: page.size + 2 rows of collected content near this side); the whole screen matches line by line and has at least [MIN_STALLED_LINES] non-status lines -> add no rows;
    // Do not search the whole collected content ("OK / read / 10:01" short sequences often match old content from long ago). Consecutive screens with no new content still stop via "no new content".
    private fun stalled(recent: List<String>, page: List<String>): Boolean =
        page.count { !statusLine(it) } >= MIN_STALLED_LINES && java.util.Collections.indexOfSubList(recent, page) >= 0

    // For the same bubble in a chat, "read" and the timestamp may come out in different order on two screens (sorted by y-coordinate, so a bubble that moved changes order);
    // full-line comparison finds no overlap -> the whole second screen is appended, a stretch of messages appears twice, and counting messages or finding the last one goes wrong.
    // Only when full-line comparison yields 0 do we step back: drop status lines (blank / zero-width, hh:mm, 2 chars or fewer like "read") and compare content lines only; at least 2 consecutive identical content lines count as overlap; everything else as before.
    private fun statusLine(s: String): Boolean {
        val t = s.replace("\u200B", "").trim()
        return t.length <= 2 || CLOCK.matches(t)
    }

    private fun contentOverlapAppend(accumulated: List<String>, page: List<String>, sticky: Set<String>): List<String>? {
        val st = status(sticky)
        val acc = accumulated.filterNot(st)
        val idx = page.indices.filterNot { st(page[it]) }
        val keys = idx.map { page[it] }
        val n = (minOf(acc.size, keys.size) downTo MIN_CONTENT_OVERLAP).firstOrNull { acc.takeLast(it) == keys.take(it) } ?: return null
        var cut = idx[n - 1] + 1
        // Only drop the status lines already at the end of the previous screen (order may differ); a short message like "OK" looks like a status line too, but if the previous screen lacks it, it is new content
        val seen = accumulated.takeLastWhile(st).toMutableList()
        while (cut < page.size && seen.remove(page[cut])) cut++
        return accumulated + page.drop(cut)
    }

    private fun contentOverlapPrepend(accumulated: List<String>, page: List<String>, sticky: Set<String>): List<String>? {
        val st = status(sticky)
        val acc = accumulated.filterNot(st)
        val idx = page.indices.filterNot { st(page[it]) }
        val keys = idx.map { page[it] }
        val n = (minOf(acc.size, keys.size) downTo MIN_CONTENT_OVERLAP).firstOrNull { keys.takeLast(it) == acc.take(it) } ?: return null
        var cut = idx[keys.size - n]
        val seen = accumulated.takeWhile(st).toMutableList()
        while (cut > 0 && seen.remove(page[cut - 1])) cut--
        return page.take(cut) + accumulated
    }

    private val CLOCK = Regex("""\d{1,2}:\d{2}""")
    private const val STICKY_TOL = 8
    private const val MAX_STICKY = 3
    private const val MIN_CONTENT_OVERLAP = 2
    private const val MIN_STALLED_LINES = 3
}
