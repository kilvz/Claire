package com.wangzan101.mika.core.miniapp

import java.io.Closeable
import java.io.File

/**
 *A SQLite library for small applications. The core only recognizes this interface: the App is implemented by SQLite of Android system，
 *JdbcSqlDb of testFixtures is used in JVM testing. When opened, it is always WAL and foreign keys are closed.。
 */
interface SqlDb : Closeable {
    /**Execute a statement that does not fetch rows (create table, write, PRAGMA settings) and return the number of changed rows; a statement that does not change rows returns 0.*/
    fun exec(sql: String, args: List<Any?> = emptyList()): Int

    /**
     *Take the line. Keep at most [maxRows] rows, [SqlRows.total] is still the total number of rows without truncation。
     *When [timeoutMs] is given, it will interrupt and throw [SqlTimeout]。
     */
    fun query(sql: String, args: List<Any?> = emptyList(), maxRows: Int = Int.MAX_VALUE, timeoutMs: Long? = null): SqlRows

    /**If you run [block] in a transaction, the entire transaction will be rolled back if it is thrown. Nestable: The inner layer is directly executed into the outer layer.*/
    fun <T> tx(block: () -> T): T

    /**Copy the entire library into an independent library file (for snapshots and exports); [target] cannot already exist and be non-empty, nor can it be called in [tx].*/
    fun vacuumInto(target: File)

    /**Write the contents of WAL back to the main library file.*/
    fun checkpoint()
}

/**Query results. The only values ​​available are Long, Double, String, ByteArray, and null; [total] is the number of rows without truncation.*/
data class SqlRows(val columns: List<String>, val rows: List<List<Any?>>, val total: Int)

/**The query exceeded the time limit and was interrupted.*/
class SqlTimeout : Exception()

/**Open a library by file; [readOnly] connections cannot write in (guaranteed by the connection itself).*/
fun interface SqlOpener {
    fun open(file: File, readOnly: Boolean): SqlDb
}
