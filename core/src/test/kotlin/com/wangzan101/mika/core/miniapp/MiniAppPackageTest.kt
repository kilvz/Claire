package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_HTML
import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.wangzan101.mika.core.miniapp.MiniAppSamples.PARCEL_JSON
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.time.ZoneOffset
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Export and reading of .mikaapp packages (design doc §12.1, §12.2). */
class MiniAppPackageTest {
    @get:Rule val tmp = TemporaryFolder()

    private val ledger = parseManifest(LEDGER_JSON).getOrThrow()
    private val meta = PackageMeta(mikaVersion = "1.2.3", lib = 1, note = "第一版", withData = false)
    private val files = mapOf(
        "ui/index.html" to LEDGER_HTML.toByteArray(),
        "ui/style.css" to "body{}".toByteArray(),
        "scripts/sum.js" to "return 1".toByteArray(),
        "icon.png" to byteArrayOf(1, 2, 3),
    )
    private val appJson = MiniAppJson.encodeToString(MiniAppManifest.serializer(), ledger).toByteArray()
    private val metaJson = MiniAppJson.encodeToString(PackageMeta.serializer(), meta).toByteArray()

    /** Manually assembles a zip in the given order, used to craft various malformed packages. */
    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { z ->
            entries.forEach { (name, bytes) ->
                z.putNextEntry(ZipEntry(name))
                z.write(bytes)
                z.closeEntry()
            }
        }
    }.toByteArray()

    private fun valid(vararg extra: Pair<String, ByteArray>) = zip("app.json" to appJson, "meta.json" to metaJson, *extra)

    /** Unreadable: the broad reason category is [problem] (the UI reports it), and the English detail (logs only) mentions [messagePart]. */
    private fun assertRejected(bytes: ByteArray, messagePart: String, problem: PackageProblem = PackageProblem.Invalid) {
        val r = MiniAppPackage.read(bytes)
        assertTrue("expected failure, got $r", r.isFailure)
        val e = r.exceptionOrNull() as PackageException
        val msg = e.message.orEmpty()
        assertTrue("message \"$msg\" should mention \"$messagePart\"", messagePart in msg)
        assertEquals(msg, problem, e.problem)
    }

    /** Replace every [from] in the zip bytes with an equal-length [to] (in both local headers and central directory names). */
    private fun sameNames(bytes: ByteArray, from: String, to: String): ByteArray {
        require(from.length == to.length)
        return String(bytes, Charsets.ISO_8859_1).replace(from, to).toByteArray(Charsets.ISO_8859_1)
    }

    private fun entryNames(bytes: ByteArray): List<String> = ZipInputStream(bytes.inputStream()).use { z ->
        generateSequence { z.nextEntry }.map { it.name }.toList()
    }

    @Test fun roundTripWithoutData() {
        val bytes = MiniAppPackage.export(PackageContent(ledger, files, meta, null))
        val back = MiniAppPackage.read(bytes).getOrThrow()

        assertEquals(ledger, back.manifest)
        assertEquals(meta, back.meta)
        assertNull(back.data)
        assertEquals(files.keys, back.files.keys)
        files.forEach { (p, b) -> assertArrayEquals(p, b, back.files.getValue(p)) }
        // Fixed order: app.json, meta.json, icon.png, ui/ and scripts/ sorted
        assertEquals(listOf("app.json", "meta.json", "icon.png", "scripts/sum.js", "ui/index.html", "ui/style.css"), entryNames(bytes))
        // Same input yields the same bytes (fixed file timestamps, fixed order)
        assertArrayEquals(bytes, MiniAppPackage.export(PackageContent(ledger, files.entries.reversed().associate { it.toPair() }, meta, null)))
    }

    @Test fun roundTripWithData() {
        val dbFile = tmp.root.resolve("live.db")
        JdbcOpener.open(dbFile, false).use { db ->
            SchemaSql.init(db, ledger)
            val engine = ActionEngine(db, ledger, { 1_800_000_000_000L }, ZoneOffset.UTC)
            repeat(3) { i -> engine.run("add", buildJsonObject { put("amount", 10 + i) }, "user") }
            engine.run("add", buildJsonObject { put("amount", 99) }, "feed:sms")
            val last = engine.run("add", buildJsonObject { put("amount", 7) }, "mcp") as ActionResult.Wrote
            // Undo a batch: leaves undone:<batch> in _mika_meta, plus batch_high
            assertTrue(engine.undo(last.batch, "user") is ActionResult.Wrote)
            assertTrue(db.query("SELECT 1 FROM _mika_meta WHERE key LIKE 'undone:%'").total > 0)
            BatchNumbers.recordTableDrop(db, "old_table")

            val copy = tmp.root.resolve("export.db")
            MiniAppPackage.exportData(db, copy, JdbcOpener)

            // The original database is unaffected
            assertEquals(1, db.query("SELECT 1 FROM sqlite_master WHERE name = '_mika_log'").total)
            assertTrue(db.query("SELECT count(*) FROM _mika_log").rows.single().single() as Long > 0)

            val data = copy.readBytes()
            val bytes = MiniAppPackage.export(PackageContent(ledger, files, meta.copy(withData = true), data))
            assertEquals("data.db", entryNames(bytes).last())
            val back = MiniAppPackage.read(bytes).getOrThrow()
            assertTrue(back.meta.withData)
            assertArrayEquals(data, back.data)

            val imported = tmp.root.resolve("imported.db").also { it.writeBytes(back.data!!) }
            JdbcOpener.open(imported, true).use { idb ->
                assertEquals(0, idb.query("SELECT 1 FROM sqlite_master WHERE name = '_mika_log'").total)
                assertEquals(4L, idb.query("SELECT count(*) FROM entries").rows.single().single())
                assertEquals(listOf("import"), idb.query("SELECT DISTINCT _source FROM entries").rows.map { it.single() })
                assertEquals(
                    listOf(listOf("schema_version", "1")),
                    idb.query("SELECT key, value FROM _mika_meta ORDER BY key").rows,
                )
            }
        }
    }

    @Test fun exportedDataLeavesNoTraceOfTheLog() {
        val dbFile = tmp.root.resolve("live.db")
        JdbcOpener.open(dbFile, false).use { db ->
            SchemaSql.init(db, ledger)
            val engine = ActionEngine(db, ledger, { 1_800_000_000_000L }, ZoneOffset.UTC)
            engine.run("add", buildJsonObject { put("amount", 5); put("note", "SECRET-NOTE-IN-LOG") }, "mika:run-77")
            engine.run("remove", buildJsonObject { put("_id", 1) }, "user")
            val copy = tmp.root.resolve("export.db")
            MiniAppPackage.exportData(db, copy, JdbcOpener)
            val text = String(copy.readBytes(), Charsets.ISO_8859_1)
            // Deleted rows live only in the log; with the log table dropped and the DB compacted, neither the row nor its source marker should remain in the file
            assertFalse("SECRET-NOTE-IN-LOG" in text)
            assertFalse("mika:run-77" in text)
            assertFalse(tmp.root.resolve("export.db-wal").let { it.exists() && it.length() > 0 })
        }
    }

    @Test fun bindingsAreStripped() {
        val parcel = parseManifest(PARCEL_JSON).getOrThrow()
        val bound = parcel.copy(
            feeds = parcel.feeds.map { f ->
                f.on.notification?.let { n -> f.copy(on = f.on.copy(notification = n.copy(apps = listOf("com.example.express")))) } ?: f
            },
        )
        assertTrue(bound.feeds.any { it.on.notification?.apps?.isNotEmpty() == true })

        val stripped = MiniAppPackage.stripBindings(bound)
        assertTrue(stripped.feeds.all { it.on.notification?.apps.isNullOrEmpty() })
        // Only apps is cleared; everything else is left untouched
        assertEquals(bound.feeds.map { it.on.notification?.match }, stripped.feeds.map { it.on.notification?.match })
        assertEquals(parcel, stripped)
        // Sources such as schedules and web pages have no bindings, so they are kept as-is
        assertEquals(ledger.copy(feeds = ledger.feeds.map { f -> f.copy(on = f.on.copy(notification = f.on.notification?.copy(apps = emptyList()))) }), MiniAppPackage.stripBindings(ledger))
    }

    @Test fun packageWithTraversalIsRejected() {
        val x = "x".toByteArray()
        assertRejected(valid("../evil.txt" to x), "../evil.txt")
        assertRejected(valid("ui/../../evil.txt" to x), "..")
        assertRejected(valid("/etc/passwd" to x), "/etc/passwd")
        assertRejected(valid("ui\\..\\evil.txt" to x), "ui\\..\\evil.txt")
        assertRejected(valid("notes.txt" to x), "notes.txt")
        assertRejected(valid("ui//x.html" to x), "ui//x.html")
        // ZipOutputStream refuses duplicate entry names: write two different names of equal length first, then patch the bytes so the names match
        assertRejected(sameNames(valid("ui/a.html" to x, "ui/b.html" to x), "ui/b.html", "ui/a.html"), "duplicate")
        assertRejected(sameNames(valid("app.jsoX" to x), "app.jsoX", "app.json"), "duplicate")
        // Directory entries are allowed, as long as they are in an allowed location
        assertTrue(MiniAppPackage.read(valid("ui/" to ByteArray(0), "ui/index.html" to x)).isSuccess)
        assertRejected(valid("etc/" to ByteArray(0)), "etc/")
    }

    @Test fun oversizedPackageIsRejected() {
        // A 6 MB all-zero file compresses to only a few KB, so the limit is enforced on the actual decompressed byte count
        val bomb = valid("ui/zeros.bin" to ByteArray(6 * 1024 * 1024))
        assertTrue(bomb.size < 100 * 1024)
        assertRejected(bomb, "5 MB", PackageProblem.TooLarge)
        // Splitting it across several files that add up to too much is rejected the same way
        val parts = (1..3).map { "ui/part$it.bin" to ByteArray(2 * 1024 * 1024) }.toTypedArray()
        assertRejected(valid(*parts), "5 MB", PackageProblem.TooLarge)
        // Just under the limit is fine
        assertTrue(MiniAppPackage.read(valid("ui/ok.bin" to ByteArray(4 * 1024 * 1024))).isSuccess)
    }

    @Test fun tooManyFilesIsRejected() {
        // Every entry counts: app.json, meta.json, and directories too
        val ok = listOf("ui/" to ByteArray(0)) + (1..MiniAppPackage.MAX_FILES - 3).map { "ui/f$it.txt" to "a".toByteArray() }
        assertTrue(MiniAppPackage.read(valid(*ok.toTypedArray())).isSuccess)
        val tooMany = ok + ("ui/one-more.txt" to "a".toByteArray())
        assertRejected(valid(*tooMany.toTypedArray()), "200")
        // Directory entries alone are blocked too: 201 empty directories
        val dirs = (1..MiniAppPackage.MAX_FILES + 1).map { "ui/d$it/" to ByteArray(0) }
        assertRejected(zip(*dirs.toTypedArray()), "200")
    }

    @Test fun directoryEntryCarryingDataIsRejected() {
        // Name looks like a valid directory but it carries 6 MB of zeros: must not be silently inflated when skipped
        val bomb = valid("ui/d0/" to ByteArray(6 * 1024 * 1024))
        assertTrue(bomb.size < 100 * 1024)
        assertRejected(bomb, "ui/d0/")
        // Even a single byte is not allowed
        assertRejected(valid("ui/d1/" to byteArrayOf(0)), "has data")
    }

    @Test fun requiredEntriesAndMetaAreChecked() {
        assertRejected(zip("meta.json" to metaJson), "app.json")
        assertRejected(zip("app.json" to appJson), "meta.json")
        assertRejected(zip("app.json" to "{not json".toByteArray(), "meta.json" to metaJson), "app.json")
        assertRejected(zip("app.json" to appJson, "meta.json" to "{}".toByteArray()), "meta.json")
        val future = """{"format":2,"mikaVersion":"9","lib":3,"note":"","withData":false,"extra":1}""".toByteArray()
        assertRejected(zip("app.json" to appJson, "meta.json" to future), "newer", PackageProblem.NewerFormat)
        // withData and data.db must agree
        assertRejected(valid("data.db" to byteArrayOf(1)), "data.db")
        val withData = MiniAppJson.encodeToString(PackageMeta.serializer(), meta.copy(withData = true)).toByteArray()
        assertRejected(zip("app.json" to appJson, "meta.json" to withData), "data.db")
        assertRejected("not a zip at all".toByteArray(), "app.json")
    }

    @Test fun exportRefusesFilesOutsideThePackageLayout() {
        assertThrows(IllegalArgumentException::class.java) {
            MiniAppPackage.export(PackageContent(ledger, mapOf("notes.txt" to byteArrayOf(1)), meta, null))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MiniAppPackage.export(PackageContent(ledger, files, meta.copy(withData = true), null))
        }
    }
}
