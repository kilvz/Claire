package com.wangzan101.mika.cap.phonedata

import java.util.concurrent.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class StorageStatsQueryTest {
    @Test fun retriesOneTransientFailure() {
        var attempts = 0

        val result = retryStorageQuery {
            attempts++
            if (attempts == 1) error("stats not ready")
            "ok"
        }

        assertEquals("ok", result)
        assertEquals(2, attempts)
    }

    @Test fun stopsAfterSecondFailure() {
        var attempts = 0
        try {
            retryStorageQuery<String> {
                attempts++
                error("still unavailable")
            }
            fail("expected the second query failure")
        } catch (_: IllegalStateException) {
            assertEquals(2, attempts)
        }
    }

    @Test fun doesNotRetryCancellation() {
        var attempts = 0
        try {
            retryStorageQuery<String> {
                attempts++
                throw CancellationException("cancelled")
            }
            fail("expected cancellation")
        } catch (_: CancellationException) {
            assertEquals(1, attempts)
        }
    }

    @Test fun doesNotRetryMissingPermission() {
        var attempts = 0
        try {
            retryStorageQuery<String> {
                attempts++
                throw SecurityException("no usage access")
            }
            fail("expected SecurityException")
        } catch (_: SecurityException) {
            assertEquals(1, attempts)
        }
    }

    private fun row(pkg: String, bytes: Long) = StorageRow(pkg, pkg, bytes, 0, 0)

    // With "Usage access" off: querying Claire itself (same uid) still succeeds, querying other apps is denied. Must not return a list containing only Claire,
    // must throw on the first denied app (the tool then requests permission and retries, reporting permission_missing if still failing), and must not query the remaining hundreds of packages one by one
    @Test fun missingPermissionThrowsInsteadOfListingOnlyMika() = runTest {
        val queried = mutableListOf<String>()
        val installed = listOf("com.wangzan101.mika", "com.other.a", "com.other.b", "com.other.c")
        try {
            storageReport(installed, 50, { it }) { pkg ->
                queried += pkg
                if (pkg == "com.wangzan101.mika") row(pkg, 10) else throw SecurityException("Caller does not have access")
            }
            fail("expected SecurityException")
        } catch (_: SecurityException) {
            assertEquals(listOf("com.wangzan101.mika", "com.other.a"), queried)
        }
    }

    // With permission, take the top entries sorted by total descending; other failures for individual packages are recorded without affecting the rest
    @Test fun ranksReadableAppsAndKeepsOtherFailures() = runTest {
        val out = storageReport(listOf("a", "b", "c", "d"), 2, { it }) { pkg ->
            when (pkg) {
                "b" -> error("gone")
                else -> row(pkg, mapOf("a" to 5L, "c" to 30L, "d" to 20L).getValue(pkg))
            }
        }
        assertEquals(listOf("c", "d"), out["apps"]!!.jsonArray.map { it.jsonObject["package"]!!.jsonPrimitive.content })
        assertEquals(3, out["readable_packages"]!!.jsonPrimitive.int)
        assertEquals(1, out["failed_packages"]!!.jsonPrimitive.int)
    }

    // Stop querying once the job is cancelled
    @Test fun stopsQueryingOnceCancelled() {
        val job = Job()
        var queried = 0
        try {
            runBlocking(job) {
                storageReport((1..100).map { "p$it" }, 50, { it }) { pkg ->
                    if (++queried == 3) job.cancel()
                    row(pkg, 1)
                }
            }
            fail("expected cancellation")
        } catch (_: CancellationException) {
            assertEquals(3, queried)
        }
    }
}
