package com.wangzan101.mika.core.miniapp

import java.io.File

/**Why the imported data.db cannot be used: The interface gives the local language explanation according to it, and the English details are only entered in the log.*/
enum class DataProblem {
    /**It is not a SQLite library that can be opened.*/
    Unreadable,

    /**The library is broken (quick_check doesn't work).*/
    Damaged,

    /**There is no table in the list.*/
    MissingTable,

    /**The one with the same name is a view or virtual table.*/
    NotPlainTable,

    /**Column is missing or of wrong type.*/
    ColumnMismatch,

    /**There is a row of `_id` that is not an integer in 1..[ImportedData.MAX_ID] (if other columns do not match, just leave them blank or skip that row, see [DataCheck.Usable]).*/
    WrongValue,

    /**_id is duplicated.*/
    RepeatedId,

    /**I checked that it works, but an error occurred when copying (only occurs during installation).*/
    CopyFailed,
}

/**Can data.db in the import package be used?*/
sealed interface DataCheck {
    /**
     *It works; [rows] is the number of rows to be copied into each table in the list. [nulled] is the number of values in the column that do not match (leave blank and do not copy)，
     *[skipped] is the number of rows where the values of the required columns do not match and the entire row is not copied - Claire will leave such old values when changing the structure (enumeration deletion options, text change date, etc.)。
     */
    data class Usable(val rows: Map<String, Int>, val nulled: Int = 0, val skipped: Int = 0) : DataCheck {
        val total: Int get() = rows.values.sum()
    }

    /**Unavailable; [problem] is for the interface, and [detail] is for only the English details of the log.*/
    data class Unusable(val problem: DataProblem, val detail: String) : DataCheck
}

/**[ImportedData.copy] is thrown when rejected, with the reason.*/
class ImportedDataException(val problem: DataProblem, detail: String) : IllegalArgumentException(detail)

/**
 *Import the data.db included in the package (Design Draft §12.2 Step 3). This is a file given by someone else. When exporting, the source has been changed to import and the change record has been deleted.，
 * I don’t believe it at all when importing: first [check] whether it is a complete SQLite, whether every table and column in the list is present, and then convert each value according to the same set of conversions when writing
 *([Values.fromStored]) Go through it. `_id` is not an integer of 1..[MAX_ID]. If there are duplicates, the whole number will not be used (the ref column and subsequent numbers all rely on it)；
 *If other values do not match (the enumeration is not in the options, bool is not 0/1, the date or JSON is written incorrectly, the file path is out of bounds, and the storage type is incorrect), leave it blank.，
 *If the values of the required columns do not match, skip that row, and both counts will be displayed to others - Claire will leave such old values in the library after changing the structure, and the entire data cannot be lost because of this.。
 *Out-of-bounds file paths are also left blank: if the value is not entered into the new library, nothing will parse it, which is as safe as rejecting the entire file.。
 *When [copy] is available, just copy the converted lines into the newly created library according to the list, and always write import as the source. Table structure, triggers and views of the source library、
 *The extra tables, columns, and internal tables are not brought over. The structure of the new library is always built only from the list.。
 */
object ImportedData {
    /**The time limit for each check query: a 5 MB library will not last this long. If it exceeds the limit, it is probably a tampered library.*/
    private const val TIMEOUT_MS = 2_000L

    /**
     *The upper limit of `_id`: The page gets the JS number, which is not allowed if it exceeds 2^53 - 1; and it is far from the upper limit of Long，
     *After copying in, AUTOINCREMENT can continue to be arranged downwards (it will be SQLITE_FULL when it reaches the upper limit, and I can't remember a single row after that)。
     */
    const val MAX_ID = (1L shl 53) - 1

    /**Each user table has internal columns and their storage types (see [SchemaSql]).*/
    private val INTERNAL = linkedMapOf("_id" to "INTEGER", "_created" to "INTEGER", "_updated" to "INTEGER", "_source" to "TEXT")

    /**The checked results can be used with converted rows (column by [select]).*/
    private class Read(val check: DataCheck, val rows: Map<String, SqlRows> = emptyMap())

    /**
     *Check whether [file] can be imported according to list [m]. [file] If it is a temporary copy that can be moved at will: it will be opened in read-write mode when opened (WAL's library can only be opened for read-only)。
     *If it cannot be opened, is broken, has missing tables or columns, or `_id` is incorrect, it will all be [DataCheck.Unusable]; other values that do not match will only be counted in the blanking and skipping numbers of [DataCheck.Usable].。
     */
    fun check(file: File, m: MiniAppManifest, opener: SqlOpener): DataCheck = read(file, m, opener).check

    /**
     *Copy the rows of each table in list [m] in [source] (go through [check] first, check again here) into [target]: [target] is a newly built library based on the same list，
     *The tables are all empty. Keep `_id` (the ref column depends on it) and the creation and modification time. The sources are all imported; only the columns declared in the list are copied, and the values ​​are converted (the mismatched ones are blanked, and the rows that do not match the required columns are not copied)。
     *After copying is completed in one transaction, any error in any row will be rolled back as a whole. Returns the number of copied rows; throws [ImportedDataException] when it cannot be used。
     */
    fun copy(source: File, target: SqlDb, m: MiniAppManifest, opener: SqlOpener): Int {
        val read = read(source, m, opener)
        (read.check as? DataCheck.Unusable)?.let { throw ImportedDataException(it.problem, it.detail) }
        return target.tx {
            read.rows.entries.sumOf { (t, r) ->
                val left = target.query("SELECT count(*) FROM ${SchemaSql.quote(t)}").rows.single().single() as Long
                if (left != 0L) throw ImportedDataException(DataProblem.CopyFailed, "table $t of the new mini app is not empty")
                val cols = r.columns + "_source"
                val insert = "INSERT INTO ${SchemaSql.quote(t)} (${cols.joinToString(", ") { SchemaSql.quote(it) }}) " +
                    "VALUES (${r.columns.joinToString(", ") { "?" }}, 'import')"
                r.rows.forEach { target.exec(insert, it) }
                r.rows.size
            }
        }
    }

