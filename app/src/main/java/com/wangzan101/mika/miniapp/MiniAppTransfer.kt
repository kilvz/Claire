package com.wangzan101.mika.miniapp

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.diag.MikaLog
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import com.wangzan101.mika.BuildConfig
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.DataCheck
import com.wangzan101.mika.core.miniapp.DataProblem
import com.wangzan101.mika.core.miniapp.ImportedData
import com.wangzan101.mika.core.miniapp.ImportedDataException
import com.wangzan101.mika.core.miniapp.InstallResult
import com.wangzan101.mika.core.miniapp.ManifestCheck
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import com.wangzan101.mika.core.miniapp.MiniAppPackage
import com.wangzan101.mika.core.miniapp.PackageContent
import com.wangzan101.mika.core.miniapp.PackageException
import com.wangzan101.mika.core.miniapp.PackageMeta
import com.wangzan101.mika.core.miniapp.PackageProblem
import com.wangzan101.mika.core.miniapp.SaveOutcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.ZoneId
import java.util.UUID
import java.util.zip.ZipInputStream

/**
 * Export and import of small applications (design draft §12.1, §12.2）。
 *
 *Export: clear the local binding (notify the application bound to the data source), without ID, binding dialogue and suggestions; press the same upper limit of the read package to check first and then hand it over.。
 * Import: Only recognize the content:// address given by other Apps, read it into the memory in a limited amount, use [MiniAppPackage.read] to read (no need to use ZipFile），
 *Show [Preview] to the import page, and the user clicks Add to [install]: Take the same path as the saver (list check, file presence or absence, test run), and the source is recorded as import or destination.。
 * I don’t believe the data.db in the package. See [ImportedData]。
 */
object MiniAppTransfer {
    private const val TAG = "MiniAppTransfer"
    private const val IMPORT_DIR = "miniapp-import"
    private const val EXPORT_DIR = "miniapp-export"
    private const val KEEP_HANDOFFS = 3
    private val UNSAFE_NAME = Regex("[^\\p{L}\\p{N}._ -]")

    /** The package exceeds the upper limit ([bytes] is the compressed size, [entries] is the number of entries) and cannot be handed over.*/
    class TooLarge(val bytes: Long, val entries: Int) : Exception("package of $bytes bytes, $entries entries is over the limit")

    // ---- Export ----

    /** The total number of rows stated in the confirmation box before exporting data. Read the library and adjust in the background.*/
    fun dataRows(context: Context, appId: String): Int {
        return MiniApps.get(context).store.engine(appId, ZoneId.systemDefault()).counts().values.sum()
    }

    /**
   * Bring data when packaging [appId], [withData], write to the shared directory of the small application file, and return to the read-only location。
   * Throw [TooLarge] when the upper limit is exceeded. Read and write disk, background adjustment。
     */
    fun export(context: Context, appId: String, withData: Boolean): Uri {
        val store = MiniApps.get(context).store
        val entry = store.entry(appId) ?: throw IOException("no mini app $appId")
        val m = MiniAppPackage.stripBindings(store.manifest(appId))
        val files = store.files(appId).keys.associateWith { p -> store.read(appId, p) ?: throw IOException("file $p vanished") }
        val note = store.versions(appId).lastOrNull { it.version == entry.version }?.note.orEmpty()
        val data = if (withData) exportData(context, appId) else null
        val content = PackageContent(m, files, PackageMeta(mikaVersion = BuildConfig.VERSION_NAME, lib = m.lib, note = note, withData = withData), data)
        val packed = MiniAppPackage.export(content)
        if (!fits(content, packed)) throw TooLarge(packed.size.toLong(), entries(content))
        // Final check: After others get it, use the same packet reader to read it. If you can't read it here, you won't hand it over.
        MiniAppPackage.read(packed).getOrElse { throw IOException("exported package does not read back: ${it.message}", it) }
        return MiniAppFilesProvider.write(context, fileName(m.name)) { it.writeBytes(packed) }
    }

