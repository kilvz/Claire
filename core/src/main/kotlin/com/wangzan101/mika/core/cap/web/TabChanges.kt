package com.wangzan101.mika.core.cap.web

import com.wangzan101.mika.core.model.takeWhole

/**
 * What changed in this task's tabs before and after a web action (the page opened a new window, closed itself, or closed old tabs to make room), written as a one-line hint for the model.
 * Web tools only act on the current tab: if the current tab changes without the model knowing, it will think the click did nothing, or keep working on the wrong page.
 */
object TabChanges {
    /** [actedOn] is the tab the action happened on; [reason] gives the reason a closed tab was closed (see the tab pool). null when nothing changed. */
    fun describe(before: List<TabInfo>, after: List<TabInfo>, actedOn: String, reason: (String) -> String?): String? {
        val was = before.mapTo(HashSet()) { it.tabId }
        val now = after.associateBy { it.tabId }
        val opened = after.filter { it.tabId !in was }
        val closed = before.filter { it.tabId !in now }
        if (opened.isEmpty() && closed.isEmpty()) return null
        val current = after.firstOrNull { it.current }
        val parts = ArrayList<String>()
        for (t in opened) {
            val where = t.url.takeIf { it.isNotEmpty() && it != "about:blank" }?.let { " (${it.takeWhole(URL_CHARS)})" }.orEmpty()
            parts += "This opened a new tab ${t.tabId}$where" +
                if (t.current) " and it is now the current tab: the web_ tools act on it." else "."
        }
        for (t in closed) {
            val which = if (t.tabId == actedOn) " (the page you acted on)" else ""
            val why = when (reason(t.tabId)) {
                "limit" -> " to stay within the tab limit"
                "page_closed" -> " by the page itself"
                "crashed" -> " because it crashed"
                else -> ""
            }
            parts += "Tab ${t.tabId}$which was closed$why."
        }
        when {
            actedOn in now && current != null && current.tabId != actedOn ->
                parts += "The page you acted on stays open as tab $actedOn; switch back with web_tabs when you need it."
            actedOn !in now && current != null && opened.none { it.current } ->
                parts += "The current tab is now ${current.tabId}."
        }
        return parts.joinToString(" ")
    }

    private const val URL_CHARS = 120
}
