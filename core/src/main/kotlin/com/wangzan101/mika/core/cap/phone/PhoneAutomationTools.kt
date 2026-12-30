package com.wangzan101.mika.core.cap.phone

import com.wangzan101.mika.core.model.Part
import com.wangzan101.mika.core.screen.observation.Untrusted
import com.wangzan101.mika.core.prompt.Prompts
import com.wangzan101.mika.core.tool.Args
import com.wangzan101.mika.core.tool.Risk
import com.wangzan101.mika.core.tool.ToolContext
import com.wangzan101.mika.core.tool.ToolDef
import com.wangzan101.mika.core.tool.ToolExecution
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.core.tool.int
import com.wangzan101.mika.core.tool.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import com.wangzan101.mika.core.screen.uistate.session

/** Queries the current accessibility tree by text, resource ID or widget type without taking a screenshot; results keep parent/child hints. */
internal object PhoneQuery : PhoneTool {
    override val verb = Verb.Query
    override val risk = Risk.Read
    override val label = "Find screen control"
    override val def = ToolDef("phone_query", Prompts.tool("phone_query"), mapOf(
        "text" to str("Case-insensitive text or accessibility description to find."),
        "resourceId" to str("Full or partial Android resource ID to find."),
        "role" to str("Full or partial accessibility class or role to find."),
        "limit" to int("Maximum results, default 30.", 1, 100),
    ))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution {
        val read = ctx.session.observe(withImage = false, recordFrame = false)
        val snapshot = ctx.session.lastSnapshot!!
        val query = PhoneAutomationEngine.Query(a.str("text", max = 200), a.str("resourceId", max = 200), a.str("role", max = 100))
        val found = PhoneAutomationEngine.find(snapshot, query, a.int("limit", 1, 100) ?: 30)
        return read.with(content = JsonObject(mapOf("ok" to JsonPrimitive(true)) + found))
    }
}

/** Collects text across multiple screens in one go. Each scroll still goes through the sub-action entry point, so cancellation, state recording and action results match a single step. */
internal object PhoneCollect : PhoneTool {
    override val verb = Verb.Collect
    override val risk = Risk.Write
    override val composite = true
    override val label = "Collect screens"
    override val def = ToolDef("phone_collect", Prompts.tool("phone_collect"), mapOf(
        "direction" to str("Direction of newer content: up or down.", listOf("up", "down")),
        "pages" to int("Maximum screens to inspect, 1-30 (default 10).", 1, 30),
        "maxItems" to int("Maximum lines to return, 1-1000 (default 300).", 1, 1000),
        "fromY" to int("Top of the content area, normalized 0-999 (default 50).", 0, 999),
        "toY" to int("Bottom of the content area, normalized 0-999 (default 950).", 0, 999),
    ), listOf("direction"))

    override suspend fun execute(a: Args, ctx: ToolContext): ToolExecution = ctx.session.textOnly { collect(a, ctx) }

