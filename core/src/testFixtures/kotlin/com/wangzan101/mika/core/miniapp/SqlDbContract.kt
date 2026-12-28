package com.wangzan101.mika.core.miniapp

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Contract for [SqlDb]: the checks themselves live in core's [SqlDbChecks] (the app's "mini-app DB self-check" runs them too); here each check gets one test.
 * On the JVM, JdbcSqlDb extends it (unit tests in core and app); on real devices, AndroidSqlDb is extended by the app's androidTest.
 */
abstract class SqlDbContract {
    @get:Rule val tmp = TemporaryFolder()

    /** Opens a database from a file; a [readOnly] connection cannot write. */
    abstract fun open(file: File, readOnly: Boolean): SqlDb

    private fun check(name: String) = SqlDbChecks.check(name, SqlOpener(::open), tmp.newFolder(name))

    @Test fun roundTripsTypes() = check("roundTripsTypes")
    @Test fun txRollsBackOnThrow() = check("txRollsBackOnThrow")
    @Test fun opensInWalWithForeignKeysOff() = check("opensInWalWithForeignKeysOff")
    @Test fun readOnlyRejectsWrites() = check("readOnlyRejectsWrites")
    @Test fun maxRowsKeepsTotal() = check("maxRowsKeepsTotal")
    @Test fun timeoutThrowsSqlTimeout() = check("timeoutThrowsSqlTimeout")
    @Test fun vacuumIntoCopies() = check("vacuumIntoCopies")
    @Test fun vacuumAndPragmaRunThroughExec() = check("vacuumAndPragmaRunThroughExec")

    /** Reminds us when [SqlDbChecks] gains a check without a test here: every check must have a test with the same name. */
    @Test fun everyCheckHasATest() {
        val tests = SqlDbContract::class.java.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }.map { it.name }.toSet()
        assertEquals(emptyList<String>(), SqlDbChecks.names.filter { it !in tests })
    }
}
