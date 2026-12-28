package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.wangzan101.mika.core.miniapp.MiniAppSamples.PARCEL_JSON
import com.wangzan101.mika.core.miniapp.MiniAppSamples.PRICE_WATCH_JSON
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Table creation: internal columns first, column type mapping, internal tables, repeated init neither errors nor loses data. */
class SchemaSqlTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ledger = parseManifest(LEDGER_JSON).getOrThrow()

    private fun open() = JdbcOpener.open(tmp.root.resolve("app.db"), false)

    private fun SqlDb.columns(table: String) = query("PRAGMA table_info(\"$table\")").let { r ->
        val name = r.columns.indexOf("name")
        val type = r.columns.indexOf("type")
        val notNull = r.columns.indexOf("notnull")
        r.rows.map { Triple(it[name] as String, it[type] as String, it[notNull] as Long) }
    }

    private fun SqlDb.tables() =
        query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' ORDER BY name").rows.map { it.single() as String }

    @Test fun createTableHasInternalColumns() = open().use { db ->
        db.exec(SchemaSql.createTable("entries", ledger.tables.getValue("entries")))
        assertEquals(
            listOf("_id", "_created", "_updated", "_source", "amount", "category", "note", "at"),
            db.columns("entries").map { it.first },
        )
    }

    @Test fun columnTypesMapToSqlTypes() = open().use { db ->
        val all = ColType.entries.associate { it.name to ColumnDecl(type = it, required = true, ref = "t", values = listOf("a")) }
        db.exec(SchemaSql.createTable("t", TableDecl(all)))
        val types = db.columns("t").associate { it.first to it.second }
        assertEquals(
            mapOf(
                "_id" to "INTEGER", "_created" to "INTEGER", "_updated" to "INTEGER", "_source" to "TEXT",
                "text" to "TEXT", "number" to "REAL", "money" to "INTEGER", "bool" to "INTEGER", "time" to "INTEGER",
                "date" to "TEXT", "enum" to "TEXT", "ref" to "INTEGER", "json" to "TEXT", "file" to "TEXT",
            ),
            types,
        )
        // required is only validated in actions; the database does not write NOT NULL
        assertEquals(listOf(0L), db.columns("t").map { it.third }.distinct())
    }

    @Test fun keywordNamesAreQuoted() = open().use { db ->
        db.exec(SchemaSql.createTable("order", TableDecl(mapOf("group" to ColumnDecl(ColType.text)))))
        db.exec("INSERT INTO \"order\" (\"group\") VALUES ('x')")
        assertEquals(1L, db.query("SELECT _id FROM \"order\"").rows.single().single())
    }

    @Test fun initCreatesInternalAndUserTables() = open().use { db ->
        SchemaSql.init(db, parseManifest(PRICE_WATCH_JSON).getOrThrow())
        assertEquals(listOf("_mika_log", "_mika_meta", "prices", "products"), db.tables())
        assertEquals(
            listOf("batch", "seq", "at", "action", "source", "tbl", "row", "op", "old", "new"),
            db.columns("_mika_log").map { it.first },
        )
        assertEquals("1", db.query("SELECT value FROM _mika_meta WHERE key = 'schema_version'").rows.single().single())
    }

    @Test fun initIsIdempotent() = open().use { db ->
        SchemaSql.init(db, ledger)
        db.exec("INSERT INTO entries (amount, _source) VALUES (3500, 'user')")
        SchemaSql.init(db, ledger)
        // When the manifest has an extra table, re-running init only adds the new table; existing tables and data stay untouched
        SchemaSql.init(db, parseManifest(PARCEL_JSON).getOrThrow())
        assertEquals(listOf("_mika_log", "_mika_meta", "entries", "parcels"), db.tables())
        assertEquals(listOf(listOf<Any?>(3500L, "user")), db.query("SELECT amount, _source FROM entries").rows)
        assertEquals(1, db.query("SELECT value FROM _mika_meta").total)
    }
}