    /** The database is exported into a copy ([MiniAppPackage.exportData]) and read into memory, and the copy is then deleted.*/
    private fun exportData(context: Context, appId: String): ByteArray {
        val dir = File(context.cacheDir, EXPORT_DIR).resolve(UUID.randomUUID().toString()).apply { mkdirs() }
        try {
            val out = dir.resolve("data.db")
            MiniAppPackage.exportData(MiniApps.get(context).store.db(appId), out, AndroidSqlOpener)
            if (out.length() > MiniAppPackage.MAX_BYTES) throw TooLarge(out.length(), 0)
            return out.readBytes()
        } finally {
            dir.deleteRecursively()
        }
    }

    private fun entries(c: PackageContent) = c.files.size + 2 + (if (c.data != null) 1 else 0)

    /**
   * Whether the package can be accepted by the packet reader: the number of entries (including app.json, meta.json, data.db) does not exceed [MiniAppPackage.MAX_FILES]，
   * The compressed size and the total number of bytes after decompression do not exceed [MiniAppPackage.MAX_BYTES]。
     */
    internal fun fits(content: PackageContent, packed: ByteArray): Boolean {
        if (packed.size > MiniAppPackage.MAX_BYTES || entries(content) > MiniAppPackage.MAX_FILES) return false
        var total = 0L
        ZipInputStream(packed.inputStream()).use { zip ->
            val buf = ByteArray(64 * 1024)
            while (zip.nextEntry != null) {
                while (true) {
                    val n = zip.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MiniAppPackage.MAX_BYTES) return false
                }
            }
        }
        return true
    }

    /** Shared file name: The name of the mini application only contains letters, numbers and a few punctuation marks.*/
    private fun fileName(name: String): String =
        name.replace(UNSAFE_NAME, "_").trim('.', '_', ' ').takeWhole(60).ifEmpty { "mini-app" } + ".mikaapp"

    // ---- Import: Get the package ----

    /**
   * The address given outside only accepts content://, and cannot be Claire's own content provider ([ownPackage] or an authorization starting with it）：
   * Otherwise, other apps can use the import page to let Claire read their own attachments and small application files (borrowing the knife)）。
     */
    internal fun acceptsUri(scheme: String?, authority: String?, ownPackage: String): Boolean =
        scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true) && !authority.isNullOrEmpty() &&
            authority != ownPackage && !authority.startsWith("$ownPackage.")

    /** Read packets from [uri] given by other apps: add one byte to the maximum reading limit, otherwise it will fail.*/
    suspend fun read(context: Context, uri: Uri): Result<PackageContent> = readBytes(context, uri).mapCatching { b ->
        MiniAppPackage.read(b).getOrThrow()
    }

    /** Read the raw bytes of [uri] (the import page also needs to know the size).*/
    suspend fun readBytes(context: Context, uri: Uri): Result<ByteArray> = withContext(Dispatchers.IO) {
        runCatching {
            if (!acceptsUri(uri.scheme, uri.authority, context.packageName)) throw PackageException("uri ${uri.scheme}://${uri.authority} is not accepted", PackageProblem.NotAllowed)
            val input = context.contentResolver.openInputStream(uri) ?: throw IOException("cannot read the file")
            input.use(::readLimited)
        }
    }

    private fun readLimited(input: InputStream): ByteArray {
        val limit = MiniAppPackage.MAX_BYTES
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            total += n
            if (total > limit) throw PackageException("package is larger than 5 MB", PackageProblem.TooLarge)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    // ----The package delivered to the import page within the application (downloaded from attachments and directories in the dialog) ----

    /** A package handed over to the import page.*/
    class Handed(val bytes: ByteArray, val origin: AppOrigin)

    private val handoffs = object : LinkedHashMap<String, Handed>(KEEP_HANDOFFS + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Handed>?) = size > KEEP_HANDOFFS
    }

    /** Put down a package, return to the import page to get the keys it uses; only keep the most recent ones (the ones that have not been released will not accumulate more after the page is closed).*/
    fun handoff(bytes: ByteArray, origin: AppOrigin): String = synchronized(handoffs) {
        UUID.randomUUID().toString().also { handoffs[it] = Handed(bytes, origin) }
    }

    /** Get the package corresponding to [key]; it will still be there when you turn the screen and look back again until [release].*/
    fun handed(key: String): Handed? = synchronized(handoffs) { handoffs[key] }

    fun release(key: String) {
        synchronized(handoffs) { handoffs.remove(key) }
    }

    // ---- Import: Show to others ----

    /**
   * What the import page should display: the package content, size, list check problems (if there are problems, it cannot be added), and whether the included data can be used (null if no data is included)）。
     */
    class Preview(val content: PackageContent, val size: Long, val issues: List<String>, val data: DataCheck?)

    /** Read the package and check it, and show it to the import page. Read and write disk, background adjustment.*/
    suspend fun preview(context: Context, bytes: ByteArray): Result<Preview> = withContext(Dispatchers.IO) {
        previewOf(bytes) { d, m -> withDataFile(context, d) { ImportedData.check(it, m, AndroidSqlOpener) } }.onSuccess { p ->
            // The interface only shows the broad categories of reasons, and the English details are left in the log.
            (p.data as? DataCheck.Unusable)?.let { MikaLog.w(TAG, "data not usable (${it.problem}): ${it.detail}") }
        }
    }

    /** [preview] Parts that do not touch Android: read the package, clear the binding again (hand-made packages may come with it), check according to the cleared list; only submit the data to [checkData] for verification.*/
    internal fun previewOf(bytes: ByteArray, checkData: (ByteArray, MiniAppManifest) -> DataCheck): Result<Preview> =
        MiniAppPackage.read(bytes).map { c ->
            val m = MiniAppPackage.stripBindings(c.manifest)
            val issues = ManifestCheck.issues(m, c.files.keys)
            Preview(c.copy(manifest = m), bytes.size.toLong(), issues, c.data?.let { checkData(it, m) })
        }

    // ---- Import: Install ----

    /**
   * Install [content]: clear binding → go through the saver (list check, file presence or absence, test run) to create a new small application with the source [origin] →
   * After bringing the data, copy the rows in according to the list. Don’t install the data when it cannot be used, tell the truth (the structure is fine, the data and structure should be divided；
   * Coperating is a transaction. If it fails, the library will be empty and will not be cut in half). Read and write disk, background adjustment。
     */
    suspend fun install(context: Context, content: PackageContent, origin: AppOrigin): InstallResult = withContext(Dispatchers.IO) {
        val mini = MiniApps.get(context)
        installWith(content, origin, mini::install, onDataError = { id, e -> MikaLog.w(TAG, "data of $id not imported", e) }) { id, data ->
            withDataFile(context, data) { mini.store.importData(id, it) }
        }
    }

    /**
   * [install] does not touch the Android part: [save] is the import of the saver (the data sources of new mini-applications are always turned off), [importData] copies the libraries in the package into the built mini-application、
   * Rreturn row number。
     */
    internal suspend fun installWith(content: PackageContent, origin: AppOrigin,
        save: suspend (MiniAppManifest, Map<String, ByteArray>, AppOrigin, String) -> SaveOutcome,
        onDataError: (String, Exception) -> Unit = { _, _ -> },
        importData: (String, ByteArray) -> Int): InstallResult {
        require(origin != AppOrigin.Own) { "imported mini apps are never own" }
        val m = MiniAppPackage.stripBindings(content.manifest)
        val outcome = save(m, content.files, origin, content.meta.note.takeWhole(MAX_NOTE))
        val saved = outcome as? SaveOutcome.Saved ?: return InstallResult(outcome)
        val data = content.data ?: return InstallResult(outcome)
        return try {
            InstallResult(outcome, dataRows = importData(saved.entry.id, data))
        } catch (e: Exception) {
            onDataError(saved.entry.id, e)
            InstallResult(outcome, dataError = (e as? ImportedDataException)?.problem ?: DataProblem.CopyFailed)
        }
    }

    /**Write the library in the package as `cache/miniapp-import/<random>/data.db` and give it to [block], and delete it together with WAL and other side files after use.*/
    private fun <T> withDataFile(context: Context, data: ByteArray, block: (File) -> T): T {
        val dir = File(context.cacheDir, IMPORT_DIR).resolve(UUID.randomUUID().toString()).apply { mkdirs() }
        try {
            val f = dir.resolve("data.db").apply { writeBytes(data) }
            return block(f)
        } finally {
            dir.deleteRecursively()
        }
    }

    private const val MAX_NOTE = 200
}
