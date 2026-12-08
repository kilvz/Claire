package com.wangzan101.mika.core.learn.replay

import com.wangzan101.mika.core.miniapp.PageValues
import com.wangzan101.mika.core.tool.ToolIndex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**Import failed: [kind] Select a statement for the interface, [problems] are the problems detected by [RouteShareLint].*/
class RouteImportException(val kind: Kind, val problems: List<String> = emptyList()) :
    IllegalArgumentException("${kind.name}${if (problems.isEmpty()) "" else ": " + problems.joinToString("; ")}") {
    enum class Kind {
        /**Not a shared route (not JSON, missing fields, incorrect field types).*/
        NotRoute,
        /**The version in shared format is not recognized by this version.*/
        Unsupported,
        /**Recognized, but unable to pass [RouteShareLint].*/
        Invalid,
    }
}

/**
 *Export and import of routes (Settings › Remembered operation routes): Export to JSON text of [RouteShare]; parse and verify before importing,
 *After preview confirmation, switch to a route of the local machine. Just file/text transfer, without any registration form。
 */
object RouteImport {
    /**The name shown in the list and sharing: the title taken when importing, otherwise it is the original word of the template.*/
    fun displayName(r: Route): String = r.title?.takeIf { it.isNotBlank() } ?: PageValues.plain(r.template)

    /**Export: Your own usage records (success/error count, deactivation, recent usage time) will not be exported.*/
    fun export(route: Route): RouteShare = RouteShare.of(
        route.copy(successes = 0, consecutiveMisses = 0, missStep = null, disabled = false, lastUsedMs = 0L),
        displayName(route),
    )

    /**
     *Parse the text shared by others: take the first `{` to the last `}` (words transferred from chat software are often preceded and followed),
     *Go through [RouteShareLint]. Throw [RouteImportException] when failed。
     */
    fun parse(text: String, tools: ToolIndex): RouteShare {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) throw RouteImportException(RouteImportException.Kind.NotRoute)
        val body = text.substring(start, end + 1)
        val obj = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        if (obj == null || obj["route"] !is JsonObject) throw RouteImportException(RouteImportException.Kind.NotRoute)
        val schema = (obj["schema"] as? JsonPrimitive)?.intOrNull
        if (schema != null && schema != RouteShare.SCHEMA) throw RouteImportException(RouteImportException.Kind.Unsupported)
        val share = try {
            RouteShare.decode(body)
        } catch (e: IllegalArgumentException) {
            throw RouteImportException(RouteImportException.Kind.NotRoute)
        }
        val problems = RouteShareLint.check(share, tools)
        if (problems.isNotEmpty()) throw RouteImportException(RouteImportException.Kind.Invalid, problems)
        return share
    }

    /**When you accept it, a record of the local machine will be saved: new number, name and share title, and usage records starting from scratch.*/
    fun toLocal(share: RouteShare, id: String, nowMs: Long, title: String = share.title): Route = share.route.copy(
        id = id, title = title, successes = 0, consecutiveMisses = 0, missStep = null, disabled = false, lastUsedMs = nowMs,
    )

    /**When overwriting [route], use the number of the route in the confirmation box and follow the usage record of that route.*/
    fun save(store: RouteStore, route: Route, overwrite: Boolean) {
        if (overwrite) store.update(route.id) { replacing(route, listOf(it)) }
        else store.put(route)
    }

    /**Find potentially covered routes by template.*/
    fun duplicates(route: Route, existing: List<Route>): List<Route> = existing.filter { sameTemplate(it, route) }

    /**
     *The name of the saved copy: [base] If it is not occupied, use it, otherwise `base (2)`, `base (3)`...take the first empty one;
     *[base] When you already have ` (n)`, continue from the original name and do not fold it into `X (2) (2)`.。
     */
    fun copyName(base: String, taken: Collection<String>): String {
        if (base !in taken) return base
        val root = NUMBERED.matchEntire(base)?.groupValues?.get(1) ?: base
        return generateSequence(2) { it + 1 }.map { "$root ($it)" }.first { it !in taken }
    }

    private val NUMBERED = Regex("(.*) \\((\\d+)\\)")
}
