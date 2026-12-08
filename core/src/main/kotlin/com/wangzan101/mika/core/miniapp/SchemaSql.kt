package com.wangzan101.mika.core.miniapp

/**
 *SQL used to create tables. Table names and column names have been restricted by [ManifestCheck] to lowercase letters, numbers and underscores，
 *However, keywords such as order and group are also compliant, so they must be enclosed in double quotes.。
 */
object SchemaSql {
    /**The first internal column of each user table (Design Draft §6.3).*/
    private const val INTERNAL_COLUMNS =
        "_id INTEGER PRIMARY KEY AUTOINCREMENT, _created INTEGER, _updated INTEGER, _source TEXT"

    /**The SQL type of the column. required is not written as NOT NULL: the verification is done in the action so that the migration will not fail due to old data.*/
    fun sqlType(type: ColType): String = when (type) {
        ColType.text, ColType.date, ColType.enum, ColType.json, ColType.file -> "TEXT"
        ColType.number -> "REAL"
        ColType.money, ColType.bool, ColType.time, ColType.ref -> "INTEGER"
    }

    fun quote(name: String): String = "\"" + name.replace("\"", "\"\"") + "\""

    /**CREATE TABLE of a user table: internal columns come first, and then the declared columns are placed in the order in the list. If the table already exists, an error will be reported when executed (migration relies on this to find residues).*/
    fun createTable(name: String, t: TableDecl): String {
        val cols = t.columns.entries.joinToString("") { (col, decl) -> ", ${quote(col)} ${sqlType(decl.type)}" }
        return "CREATE TABLE ${quote(name)} ($INTERNAL_COLUMNS$cols)"
    }

    /**
     *Internal table: _mika_log is a change record (one action per batch, arranged by seq within the batch; op is insert|update|delete，
     *old/new is the JSON of the affected fields of the row), _mika_meta stores the key value (such as schema_version)。
     */
    fun internalTables(): List<String> = listOf(
        "CREATE TABLE IF NOT EXISTS _mika_log (batch INTEGER, seq INTEGER, at INTEGER, action TEXT, source TEXT, " +
            "tbl TEXT, row INTEGER, op TEXT, old TEXT, new TEXT, PRIMARY KEY(batch, seq))",
        "CREATE TABLE IF NOT EXISTS _mika_meta (key TEXT PRIMARY KEY, value TEXT)",
    )

    /**Create internal tables and all user tables in the list, and skip existing ones; schema_version is only written to 1 when it is not yet available, and does not overwrite the migrated value.*/
    fun init(db: SqlDb, m: MiniAppManifest) = db.tx {
        internalTables().forEach { db.exec(it) }
        val existing = db.query("SELECT name FROM sqlite_master WHERE type = 'table'").rows.map { it.single() as String }.toSet()
        m.tables.filterKeys { it !in existing }.forEach { (name, t) -> db.exec(createTable(name, t)) }
        db.exec("INSERT OR IGNORE INTO _mika_meta (key, value) VALUES ('schema_version', '1')")
    }
}
