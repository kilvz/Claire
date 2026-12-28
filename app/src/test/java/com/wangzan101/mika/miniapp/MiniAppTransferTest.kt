package com.wangzan101.mika.miniapp

import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.MiniAppPackage
import com.wangzan101.mika.core.miniapp.MiniAppSamples
import com.wangzan101.mika.core.miniapp.PackageContent
import com.wangzan101.mika.core.miniapp.PackageMeta
import com.wangzan101.mika.core.miniapp.parseManifest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Before export, verify against the same limits used when reading a package (design doc §12.1, §12.2); when receiving, only accept content URIs provided by other apps. */
class MiniAppTransferTest {
    private val ledger = parseManifest(MiniAppSamples.LEDGER_JSON).getOrThrow()
    private val meta = PackageMeta(mikaVersion = "1", lib = 1, note = "", withData = false)
    private val ui = "ui/index.html" to MiniAppSamples.LEDGER_HTML.toByteArray()

    private fun content(files: Map<String, ByteArray>, data: ByteArray? = null) =
        PackageContent(ledger, files, meta.copy(withData = data != null), data)

    private fun fits(c: PackageContent) = MiniAppTransfer.fits(c, MiniAppPackage.export(c))

    @Test fun packagesWithinTheLimitsFitAndCanBeRead() {
        val c = content(mapOf(ui))
        assertTrue(fits(c))
        assertTrue(MiniAppPackage.read(MiniAppPackage.export(c)).isSuccess)
    }

    @Test fun tooManyFilesDoesNotFit() {
        // app.json and meta.json count too: 198 files make exactly 200 entries
        val ok = content((1..197).associate { "ui/f$it.js" to "1".toByteArray() } + ui)
        assertTrue(fits(ok))
        assertTrue(MiniAppPackage.read(MiniAppPackage.export(ok)).isSuccess)
        val over = content((1..198).associate { "ui/f$it.js" to "1".toByteArray() } + ui)
        assertFalse(fits(over))
        assertTrue(MiniAppPackage.read(MiniAppPackage.export(over)).isFailure)
    }

    @Test fun tooManyBytesDoesNotFit() {
        // Even highly compressible data counts by its uncompressed size, same as reading a package
        val zeros = content(mapOf(ui), data = ByteArray(MiniAppPackage.MAX_BYTES.toInt()))
        assertFalse(fits(zeros))
        assertTrue(MiniAppPackage.read(MiniAppPackage.export(zeros)).isFailure)
        // Incompressible content: the compressed package itself exceeds the limit
        val noise = content(mapOf(ui, "ui/noise.bin" to Random(1).nextBytes(MiniAppPackage.MAX_BYTES.toInt() - 50_000)))
        assertTrue(fits(noise))
        val bigger = content(mapOf(ui, "ui/noise.bin" to Random(1).nextBytes(MiniAppPackage.MAX_BYTES.toInt() + 10)))
        assertFalse(fits(bigger))
    }

    @Test fun onlyOtherAppsContentUrisAreAccepted() {
        val own = "com.wangzan101.mika"
        assertTrue(MiniAppTransfer.acceptsUri("content", "com.android.externalstorage.documents", own))
        assertTrue(MiniAppTransfer.acceptsUri("CONTENT", "com.example.files", own))
        // Own content providers (attachments, mini app files) and file:// are rejected: external apps can't use them to read Claire's own files
        assertFalse(MiniAppTransfer.acceptsUri("content", "com.wangzan101.mika.attachfiles", own))
        assertFalse(MiniAppTransfer.acceptsUri("content", own, own))
        assertFalse(MiniAppTransfer.acceptsUri("content", "com.wangzan101.mika.debug.miniappfiles", "com.wangzan101.mika.debug"))
        assertFalse(MiniAppTransfer.acceptsUri("file", null, own))
        assertFalse(MiniAppTransfer.acceptsUri("content", null, own))
        assertFalse(MiniAppTransfer.acceptsUri(null, null, own))
    }

    @Test fun handoffKeepsBytesForTheImportScreen() {
        val bytes = byteArrayOf(1, 2, 3)
        val key = MiniAppTransfer.handoff(bytes, AppOrigin.Directory)
        val got = MiniAppTransfer.handed(key)!!
        assertArrayEquals(bytes, got.bytes)
        assertEquals(AppOrigin.Directory, got.origin)
        // Survives rotation and coming back; gone after release
        assertArrayEquals(bytes, MiniAppTransfer.handed(key)!!.bytes)
        MiniAppTransfer.release(key)
        assertNull(MiniAppTransfer.handed(key))
        assertNull(MiniAppTransfer.handed("nope"))
    }

    @Test fun onlyAFewHandoffsAreKept() {
        val keys = (1..10).map { MiniAppTransfer.handoff(byteArrayOf(it.toByte()), AppOrigin.Imported) }
        assertNull(MiniAppTransfer.handed(keys.first()))
        assertArrayEquals(byteArrayOf(10), MiniAppTransfer.handed(keys.last())!!.bytes)
        keys.forEach(MiniAppTransfer::release)
    }
}
