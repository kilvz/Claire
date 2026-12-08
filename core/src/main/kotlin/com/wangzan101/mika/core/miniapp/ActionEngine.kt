package com.wangzan101.mika.core.miniapp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.ZoneId

/**The result of an action.*/
sealed interface ActionResult {
    /**Written in: [batch] is the undo number, [rows] is the affected _id; [note] is the accompanying description: when undoing, it indicates what was skipped, and when the script is acting, it is the message given by the script.*/
    data class Wrote(val batch: Long, val op: String, val rows: List<Long>, val note: String? = null) : ActionResult

    /**The result of a query or summary; [total] is the number of rows without truncation.*/
    data class Rows(val columns: List<String>, val rows: List<List<JsonElement>>, val total: Int) : ActionResult

    /**It is not executed, and the library is not moved; [code] is used to identify the program, and [message] is an English sentence.*/
    data class Rejected(val code: String, val message: String) : ActionResult

    /**ask_mika, ai, and script are not executed by the engine and are returned to the caller as they are (the library is not touched).*/
    data class Deferred(val action: String, val decl: ActionDecl, val params: JsonObject) : ActionResult
}

/**
 *A row of the change record ([ActionEngine.recent]): [op] done by [action] (revocation is `undo:<batch>`) on [table] in the [batch] batch，
 *[source] is the writing source, [summary] is in the form of `entries +1`。
 */
data class LogLine(val batch: Long, val atMs: Long, val source: String, val action: String, val op: String, val table: String, val summary: String)

/**
 *Execute the action declared in a small application manifest (Design Draft §7.1, §7.3). Writing is the only entry: parameters are verified by column，
 *Internal columns _created, _updated, _source are filled in here; each write is a batch, and the changes in _mika_log are recorded in the same transaction.。
 *Undo is performed in batches, and only fields that have not been changed since are restored. [onWrite] is called after each write or undo is submitted (the data version number is increased by one)。
 */
