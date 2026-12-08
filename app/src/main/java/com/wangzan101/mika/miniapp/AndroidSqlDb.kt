package com.wangzan101.mika.miniapp

import android.database.Cursor
import android.database.DatabaseUtils
import android.database.sqlite.SQLiteCursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteProgram
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.OperationCanceledException
import com.wangzan101.mika.core.miniapp.SqlDb
import com.wangzan101.mika.core.miniapp.SqlOpener
import com.wangzan101.mika.core.miniapp.SqlRows
import com.wangzan101.mika.core.miniapp.SqlTimeout
import java.io.File
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 *[SqlDb] on system SQLite. Same as JdbcSqlDb for JVM testing: only one thread uses this at the same time library，
 *During the transaction, other threads are waiting (the lock is reentrant, tx nesting and exec/query in the transaction will not get stuck), and the inner tx is directly merged into the outer layer.。
 *
 * The read-write library is opened with WAL; the read-only library is opened with OPEN_READONLY (no writing is guaranteed by the connection). Neither build android_metadata
 *(NO_LOCALIZED_COLLATORS), there are only the small application’s own tables in the library; the foreign key is the default value of system SQLite:off。
 */
class AndroidSqlDb(file: File, private val readOnly: Boolean) : SqlDb {
    private val lock = ReentrantLock()
    private var txDepth = 0
    private val db: SQLiteDatabase = SQLiteDatabase.openDatabase(
        file.absolutePath, null,
        SQLiteDatabase.NO_LOCALIZED_COLLATORS or if (readOnly) SQLiteDatabase.OPEN_READONLY
        else SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING,
    )

    /**
   * INSERT/UPDATE/DELETE/REPLACE returns the number of changed rows; otherwise returns 0. Possible with result rows (PRAGMA, SELECT, VACUUM, WITH…）
   * After running through the cursor - the system's execSQL will report when it encounters the result line error。
     */
    override fun exec(sql: String, args: List<Any?>): Int = lock.withLock {
        when (DatabaseUtils.getSqlStatementType(sql)) {
            DatabaseUtils.STATEMENT_UPDATE -> db.compileStatement(sql).use { st ->
                bind(st, args)
                st.executeUpdateDelete()
            }
            DatabaseUtils.STATEMENT_SELECT, DatabaseUtils.STATEMENT_PRAGMA, DatabaseUtils.STATEMENT_OTHER -> {
                cursor(sql, args, null).use { it.count }
                0
            }
            else -> db.compileStatement(sql).use { st ->
                bind(st, args)
                st.execute()
                0
            }
        }
    }

    override fun query(sql: String, args: List<Any?>, maxRows: Int, timeoutMs: Long?): SqlRows = lock.withLock {
        val signal = timeoutMs?.let { CancellationSignal() }
        val fire = signal?.let { s -> Runnable { s.cancel() } }
        if (fire != null) TIMER.postDelayed(fire, timeoutMs!!)
        try {
            cursor(sql, args, signal).use { c ->
                val columns = c.columnNames.toList()
                // getCount walks through the entire result: the total number of rows is calculated, leaving only the first maxRows rows
                val total = c.count
                val rows = ArrayList<List<Any?>>(minOf(total, maxRows))
                while (rows.size < maxRows && c.moveToNext()) rows += columns.indices.map { value(c, it) }
                SqlRows(columns, rows, total)
            }
        } catch (_: OperationCanceledException) {
            throw SqlTimeout()
        } finally {
            fire?.let(TIMER::removeCallbacks)
        }
    }

    override fun <T> tx(block: () -> T): T = lock.withLock {
        if (txDepth > 0) return block()
        db.beginTransactionNonExclusive()
        txDepth++
        try {
            val result = block()
            db.setTransactionSuccessful()
            result
        } finally {
            txDepth--
            db.endTransaction()
        }
    }

    override fun vacuumInto(target: File) = lock.withLock {
        check(txDepth == 0) { "vacuumInto inside a transaction" }
        if (VACUUM_INTO) {
            exec("VACUUM INTO ?", listOf(target.absolutePath))
            return@withLock
        }
        // SQLite in Android 10 is 3.22, and there is no VACUUM INTO (from 3.27): copy the file after writing it back to the main library. Holding the lock, this connection will not be written;
        // Do not copy when there is a reader in the way and cannot write everything back (copying will miss the most recent writes)
        val busy = db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { c -> c.moveToFirst() && c.getInt(0) != 0 }
        check(!busy) { "the database is busy; try the snapshot again" }
        require(!target.exists() || target.length() == 0L) { "$target already exists" }
        File(db.path).copyTo(target, overwrite = true)
    }

    override fun checkpoint() {
        exec("PRAGMA wal_checkpoint(TRUNCATE)")
    }

    override fun close() = lock.withLock { db.close() }

    /** Cursor with type binding parameters: The system's rawQuery only accepts string parameters, which are bound by type one by one in the cursor factory.*/
    private fun cursor(sql: String, args: List<Any?>, signal: CancellationSignal?): Cursor =
        db.rawQueryWithFactory({ _, driver, table, query ->
            bind(query, args)
            SQLiteCursor(driver, table, query)
        }, sql, null, "", signal)

    private fun bind(p: SQLiteProgram, args: List<Any?>) {
        args.forEachIndexed { i, v ->
            val at = i + 1
            when (v) {
                null -> p.bindNull(at)
                is Boolean -> p.bindLong(at, if (v) 1 else 0)
                is Long -> p.bindLong(at, v)
                is Int, is Short, is Byte -> p.bindLong(at, (v as Number).toLong())
                is Double -> p.bindDouble(at, v)
                is Float -> p.bindDouble(at, v.toDouble())
                is ByteArray -> p.bindBlob(at, v)
                else -> p.bindString(at, v.toString())
            }
        }
    }

    /** The values ​​are only Long, Double, String, ByteArray, and null, which are consistent with JdbcSqlDb.*/
    private fun value(c: Cursor, i: Int): Any? = when (c.getType(i)) {
        Cursor.FIELD_TYPE_NULL -> null
        Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
        Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i)
        Cursor.FIELD_TYPE_BLOB -> c.getBlob(i)
        else -> c.getString(i)
    }

    private companion object {
        /** Timeout thread common to all libraries: CancellationSignal to point cancel() query.*/
        val TIMER: Handler by lazy { Handler(HandlerThread("miniapp-sql-timeout").apply { start() }.looper) }

        /** System SQLite does not have VACUUM INTO (since 3.27).*/
        val VACUUM_INTO: Boolean by lazy {
            val v = SQLiteDatabase.create(null).use { db ->
                db.rawQuery("SELECT sqlite_version()", null).use { c -> c.moveToFirst(); c.getString(0) }
            }
            val (major, minor) = v.split('.').map { it.toIntOrNull() ?: 0 } + listOf(0, 0)
            major > 3 || (major == 3 && minor >= 27)
        }
    }
}

/** Open the entrance to the mini application library in the App (use [com.wangzan101.mika.core.miniapp.MiniAppStore]).*/
object AndroidSqlOpener : SqlOpener {
    override fun open(file: File, readOnly: Boolean): SqlDb = AndroidSqlDb(file, readOnly)
}