    private suspend fun collect(a: Args, ctx: ToolContext): ToolExecution {
        val direction = a.str("direction")!!
        if (direction !in setOf("up", "down")) return failure("invalid_direction")
        val pages = a.int("pages", 1, 30) ?: 10
        val maxItems = a.int("maxItems", 1, 1000) ?: 300
        val fromY = a.int("fromY", 0, 999) ?: 50
        val toY = a.int("toY", 0, 999) ?: 950
        if (fromY >= toY) return failure("invalid_region")
        val sub = ctx.sub ?: return failure("actions_unavailable")
        var collected = emptyList<String>()
        var app: String? = null
        var inspected = 0
        var scrolled = 0
        var noNewPages = 0
        var stopped = "page_limit"
        var finalScreen: JsonObject? = null
        val pageTops = mutableListOf<Map<String, Set<Int>>>()   // Height where each row of text appears on each screen, used to recognize sticky rows
        var scrolledScreen: JsonObject? = null // When the previous scroll result already carries the whole screen, use this screen directly instead of reading it a second time
        for (page in 0 until pages) {
            val content = scrolledScreen
                ?: sub.run(Part.ToolCall("${ctx.callId}.read${page + 1}", "phone_list_elements", "{}")).content
            scrolledScreen = null
            if (content["ok"] != JsonPrimitive(true)) {
                stopped = (content["error"] as? JsonPrimitive)?.contentOrNull ?: "read_failed"
                break
            }
            val ocrReadable = (content["visibleText"] as? JsonArray)?.isNotEmpty() == true
            if (content["protected"] == JsonPrimitive(true) ||
                !ocrReadable && (content["readable"] == JsonPrimitive(false) || content["imageReason"] != null)) {
                stopped = "screen_needs_review"
                break
            }
            val currentApp = (content["currentApp"] as? JsonPrimitive)?.contentOrNull
            if (page == 0) {
                if (currentApp == null) { stopped = "no_app_open"; break }
                app = currentApp
            }
            else if (app != null && currentApp != app) { stopped = "app_switched"; break }
            val entries = pageEntries(content, fromY, toY)
            val lines = entries.map(PageLine::text)
            pageTops += entries.groupBy(PageLine::text, PageLine::top).mapValues { it.value.toSet() }
            val sticky = PhoneAutomationEngine.stickyLines(pageTops)
            val before = collected.size
            collected = if (direction == "down") PhoneAutomationEngine.appendPage(collected, lines, sticky)
            else PhoneAutomationEngine.prependPage(collected, lines, sticky)
            inspected++
            finalScreen = content
            noNewPages = if (collected.size == before) noNewPages + 1 else 0
            if (collected.size >= maxItems) { stopped = "item_limit"; break }
            if (noNewPages >= 2) { stopped = "no_new_content"; break }
            if (page == pages - 1) break
            val scroll = sub.run(Part.ToolCall("${ctx.callId}.scroll${page + 1}", "phone_scroll", buildJsonObject {
                put("direction", direction); put("amount", 3)
            }.toString()))
            // Some app views mark a node as scrollable but reject the accessibility scroll action.
            // A gesture at the center of the requested content area is the equivalent manual fallback.
            val effectiveScroll = if (scroll.content["ok"] == JsonPrimitive(true) ||
                (scroll.content["error"] as? JsonPrimitive)?.contentOrNull != "action_failed") scroll
            else sub.run(Part.ToolCall("${ctx.callId}.scroll${page + 1}.gesture", "phone_scroll", buildJsonObject {
                put("direction", direction); put("amount", 3)
                put("x", 500); put("y", (fromY + toY) / 2)
            }.toString()))
            if (effectiveScroll.content["ok"] != JsonPrimitive(true)) {
                stopped = (effectiveScroll.content["error"] as? JsonPrimitive)?.contentOrNull ?: "scroll_failed"
                break
            }
            scrolled++
            scrolledScreen = ScrolledScreen.asRead(effectiveScroll.content)
        }
        // Sticky rows are carried in on every screen; keep only the first occurrence in the output
        val output = PhoneAutomationEngine.keepStickyOnce(collected, PhoneAutomationEngine.stickyLines(pageTops)).take(maxItems)
        val joined = output.joinToString("\n")
        return ToolExecution(buildJsonObject {
            put("ok", inspected > 0)
            if (inspected == 0) put("error", stopped)
            put("currentApp", app)
            put("pagesInspected", inspected)
            put("scrolls", scrolled)
            put("items", output.size)
            put("stoppedBecause", stopped)
            // Stopped only at the pages limit with new content still on the last screen: the list likely isn't at the end. Only tell the model this and how to keep reading, without changing the reading method
            if (stopped == "page_limit" && noNewPages == 0) put("pageLimitNote",
                "Stopped after $pages screens because of the pages limit; the list may continue. " +
                    "Call phone_collect again (it continues from the current screen) or with a larger pages value to read the rest.")
            // Stopped at the item limit: the stopping screen just added new rows, so the list likely has more; this screen only took up to the limit, and reading again would re-read the whole screen
            if (stopped == "item_limit") put("itemLimitNote",
                "Stopped after $maxItems items because of the maxItems limit; the list may continue. " +
                    "Call phone_collect again (it continues from the current screen, so rows already read on it will appear again) " +
                    "or with a larger maxItems value to read the rest.")
            put("truncated", collected.size > maxItems || joined.length > 49_000)
            put("text", Untrusted.wrapWithin(joined, 50_000))
            finalScreen?.get("snapshotId")?.let { put("snapshotId", it) }
        })
    }

