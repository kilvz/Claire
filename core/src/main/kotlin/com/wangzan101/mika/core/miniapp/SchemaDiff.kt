package com.wangzan101.mika.core.miniapp

import kotlinx.serialization.json.JsonPrimitive
import java.time.ZoneId

/**Move in manifest patch: [table] table column [from] renamed to [to]. Migration changes column names according to this, no guesswork is required.*/
data class Rename(val table: String, val from: String, val to: String)

/**Migration step.*/
sealed interface SchemaStep {
    data class AddTable(val name: String, val decl: TableDecl) : SchemaStep

    /**ALTER TABLE … ADD COLUMN; fill old rows with constant default values.*/
    data class AddColumn(val table: String, val column: String, val decl: ColumnDecl) : SchemaStep

    /**Create a new table → copy data → delete the old table → rename. [renames] is the old column name → new column name, [dropped] is the old column that is no longer retained.*/
    data class Rebuild(val table: String, val decl: TableDecl, val renames: Map<String, String>, val dropped: List<String>) : SchemaStep

    data class DropTable(val name: String) : SchemaStep
}

/**
 *If there is a change that will lose data, the user must be asked first. [what] Shape like `entries.note`, `entries`, `entries.amount type money→text`、
 *`entries.category values -snacks`; [rowsWithValue] is the number of rows affected。
 */
data class Destructive(val what: String, val rowsWithValue: Int)

data class SchemaPlan(val steps: List<SchemaStep>, val destructive: List<Destructive>)

/**
 *Differences in table structure between the old and new lists (Design Draft §11.3). Automatic migration of adding tables and columns; deleting columns, deleting tables, changing types, and deleting enumeration values are recorded as [Destructive]；
 *There is no need to change the required fields, change the optional fields, enumeration bonuses, and change the default values in the library. System SQLite does not have DROP COLUMN and RENAME COLUMN. If the table is renamed, deleted, or typed, the table will be rebuilt.。
 */
object SchemaDiff {
    private val INTERNAL_COLUMNS = listOf("_id", "_created", "_updated", "_source")

    /**
     *Calculate the steps to be taken from [old] to [new] and the data that will be lost (check the number of rows from [db]). [renames] throws IllegalArgumentException when pointing to a non-existent table or column。
     *When there are still tables or columns in the library that are not in the list (this will happen after falling back to the subset structure), you need to add back the table or column with the same name and rebuild it, and the old data will be returned.。
     */
    fun plan(old: MiniAppManifest, new: MiniAppManifest, renames: List<Rename>, db: SqlDb): SchemaPlan {
        val byTable = renames.filter { it.from != it.to }.groupBy { it.table }
        byTable.forEach { (table, list) -> checkRenames(old, new, table, list) }
        val steps = mutableListOf<SchemaStep>()
        val destructive = mutableListOf<Destructive>()
        new.tables.forEach { (name, decl) ->
            val physical = columnTypes(db, name)
            val oldDecl = old.tables[name]
            if (oldDecl == null) {
                steps += if (physical.isEmpty()) SchemaStep.AddTable(name, decl) else SchemaStep.Rebuild(name, decl, emptyMap(), emptyList())
                return@forEach
            }
            val tableRenames = byTable[name].orEmpty().associate { it.from to it.to }
            val renamedFrom = tableRenames.entries.associate { (from, to) -> to to from }
            val sources = mutableSetOf<String>()
            val added = mutableListOf<String>()
            var typeChanged = false
            decl.columns.forEach { (col, d) ->
                val source = renamedFrom[col] ?: col.takeIf { it in oldDecl.columns && it !in tableRenames }
                if (source == null) {
                    added += col
                    return@forEach
                }
                sources += source
                val was = oldDecl.columns.getValue(source)
                when {
                    was.type != d.type -> {
                        typeChanged = true
                        destructive += Destructive("$name.$col type ${was.type}→${d.type}", countNotNull(db, name, source))
                    }
                    d.type == ColType.enum -> {
                        val removed = was.values.filter { it !in d.values }
                        if (removed.isNotEmpty()) {
                            destructive += Destructive("$name.$col values " + removed.joinToString(" ") { "-$it" }, countIn(db, name, source, removed))
                        }
                    }
                }
            }
            //If the old column is not connected by any column in the new table, it will be deleted: including the situation where other columns are renamed to its name and its original value is overwritten.
            //After the rollback, the hidden columns left in the library are renamed and the names are occupied, which will also be lost.
            val dropped = oldDecl.columns.keys.filter { it !in sources } +
                physical.keys.filter { it !in oldDecl.columns && it in renamedFrom }
            dropped.forEach { destructive += Destructive("$name.$it", countNotNull(db, name, it)) }
            val leftover = added.any { it in physical }
            if (tableRenames.isNotEmpty() || dropped.isNotEmpty() || typeChanged || leftover) {
                steps += SchemaStep.Rebuild(name, decl, tableRenames, dropped)
            } else {
                added.forEach { steps += SchemaStep.AddColumn(name, it, decl.columns.getValue(it)) }
            }
        }
        old.tables.keys.filter { it !in new.tables }.forEach { name ->
            steps += SchemaStep.DropTable(name)
            destructive += Destructive(name, count(db, "SELECT count(*) FROM ${SchemaSql.quote(name)}"))
        }
        return SchemaPlan(steps, destructive)
    }

