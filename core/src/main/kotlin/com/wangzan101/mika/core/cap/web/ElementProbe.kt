package com.wangzan101.mika.core.cap.web

import com.wangzan101.mika.core.net.str
import com.wangzan101.mika.core.cap.web.cdp.CdpEvaluationException
import com.wangzan101.mika.core.cap.web.cdp.CdpSession
import com.wangzan101.mika.core.screen.uistate.ScreenSnapshot
import com.wangzan101.mika.core.workspace.runSuspendCatching
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * During observation, adds accessibility information to the page script's element table through the DevTools session, then hands it to [ElementFusion] to merge.
 *
 * How node ids are obtained: the page script already keeps element references by ref, so have it hand that table over as-is (one Runtime.evaluate gets the array object,
 * one Runtime.getProperties unwraps each element's object reference), then concurrently DOM.describeNode to turn them into backendNodeIds.
 * No markers are written into the page (so neither the page's nor our own change counters fire), the whole DOM.getDocument is not fetched (several MB on large pages),
 * and coordinate hit-testing is not relied on (a hit is often the text child inside a button, and one would have to walk upwards). N describeNode calls go out at once, so only one round trip is counted.
 *
 * Afterwards: Page.getFrameTree → Accessibility.getFullAXTree(frameId) per frame (cross-origin frames and the main document are in the same target, fetched per frame);
 * for candidates only in the accessibility tree: DOM.getBoxModel for the box and DOM.getNodeForLocation to confirm they are on top;
 * for non-clickable text and images: DOMDebugger.getEventListeners to see whether there are click-type listeners.
 * The whole process is bounded by [timeoutMs]; on timeout or error it returns [Outcome.Skipped] and the caller uses the page script's result as-is.
 */
class ElementProbe(private val session: CdpSession, private val timeoutMs: Long = DEFAULT_TIMEOUT_MS) {
    // The per-call limit is a bit looser: the overall deadline fires first and abandons the whole attempt, rather than one step timing out and continuing with incomplete data
    private val callTimeoutMs = timeoutMs + 1_000
    sealed interface Outcome {
        class Fused(val result: ElementFusion.Result, val anchors: Map<String, Anchor>, val stats: String) : Outcome
        class Skipped(val reason: String) : Outcome
    }

    /**
     * For elements only in the accessibility tree, to find them again before clicking: [hits] are the node ids of the element itself and its descendants (a hit on any of them counts as hitting it),
     * [ownerId] is the node id of the containing frame element (used to convert coordinates when the box is given in frame-local coordinates).
     */
    data class Anchor(val backendId: Int, val hits: Set<Int>, val ownerId: Int?)

    /**
     * Where it was found (top-level viewport CSS pixels): [box] is the whole box, ([x],[y]) is the center of the part of the box inside the visible range (clicking it clicks there);
     * [onTop] is the hit test result, null when it cannot be determined.
     */
    data class Placed(val box: ElementFusion.Box, val onTop: Boolean?, val x: Double = box.cx, val y: Double = box.cy)

    private class Ref(val objectId: String?, val backendId: Int?, val frameId: String?)

    private class Skip(message: String) : Exception(message)

    /** [refNodes] is the expression evaluated in the page's main world that returns the array of elements in this ref table; [scale] is CSS pixels → view pixels. */
    suspend fun enrich(page: ScreenSnapshot, refNodes: String, scale: Double): Outcome {
        val started = System.nanoTime()
        return try {
            withTimeout(timeoutMs) { run(page, refNodes, scale, started) }
        } catch (e: TimeoutCancellationException) {
            Outcome.Skipped("timeout after ${timeoutMs}ms")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Outcome.Skipped(e.message ?: e.javaClass.simpleName)
        } finally {
            withContext(NonCancellable) {
                withTimeoutOrNull(RELEASE_TIMEOUT_MS) {
                    runCatching { session.send("Runtime.releaseObjectGroup", buildJsonObject { put("objectGroup", GROUP) }, timeoutMs = RELEASE_TIMEOUT_MS) }
                }
            }
        }
    }

    private suspend fun run(page: ScreenSnapshot, refNodes: String, scale: Double, started: Long): Outcome = coroutineScope {
        val frames = async { frameTree() }
        val mainAx = async { frames.await().firstOrNull()?.let { axTree(it.id) }.orEmpty() }
        val refs = refs(refNodes, page.elements.size)
        val tIds = ms(started)
        val frameList = frames.await()
        val owners = HashMap<Int, String>()
        refs.forEach { r -> if (r.backendId != null && r.frameId != null) owners[r.backendId] = r.frameId }
        // For ones where describeNode gave no frame id, ask for their frame owner per frame instead
        val known = owners.values.toSet()
        frameList.drop(1).filter { it.id !in known }.take(MAX_FRAMES).map { f ->
            async { frameOwner(f.id)?.let { it to f.id } }
        }.awaitAll().filterNotNull().forEach { (id, f) -> owners[id] = f }
        val pageIds = refs.map { it.backendId }
        val base = ElementFusion.Input(page.elements, pageIds, owners, frameList, emptyList(), scale = scale, width = page.width, height = page.height)
        val wanted = framesToRead(base, frameList)
        val ax = mainAx.await() + wanted.map { async { axTree(it) } }.awaitAll().flatten()
        val tAx = ms(started)
        val withAx = ElementFusion.Input(page.elements, pageIds, owners, frameList, ax, scale = scale, width = page.width, height = page.height)
        val candidates = ElementFusion.candidates(withAx)
        val anchors = candidates.mapNotNull { c ->
            c.node.backendId?.let { it to Anchor(it, ElementFusion.subtreeIds(ax, c.node), c.ownerId) }
        }.toMap()
        val placed = candidates.map { c ->
            async { c.node.backendId?.let { id -> place(anchors.getValue(id), ElementFusion.clip(withAx, c))?.let { id to it } } }
        }
        val heard = ElementFusion.listenerProbes(withAx).map { i ->
            async { refs[i].objectId?.let { o -> if (listens(o)) refs[i].backendId else null } }
        }
        val boxes = placed.awaitAll().filterNotNull()
        val listeners = heard.awaitAll().filterNotNull().toSet()
        val input = ElementFusion.Input(
            page.elements, pageIds, owners, frameList, ax,
            boxes = boxes.associate { it.first to it.second.box },
            onTop = boxes.mapNotNull { (id, p) -> p.onTop?.let { id to it } }.toMap(),
            listeners = listeners, scale = scale, width = page.width, height = page.height,
        )
        val result = ElementFusion.fuse(input)
        val refAnchors = result.backendIds.filterKeys { result.origins[it] == ElementFusion.Origin.AX }
            .mapNotNull { (ref, id) -> anchors[id]?.let { ref to it } }.toMap()
        val stats = "els=${page.elements.size} matched=${pageIds.count { it != null }} frames=${frameList.size}/${wanted.size + 1} " +
            "ax=${ax.size} candidates=${candidates.size} added=${refAnchors.size} listeners=${listeners.size} omitted=${result.omitted} " +
            "ms(ids=$tIds ax=$tAx total=${ms(started)})"
        Outcome.Fused(result, refAnchors, stats)
    }

    /** The main document and frames inside cross-origin placeholders come first, at most [MAX_FRAMES] (excluding the main document). */
    private fun framesToRead(input: ElementFusion.Input, frames: List<ElementFusion.Frame>): List<String> {
        val behind = HashSet<String>()
        input.pageIds.forEachIndexed { i, id -> if (id != null && input.page[i].role == "frame") input.owners[id]?.let(behind::add) }
        val parent = frames.associate { it.id to it.parent }
        fun underPlaceholder(f: String): Boolean {
            var cur: String? = f
            var hops = 0
            while (cur != null && hops++ < 32) {
                if (cur in behind) return true
                cur = parent[cur]
            }
            return false
        }
        val rest = frames.drop(1).map { it.id }
        return (rest.filter(::underPlaceholder) + rest.filterNot(::underPlaceholder)).take(MAX_FRAMES)
    }

    private suspend fun refs(expression: String, expected: Int): List<Ref> = coroutineScope {
        val r = session.send(
            "Runtime.evaluate",
            buildJsonObject {
                put("expression", expression)
                put("returnByValue", false)
                put("objectGroup", GROUP)
                put("silent", true)
            },
            timeoutMs = callTimeoutMs,
        )
        (r["exceptionDetails"] as? JsonObject)?.let { throw CdpEvaluationException(it) }
        val arr = (r["result"] as? JsonObject)?.str("objectId") ?: throw Skip("page script has no ref table")
        val props = session.send(
            "Runtime.getProperties",
            buildJsonObject { put("objectId", arr); put("ownProperties", true) },
            timeoutMs = callTimeoutMs,
        )["result"] as? JsonArray ?: throw Skip("ref table unreadable")
        val byIndex = HashMap<Int, String?>()
        for (p in props) {
            val o = p as? JsonObject ?: continue
            val i = o.str("name")?.toIntOrNull() ?: continue
            byIndex[i] = (o["value"] as? JsonObject)?.takeIf { it.str("subtype") == "node" }?.str("objectId")
        }
        if (byIndex.size != expected) throw Skip("ref table has ${byIndex.size} entries, page tree has $expected")
        (0 until expected).map { i ->
            async {
                val oid = byIndex[i] ?: return@async Ref(null, null, null)
                val node = runSuspendCatching {
                    session.send("DOM.describeNode", buildJsonObject { put("objectId", oid) }, timeoutMs = callTimeoutMs)["node"] as? JsonObject
                }.getOrNull()
                Ref(oid, node?.int("backendNodeId"), node?.str("frameId"))
            }
        }.awaitAll()
    }

    private suspend fun frameTree(): List<ElementFusion.Frame> {
        val tree = session.send("Page.getFrameTree", timeoutMs = callTimeoutMs)["frameTree"] as? JsonObject ?: return emptyList()
        return parseFrameTree(tree)
    }

    private suspend fun frameOwner(frameId: String): Int? = runSuspendCatching {
        session.send("DOM.getFrameOwner", buildJsonObject { put("frameId", frameId) }, timeoutMs = callTimeoutMs).int("backendNodeId")
    }.getOrNull()

    private suspend fun axTree(frameId: String): List<ElementFusion.AxNode> = runCatching {
        val nodes = session.send("Accessibility.getFullAXTree", buildJsonObject { put("frameId", frameId) }, timeoutMs = callTimeoutMs)["nodes"] as? JsonArray
        parseAxTree(nodes.orEmpty().mapNotNull { it as? JsonObject }, frameId)
    }.getOrElse { if (it is CancellationException) throw it else emptyList() }

    private suspend fun listens(objectId: String): Boolean = runSuspendCatching {
        val l = session.send("DOMDebugger.getEventListeners", buildJsonObject { put("objectId", objectId) }, timeoutMs = callTimeoutMs)["listeners"] as? JsonArray
        l.orEmpty().any { (it as? JsonObject)?.str("type") in POINTER_EVENTS }
    }.getOrElse { if (it is CancellationException) throw it else false }

    /**
     * Fetches the box and runs a hit test (the click point is the center of the part of the box visible within [clip]). If understanding the coordinates as top-level viewport coordinates misses, and the element is inside a frame,
     * try once more with "frame-local coordinates + top-left corner of the frame's content area": different kernel versions may give nodes inside frames coordinates in different systems.
     */
    suspend fun place(anchor: Anchor, clip: ElementFusion.Box? = null): Placed? {
        val box = boxOf(anchor.backendId) ?: return null
        val at = visibleCenter(box, clip)
        if (anchor.hits.isEmpty()) return Placed(box, null, at?.first ?: box.cx, at?.second ?: box.cy)
        val hit = at?.let { hitAt(it) }
        if (at != null && hit != null && hit in anchor.hits) return Placed(box, true, at.first, at.second)
        val owner = anchor.ownerId?.let { boxOf(it, content = true) }
        if (owner != null) {
            val shifted = ElementFusion.Box(box.l + owner.l, box.t + owner.t, box.r + owner.l, box.b + owner.t)
            val at2 = visibleCenter(shifted, clip)
            val again = at2?.let { hitAt(it) }
            if (at2 != null && again != null && again in anchor.hits) return Placed(shifted, true, at2.first, at2.second)
        }
        return Placed(box, if (hit == null) null else false, at?.first ?: box.cx, at?.second ?: box.cy)
    }

    /**
     * Finds an accessibility-tree-only element again before clicking: first scroll it into the viewport (a DOM command, not a wheel), then fetch the box;
     * for ones inside a frame, the click point is the center of the part of the box visible within the frame's content area. Null when the element no longer exists.
     */
    suspend fun locate(anchor: Anchor): Placed? = withTimeoutOrNull(LOCATE_TIMEOUT_MS) {
        runCatching { session.send("DOM.scrollIntoViewIfNeeded", buildJsonObject { put("backendNodeId", anchor.backendId) }, timeoutMs = LOCATE_TIMEOUT_MS) }
            .onFailure { if (it is CancellationException) throw it }
        runCatching { place(anchor, anchor.ownerId?.let { boxOf(it, content = true) }) }.getOrElse { if (it is CancellationException) throw it else null }
    }

    private suspend fun boxOf(backendId: Int, content: Boolean = false): ElementFusion.Box? = runSuspendCatching {
        val model = session.send("DOM.getBoxModel", buildJsonObject { put("backendNodeId", backendId) }, timeoutMs = callTimeoutMs)["model"] as? JsonObject
        quadBox(model?.get(if (content) "content" else "border") as? JsonArray)
    }.getOrElse { if (it is CancellationException) throw it else null }

    private fun visibleCenter(box: ElementFusion.Box, clip: ElementFusion.Box?): Pair<Double, Double>? {
        val l = max(box.l, clip?.l ?: box.l)
        val t = max(box.t, clip?.t ?: box.t)
        val r = min(box.r, clip?.r ?: box.r)
        val b = min(box.b, clip?.b ?: box.b)
        return if (r <= l || b <= t) null else (l + r) / 2 to (t + b) / 2
    }

    private suspend fun hitAt(at: Pair<Double, Double>): Int? {
        return runSuspendCatching {
            session.send(
                "DOM.getNodeForLocation",
                buildJsonObject {
                    put("x", at.first.roundToInt())
                    put("y", at.second.roundToInt())
                    put("includeUserAgentShadowDOM", false)
                },
                timeoutMs = callTimeoutMs,
            ).int("backendNodeId")
        }.getOrElse { if (it is CancellationException) throw it else null }
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 1_500L
        const val LOCATE_TIMEOUT_MS = 1_000L
        private const val RELEASE_TIMEOUT_MS = 300L
        /** At most this many frames' accessibility trees are read, excluding the main document. */
        const val MAX_FRAMES = 12
        private const val GROUP = "mika-elements"
        private val POINTER_EVENTS = setOf("click", "mousedown", "mouseup", "pointerdown", "pointerup", "touchstart", "touchend")

        /** `Page.getFrameTree`'s frameTree → a pre-order frame list with the main document first. */
        fun parseFrameTree(tree: JsonObject): List<ElementFusion.Frame> {
            val out = ArrayList<ElementFusion.Frame>()
            fun walk(t: JsonObject, parent: String?, depth: Int) {
                if (depth > 32) return
                val f = t["frame"] as? JsonObject ?: return
                val id = f.str("id") ?: return
                out += ElementFusion.Frame(id, f.str("parentId") ?: parent)
                (t["childFrames"] as? JsonArray).orEmpty().forEach { c -> (c as? JsonObject)?.let { walk(it, id, depth + 1) } }
            }
            walk(tree, null, 0)
            return out
        }

        /** `Accessibility.getFullAXTree`'s nodes → [ElementFusion.AxNode], with order recomputed depth-first by childIds (independent of the returned order). */
        fun parseAxTree(nodes: List<JsonObject>, frameId: String): List<ElementFusion.AxNode> {
            val byId = LinkedHashMap<String, JsonObject>()
            for (n in nodes) n.str("nodeId")?.let { byId[it] = n }
            val parentOf = HashMap<String, String>()
            for ((id, n) in byId) {
                n.str("parentId")?.let { parentOf[id] = it }
                (n["childIds"] as? JsonArray).orEmpty().forEach { c -> (c as? JsonPrimitive)?.contentOrNull?.let { parentOf.putIfAbsent(it, id) } }
            }
            val order = LinkedHashMap<String, Int>()
            val roots = byId.keys.filter { parentOf[it]?.let(byId::containsKey) != true }
            for (root in roots) {
                val stack = ArrayDeque(listOf(root))
                while (stack.isNotEmpty()) {
                    val id = stack.removeLast()
                    if (id in order || id !in byId) continue
                    order[id] = order.size
                    val kids = (byId.getValue(id)["childIds"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    for (k in kids.asReversed()) stack.addLast(k)
                }
            }
            return order.keys.map { id ->
                val n = byId.getValue(id)
                ElementFusion.AxNode(
                    id = id,
                    parent = parentOf[id],
                    frameId = n.str("frameId") ?: frameId,
                    order = order.getValue(id),
                    backendId = n.int("backendDOMNodeId"),
                    role = ((n["role"] as? JsonObject)?.get("value") as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    name = ((n["name"] as? JsonObject)?.get("value") as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    ignored = (n["ignored"] as? JsonPrimitive)?.booleanOrNull == true,
                    states = states(n["properties"] as? JsonArray),
                )
            }
        }

        // Property names that are boolean true, tristate true/mixed, or whose token is not false
        private fun states(props: JsonArray?): Set<String> {
            val out = HashSet<String>()
            for (p in props.orEmpty()) {
                val o = p as? JsonObject ?: continue
                val name = o.str("name") ?: continue
                val v = (o["value"] as? JsonObject)?.get("value") as? JsonPrimitive ?: continue
                val on = v.booleanOrNull ?: v.contentOrNull?.let { it.isNotEmpty() && it != "false" && it != "undefined" } ?: false
                if (on) out += name
            }
            return out
        }

        /** The four corners (x1,y1,…,x4,y4) → the enclosing rectangle. */
        fun quadBox(q: JsonArray?): ElementFusion.Box? {
            val v = q?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull } ?: return null
            if (v.size < 8) return null
            val xs = listOf(v[0], v[2], v[4], v[6])
            val ys = listOf(v[1], v[3], v[5], v[7])
            return ElementFusion.Box(xs.min(), ys.min(), xs.max(), ys.max())
        }

        private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull

        private fun ms(since: Long) = (System.nanoTime() - since) / 1_000_000
    }
}