class ActionEngine(
    private val db: SqlDb,
    private val manifest: MiniAppManifest,
    private val clock: () -> Long,
    private val zone: ZoneId,
    private val onWrite: () -> Unit = {},
) {
    /**Run an action. Writing actions form a batch; queries do not write logs; ask_mika, ai, and script return [ActionResult.Deferred].*/
    fun run(action: String, params: JsonObject, source: String): ActionResult {
        val decl = manifest.actions[action] ?: return noAction(action)
        return try {
            when (decl.kind) {
                ActionKind.insert, ActionKind.update, ActionKind.delete -> write(listOf(action to params), source)
                ActionKind.query -> query(decl, params)
                ActionKind.aggregate -> aggregate(decl, params)
                ActionKind.ask_mika, ActionKind.ai, ActionKind.script -> ActionResult.Deferred(action, decl, params)
            }
        } catch (e: Reject) {
            e.result
        }
    }

    /**Several writing actions are combined into one batch (scripts and data sources are written for multiple lines at a time); if any one of them fails, don't write them all.*/
    fun runBatch(writes: List<Pair<String, JsonObject>>, source: String): ActionResult {
        if (writes.isEmpty()) return ActionResult.Rejected("bad_params", "no writes")
        writes.forEach { (name, _) ->
            val decl = manifest.actions[name] ?: return noAction(name)
            if (decl.kind !in WRITE_KINDS) return ActionResult.Rejected("not_write", "\"$name\" is not a write action")
        }
        return try {
            write(writes, source)
        } catch (e: Reject) {
            e.result
        }
    }

    /**
     *Undo the [batch] batch: in reverse order of seq, delete the inserted ones, put back the deleted ones, and change back the modified ones. The changed field will only be changed back when the current value is still the value written in the batch；
     *Fields that have been changed later, tables and columns deleted in later versions, and rows that are no longer there (or have returned) are skipped and written into notes. The revocation itself is a new batch。
     */
    fun undo(batch: Long, source: String): ActionResult {
        val now = clock()
        val result = try {
            db.tx {
                val mark = "undone:$batch"
                if (db.query("SELECT 1 FROM _mika_meta WHERE key = ?", listOf(mark)).rows.isNotEmpty()) {
                    reject("already_undone", "batch $batch was already undone")
                }
                val entries = db.query(
                    "SELECT tbl, row, op, old, new FROM _mika_log WHERE batch = ? ORDER BY seq DESC", listOf(batch),
                ).rows.map { LogEntry(it[0] as String, it[1] as Long, it[2] as String, parse(it[3]), parse(it[4])) }
                if (entries.isEmpty()) reject("no_batch", "no batch $batch in the change log (it keeps 30 days)")

                val dropped = entries.map { it.table }.distinct().filterTo(mutableSetOf()) {
                    BatchNumbers.lastTableDrop(db, it) >= batch
                }
                //There is no record when deleting the table in the old version. If the same number is actually inserted later, the original row cannot be undone.
                //The insert written when undoing the deletion puts the same row back, and you can still continue to undo the earlier operations on this row.
                val reused = db.query(
                    "SELECT DISTINCT tbl, row FROM _mika_log WHERE batch > ? AND op = 'insert' AND action NOT LIKE 'undo:%'",
                    listOf(batch),
                ).rows.mapTo(mutableSetOf()) { it[0] as String to it[1] as Long }
                val log = Log(nextBatch(), now, "undo:$batch", source)
                val skips = Skips(multiRow = entries.distinctBy { it.table to it.row }.size > 1)
                val rows = entries.mapNotNull { entry ->
                    when {
                        entry.table in dropped -> null.also { skips.tables += entry.table }
                        (entry.table to entry.row) in reused -> null.also { skips.goneRows += "${entry.table}#${entry.row}" }
                        else -> undoEntry(entry, log, skips, now)
                    }
                }.distinct()
                if (rows.isEmpty()) reject("nothing_to_undo", "nothing left to undo in batch $batch: ${skips.note()}")
                db.exec("INSERT INTO _mika_meta (key, value) VALUES (?, ?)", listOf(mark, log.batch.toString()))
                prune(now, log.batch)
                ActionResult.Wrote(log.batch, "undo", rows, skips.note())
            }
        } catch (e: Reject) {
            return e.result
        }
        onWrite()
        return result
    }

    /**The latest batch of rows [row] in [table] has been inserted (the insertion is also recorded when undoing the deleted rows and putting them back); there is no null in the change record.*/
    fun insertBatch(table: String, row: Long): Long? = db.query(
        "SELECT batch FROM _mika_log WHERE tbl = ? AND row = ? AND op = 'insert' ORDER BY batch DESC LIMIT 1", listOf(table, row),
    ).rows.firstOrNull()?.single() as Long?

    /**
     *The most recent [limit] line in the change record (used in the "Change Record" of the management page), newest first. The same action in a batch and the same operation on the same table are combined into one row，
     *[LogLine.summary] is written as "table + row number" (insert), "table ~ row number" (change), "table - row number" (deletion)。
     */
    fun recent(limit: Int): List<LogLine> = db.query(
        "SELECT batch, max(at), min(source), coalesce(action, ''), op, tbl, count(DISTINCT row) FROM _mika_log " +
            "GROUP BY batch, action, tbl, op ORDER BY batch DESC, min(seq) LIMIT ?",
        listOf(limit.coerceAtLeast(0)),
    ).rows.map { r ->
        val op = r[4] as String
        val table = r[5] as String
        LogLine(r[0] as Long, r[1] as Long, r[2] as String, r[3] as String, op, table, "$table ${OP_SIGNS[op] ?: "?"}${r[6]}")
    }

    /**Batch that has been revoked (still in the change record); the management page will no longer "revoke" accordingly.*/
    fun undone(): Set<Long> = db.query("SELECT substr(key, 8) FROM _mika_meta WHERE key LIKE 'undone:%'")
        .rows.mapNotNull { (it.single() as String).toLongOrNull() }.toSet()

    /**The number of rows in each table (for business cards and export confirmation).*/
    fun counts(): Map<String, Int> = manifest.tables.keys.associateWith { t ->
        (db.query("SELECT count(*) FROM ${SchemaSql.quote(t)}").rows.single().single() as Long).toInt()
    }

    //---- Write ----

    private fun write(writes: List<Pair<String, JsonObject>>, source: String): ActionResult {
        val now = clock()
        val result = db.tx {
            val log = Log(nextBatch(), now, null, source)
            val rows = writes.mapIndexed { i, (name, params) ->
                try {
                    writeOne(log, name, manifest.actions.getValue(name), params, now)
                } catch (e: Reject) {
                    //When there are multiple items in a batch, please indicate which item it is.
                    if (writes.size == 1) throw e
                    throw Reject(e.result.copy(message = "#${i + 1} $name: ${e.result.message}"))
                }
            }
            prune(now, log.batch)
            val ops = writes.map { manifest.actions.getValue(it.first).kind.name }.distinct()
            ActionResult.Wrote(log.batch, ops.singleOrNull() ?: "mixed", rows.distinct())
        }
        onWrite()
        return result
    }

    /**Performs a write action and returns the _id of the affected row.*/
    private fun writeOne(log: Log, name: String, decl: ActionDecl, params: JsonObject, now: Long): Long {
        val (table, t) = table(decl)
        val accepted = when (decl.kind) {
            ActionKind.delete -> emptySet()
            else -> (decl.params ?: t.columns.keys.toList()).toSet()
        }
        checkParams(params, accepted, idAllowed = decl.kind != ActionKind.insert)
        val q = SchemaSql.quote(table)
        return when (decl.kind) {
            ActionKind.insert -> {
                val values = t.columns.mapValues { (col, cd) ->
                    val v = if (col in params) convert(col, cd, params.getValue(col), now) else defaultOf(col, cd, now)
                    if (v == null && cd.required) reject("bad_params", "$col is required")
                    v
                }
                val cols = listOf("_created", "_updated", "_source") + values.keys
                db.exec(
                    "INSERT INTO $q (${cols.joinToString(", ", transform = SchemaSql::quote)}) VALUES (${cols.joinToString(", ") { "?" }})",
                    listOf<Any?>(now, now, log.source) + values.values,
                )
                val id = db.query("SELECT last_insert_rowid()").rows.single().single() as Long
                log.add(name, table, id, "insert", null, readRow(table, id))
                id
            }
            ActionKind.update -> {
                val id = rowId(params)
                val fields = params.filterKeys { it != "_id" }
                if (fields.isEmpty()) reject("bad_params", "nothing to update")
                val values = fields.mapValues { (col, v) ->
                    val cd = t.columns[col] ?: reject("bad_manifest", "no column \"$col\"")
                    convert(col, cd, v, now).also { if (it == null && cd.required) reject("bad_params", "$col is required") }
                }
                val before = readRow(table, id) ?: noRow(table, id)
                db.exec(
                    "UPDATE $q SET ${values.keys.joinToString("") { "${SchemaSql.quote(it)} = ?, " }}_updated = ? WHERE _id = ?",
                    values.values.toList() + now + id,
                )
                val after = readRow(table, id)!!
                log.add(name, table, id, "update", before.only(values.keys), after.only(values.keys))
                id
            }
            ActionKind.delete -> {
                val id = rowId(params)
                val before = readRow(table, id) ?: noRow(table, id)
                db.exec("DELETE FROM $q WHERE _id = ?", listOf(id))
                log.add(name, table, id, "delete", before, null)
                id
            }
            else -> error("not a write: ${decl.kind}")
        }
    }

    /**Parameter names must be in [accepted]; internal columns are filled in by the engine and are not collected (_id is only used to refer to rows when modifying or deleting).*/
    private fun checkParams(params: JsonObject, accepted: Set<String>, idAllowed: Boolean) {
        params.keys.forEach { k ->
            when {
                k == "_id" && idAllowed -> Unit
                k in INTERNAL_COLUMNS -> reject("bad_params", "parameter \"$k\" is filled in automatically")
                k !in accepted -> reject("bad_params", "unknown parameter \"$k\"")
            }
        }
    }

    private fun rowId(params: JsonObject): Long {
        val v = params["_id"] ?: reject("bad_params", "_id is required")
        return (v as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toLongOrNull()
            ?: reject("bad_params", "_id: expected an integer row id")
    }

    private fun convert(name: String, cd: ColumnDecl, v: JsonElement, now: Long): Any? =
        Values.toDb(name, cd, v, now, zone).getOrElse { reject("bad_params", it.message ?: "$name: bad value") }

    private fun defaultOf(col: String, cd: ColumnDecl, now: Long): Any? = try {
        Values.defaultOf(cd, now, zone)
    } catch (e: IllegalArgumentException) {
        reject("bad_manifest", "$col: bad default (${e.message})")
    }

    //---- Query ----

    private fun query(decl: ActionDecl, params: JsonObject): ActionResult {
        val (table, t) = table(decl)
        val (where, args) = filters(decl, t, params)
        val cols = listOf("_id") + t.columns.keys + "_source"
        //Press _id when the sorting columns are the same, the result is stable
        val order = decl.orderBy?.let { orderBy(it, t) + ", _id" } ?: "_id"
        val r = db.query(
            "SELECT ${cols.joinToString(", ", transform = SchemaSql::quote)} FROM ${SchemaSql.quote(table)}$where ORDER BY $order",
            args, maxRows = decl.limit ?: DEFAULT_LIMIT,
        )
        val decls = cols.map { columnDecl(t, it)!! }
        return ActionResult.Rows(cols, r.rows.map { row -> row.mapIndexed { i, v -> Values.fromDb(decls[i], v) } }, r.total)
    }

    /**Summary: The output column names are grouping column, count, sum_<column>, avg_<column>, min_<column>, max_<column>; the money column is given by element.*/
    private fun aggregate(decl: ActionDecl, params: JsonObject): ActionResult {
        val (table, t) = table(decl)
        val (where, args) = filters(decl, t, params)
        //Output columns: names, SQL expressions, ways to convert library values into JSON
        val outputs = buildList<Triple<String, String, (Any?) -> JsonElement>> {
            decl.groupBy.forEach { c -> val cd = known(t, c); add(Triple(c, SchemaSql.quote(c)) { v -> Values.fromDb(cd, v) }) }
            if (decl.count) add(Triple("count", "count(*)", ::number))
            decl.sum.forEach { c -> val cd = known(t, c); add(Triple("sum_$c", "sum(${SchemaSql.quote(c)})") { v -> if (cd.type == ColType.money) yuan(v) else number(v) }) }
            decl.avg.forEach { c -> val cd = known(t, c); add(Triple("avg_$c", "avg(${SchemaSql.quote(c)})") { v -> if (cd.type == ColType.money) yuan(v) else number(v) }) }
            decl.min.forEach { c -> val cd = known(t, c); add(Triple("min_$c", "min(${SchemaSql.quote(c)})") { v -> Values.fromDb(cd, v) }) }
            decl.max.forEach { c -> val cd = known(t, c); add(Triple("max_$c", "max(${SchemaSql.quote(c)})") { v -> Values.fromDb(cd, v) }) }
        }
        if (outputs.isEmpty()) reject("bad_manifest", "aggregate has nothing to compute")
        val groups = decl.groupBy.joinToString(", ", transform = SchemaSql::quote)
        //orderBy can only be a column in the table; if it is not a grouping column, it is sorted by the grouping column.
        val order = decl.orderBy?.takeIf { it.trim().split(WS)[0] in decl.groupBy }?.let { orderBy(it, t) } ?: groups
        val sql = "SELECT ${outputs.joinToString(", ") { "${it.second} AS ${SchemaSql.quote(it.first)}" }} FROM ${SchemaSql.quote(table)}$where" +
            (if (groups.isNotEmpty()) " GROUP BY $groups" else "") + (if (order.isNotEmpty()) " ORDER BY $order" else "")
        val r = db.query(sql, args, maxRows = decl.limit ?: DEFAULT_LIMIT)
        return ActionResult.Rows(outputs.map { it.first }, r.rows.map { row -> row.mapIndexed { i, v -> outputs[i].third(v) } }, r.total)
    }

    /**
     *Press the given parameters to spell WHERE: the parameter name is the key of filters, and the value is converted according to the type of the corresponding column; JSON null is used when not given。
     *When the boundary of the time column is only a date, the meaning of the comparison operator remains unchanged and is calculated based on that whole day: < is before that day, <= to the end of that day, > is after that day, >= starts from 0 o'clock that day。
     */
    private fun filters(decl: ActionDecl, t: TableDecl, params: JsonObject): Pair<String, List<Any?>> {
        params.keys.firstOrNull { it !in decl.filters }?.let { reject("bad_params", "unknown parameter \"$it\"") }
        val now = clock()
        val clauses = mutableListOf<String>()
        val args = mutableListOf<Any?>()
        decl.filters.forEach { (param, expr) ->
            val v = params[param]?.takeIf { it !is JsonNull } ?: return@forEach
            val parts = expr.trim().split(WS)
            val op = parts.getOrNull(1)?.takeIf { parts.size == 2 && it in FILTER_OPS } ?: reject("bad_manifest", "filter \"$param\": bad expression \"$expr\"")
            val cd = known(t, parts[0])
            //The time column is bounded only by the date: the whole day is compared. <= Put it until the end of that day, otherwise "to 12-31" will miss the 31st; > It is after that day, not including that day
            val day = Values.dayOnly(v, now, zone)?.takeIf { cd.type == ColType.time && op in RANGE_OPS }
            args += if (op == "like") {
                (v as? JsonPrimitive)?.content ?: reject("bad_params", "$param: expected a string")
            } else if (day != null) {
                val start = day.atStartOfDay(zone).toInstant().toEpochMilli()
                val end = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                when (op) { "<" -> start; "<=" -> end - 1; ">" -> end - 1; else -> start }
            } else {
                Values.toDb(param, cd, v, now, zone).getOrElse { reject("bad_params", it.message ?: "$param: bad value") }
            }
            clauses += "${SchemaSql.quote(parts[0])} ${op.uppercase()} ?"
        }
        return (if (clauses.isEmpty()) "" else " WHERE " + clauses.joinToString(" AND ")) to args
    }

    /**"<column>" or "<column> asc|desc" → ORDER BY fragment of SQL.*/
    private fun orderBy(expr: String, t: TableDecl): String {
        val parts = expr.trim().split(WS)
        val dir = parts.getOrNull(1)?.lowercase()
        if (parts.size > 2 || (dir != null && dir != "asc" && dir != "desc")) reject("bad_manifest", "bad orderBy \"$expr\"")
        known(t, parts[0])
        return SchemaSql.quote(parts[0]) + if (dir == "desc") " DESC" else ""
    }

    //---- Cancel ----

    /**Undo a record and return the restored row _id; null if the entire row is skipped.*/
    private fun undoEntry(e: LogEntry, log: Log, skips: Skips, now: Long): Long? {
        val physical = physicalColumns(e.table)
        if (physical.isEmpty()) return null.also { skips.tables += e.table }
        val q = SchemaSql.quote(e.table)
        val rowName = "${e.table}#${e.row}"
        val current = readRow(e.table, e.row)
        when (e.op) {
            "insert" -> {
                if (current == null) return null.also { skips.goneRows += rowName }
                //It was modified after being inserted (Design Draft §7.3): The row is still deleted, and the modified fields are not shown in the results; internal columns (_updated, etc.) are not counted.
                e.new.orEmpty().forEach { (field, written) ->
                    if (field !in INTERNAL_COLUMNS && field in physical && current[field] != written) skips.removedEdits += skips.field(rowName, field)
                }
                db.exec("DELETE FROM $q WHERE _id = ?", listOf(e.row))
                log.add(null, e.table, e.row, "delete", current, null)
            }
            "delete" -> {
                if (current != null) return null.also { skips.backRows += rowName }
                val old = e.old ?: return null
                val (kept, removed) = old.keys.partition { it in physical }
                removed.forEach { skips.columns += skips.field(rowName, it) }
                db.exec(
                    "INSERT INTO $q (${kept.joinToString(", ", transform = SchemaSql::quote)}) VALUES (${kept.joinToString(", ") { "?" }})",
                    kept.map { toDbValue(old.getValue(it)) },
                )
                log.add(null, e.table, e.row, "insert", null, readRow(e.table, e.row))
            }
            "update" -> {
                if (current == null) return null.also { skips.goneRows += rowName }
                val old = e.old ?: return null
                val restore = mutableMapOf<String, JsonElement>()
                e.new.orEmpty().forEach { (field, written) ->
                    when {
                        field !in physical -> skips.columns += skips.field(rowName, field)
                        current[field] != written -> skips.laterEdits += skips.field(rowName, field)
                        else -> restore[field] = old[field] ?: JsonNull
                    }
                }
                if (restore.isEmpty()) return null
                db.exec(
                    "UPDATE $q SET ${restore.keys.joinToString("") { "${SchemaSql.quote(it)} = ?, " }}_updated = ? WHERE _id = ?",
                    restore.values.map(::toDbValue) + now + e.row,
                )
                log.add(null, e.table, e.row, "update", current.only(restore.keys), readRow(e.table, e.row)!!.only(restore.keys))
            }
            else -> return null
        }
        return e.row
    }

    /**Things skipped when undoing are recorded separately by category, and finally spelled into a note.*/
    private class Skips(private val multiRow: Boolean) {
        val laterEdits = mutableListOf<String>()

        /**When undoing the insertion, the row was later changed: the row was deleted and the changes were lost.*/
        val removedEdits = mutableListOf<String>()
        val columns = mutableListOf<String>()
        val tables = mutableListOf<String>()
        val goneRows = mutableListOf<String>()
        val backRows = mutableListOf<String>()

        /**If only one row is moved in a batch, only the field name is written. If there are multiple rows, which row is included.*/
        fun field(row: String, field: String) = if (multiRow) "$row.$field" else field

        fun note(): String? = listOf(
            "skipped later edits" to laterEdits,
            UNDO_REMOVED_EDITS to removedEdits,
            "skipped removed columns" to columns,
            "skipped removed tables" to tables,
            "skipped rows no longer there" to goneRows,
            "skipped rows already back" to backRows,
        ).filter { it.second.isNotEmpty() }
            .joinToString("; ") { (what, items) -> "$what: ${items.distinct().joinToString(", ")}" }
            .ifEmpty { null }
    }

    private data class LogEntry(val table: String, val row: Long, val op: String, val old: JsonObject?, val new: JsonObject?)

    //---- Change Record ----

    /**A batch of written change records; when [undoOf] is not null, this batch is undoed, and the action name is recorded as it.*/
    private inner class Log(val batch: Long, val at: Long, private val undoOf: String?, val source: String) {
        private var seq = 0L

        fun add(action: String?, table: String, row: Long, op: String, old: JsonObject?, new: JsonObject?) {
            db.exec(
                "INSERT INTO _mika_log (batch, seq, at, action, source, tbl, row, op, old, new) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                listOf(batch, ++seq, at, action ?: undoOf, source, table, row, op, old?.let(::encode), new?.let(::encode)),
            )
        }
    }

    /**
     *The new batch number is the larger of "the largest one in the log" and batch_high (the largest number ever issued) in _mika_meta plus one, and batch_high is recorded back in the same transaction.。
     *The log will be cleared and the database will be replaced with a snapshot (Design Draft §11.4). Only looking at the log will resend the undo number notified to the user. The new batch cannot have been revoked, and the remaining marks will be deleted.。
     */
    private fun nextBatch(): Long {
        val b = BatchNumbers.high(db) + 1
        BatchNumbers.record(db, b)
        db.exec("DELETE FROM _mika_meta WHERE key = ?", listOf("undone:$b"))
        return b
    }

    /**
     *Only keep a maximum of 5,000 items within 30 days; delete them in batches to avoid leaving half a batch with incomplete cancellations (the current batch will not be deleted)。
     *Batches that no longer exist in the log will be deleted with the undo mark.。
     */
    private fun prune(now: Long, current: Long) {
        db.exec("DELETE FROM _mika_log WHERE at < ? AND batch < ?", listOf(now - LOG_KEEP_MS, current))
        val cutoff = db.query(
            "SELECT batch FROM _mika_log ORDER BY batch DESC, seq DESC LIMIT 1 OFFSET ?", listOf(LOG_KEEP_ENTRIES),
        ).rows.firstOrNull()?.single()
        if (cutoff != null) db.exec("DELETE FROM _mika_log WHERE batch <= ? AND batch < ?", listOf(cutoff, current))
        db.exec(
            "DELETE FROM _mika_meta WHERE key LIKE 'undone:%' AND CAST(substr(key, 8) AS INTEGER) NOT IN (SELECT DISTINCT batch FROM _mika_log)",
        )
    }

    //---- Gadgets ----

    private fun table(decl: ActionDecl): Pair<String, TableDecl> {
        val name = decl.table ?: reject("bad_manifest", "action has no table")
        return name to (manifest.tables[name] ?: reject("bad_manifest", "no table \"$name\""))
    }

    private fun columnDecl(t: TableDecl, col: String): ColumnDecl? = t.columns[col] ?: INTERNAL_DECLS[col]
    private fun known(t: TableDecl, col: String): ColumnDecl = columnDecl(t, col) ?: reject("bad_manifest", "no column \"$col\"")

    /**The actual columns in the library (including hidden columns left after migration); if the table no longer exists, it will be empty.*/
    private fun physicalColumns(table: String): Set<String> = db.query("PRAGMA table_info(${SchemaSql.quote(table)})").let { r ->
        val i = r.columns.indexOf("name")
        r.rows.map { it[i] as String }.toSet()
    }

    /**All columns of a row, the values ​​are put into JSON according to the storage method in the library (minutes, milliseconds); the row is not null.*/
    private fun readRow(table: String, id: Long): JsonObject? {
        val r = db.query("SELECT * FROM ${SchemaSql.quote(table)} WHERE _id = ?", listOf(id))
        val row = r.rows.singleOrNull() ?: return null
        return JsonObject(r.columns.zip(row).associate { (c, v) -> c to toJson(v) })
    }

    private fun JsonObject.only(keys: Set<String>) = JsonObject(filterKeys { it in keys })

    private fun noAction(name: String) = ActionResult.Rejected("no_action", "no action \"$name\"")
    private fun noRow(table: String, id: Long): Nothing = reject("no_row", "no row $id in $table")

    /**Validation failures jump directly from the depths; when thrown in a transaction, the entire batch is rolled back.*/
    private class Reject(val result: ActionResult.Rejected) : Exception(result.message, null, false, false)

    private companion object {
        val WRITE_KINDS = setOf(ActionKind.insert, ActionKind.update, ActionKind.delete)
        val INTERNAL_COLUMNS = setOf("_id", "_created", "_updated", "_source")

        /**Internal columns are converted according to these types when filtering, sorting, and grouping.*/
        val INTERNAL_DECLS = mapOf(
            "_id" to ColumnDecl(ColType.ref),
            "_created" to ColumnDecl(ColType.time),
            "_updated" to ColumnDecl(ColType.time),
            "_source" to ColumnDecl(ColType.text),
        )
        val FILTER_OPS = setOf("=", "!=", "<", "<=", ">", ">=", "like")
        private val RANGE_OPS = setOf("<", "<=", ">", ">=")
        val OP_SIGNS = mapOf("insert" to "+", "update" to "~", "delete" to "-")
        val WS = Regex("\\s+")
        const val DEFAULT_LIMIT = 200
        const val LOG_KEEP_MS = 30L * 24 * 3600 * 1000
        const val LOG_KEEP_ENTRIES = 5_000

        fun reject(code: String, message: String): Nothing = throw Reject(ActionResult.Rejected(code, message))

        fun encode(o: JsonObject): String = Json.encodeToString(JsonObject.serializer(), o)
        fun parse(v: Any?): JsonObject? = (v as? String)?.let { Json.parseToJsonElement(it).jsonObject }

        /**Values ​​in the library → Log JSON; there will only be Long, Double, String, and null (the user table does not have BLOB columns).*/
        fun toJson(v: Any?): JsonElement = when (v) {
            null -> JsonNull
            is Long -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v.toDouble())
            is String -> JsonPrimitive(v)
            else -> JsonPrimitive(v.toString())
        }

        /**Log JSON → Values ​​in library: string as is, integer as Long, remaining numbers as Double.*/
        fun toDbValue(e: JsonElement): Any? = when {
            e is JsonNull -> null
            e is JsonPrimitive && e.isString -> e.content
            e is JsonPrimitive -> e.content.toLongOrNull() ?: e.content.toDouble()
            else -> e.toString()
        }

        fun number(v: Any?): JsonElement = when (v) {
            null -> JsonNull
            is Long -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v.toDouble())
            else -> JsonPrimitive(v.toString())
        }

        /**Cent → Yuan, keep two digits (avg will calculate decimal points).*/
        fun yuan(v: Any?): JsonElement = when (v) {
            is Number -> JsonPrimitive(BigDecimal(v.toString()).movePointLeft(2).setScale(2, RoundingMode.HALF_UP).toDouble())
            else -> number(v)
        }
    }
}