    /**
     *Complete all the steps of [plan] in one transaction and add 1 to the schema_version of _mika_meta; if any step is thrown, the entire process will be rolled back，
   *`<Table>__new` without leaving half of it. [db] must have been [SchemaSql.init] passed. The local time in the default value is explained by [zone]。
     */
    fun apply(db: SqlDb, plan: SchemaPlan, zone: ZoneId = ZoneId.systemDefault()) {
        if (plan.steps.isEmpty()) return
        db.tx {
            plan.steps.forEach { step ->
                when (step) {
                    is SchemaStep.AddTable -> db.exec(SchemaSql.createTable(step.name, step.decl))
                    is SchemaStep.AddColumn -> {
                        val t = SchemaSql.quote(step.table)
                        val c = SchemaSql.quote(step.column)
                        db.exec("ALTER TABLE $t ADD COLUMN $c ${SchemaSql.sqlType(step.decl.type)}")
                        backfill(step.decl, zone)?.let { db.exec("UPDATE $t SET $c = ?", listOf(it)) }
                    }
                    is SchemaStep.Rebuild -> rebuild(db, step, zone)
                    is SchemaStep.DropTable -> {
                        BatchNumbers.recordTableDrop(db, step.name)
                        db.exec("DROP TABLE ${SchemaSql.quote(step.name)}")
                    }
                }
            }
            db.exec("UPDATE _mika_meta SET value = CAST(CAST(value AS INTEGER) + 1 AS TEXT) WHERE key = 'schema_version'")
        }
    }

