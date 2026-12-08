package com.wangzan101.mika.core.miniapp

import java.io.File

/**
 *[SqlDb] contract checking, does not rely on JUnit: value type normalization, transaction rollback, WAL and foreign keys, read-only, truncation count, timeout, VACUUM INTO, VACUUM outside the transaction。
 *`SqlDbContract` (core testFixtures, shared between JVM and real machine androidTest) in the test is adjusted one by one [check]；
 *Adjust "Mini Application Library Self-Check" in the App Developer menu [run]. If you add a check, add it here only, and follow it on both sides.。
 */
object SqlDbChecks {
    /**Check failed; inherits [AssertionError], JUnit will fail instead of error.*/
    class Failed(message: String) : AssertionError(message)

    private class Ctx(val dir: File, private val opener: SqlOpener) {
        fun db(name: String = "app.db", readOnly: Boolean = false) = opener.open(dir.resolve(name), readOnly)
    }

    private val CASES: Map<String, Ctx.() -> Unit> = linkedMapOf(
        "roundTripsTypes" to {
            db().use { db ->
                db.exec("CREATE TABLE t (i INTEGER, r REAL, s TEXT, n TEXT, b BLOB)")
                eq(1, db.exec("INSERT INTO t VALUES (?, ?, ?, ?, ?)", listOf(42L, 1.5, "Hello", null, byteArrayOf(1, 2))))
                //Small integers are read as Integer in JDBC, and they need to be normalized to Long here.
                db.exec("INSERT INTO t (i) VALUES (7)")
                val r = db.query("SELECT i, r, s, n, b FROM t ORDER BY rowid")
                eq(listOf("i", "r", "s", "n", "b"), r.columns)
                eq(listOf(42L, 1.5, "Hello", null), r.rows[0].take(4))
                ensure((r.rows[0][4] as? ByteArray)?.contentEquals(byteArrayOf(1, 2)) == true) { "blob was ${r.rows[0][4]}" }
                eq(7L, r.rows[1][0])
                eq(2, r.total)
            }
        },
        "txRollsBackOnThrow" to {
            db().use { db ->
                db.exec("CREATE TABLE t (x INTEGER)")
                val e = thrown {
                    db.tx {
                        db.exec("INSERT INTO t VALUES (1)")
                        //The inner layer merges directly into the outer layer, and rolls back together when the outer layer is thrown.
                        db.tx { db.exec("INSERT INTO t VALUES (2)") }
                        error("boom")
                    }
                }
                ensure(e is IllegalStateException) { "expected IllegalStateException but was $e" }
                eq(listOf(listOf<Any?>(0L)), db.query("SELECT count(*) FROM t").rows)
                eq(3, db.tx { db.exec("INSERT INTO t VALUES (3)"); 3 })
                eq(listOf(listOf<Any?>(1L)), db.query("SELECT count(*) FROM t").rows)
            }
        },
        "opensInWalWithForeignKeysOff" to {
            db().use { db ->
                eq("wal", db.query("PRAGMA journal_mode").rows.single().single())
                eq(0L, db.query("PRAGMA foreign_keys").rows.single().single())
            }
        },
        "readOnlyRejectsWrites" to {
            db().use { it.exec("CREATE TABLE t (x INTEGER)"); it.exec("INSERT INTO t VALUES (1)") }
            db(readOnly = true).use { db ->
                eq(listOf(listOf<Any?>(1L)), db.query("SELECT x FROM t").rows)
                ensure(thrown { db.exec("INSERT INTO t VALUES (2)") } is Exception) { "the read-only connection accepted a write" }
            }
            db().use { eq(1, it.query("SELECT x FROM t").total) }
        },
        "maxRowsKeepsTotal" to {
            db().use { db ->
                db.exec("CREATE TABLE t (x INTEGER)")
                db.tx { repeat(120) { db.exec("INSERT INTO t VALUES (?)", listOf(it)) } }
                val r = db.query("SELECT x FROM t ORDER BY x", maxRows = 50)
                eq(50, r.rows.size)
                eq(120, r.total)
                eq(49L, r.rows.last().single())
            }
        },
        "timeoutThrowsSqlTimeout" to {
            db().use { db ->
                val sql = "WITH RECURSIVE c(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM c WHERE x < 1000000000) SELECT count(*) FROM c"
                val start = System.nanoTime()
                val e = thrown { db.query(sql, timeoutMs = 200) }
                ensure(e is SqlTimeout) { "expected SqlTimeout but was $e" }
                val ms = (System.nanoTime() - start) / 1_000_000
                ensure(ms < 1500) { "took $ms ms" }
                //Interrupted connections can still be used
                eq(listOf(listOf<Any?>(1L)), db.query("SELECT 1").rows)
            }
        },
        "vacuumIntoCopies" to {
            db().use { db ->
                db.exec("CREATE TABLE t (x TEXT)")
                db.exec("INSERT INTO t VALUES ('a')")
                db.checkpoint()
                db.vacuumInto(dir.resolve("snap.db"))
            }
            db("snap.db", readOnly = true).use { eq(listOf(listOf<Any?>("a")), it.query("SELECT x FROM t").rows) }
        },
        //When exporting, run VACUUM (outside the transaction) for the last time on the copied library; PRAGMA with result lines can also be run through exec
        "vacuumAndPragmaRunThroughExec" to {
            db().use { db ->
                db.exec("CREATE TABLE t (x TEXT)")
                db.exec("INSERT INTO t VALUES ('a')")
                db.exec("DELETE FROM t")
                db.exec("INSERT INTO t VALUES ('b')")
                //The return value is not higher than: sqlite-jdbc reports the number of modified rows written in the last row for VACUUM.
                db.exec("VACUUM")
                db.exec("PRAGMA wal_checkpoint(TRUNCATE)")
                eq(listOf(listOf<Any?>("b")), db.query("SELECT x FROM t").rows)
            }
        },
    )

    /**Check all names, in order.*/
    val names: List<String> get() = CASES.keys.toList()

    /**Run a check in the empty directory [dir]; if it does not throw [Failed], the exception thrown by the library itself will be thrown unchanged.*/
    fun check(name: String, opener: SqlOpener, dir: File) {
        val case = CASES[name] ?: throw IllegalArgumentException("no check named $name")
        Ctx(dir, opener).case()
    }

    /**Use [dir] to go to a new directory for each check and delete it after running; return "name: reason", and the empty list will all pass.*/
    fun run(opener: SqlOpener, dir: File): List<String> {
        dir.deleteRecursively()
        return try {
            names.mapNotNull { name ->
                val d = dir.resolve(name).apply { mkdirs() }
                try {
                    check(name, opener, d)
                    null
                } catch (e: Throwable) {
                    "$name: ${if (e is Failed) e.message else e.toString()}"
                }
            }
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun ensure(ok: Boolean, what: () -> String) {
        if (!ok) throw Failed(what())
    }

    private fun eq(expected: Any?, actual: Any?) = ensure(expected == actual) { "expected $expected but was $actual" }

    private inline fun thrown(block: () -> Unit): Throwable? = try {
        block()
        null
    } catch (e: Throwable) {
        e
    }
}
