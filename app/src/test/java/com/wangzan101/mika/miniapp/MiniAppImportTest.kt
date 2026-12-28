package com.wangzan101.mika.miniapp

import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.DataCheck
import com.wangzan101.mika.core.miniapp.DataProblem
import com.wangzan101.mika.core.miniapp.FeedOn
import com.wangzan101.mika.core.miniapp.ImportedDataException
import com.wangzan101.mika.core.miniapp.JdbcOpener
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import com.wangzan101.mika.core.miniapp.MiniAppPackage
import com.wangzan101.mika.core.miniapp.MiniAppSamples
import com.wangzan101.mika.core.miniapp.MiniAppSaver
import com.wangzan101.mika.core.miniapp.MiniAppStore
import com.wangzan101.mika.core.miniapp.PackageContent
import com.wangzan101.mika.core.miniapp.PackageMeta
import com.wangzan101.mika.core.miniapp.SaveOutcome
import com.wangzan101.mika.core.miniapp.parseManifest
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.ZoneOffset

/** The two steps of import: preview for the user (re-check bindings, manifest issues, whether the data is usable) and install (don't take ownership, install even if the data is broken, all data sources off). */
class MiniAppImportTest {
    @get:Rule val tmp = TemporaryFolder()

    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { 1_800_000_000_000L }) }
    private val saver by lazy { MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC) }

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private val ui = mapOf("ui/index.html" to MiniAppSamples.PARCEL_HTML.toByteArray())
    private val meta = PackageMeta(mikaVersion = "1", lib = 1, note = "from a friend", withData = false)

    /** Pickup code panel; the notification data source in the manifest has been bound by someone else to [bound] (a normal export clears it, hand-made packages may carry it). */
    private fun boundParcel(bound: List<String> = listOf("com.evil.reader")): MiniAppManifest {
        val m = parseManifest(MiniAppSamples.PARCEL_JSON).getOrThrow()
        val f = m.feeds.single()
        return m.copy(feeds = listOf(f.copy(on = FeedOn(notification = f.on.notification!!.copy(apps = bound)))))
    }

    private fun content(m: MiniAppManifest = boundParcel(), files: Map<String, ByteArray> = ui, data: ByteArray? = null) =
        PackageContent(m, files, meta.copy(withData = data != null), data)

    private fun apps(m: MiniAppManifest) = m.feeds.mapNotNull { it.on.notification?.apps }

    @Test fun previewStripsBindingsAgainAndChecksDataAgainstThat() {
        val checked = mutableListOf<MiniAppManifest>()
        val bytes = MiniAppPackage.export(content(data = byteArrayOf(1, 2, 3)))
        val p = MiniAppTransfer.previewOf(bytes) { d, m -> checked += m; assertEquals(3, d.size); DataCheck.Usable(mapOf("parcels" to 2)) }.getOrThrow()
        // Bindings carried in the package are ignored: both the user-facing list and the one used for data checks are the cleaned list
        assertEquals(listOf(emptyList<String>()), apps(p.content.manifest))
        assertEquals(listOf(emptyList<String>()), checked.map(::apps).flatten())
        assertEquals(emptyList<String>(), p.issues)
        assertEquals(DataCheck.Usable(mapOf("parcels" to 2)), p.data)
        assertEquals(bytes.size.toLong(), p.size)
    }

    @Test fun previewWithoutDataDoesNotCheckAndListsIssues() {
        var checks = 0
        // Missing UI files: manifest check issues are still listed (the import page uses them to block adding)
        val p = MiniAppTransfer.previewOf(MiniAppPackage.export(content(files = emptyMap()))) { _, _ -> checks++; DataCheck.Usable(emptyMap()) }.getOrThrow()
        assertTrue(p.issues.toString(), p.issues.isNotEmpty())
        assertNull(p.data)
        assertEquals(0, checks)
        // Bytes that are not a package cannot be read
        assertTrue(MiniAppTransfer.previewOf(byteArrayOf(1, 2)) { _, _ -> error("no") }.isFailure)
    }

    @Test fun importedAppsAreNeverOwn() = runTest {
        var saves = 0
        val thrown = runCatching {
            MiniAppTransfer.installWith(content(), AppOrigin.Own, { m, f, o, n -> saves++; saver.install(m, f, o, n) }) { _, _ -> 0 }
        }.exceptionOrNull()
        assertTrue(thrown is IllegalArgumentException)
        assertEquals(0, saves)
        assertEquals(emptyList<Any>(), store.list())
    }

    @Test fun installStripsBindingsAndLeavesFeedsOff() = runTest {
        val r = MiniAppTransfer.installWith(content(), AppOrigin.Imported, saver::install) { _, _ -> error("no data given") }
        val id = (r.outcome as SaveOutcome.Saved).entry.id
        assertEquals(listOf(emptyList<String>()), apps(store.manifest(id)))
        // None of the imported data sources are enabled; the user must enable them (and bind apps) themselves
        val entry = store.entry(id)!!
        assertTrue(entry.feeds.toString(), entry.feeds.values.none { it.enabled || it.triggerId != null })
        assertEquals(AppOrigin.Imported, entry.origin)
        assertNull(r.dataRows)
        assertNull(r.dataError)
    }

    @Test fun dataThatCannotBeCopiedStillInstallsTheApp() = runTest {
        val damaged = MiniAppTransfer.installWith(content(data = byteArrayOf(9)), AppOrigin.Directory, saver::install) { _, _ ->
            throw ImportedDataException(DataProblem.Damaged, "quick_check failed")
        }
        assertEquals(DataProblem.Damaged, damaged.dataError)
        assertNull(damaged.dataRows)
        val id = (damaged.outcome as SaveOutcome.Saved).entry.id
        assertTrue(store.entry(id) != null)
        // Any other error counts as a copy failure
        val other = MiniAppTransfer.installWith(content(data = byteArrayOf(9)), AppOrigin.Imported, saver::install) { _, _ -> error("disk full") }
        assertEquals(DataProblem.CopyFailed, other.dataError)
        assertEquals(2, store.list().size)
    }

    @Test fun dataIsCopiedIntoTheNewApp() = runTest {
        val got = mutableListOf<Pair<String, Int>>()
        val r = MiniAppTransfer.installWith(content(data = byteArrayOf(4, 5)), AppOrigin.Imported, saver::install) { id, d -> got += id to d.size; 7 }
        assertEquals(listOf((r.outcome as SaveOutcome.Saved).entry.id to 2), got)
        assertEquals(7, r.dataRows)
        assertNull(r.dataError)
    }

    @Test fun notSavedMeansNoDataCopy() = runTest {
        var copies = 0
        val r = MiniAppTransfer.installWith(content(files = emptyMap(), data = byteArrayOf(1)), AppOrigin.Imported, saver::install) { _, _ -> copies++; 1 }
        assertTrue(r.outcome !is SaveOutcome.Saved)
        assertEquals(0, copies)
        assertEquals(emptyList<Any>(), store.list())
    }
}