    /**
   *Create `<table>__new` → Copy it according to the new type (the internal columns remain intact) → Delete the old table → Change the name; the serial number of AUTOINCREMENT is also connected, and the deleted _id will not be reused.。
     *Columns that exist in the library, are not in the new list, and have not been deleted or renamed (remaining after falling back to the subset structure, design draft §11.4) are brought together after the declared columns according to the original storage type.。
     */
    private fun rebuild(db: SqlDb, step: SchemaStep.Rebuild, zone: ZoneId) {
        val table = step.table
        val tmp = "${table}__new"
        val physical = columnTypes(db, table)
        val renamedFrom = step.renames.entries.associate { (from, to) -> to to from }
        val exprs = INTERNAL_COLUMNS.map(SchemaSql::quote).toMutableList()
        val args = mutableListOf<Any?>()
        val sources = mutableSetOf<String>()
        step.decl.columns.forEach { (col, d) ->
            val source = renamedFrom[col] ?: col.takeIf { it in physical && it !in step.renames }
            source?.let(sources::add)
            val type = SchemaSql.sqlType(d.type)
            exprs += when {
                source == null -> "?".also { args += backfill(d, zone) }
                //If the storage type has not changed, copy it as it is to avoid CAST truncating the old data (such as decimals in the integer column).
                physical[source].equals(type, ignoreCase = true) -> SchemaSql.quote(source)
                else -> "CAST(${SchemaSql.quote(source)} AS $type)"
            }
        }
        val kept = physical.keys.filter {
            it !in INTERNAL_COLUMNS && it !in sources && it !in step.dropped && it !in step.decl.columns
        }
        exprs += kept.map(SchemaSql::quote)
        val targets = INTERNAL_COLUMNS + step.decl.columns.keys + kept
        db.exec(SchemaSql.createTable(tmp, step.decl))
        kept.forEach { db.exec("ALTER TABLE ${SchemaSql.quote(tmp)} ADD COLUMN ${SchemaSql.quote(it)} ${physical.getValue(it)}") }
        db.exec(
            "INSERT INTO ${SchemaSql.quote(tmp)} (${targets.joinToString(", ", transform = SchemaSql::quote)}) " +
                "SELECT ${exprs.joinToString(", ")} FROM ${SchemaSql.quote(table)}",
            args,
        )
        val seq = db.query("SELECT seq FROM sqlite_sequence WHERE name = ?", listOf(table)).rows.firstOrNull()?.single()
        db.exec("DROP TABLE ${SchemaSql.quote(table)}")
        db.exec("ALTER TABLE ${SchemaSql.quote(tmp)} RENAME TO ${SchemaSql.quote(table)}")
        if (seq != null) {
            db.exec("DELETE FROM sqlite_sequence WHERE name = ?", listOf(table))
            db.exec("INSERT INTO sqlite_sequence (name, seq) VALUES (?, ?)", listOf(table, seq))
        }
    }

    /**
     *The value added by the newly added column to the old row: the constant default value is converted according to [Values.defaultOf] (throw it if it is illegal, and the entire migration will be rolled back)；
     *The "now" of time and "today" of date refer to the moment when it is written. The old row is not known, so leave it blank and do not make it up.。
     */
    private fun backfill(d: ColumnDecl, zone: ZoneId): Any? {
        val dflt = d.default ?: return null
        val text = (dflt as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
        if ((d.type == ColType.time && text == "now") || (d.type == ColType.date && text == "today")) return null
        //The default value reached here has nothing to do with "now", nowMs is not used
        return Values.defaultOf(d, nowMs = 0L, zone = zone)
    }

    private fun checkRenames(old: MiniAppManifest, new: MiniAppManifest, table: String, list: List<Rename>) {
        val before = requireNotNull(old.tables[table]) { "rename: no table \"$table\" in the old manifest" }
        val after = requireNotNull(new.tables[table]) { "rename: no table \"$table\" in the new manifest" }
        list.forEach { r ->
            require(r.from in before.columns) { "rename $table.${r.from}: no such column in the old manifest" }
            require(r.to in after.columns) { "rename $table.${r.to}: no such column in the new manifest" }
        }
        require(list.map { it.from }.toSet().size == list.size) { "rename $table: a column is renamed twice" }
        require(list.map { it.to }.toSet().size == list.size) { "rename $table: two columns renamed to the same name" }
    }

    /**The column name of this table in the library → the declared SQL type; it is empty when the table does not exist.*/
    private fun columnTypes(db: SqlDb, table: String): Map<String, String> =
        db.query("PRAGMA table_info(${SchemaSql.quote(table)})").let { r ->
            val name = r.columns.indexOf("name")
            val type = r.columns.indexOf("type")
            r.rows.associate { it[name] as String to it[type] as String }
        }

    private fun countNotNull(db: SqlDb, table: String, col: String) =
        count(db, "SELECT count(*) FROM ${SchemaSql.quote(table)} WHERE ${SchemaSql.quote(col)} IS NOT NULL")

    private fun countIn(db: SqlDb, table: String, col: String, values: List<String>) = count(
        db,
        "SELECT count(*) FROM ${SchemaSql.quote(table)} WHERE ${SchemaSql.quote(col)} IN (${values.joinToString(", ") { "?" }})",
        values,
    )

    private fun count(db: SqlDb, sql: String, args: List<Any?> = emptyList()): Int =
        (db.query(sql, args).rows.single().single() as Long).toInt()
}
