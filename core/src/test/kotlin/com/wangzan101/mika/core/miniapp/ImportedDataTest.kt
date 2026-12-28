package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_JSON
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

/** The data.db inside an imported package (design doc §12.2 step 3): first check whether someone else's database is usable, then copy rows into a new database per the manifest, with source always import. */
class ImportedDataTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ledger = parseManifest(LEDGER_JSON).getOrThrow()

    /** A normally exported database: 3 rows recorded, copied out via [MiniAppPackage.exportData]. */
    private fun exported(): File {
        val live = tmp.root.resolve("live.db")
        val out = tmp.root.resolve("export.db")
        JdbcOpener.open(live, false).use { db ->
            SchemaSql.init(db, ledger)
            val engine = ActionEngine(db, ledger, { 1_800_000_000_000L }, ZoneOffset.UTC)
            listOf(12, 30, 7).forEach { engine.run("add", buildJsonObject { put("amount", it); put("note", "n$it") }, "mika:run-1") }
            MiniAppPackage.exportData(db, out, JdbcOpener)
        }
        return out
    }

    /** A database built by hand from [sql]. */
    private fun handMade(vararg sql: String): File = tmp.root.resolve("hand-${System.nanoTime()}.db").also { f ->
        JdbcOpener.open(f, false).use { db -> sql.forEach { db.exec(it) } }
    }

    /** Cannot be used because of [problem]; the English detail (log-only) mentions [part]. */
    private fun unusable(file: File, problem: DataProblem, part: String, m: MiniAppManifest = ledger) {
        val r = ImportedData.check(file, m, JdbcOpener)
        assertTrue("expected unusable, got $r", r is DataCheck.Unusable)
        assertEquals(problem, (r as DataCheck.Unusable).problem)
        assertTrue("detail \"${r.detail}\" should mention \"$part\"", part in r.detail)
    }

    private val entriesTable = SchemaSql.createTable("entries", ledger.tables.getValue("entries"))

    @Test fun exportedDataIsUsable() {
        val r = ImportedData.check(exported(), ledger, JdbcOpener)
        assertEquals(DataCheck.Usable(mapOf("entries" to 3)), r)
        assertEquals(3, (r as DataCheck.Usable).total)
    }

    @Test fun notADatabaseIsUnusable() {
        val f = tmp.root.resolve("junk.db").also { it.writeBytes("this is not sqlite at all".repeat(200).toByteArray()) }
        unusable(f, DataProblem.Unreadable, "SQLite")
    }

    @Test fun missingTableIsUnusable() = unusable(handMade("CREATE TABLE other (x TEXT)"), DataProblem.MissingTable, "entries")

    @Test fun viewInPlaceOfTableIsUnusable() = unusable(
        handMade("CREATE VIEW entries AS WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c) SELECT x FROM c"),
        DataProblem.NotPlainTable, "plain table",
    )

    @Test fun missingOrRetypedColumnIsUnusable() {
        unusable(handMade(entriesTable.replace(", \"note\" TEXT", "")), DataProblem.ColumnMismatch, "entries.note")
        unusable(handMade(entriesTable.replace("\"amount\" INTEGER", "\"amount\" TEXT")), DataProblem.ColumnMismatch, "entries.amount")
        unusable(handMade(entriesTable.replace("_source TEXT, ", "")), DataProblem.ColumnMismatch, "entries._source")
    }

    @Test fun valuesOfTheWrongKindAreNulledOrTheirRowSkipped() {
        // amount is required: if the stored type is wrong, skip the whole row; note is optional: binary values become null and the row is still copied
        val source = handMade(
            entriesTable,
            "INSERT INTO entries (_id, amount) VALUES (1, 'lots')",
            "INSERT INTO entries (_id, amount, note) VALUES (2, 500, x'00ff')",
        )
        assertEquals(DataCheck.Usable(mapOf("entries" to 1), nulled = 1, skipped = 1), ImportedData.check(source, ledger, JdbcOpener))
    }

    @Test fun copyKeepsRowsAndIdsAndMarksThemImported() {
        val target = tmp.root.resolve("new.db")
        JdbcOpener.open(target, false).use { db ->
            SchemaSql.init(db, ledger)
            assertEquals(3, ImportedData.copy(exported(), db, ledger, JdbcOpener))
            val rows = db.query("SELECT _id, amount, note, _source FROM entries ORDER BY _id").rows
            assertEquals(listOf(listOf<Any?>(1L, 1200L, "n12", "import"), listOf<Any?>(2L, 3000L, "n30", "import"), listOf<Any?>(3L, 700L, "n7", "import")), rows)
            // No change log is written: undo numbering starts from scratch, and copied rows have no batch that can be undone
            assertEquals(0L, db.query("SELECT count(*) FROM _mika_log").rows.single().single())
            // Rows added afterwards continue from the largest _id
            ActionEngine(db, ledger, { 1_800_000_000_000L }, ZoneOffset.UTC).run("add", buildJsonObject { put("amount", 1) }, "user")
            assertEquals(4L, db.query("SELECT max(_id) FROM entries").rows.single().single())
        }
    }

    @Test fun copyTakesOnlyTheRowsNotTheSchemaTricks() {
        // Triggers, extra tables and columns, and source markers claiming to come from Claire that the source database carries should not end up in the new database
        val source = handMade(
            entriesTable.replace("\"note\" TEXT", "\"note\" TEXT, \"extra\" TEXT"),
            "CREATE TABLE secrets (x TEXT)",
            "INSERT INTO entries (_id, _created, _updated, _source, amount, note, extra) VALUES (5, 1, 1, 'mika:run-9', 100, 'a', 'zzz')",
            "CREATE TRIGGER wipe AFTER INSERT ON entries BEGIN DELETE FROM entries; END",
        )
        val target = tmp.root.resolve("new.db")
        JdbcOpener.open(target, false).use { db ->
            SchemaSql.init(db, ledger)
            assertEquals(1, ImportedData.copy(source, db, ledger, JdbcOpener))
            assertEquals(listOf(listOf<Any?>(5L, "import")), db.query("SELECT _id, _source FROM entries").rows)
            val names = db.query("SELECT name FROM sqlite_master WHERE type IN ('table', 'trigger')").rows.map { it.single() }
            assertTrue(names.toString(), "secrets" !in names && "wipe" !in names)
            assertEquals(0, db.query("PRAGMA table_info(\"entries\")").rows.count { it[1] == "extra" })
        }
    }

    @Test fun copyRefusesUnusableData() {
        val target = tmp.root.resolve("new.db")
        JdbcOpener.open(target, false).use { db ->
            SchemaSql.init(db, ledger)
            val e = assertThrows(ImportedDataException::class.java) {
                ImportedData.copy(handMade("CREATE TABLE other (x TEXT)"), db, ledger, JdbcOpener)
            }
            assertEquals(DataProblem.MissingTable, e.problem)
            assertEquals(0L, db.query("SELECT count(*) FROM entries").rows.single().single())
        }
    }

    // ---- values go through the same set of conversions again as when written ----

    /** A ledger with one column of each kind (only tables is used here). */
    private val kinds = ledger.copy(
        tables = mapOf(
            "t" to TableDecl(
                linkedMapOf(
                    "e" to ColumnDecl(ColType.enum, values = listOf("a", "b")),
                    "b" to ColumnDecl(ColType.bool),
                    "d" to ColumnDecl(ColType.date),
                    "j" to ColumnDecl(ColType.json),
                    "f" to ColumnDecl(ColType.file),
                    "m" to ColumnDecl(ColType.money),
                    "n" to ColumnDecl(ColType.number),
                    "tm" to ColumnDecl(ColType.time),
                    "r" to ColumnDecl(ColType.ref, ref = "t"),
                    "x" to ColumnDecl(ColType.text),
                ),
            ),
        ),
    )
    private val kindsTable = SchemaSql.createTable("t", kinds.tables.getValue("t"))

    /**
     * The value in column [col] on row 1 doesn't match ([value] is its SQL literal): only null out that value and count it; the other columns (x) of row 1 and row 2 are copied as-is.
     */
    private fun nulledValue(col: String, value: String) {
        val source = handMade(
            kindsTable,
            "INSERT INTO t (_id, ${SchemaSql.quote(col)}, x) VALUES (1, $value, 'keep')",
            "INSERT INTO t (_id, x) VALUES (2, 'other')",
        )
        assertEquals(DataCheck.Usable(mapOf("t" to 2), nulled = 1), ImportedData.check(source, kinds, JdbcOpener))
        JdbcOpener.open(tmp.root.resolve("new-${System.nanoTime()}.db"), false).use { db ->
            db.exec(kindsTable)
            assertEquals(2, ImportedData.copy(source, db, kinds, JdbcOpener))
            assertEquals(
                listOf(listOf<Any?>(1L, null, "keep"), listOf<Any?>(2L, null, "other")),
                db.query("SELECT _id, ${SchemaSql.quote(col)}, x FROM t ORDER BY _id").rows,
            )
        }
    }

    @Test fun enumOutsideItsOptionsIsNulled() = nulledValue("e", "'c'")

    @Test fun boolOtherThanZeroOrOneIsNulled() = nulledValue("b", "7")

    @Test fun malformedDateIsNulled() {
        nulledValue("d", "'2026-13-01'")
        nulledValue("d", "'2026-1-1'")
        // On write, "today" is replaced with the current date, but a "today" stored in the database is not a date
        nulledValue("d", "'today'")
    }

    @Test fun malformedJsonIsNulled() = nulledValue("j", "'{\"a\": '")

    @Test fun filePathOutsideDataFilesIsNulled() {
        // Out-of-bounds paths never enter the new database, so nothing will try to parse them
        nulledValue("f", "'../x'")
        nulledValue("f", "'/etc/passwd'")
        nulledValue("f", "'a//b'")
    }

    @Test fun valuesOfTheWrongStorageClassAreNulled() {
        nulledValue("m", "'lots'")
        nulledValue("n", "x'00ff'")
        nulledValue("tm", "'soon'")
    }

    @Test fun requiredColumnThatDoesNotFitSkipsTheRow() {
        val strict = kinds.copy(tables = mapOf("t" to TableDecl(kinds.tables.getValue("t").columns + ("e" to ColumnDecl(ColType.enum, required = true, values = listOf("a", "b"))))))
        // Row 1's required e doesn't match, so the whole row isn't copied; its b doesn't match either, but the row is already skipped and no longer counted as nulled
        val source = handMade(
            SchemaSql.createTable("t", strict.tables.getValue("t")),
            "INSERT INTO t (_id, e, b) VALUES (1, 'c', 7)",
            "INSERT INTO t (_id, e, b) VALUES (2, 'a', 9)",
        )
        assertEquals(DataCheck.Usable(mapOf("t" to 1), nulled = 1, skipped = 1), ImportedData.check(source, strict, JdbcOpener))
    }

    @Test fun idOutsideTheSafeRangeIsUnusable() {
        listOf("9223372036854775807", "${ImportedData.MAX_ID + 1}", "0", "-5").forEach { id ->
            unusable(handMade(kindsTable, "INSERT INTO t (_id) VALUES ($id)"), DataProblem.WrongValue, "_id", kinds)
        }
    }

    @Test fun copyRefusesABadIdAndLeavesTheTargetEmpty() {
        val source = handMade(kindsTable, "INSERT INTO t (_id, e) VALUES (1, 'a')", "INSERT INTO t (_id, e) VALUES (0, 'b')")
        JdbcOpener.open(tmp.root.resolve("new.db"), false).use { db ->
            db.exec(kindsTable)
            val e = assertThrows(ImportedDataException::class.java) { ImportedData.copy(source, db, kinds, JdbcOpener) }
            assertEquals(DataProblem.WrongValue, e.problem)
            assertEquals(0L, db.query("SELECT count(*) FROM t").rows.single().single())
        }
    }

    @Test fun ownExportAfterSchemaChangesImportsWithLeftoverValuesNulledAndCounted() {
        fun table(vararg cols: Pair<String, ColumnDecl>) = ledger.copy(tables = mapOf("t" to TableDecl(linkedMapOf(*cols))))
        val before = table(
            "cat" to ColumnDecl(ColType.enum, values = listOf("a", "b", "c")),
            "kind" to ColumnDecl(ColType.enum, required = true, values = listOf("x", "y")),
            "day" to ColumnDecl(ColType.text),
            "note" to ColumnDecl(ColType.text),
        )
        // Remove one option from each enum (one optional, one required), and change the text column to a date
        val after = table(
            "cat" to ColumnDecl(ColType.enum, values = listOf("a", "b")),
            "kind" to ColumnDecl(ColType.enum, required = true, values = listOf("x")),
            "day" to ColumnDecl(ColType.date),
            "note" to ColumnDecl(ColType.text),
        )
        val out = tmp.root.resolve("own-export.db")
        JdbcOpener.open(tmp.root.resolve("own.db"), false).use { db ->
            SchemaSql.init(db, before)
            db.exec("INSERT INTO t (cat, kind, day, note) VALUES ('a', 'x', '2026-11-30', 'n1')")
            db.exec("INSERT INTO t (cat, kind, day, note) VALUES ('c', 'x', 'next tuesday', 'n2')")
            db.exec("INSERT INTO t (cat, kind, day, note) VALUES ('b', 'y', NULL, 'n3')")
            db.exec("INSERT INTO t (cat, kind, day, note) VALUES (NULL, 'x', '2026-12-01', 'n4')")
            val plan = SchemaDiff.plan(before, after, emptyList(), db)
            // All three changes lose data; proceed once the user has confirmed
            assertEquals(3, plan.destructive.size)
            SchemaDiff.apply(db, plan, ZoneOffset.UTC)
            // Migration leaves unmatched old values in the database as-is
            assertEquals(listOf<Any?>("c", "next tuesday"), db.query("SELECT cat, day FROM t WHERE _id = 2").rows.single())
            assertEquals("y", db.query("SELECT kind FROM t WHERE _id = 3").rows.single().single())
            MiniAppPackage.exportData(db, out, JdbcOpener)
        }
        // Row 2's cat and day are nulled (2 cells); row 3's required kind doesn't match, so the whole row is skipped; rows 1 and 4 are unchanged
        assertEquals(DataCheck.Usable(mapOf("t" to 3), nulled = 2, skipped = 1), ImportedData.check(out, after, JdbcOpener))
        JdbcOpener.open(tmp.root.resolve("imported.db"), false).use { db ->
            SchemaSql.init(db, after)
            assertEquals(3, ImportedData.copy(out, db, after, JdbcOpener))
            assertEquals(
                listOf(
                    listOf<Any?>(1L, "a", "x", "2026-11-30", "n1"),
                    listOf<Any?>(2L, null, "x", null, "n2"),
                    listOf<Any?>(4L, null, "x", "2026-12-01", "n4"),
                ),
                db.query("SELECT _id, cat, kind, day, note FROM t ORDER BY _id").rows,
            )
        }
    }

    @Test fun goodValuesOfEveryKindCopyAsWritesWouldStoreThem() {
        val source = handMade(
            kindsTable,
            // Amounts above 2^53 cents must still be exact to the cent; json is stored in compact form; integers in decimal columns are accepted as-is
            "INSERT INTO t (_id, e, b, d, j, f, m, n, tm, r, x) VALUES " +
                "(3, 'b', 1, '2026-11-30', '{\"a\": [1, 2]}', 'photos/x.jpg', 9007199254740993, 2, 1800000000000, 3, 'hi')",
            "INSERT INTO t (_id) VALUES (${ImportedData.MAX_ID})",
        )
        JdbcOpener.open(tmp.root.resolve("new.db"), false).use { db ->
            db.exec(kindsTable)
            assertEquals(2, ImportedData.copy(source, db, kinds, JdbcOpener))
            val rows = db.query("SELECT _id, e, b, d, j, f, m, n, tm, r, x, _source FROM t ORDER BY _id").rows
            assertEquals(
                listOf<Any?>(3L, "b", 1L, "2026-11-30", "{\"a\":[1,2]}", "photos/x.jpg", 9007199254740993L, 2.0, 1800000000000L, 3L, "hi", "import"),
                rows[0],
            )
            assertEquals(listOf<Any?>(ImportedData.MAX_ID) + List(10) { null } + "import", rows[1])
            // Copied in right at the ID ceiling, so rows inserted afterwards can still continue the sequence
            db.exec("INSERT INTO t (x) VALUES ('next')")
            assertEquals(ImportedData.MAX_ID + 1, db.query("SELECT max(_id) FROM t").rows.single().single())
        }
    }
}
