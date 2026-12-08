package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.model.TokenEstimate
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/**Query results rendered to the model: [text] first row name, followed by one row per row; [shown] entries enter [text], totaling [total] entries.*/
data class RenderedRows(val text: String, val shown: Int, val total: Int, val truncated: Boolean)

/**
 *Read-only SQL pre-checking and result rendering。
 *The check is only the first step: the real write failure is guaranteed by the read-only connection. We are responsible for giving understandable reasons for rejection as soon as possible.。
 */
object ReadOnlySql {
    private val FORBIDDEN = Regex(
        "(?<![A-Za-z0-9_$])(ATTACH|DETACH|PRAGMA|INSERT|UPDATE|DELETE|REPLACE|CREATE|DROP|ALTER|VACUUM|REINDEX)(?![A-Za-z0-9_$])",
        RegexOption.IGNORE_CASE,
    )
    private val FIRST_WORD = Regex("^[A-Za-z0-9_$]+")
    private const val INTERNAL = "_mika_"
    private const val MAX_VALUE_CHARS = 200

    /**null means it can be executed; otherwise it is an error code multiple_statements / not_select / forbidden_keyword / internal_table.*/
    fun check(sql: String): String? {
        //Literal, identifier or block comments are not closed: the statement itself is incomplete and will not be released.
        val scanned = strip(sql) ?: return "not_select"
        val code = scanned.code.trim().removeSuffix(";").trimEnd()
        if (';' in code) return "multiple_statements"
        val first = FIRST_WORD.find(code)?.value?.uppercase()
        if (first != "SELECT" && first != "WITH") return "not_select"
        if (FORBIDDEN.containsMatchIn(code)) return "forbidden_keyword"
        //The content in quotation marks also counts: SQLite recognizes '_mika_log' and "_mika_log" as table names, and pragma_table_info('_mika_log') can also read the structure;
        //Writing _mika_ (such as LIKE '%_mika_%') in the literal will be rejected and can be accepted. Comments are not counted.
        if ((listOf(code) + scanned.quoted).any { INTERNAL in it.lowercase() }) return "internal_table"
        return null
    }

    /**[code] is the statement after removing comments, single-quote literals, and double-quote identifiers (replaced with spaces); [quoted] is the content in single and double quotes.*/
    private class Scanned(val code: String, val quoted: List<String>)

    /**Remove `--` line comments, block comments, single quote literals and double quote identifiers according to the SQLite lexicon (two quotes are escaped); if there are any, null is returned.*/
    private fun strip(sql: String): Scanned? {
        val code = StringBuilder(sql.length)
        val quoted = mutableListOf<String>()
        var i = 0
        while (i < sql.length) {
            val c = sql[i]
            when {
                c == '-' && sql.startsWith("--", i) -> {
                    val end = sql.indexOf('\n', i)
                    //Line comments are continued until the end of the line, leaving the newline itself
                    i = if (end < 0) sql.length else end
                    code.append(' ')
                }
                c == '/' && sql.startsWith("/*", i) -> {
                    val end = sql.indexOf("*/", i + 2)
                    if (end < 0) return null
                    i = end + 2
                    code.append(' ')
                }
                c == '\'' || c == '"' -> {
                    val body = StringBuilder()
                    var j = i + 1
                    while (true) {
                        if (j >= sql.length) return null
                        if (sql[j] == c) {
                            if (j + 1 < sql.length && sql[j + 1] == c) {
                                body.append(c)
                                j += 2
                                continue
                            }
                            break
                        }
                        body.append(sql[j])
                        j++
                    }
                    quoted += body.toString()
                    i = j + 1
                    code.append(' ')
                }
                else -> {
                    code.append(c)
                    i++
                }
            }
        }
        return Scanned(code.toString(), quoted)
    }

    /**
     *Rendered into a compact table: the first column name is connected with ` | `, followed by one row per row; the maximum number is [maxRows] rows, and the entire section does not exceed [maxTokens] tokens.。
     *If a single value exceeds 200 words, it is truncated and added `…`; the newline in the value is written as `\n`, without disturbing each line.。
     */
    fun render(rows: ActionResult.Rows, maxRows: Int = 50, maxTokens: Int = 2_000): RenderedRows {
        val header = rows.columns.joinToString(" | ")
        val text = StringBuilder(header)
        var tokens = TokenEstimate.of(header)
        var shown = 0
        for (row in rows.rows.take(maxRows)) {
            val line = "\n" + row.joinToString(" | ") { cell(it) }
            //The cumulative estimate line by line will only be slightly higher than the entire segment estimate and will not exceed the budget.
            val cost = TokenEstimate.of(line)
            if (tokens + cost > maxTokens) break
            text.append(line)
            tokens += cost
            shown++
        }
        val total = maxOf(rows.total, rows.rows.size)
        return RenderedRows(text.toString(), shown, total, truncated = shown < total)
    }

    /**JSON null displays as empty; strings, numbers, and Boolean display the content itself; objects and arrays display compact JSON.*/
    private fun cell(v: JsonElement): String {
        val raw = when (v) {
            is JsonNull -> ""
            is JsonPrimitive -> v.content
            else -> v.toString()
        }
        val flat = raw.replace("\r\n", "\\n").replace("\n", "\\n").replace("\r", "\\n")
        if (flat.length <= MAX_VALUE_CHARS) return flat
        var cut = MAX_VALUE_CHARS
        //Not splitting an agent pair in half
        if (flat[cut - 1].isHighSurrogate()) cut--
        return flat.substring(0, cut) + "…"
    }
}
