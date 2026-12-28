package com.wangzan101.mika.miniapp

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wangzan101.mika.core.miniapp.SqlDb
import com.wangzan101.mika.core.miniapp.SqlDbContract
import org.junit.runner.RunWith
import java.io.File

/** Library contract on the device's system SQLite ([AndroidSqlOpener]): runs the same suite as JdbcSqlDb on the JVM. */
@RunWith(AndroidJUnit4::class)
class AndroidSqlContractTest : SqlDbContract() {
    override fun open(file: File, readOnly: Boolean): SqlDb = AndroidSqlOpener.open(file, readOnly)
}
