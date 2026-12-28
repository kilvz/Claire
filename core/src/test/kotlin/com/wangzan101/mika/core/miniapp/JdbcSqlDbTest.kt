package com.wangzan101.mika.core.miniapp

import java.io.File

/** Runs [SqlDbContract] against the JVM library implementation. */
class JdbcSqlDbTest : SqlDbContract() {
    override fun open(file: File, readOnly: Boolean): SqlDb = JdbcOpener.open(file, readOnly)
}
