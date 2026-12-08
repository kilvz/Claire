package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.prompt.Feedback
import com.wangzan101.mika.core.tool.fail
import com.wangzan101.mika.core.tool.okObj
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**Query results for model and computer: up to 50 lines, about 2,000 tokens (Design Draft §7.2).*/
internal const val QUERY_MAX_ROWS = 50
internal const val QUERY_MAX_TOKENS = 2_000

/**
 *Write, query, and reject result JSON: model tools (miniapp_*) and MCP (mika_miniapp_*) share the same appearance。
 *[table] Decide how to give the original text of the table: the untrusted mark with the source on the model tool kit, MCP will be given as it is (you can judge by yourself on the computer)；
 *[app] is only retrieved when a row is written or found (you need to list the name of the mini application)。
 */
internal object MiniAppResults {
    fun outcome(id: String, r: ActionResult, app: () -> String, table: (String) -> String): JsonObject = when (r) {
        is ActionResult.Wrote -> okObj {
            put("app", app())
            put("batch", r.batch)
            put("op", r.op)
            putJsonArray("rows") { r.rows.forEach { add(JsonPrimitive(it)) } }
            r.note?.let { put("note", it) }
        }
        is ActionResult.Rows -> rows(r, app(), table)
        is ActionResult.Rejected -> rejected(id, r)
        is ActionResult.Deferred -> error("deferred action ${r.action} was not carried out")
    }

    /**Compact table ([ReadOnlySql.render]).*/
    fun rows(r: ActionResult.Rows, app: String?, table: (String) -> String): JsonObject {
        val shown = ReadOnlySql.render(r, maxRows = QUERY_MAX_ROWS, maxTokens = QUERY_MAX_TOKENS)
        return okObj {
            app?.let { put("app", it) }
            put("rows", shown.shown)
            put("total", shown.total)
            put("truncated", shown.truncated)
            put("table", table(shown.text))
        }
    }

    /**Rejection of the port: The error code remains as it is, indicating that the code is `miniapp.<code>` ([ActionResult.Rejected.message] is the original English word for the port).*/
    fun rejected(id: String, r: ActionResult.Rejected): JsonObject =
        fail(r.code, Feedback.format(REJECTIONS[r.code] ?: "miniapp.rejected", "id" to id, "detail" to r.message)).content

    fun noApp(id: String): JsonObject = rejected(id, ActionResult.Rejected("no_app", id))

    /**
     *The result of a save (miniapp_save, mika_miniapp_save, import). Saved for id, version, migration step and open data source；
     *If it is not saved, press [SaveOutcome] to give the error code and the original English words one by one. If the model is changed, save it again.。
     *[claimed] confirmDestructive was added without asking the user (only model tools on mobile phones do this)。
     */
    fun save(r: SaveOutcome, port: MiniAppPort, claimed: Boolean = false): JsonObject = when (r) {
        is SaveOutcome.Saved -> okObj {
            put("id", r.entry.id)
            put("app", r.entry.name)
            put("version", r.entry.version)
            put("created", r.created)
            if (r.steps.isNotEmpty()) putJsonArray("steps") { r.steps.forEach { add(JsonPrimitive(it)) } }
            //Click this item on the interface to draw a small application card below the answer.
            put("card", "miniapp:${r.entry.id}")
            //The data source is turned off when installed and only the user can open it: tell where to go so that you don’t have to try the model yourself.
            port.file(r.entry.id, "app.json")?.let { parseManifest(it).getOrNull() }
                ?.let { MiniAppCard.feedsOffNote(it, r.entry.feeds) }?.let { put("feedsOff", it) }
        }
        is SaveOutcome.NeedsConfirm -> {
            val items = r.destructive.joinToString("\n") { Feedback.format("miniapp.destructive_item", "what" to it.what, "rows" to it.rowsWithValue) }
            //I added confirmDestructive without asking the user: reject it anyway and explain why it doesn’t count.
            fail("miniapp_needs_confirm", Feedback.format(if (claimed) "miniapp.needs_confirm_unasked" else "miniapp.needs_confirm", "items" to items)).content
        }
        is SaveOutcome.Invalid -> fail("miniapp_invalid", Feedback.format("miniapp.invalid", "issues" to items(r.issues))).content
        is SaveOutcome.Conflict -> fail("miniapp_conflict", Feedback.format("miniapp.conflict", "current" to r.current)).content
        is SaveOutcome.ProbeFailed -> fail("miniapp_probe_failed", Feedback.format("miniapp.probe_failed", "errors" to items(r.errors))).content
    }

    private fun items(lines: List<String>): String = lines.joinToString("\n") { Feedback.format("miniapp.item", "text" to it) }

    /**Port, engine, read-only SQL check will give the reject code → feedback key.*/
    private val REJECTIONS = mapOf(
        "no_app" to "miniapp.no_app",
        "no_action" to "miniapp.no_action",
        "bad_params" to "miniapp.bad_params",
        "not_write" to "miniapp.not_write",
        "not_query" to "miniapp.not_query",
        "no_row" to "miniapp.no_row",
        "no_batch" to "miniapp.no_batch",
        "already_undone" to "miniapp.already_undone",
        "nothing_to_undo" to "miniapp.nothing_to_undo",
        "bad_manifest" to "miniapp.bad_manifest",
        "sql_error" to "miniapp.sql_error",
        "timeout" to "miniapp.timeout",
        "multiple_statements" to "miniapp.multiple_statements",
        "not_select" to "miniapp.not_select",
        "forbidden_keyword" to "miniapp.forbidden_keyword",
        "internal_table" to "miniapp.internal_table",
        "paused" to "miniapp.paused",
        "ask_from_mika" to "miniapp.ask_from_mika",
        "ask_failed" to "miniapp.ask_failed",
        "ai_failed" to "miniapp.ai_failed",
        "ai_bad_output" to "miniapp.ai_bad_output",
        "no_sandbox" to "miniapp.no_sandbox",
        "script_failed" to "miniapp.script_failed",
        "script_bad_output" to "miniapp.script_bad_output",
        "script_undeclared_write" to "miniapp.script_undeclared_write",
    )
}
