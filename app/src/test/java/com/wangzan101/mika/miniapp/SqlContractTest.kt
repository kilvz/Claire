package com.wangzan101.mika.miniapp

import com.wangzan101.mika.core.miniapp.JdbcOpener
import com.wangzan101.mika.core.miniapp.JdbcSqlDb
import com.wangzan101.mika.core.miniapp.SqlDb
import com.wangzan101.mika.core.miniapp.SqlDbChecks
import com.wangzan101.mika.core.miniapp.SqlDbContract
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * The DB contract also compiles and passes in the app's unit tests (JdbcSqlDb). AndroidSqlDb needs the real device's system SQLite:
 * androidTest's AndroidSqlContractTest runs the same contract, and the developer menu's "Mini-app DB self-check" runs the same [SqlDbChecks].
 */
class SqlContractTest : SqlDbContract() {
    override fun open(file: File, readOnly: Boolean): SqlDb = JdbcSqlDb(file, readOnly)

    /** [SqlDbChecks.run] used for the self-check: returns empty when everything passes, and deletes the directory when done. */
    @Test fun selfTestRunPassesOnJdbcAndCleansUp() {
        val dir = tmp.root.resolve("selftest")
        assertEquals(emptyList<String>(), SqlDbChecks.run(JdbcOpener, dir))
        assertFalse(dir.exists())
    }
}