    internal data class PageLine(val text: String, val top: Int, val bottom: Int, val left: Int)

    /** Text rows within this screen region (sorted by position, duplicate positions removed), with positions; sticky-row detection uses the same extraction. */
    internal fun pageEntries(content: JsonObject, fromY: Int, toY: Int): List<PageLine> {
        val out = mutableListOf<PageLine>()
        fun add(value: String?, bounds: JsonArray?) {
            val text = value?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
            if (text.isEmpty()) return
            val top = (bounds?.getOrNull(1) as? JsonPrimitive)?.intOrNull ?: 0
            val bottom = (bounds?.getOrNull(3) as? JsonPrimitive)?.intOrNull ?: 999
            val left = (bounds?.getOrNull(0) as? JsonPrimitive)?.intOrNull ?: 0
            if (bottom >= fromY && top <= toY) out += PageLine(text, top, bottom, left)
        }
        fun visit(node: JsonObject) {
            val bounds = node["bounds"] as? JsonArray
            if (node["secret"] != JsonPrimitive(true)) {
                for (key in listOf("text", "description")) {
                    add((node[key] as? JsonPrimitive)?.contentOrNull, bounds)
                }
            }
            (node["children"] as? JsonArray)?.forEach { (it as? JsonObject)?.let(::visit) }
        }
        val windows = content["tree"] as? JsonArray
        if (windows != null) windows.forEach { window ->
            ((window as? JsonObject)?.get("nodes") as? JsonArray)?.forEach { (it as? JsonObject)?.let(::visit) }
        }
        if (out.isEmpty()) (content["elements"] as? JsonArray)?.forEach { element ->
            val obj = element as? JsonObject ?: return@forEach
            if (obj["secret"] != JsonPrimitive(true)) add((obj["name"] as? JsonPrimitive)?.contentOrNull, boundsFromCenter(obj))
        }
        // OCR only covers text missing from the tree; merge it with the tree text by screen position, so group chats don't end up with all the supplemental messages at the end.
        (content["visibleText"] as? JsonArray)?.forEach { entry ->
            val obj = entry as? JsonObject ?: return@forEach
            add((obj["text"] as? JsonPrimitive)?.contentOrNull, obj["bounds"] as? JsonArray)
        }
        val sorted = out.sortedWith(compareBy(PageLine::top, PageLine::left))
        return sorted.filterIndexed { index, line ->
            val previous = sorted.getOrNull(index - 1)
            previous == null || previous.text != line.text || minOf(previous.bottom, line.bottom) <= maxOf(previous.top, line.top)
        }
    }

    /** Rebuilds bounds=[l,t,r,b] (0–999) from an element list's center+size, so the fallback path can reuse the unified position-merging logic. */
    private fun boundsFromCenter(obj: JsonObject): JsonArray? {
        val c = obj["center"] as? JsonObject
        val s = obj["size"] as? JsonArray
        val cx = (c?.get("x") as? JsonPrimitive)?.intOrNull
        val cy = (c?.get("y") as? JsonPrimitive)?.intOrNull
        val w = (s?.getOrNull(0) as? JsonPrimitive)?.intOrNull
        val h = (s?.getOrNull(1) as? JsonPrimitive)?.intOrNull
        if (cx == null || cy == null || w == null || h == null) return null
        return JsonArray(listOf(JsonPrimitive(cx - w / 2), JsonPrimitive(cy - h / 2), JsonPrimitive(cx + w / 2), JsonPrimitive(cy + h / 2)))
    }

    private fun failure(error: String) = ToolExecution(buildJsonObject { put("ok", false); put("error", error) })
}