    private fun read(file: File, m: MiniAppManifest, opener: SqlOpener): Read = try {
        opener.open(file, false).use { inspect(it, m) }
    } catch (e: ImportedDataException) {
        Read(DataCheck.Unusable(e.problem, e.message.orEmpty()))
    } catch (e: Exception) {
        Read(DataCheck.Unusable(DataProblem.Unreadable, "not a readable SQLite database: ${e.message ?: e.javaClass.simpleName}"))
    }

    /**The columns of this table in the list to be copied: In addition to the source column, add the declared column in the internal column.*/
    private fun select(table: String, decl: TableDecl): String {
        val cols = INTERNAL.keys.filter { it != "_source" } + decl.columns.keys
        return "SELECT ${cols.joinToString(", ") { SchemaSql.quote(it) }} FROM ${SchemaSql.quote(table)} ORDER BY _id"
    }

    private fun inspect(db: SqlDb, m: MiniAppManifest): Read {
        fun bad(p: DataProblem, detail: String) = Read(DataCheck.Unusable(p, detail))
        val ok = db.query("PRAGMA quick_check", timeoutMs = TIMEOUT_MS).rows.firstOrNull()?.firstOrNull()
        if (ok != "ok") return bad(DataProblem.Damaged, "the database is damaged")
        val master = db.query("SELECT name, type, sql FROM sqlite_master", timeoutMs = TIMEOUT_MS).rows
            .associate { (it[0] as? String) to (it[1] as? String to it[2] as? String) }
        val counts = LinkedHashMap<String, Int>()
        val rows = LinkedHashMap<String, SqlRows>()
        val tally = Tally()
        for ((table, decl) in m.tables) {
            val (type, sql) = master[table] ?: return bad(DataProblem.MissingTable, "table $table is missing")
            //Views and virtual tables will read things written by others (recursive queries, expansion modules), and only recognize ordinary tables.
            if (type != "table" || sql.orEmpty().trimStart().startsWith("CREATE VIRTUAL", ignoreCase = true)) {
                return bad(DataProblem.NotPlainTable, "$table is not a plain table")
            }
            val q = SchemaSql.quote(table)
            val physical = db.query("PRAGMA table_info($q)", timeoutMs = TIMEOUT_MS).let { r ->
                val name = r.columns.indexOf("name")
                val ty = r.columns.indexOf("type")
                r.rows.associate { it[name] as String to (it[ty] as? String).orEmpty() }
            }
            val wanted = INTERNAL + decl.columns.mapValues { SchemaSql.sqlType(it.value.type) }
            wanted.forEach { (col, ty) ->
                if (!physical[col].equals(ty, ignoreCase = true)) return bad(DataProblem.ColumnMismatch, "$table.$col is missing or is not $ty")
            }
            val n = db.query("SELECT count(*), count(DISTINCT _id) FROM $q", timeoutMs = TIMEOUT_MS).rows.single()
            if (n[0] != n[1]) return bad(DataProblem.RepeatedId, "$table has repeated _id values")
            val r = db.query(select(table, decl), timeoutMs = TIMEOUT_MS)
            val kept = r.rows.mapNotNull { clean(table, decl, r.columns, it, tally) }
            rows[table] = r.copy(rows = kept)
            counts[table] = kept.size
        }
        return Read(DataCheck.Usable(counts, tally.nulled, tally.skipped), rows)
    }

    /**Count of blanked values ​​and skipped rows.*/
    private class Tally {
        var nulled = 0
        var skipped = 0
    }

    /**
     *Each value in a row is passed through the same set of conversions ([Values.fromStored]) when written, and the value to be written into the new library is returned. If the entire row is skipped, null is returned.。
     *If `_id` is not an integer of 1..[MAX_ID], it will be ignored (thrown); if the internal timestamp is not an integer, it will be blanked; if the declared columns do not match, it will be blanked，
     *If the required columns do not match, skip this row (other columns in this row that are left blank will not be counted)。
     */
    private fun clean(table: String, decl: TableDecl, columns: List<String>, row: List<Any?>, tally: Tally): List<Any?>? {
        var nulled = 0
        var skip = false
        val out = columns.mapIndexed { i, col ->
            val v = row[i]
            when (col) {
                "_id" -> (v as? Long)?.takeIf { it in 1..MAX_ID }
                    ?: throw ImportedDataException(DataProblem.WrongValue, "$table._id $v is not an integer in 1..$MAX_ID")
                "_created", "_updated" -> if (v == null || v is Long) v else null.also { nulled++ }
                else -> {
                    val d = decl.columns.getValue(col)
                    Values.fromStored(col, d, v).getOrElse {
                        if (d.required) skip = true else nulled++
                        null
                    }
                }
            }
        }
        if (skip) {
            tally.skipped++
            return null
        }
        tally.nulled += nulled
        return out
    }
}
