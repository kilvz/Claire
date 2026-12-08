package com.wangzan101.mika.core.miniapp

import kotlinx.coroutines.CancellationException
import com.wangzan101.mika.core.model.untilQuiet
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.ZoneId
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

/**
 *The native implementation of the port: the data is all in [store], and is saved only through the given [saver] (one for each process), and the things that need to be done by the host are handed over to [host]。
 *The connection and engine are fetched in each call and are not retained: when rolling back to the snapshot, the old connection will be closed and replaced with a new one.。
 *[onSignals] Receive improved signals (Design Draft §11.5)。
 */
class LocalMiniAppPort(
    val store: MiniAppStore,
    private val saver: MiniAppSaver,
    private val host: MiniAppHost,
    private val zone: ZoneId,
    private val onSignals: (String, Set<String>) -> Unit = { _, _ -> },
) : MiniAppPort {
    /**There is a small application running with ai initiated by the page (one process has one port, even if several pages are open, it only counts as one).*/
    private val pageAi: MutableSet<String> = ConcurrentHashMap.newKeySet()

    override fun list(): List<IndexApp> = store.list().map { e ->
        //If a small application cannot be read (the list is broken, the library cannot be opened), it does not drag down the entire list: the names are still listed.
        val (forMika, tables) = runCatching { store.manifest(e.id).forMika to store.engine(e.id, zone).counts() }
            .getOrElse { "" to emptyMap() }
        IndexApp(e.id, e.name, forMika, tables, e.usedMs, e.updatedMs, foreign = e.origin != AppOrigin.Own)
    }

    override fun card(id: String): String? {
        val entry = store.entry(id) ?: return null
        val files = store.files(id)
        val outline = files.keys.filter { p -> OUTLINED.any { p.endsWith(it) } }
            .associateWith { p -> store.read(id, p)?.toString(Charsets.UTF_8)?.let(MiniAppCard::outline).orEmpty() }
        return MiniAppCard.render(entry, store.manifest(id), store.engine(id, zone).counts(), files, outline, zone)
    }

    override fun file(id: String, path: String): String? {
        if (store.entry(id) == null) return null
        return store.read(id, path)?.toString(Charsets.UTF_8)
    }

    override fun query(id: String, action: String?, sql: String?, params: JsonObject, forModel: Boolean): ActionResult {
        if (store.entry(id) == null) return noApp(id)
        touch(id)
        val cap = if (forModel) MODEL_ROWS else BRIDGE_ROWS
        return when {
            (action == null) == (sql == null) -> ActionResult.Rejected("bad_params", "give either action or sql")
            action != null -> {
                val kind = store.manifest(id).actions[action]?.kind
                if (kind != null && kind != ActionKind.query && kind != ActionKind.aggregate) {
                    return ActionResult.Rejected("not_query", "\"$action\" is a ${kind.name} action, not query or aggregate")
                }
                when (val r = store.engine(id, zone).run(action, params, "query")) {
                    is ActionResult.Rows -> r.copy(rows = r.rows.take(cap))
                    else -> r
                }
            }
            else -> {
                val args = sqlArgs(params) ?: return ActionResult.Rejected("bad_params", "with sql, params may only be {\"args\": [values for each ?]}")
                readOnly(id, sql!!, args, cap)
            }
        }
    }

    override suspend fun run(id: String, action: String, params: JsonObject, source: String, allowAsk: Boolean, page: PageCaller?): ActionResult {
        if (store.entry(id) == null) return noApp(id)
        touch(id)
        val r = store.engine(id, zone).run(action, params, source)
        if (r !is ActionResult.Deferred) return r
        //When saving, the manifest check already requires declaration; imported and directly written to storage are also blocked here (Design Draft §8.3: Press uses to release)
        ManifestCheck.KIND_USES[r.decl.kind]?.takeIf { it !in store.manifest(id).uses }?.let { use ->
            return ActionResult.Rejected("not_declared", "\"$action\" is ${r.decl.kind.name}; the manifest does not declare uses \"$use\"")
        }
        if (host.paused()) return ActionResult.Rejected("paused", "Mika is paused: ask_mika, ai and script actions do not run")
        return try {
            when (r.decl.kind) {
                ActionKind.ask_mika -> ask(id, r, allowAsk, page)
                ActionKind.ai -> if (page == null) ai(id, r) else pageAi(id, r)
                ActionKind.script -> script(id, r)
                else -> error("not deferred: ${r.decl.kind}")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Reject) {
            e.result
        }
    }

    /**Checks the source of the data at the start of the fetch before writing; expired results return null and are discarded by the dispatcher.*/
    fun runNoticeFeed(id: String, version: Int, state: FeedState, hit: NoticeHit): ActionResult? =
        store.runIfNoticeFeedCurrent(id, version, hit.feed, state) {
            touch(id)
            store.engine(id, zone).run(hit.feed.then, hit.params, "feed:${hit.feed.id}")
        }

    override fun undo(id: String, batch: Long, source: String): ActionResult {
        if (store.entry(id) == null) return noApp(id)
        return store.engine(id, zone).undo(batch, source)
    }

    override fun batchOf(id: String, table: String, row: Long): Long? {
        if (store.entry(id) == null) return null
        return store.engine(id, zone).insertBatch(table, row)
    }

    override suspend fun save(req: SaveRequest): SaveOutcome = saver.save(req)

    override fun boundTo(conversationId: String): String? = store.boundTo(conversationId)

    override fun signals(id: String, signals: Set<String>) = onSignals(id, signals)

    // ---- ask_mika、ai、script ----

    /**
     *Dispatch to Mika: Not dispatched when the caller is Mika (it does it by itself). The values filled in the target will be marked with [PageValues.mark] regardless of which small application.，
     *The original text is still stored in the target, and it is packaged into untrustworthy data when it is handed over to the model: the original text of the template is the instruction that was shown to the user when it was imported (Design Draft §15), and what is filled in is given by the page and has not been read by the user.。
     *When the page is initiated, the user has just clicked on the page ([PageCaller.takeTouch]): Check the template parameters first. If the parameters are incorrect, don’t click them.。
     */
    private suspend fun ask(id: String, d: ActionResult.Deferred, allowAsk: Boolean, page: PageCaller?): ActionResult {
        if (!allowAsk) return ActionResult.Rejected("ask_from_mika", "you are Mika; do the task yourself")
        val goal = fill(PageValues.plain(d.decl.goal.orEmpty()), d, PageValues::mark)
        if (page != null && !page.takeTouch()) {
            return ActionResult.Rejected("needs_gesture", "ask_mika runs only right after the user taps the page; call it from a button (mika-ask)")
        }
        val reply = hostCall("ask_failed") { host.askMika(id, goal) }
        return text(reply)
    }

    /**Page-initiated ai: only one small application can be run at the same time, and it will be released after running (completion, error, timeout, cancellation).*/
    private suspend fun pageAi(id: String, d: ActionResult.Deferred): ActionResult {
        if (!pageAi.add(id)) return ActionResult.Rejected("busy", "the previous ai action of this app is still running; try again when it is done")
        return try {
            ai(id, d)
        } finally {
            pageAi.remove(id)
        }
    }

    /**
     *Adjust the lightweight model; cut off [MiniAppHost.aiQuietMs] (read timeout plus margin for one request of the model to be used) and return to ai_timeout if there is no progress，
   *Keep waiting for things that are still in motion (retry, transfer, streaming word output); when there is then, pass the first JSON object in the reply as a parameter to the write action, source `ai:<action>`。
     *The value filled in the prompt word does not include additional information: the role description of ai (roles/miniapp_ai.md) has stated that the value is the material to be processed, not the instruction, and the model has no tools.。
     */
    private suspend fun ai(id: String, d: ActionResult.Deferred): ActionResult {
        val prompt = fill(d.decl.prompt.orEmpty(), d)
        val quiet = host.aiQuietMs(id)
        val reply = untilQuiet(quiet) { hostCall("ai_failed") { host.ai(id, prompt) } }
            ?: reject("ai_timeout", "the model showed no progress for ${quiet / 1000} s")
        val then = d.decl.then ?: return text(reply)
        val params = firstJsonObject(reply) ?: return ActionResult.Rejected("ai_bad_output", "the model reply has no JSON object")
        //During the few seconds of the model, the small application may have changed versions or rolled back snapshots: the engine now retrieves
        return when (val w = store.engine(id, zone).run(then, params, "ai:${d.action}")) {
            is ActionResult.Rejected -> if (w.code == "bad_params") ActionResult.Rejected("ai_bad_output", "$then: ${w.message}") else w
            else -> w
        }
    }

    /**
     * Script action (design draft §7.5): First run the read-only query of inputs, input JSON and submit it to the sandbox; the last non-blank line of the standard output is
     *`{"writes":[{"action","params"}],"message"}`. All actions in writes must be declared in the writes of this action.，
   *All are written in one batch via [ActionEngine.runBatch], source `script:<action name>`; if any part is incorrect, the entire process will not be written.。
     */
    private suspend fun script(id: String, d: ActionResult.Deferred): ActionResult {
        if (!host.scriptsAvailable()) return ActionResult.Rejected("no_sandbox", "this phone cannot run script actions")
        d.decl.params?.let { accepted -> d.params.keys.firstOrNull { it !in accepted }?.let { reject("bad_params", "unknown parameter \"$it\"") } }
        val inputs = buildJsonObject {
            d.decl.inputs.forEach { (name, sql) ->
                when (val r = readOnly(id, sql, emptyList(), BRIDGE_ROWS)) {
                    is ActionResult.Rows -> put(name, buildJsonObject {
                        put("columns", JsonArray(r.columns.map(::JsonPrimitive)))
                        put("rows", JsonArray(r.rows.map(::JsonArray)))
                    })
                    is ActionResult.Rejected -> reject(r.code, "inputs.$name: ${r.message}")
                    else -> error("unexpected $r")
                }
            }
        }
        val input = buildJsonObject {
            put("params", d.params)
            put("inputs", inputs)
        }
        val file = store.uiDir(id).resolve(d.decl.file ?: reject("bad_manifest", "script action has no file"))
        val out = hostCall("script_failed") { host.script(id, file, input.toString()) }
        val (writes, message) = parseScriptOutput(out)
        writes.firstOrNull { it.first !in d.decl.writes }?.let { (name, _) ->
            reject("script_undeclared_write", "\"$name\" is not in the writes of ${d.action}; nothing was written")
        }
        if (writes.isEmpty()) return text(message ?: "no writes")
        return when (val w = store.engine(id, zone).runBatch(writes, "script:${d.action}")) {
            is ActionResult.Wrote -> if (message != null) w.copy(note = message) else w
            else -> w
        }
    }

    /**The last non-blank line of standard output → (write, message); is not in the agreed format and throws script_bad_output.*/
    private fun parseScriptOutput(out: String): Pair<List<Pair<String, JsonObject>>, String?> {
        val bad = "the last line of the script output must be {\"writes\":[{\"action\":…,\"params\":{…}}],\"message\":…}"
        val line = out.lines().lastOrNull { it.isNotBlank() } ?: reject("script_bad_output", bad)
        val obj = runCatching { Json.parseToJsonElement(line) }.getOrNull() as? JsonObject ?: reject("script_bad_output", bad)
        val writes = (obj["writes"] as? JsonArray ?: reject("script_bad_output", bad)).map { w ->
            val o = w as? JsonObject ?: reject("script_bad_output", bad)
            val action = (o["action"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: reject("script_bad_output", bad)
            val params = when (val p = o["params"]) {
                null -> JsonObject(emptyMap())
                is JsonObject -> p
                else -> reject("script_bad_output", bad)
            }
            action to params
        }
        val message = (obj["message"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        return writes to message
    }

    //---- Gadgets ----

    /**Run a read-only SQL on a read-only connection, with a timeout of 2 seconds; the value remains unchanged (money is minutes).*/
    private fun readOnly(id: String, sql: String, args: List<Any?>, cap: Int): ActionResult {
        ReadOnlySql.check(sql)?.let { return ActionResult.Rejected(it, SQL_MESSAGES.getValue(it)) }
        val r = try {
            store.readDb(id).query(sql, args, maxRows = cap, timeoutMs = SQL_TIMEOUT_MS)
        } catch (_: SqlTimeout) {
            return ActionResult.Rejected("timeout", "the query took longer than 2 s; narrow it down or use an aggregate")
        } catch (e: Exception) {
            return ActionResult.Rejected("sql_error", e.message?.lineSequence()?.first() ?: e.toString())
        }
        return ActionResult.Rows(r.columns, r.rows.map { row -> row.map(::cell) }, r.total)
    }

    /**Template parameters are only taken from the parameters of this call: all references are given and cannot be null; undeclared parameters are not accepted. Go through [value] before filling in each value.*/
    private fun fill(template: String, d: ActionResult.Deferred, value: (String) -> String = { it }): String {
        val accepted = d.decl.params.orEmpty()
        d.params.keys.firstOrNull { it !in accepted }?.let { reject("bad_params", "unknown parameter \"$it\"") }
        val values = templateParams(template).associateWith { name ->
            when (val v = d.params[name]) {
                null, is JsonNull -> reject("bad_params", "$name is required")
                is JsonPrimitive -> v.content
                else -> v.toString()
            }
        }
        return fillTemplate(template, values.mapValues { (_, v) -> value(v) })
    }

    /**Call the host; failure (except cancellation) becomes a rejection of [code].*/
    private suspend fun hostCall(code: String, block: suspend () -> String): String = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        reject(code, e.message ?: e.toString())
    }

    /**Refresh "recently used"; the interface will be adjusted every time the number is retrieved, and the registration will only be written once in a minute.*/
    private fun touch(id: String) {
        val now = store.clock()
        if (now - (store.entry(id)?.usedMs ?: 0L) < TOUCH_EVERY_MS) return
        store.update(id) { it.copy(usedMs = now) }
    }

    private fun noApp(id: String) = ActionResult.Rejected("no_app", "no mini app \"$id\"")

    private fun text(s: String) = ActionResult.Rows(listOf("text"), listOf(listOf(JsonPrimitive(s))), 1)

    /**Refuse to jump right out of the deep end and catch it in [run].*/
    private class Reject(val result: ActionResult.Rejected) : Exception(result.message, null, false, false)

    private fun reject(code: String, message: String): Nothing = throw Reject(ActionResult.Rejected(code, message))

    companion object {
        private const val MODEL_ROWS = 50
        private const val BRIDGE_ROWS = 1_000
        private const val SQL_TIMEOUT_MS = 2_000L
        private const val TOUCH_EVERY_MS = 60_000L
        private val OUTLINED = listOf(".html", ".htm", ".js", ".mjs")

        private val SQL_MESSAGES = mapOf(
            "multiple_statements" to "only one statement is allowed",
            "not_select" to "only a single SELECT or WITH … SELECT is allowed",
            "forbidden_keyword" to "the query uses a keyword that is not allowed in read-only SQL",
            "internal_table" to "_mika_ tables are internal and cannot be queried",
        )

        /**Parameters when using sql: empty, or only args is an array, the elements are basic values; non-compliant is null.*/
        private fun sqlArgs(params: JsonObject): List<Any?>? {
            if (params.isEmpty()) return emptyList()
            if (params.keys != setOf("args")) return null
            val arr = params["args"] as? JsonArray ?: return null
            return arr.map { e ->
                when {
                    e is JsonNull -> null
                    e !is JsonPrimitive -> return null
                    e.isString -> e.content
                    else -> e.booleanOrNull?.let { if (it) 1L else 0L } ?: e.content.toLongOrNull() ?: e.content.toDoubleOrNull() ?: return null
                }
            }
        }

        /**Values ​​in library → JSON: Long, Double, String as-is, base64 for BLOB.*/
        private fun cell(v: Any?): JsonElement = when (v) {
            null -> JsonNull
            is Long -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v.toDouble())
            is String -> JsonPrimitive(v)
            is ByteArray -> JsonPrimitive(Base64.getEncoder().encodeToString(v))
            else -> JsonPrimitive(v.toString())
        }
    }
}

/**The first `{…}` in the text that can be parsed into a JSON object (models often wrap JSON in instructions or code blocks).*/
internal fun firstJsonObject(text: String): JsonObject? {
    var start = text.indexOf('{')
    while (start >= 0) {
        val end = matchingBrace(text, start)
        if (end > 0) {
            (runCatching { Json.parseToJsonElement(text.substring(start, end + 1)) }.getOrNull() as? JsonObject)?.let { return it }
        }
        start = text.indexOf('{', start + 1)
    }
    return null
}

/**Find the matching `}` starting from `{` in [start] (skip the parentheses in the JSON string); no matching is -1.*/
private fun matchingBrace(text: String, start: Int): Int {
    var depth = 0
    var inString = false
    var i = start
    while (i < text.length) {
        val c = text[i]
        when {
            inString && c == '\\' -> i++
            c == '"' -> inString = !inString
            !inString && c == '{' -> depth++
            !inString && c == '}' -> if (--depth == 0) return i
        }
        i++
    }
    return -1
}