/**The highest water level of the withdrawal number (batch number): there is a batch_high of _mika_meta, and the number that has been issued will not be sent again after the snapshot is changed.*/
internal object BatchNumbers {
    private const val KEY = "batch_high"
    const val TABLE_DROP_PREFIX = "dropped-table:"

    /**Make a note of the batch range that has been issued before deleting the table. When the snapshot is restored, this record is restored together with that version of the table and change records.*/
    fun recordTableDrop(db: SqlDb, table: String) {
        db.exec(
            "INSERT OR REPLACE INTO _mika_meta (key, value) VALUES (?, ?)",
            listOf(TABLE_DROP_PREFIX + table, high(db).toString()),
        )
    }

    fun lastTableDrop(db: SqlDb, table: String): Long = db.query(
        "SELECT CAST(value AS INTEGER) FROM _mika_meta WHERE key = ?", listOf(TABLE_DROP_PREFIX + table),
    ).rows.firstOrNull()?.single() as Long? ?: 0L

    /**The largest batch number ever issued: the largest one in the log and batch_high, whichever is larger; neither is 0.*/
    fun high(db: SqlDb): Long = db.query(
        "SELECT max(coalesce((SELECT max(batch) FROM _mika_log), 0), " +
            "coalesce((SELECT CAST(value AS INTEGER) FROM _mika_meta WHERE key = ?), 0))",
        listOf(KEY),
    ).rows.single().single() as Long

    fun record(db: SqlDb, batch: Long) {
        db.exec("INSERT OR REPLACE INTO _mika_meta (key, value) VALUES (?, ?)", listOf(KEY, batch.toString()))
    }
}

/**The beginning of this category in the undo note: the line when the undo was inserted was later changed, the line was deleted, and the changes were lost (not "only part of it was undone").*/
const val UNDO_REMOVED_EDITS = "removed later edits"
