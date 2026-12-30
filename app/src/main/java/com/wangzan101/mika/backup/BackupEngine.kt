package com.wangzan101.mika.backup

import com.wangzan101.mika.diag.MikaLog
import com.wangzan101.mika.chat.ProjectEnvStore
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.settings.KeyCipher
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * A whole-data backup of Claire: a plain ZIP file, no password.
 *
 * Why this exists: secrets are AES-GCM encrypted with AndroidKeyStore keys, and uninstall
 * invalidates those keys, so raw files cannot be carried to a differently signed install.
 * Export runs while the old install is still installed, decrypts everything with its
 * KeyStore keys, and packs the plaintext into one ZIP. Import on the fresh install
 * re-encrypts every secret under the new install's fresh KeyStore keys.
 *
 * The ZIP contains all the user's secrets in plaintext. It must never be uploaded anywhere;
 * the UI warns the user to keep it private and delete it after importing.
 *
 * This class is pure JVM (no Android APIs) so unit tests can run it with a fake [KeyCipher].
 * The only Android-specific part is [create], which wires the real KeyStore ciphers.
 */
open class BackupException(message: String) : Exception(message)

internal enum class BackupImportMode { UNCONFIRMED, OVERWRITE_MATCHING, REPLACE_ALL }

internal class BackupReplaceRequiredException(val mode: BackupImportMode) :
    BackupException("Import would replace existing data and requires confirmation")

/** The backup is exported by a newer version of Claire than the current installation: the old version does not recognize the data format of the new version, and the interface prompts to upgrade first.*/
class BackupFromNewerAppException(val backupVersionCode: Long, val currentVersionCode: Long) :
    BackupException("This backup comes from a newer Claire (version $backupVersionCode, this install is $currentVersionCode); update Claire before importing")

/**
 * Backup exceeds [limitBytes] (the content to write on export, or the ZIP read on import): the UI uses this to say it is the size limit,
 * rather than treating it as an ordinary save/import failure.
 */
class BackupTooLargeException(val limitBytes: Long, detail: String) :
    BackupException("Backup is too large (over ${limitBytes / (1024 * 1024)} MB): $detail")

@Serializable
data class BackupEntryInfo(
    /** Path inside the ZIP: `files/<relative path>` or `shared_prefs/<name>`. */
    val path: String,
    /** True when the file was decrypted on export and must be re-encrypted on import. */
    val encrypted: Boolean,
    /** KeyStore alias used for the file, when [encrypted]. */
    val alias: String? = null,
)

@Serializable
data class BackupManifest(
    val formatVersion: Int = CURRENT_FORMAT_VERSION,
    val appVersionName: String,
    val appVersionCode: Long,
    val exportedAtEpochMs: Long,
    val entries: List<BackupEntryInfo>,
    /** prefs file -> key -> KeyStore alias, for values decrypted on export and re-encrypted on import. */
    val decryptedPrefs: Map<String, Map<String, String>> = emptyMap(),
    /** Provider keys that could not be decrypted on export and were left out. */
    val skippedProviderKeys: List<String> = emptyList(),
    /** Prefs keys that could not be decrypted on export and were dropped. */
    val skippedPrefs: Map<String, List<String>> = emptyMap(),
    /** Directories and files deliberately not included (large or not transferable). */
    val excluded: List<String> = emptyList(),
    /** Selected app language tag (BCP-47, e.g. "en", "zh-CN"), or null when following system. */
    val appLanguageTag: String? = null,
) {
    companion object {
        const val CURRENT_FORMAT_VERSION = 1
    }
}

class BackupEngine(
    private val filesDir: File,
    private val sharedPrefsDir: File,
    private val cipherFor: (String) -> KeyCipher,
    private val clock: () -> Long = System::currentTimeMillis,
    private val appVersionName: String = "",
    private val appVersionCode: Long = 0,
    private val readAppLanguage: () -> String? = { null },
    private val applyAppLanguage: (String?) -> Unit = {},
    /** Run before exporting and reading any files (the mini-application library writes WAL back to the main library). If an error occurs, the backup will not be blocked: Leave it to [onHookError] to write it down, and export it according to the file on the disk.*/
    private val beforeExport: () -> Unit = {},
    /** When importing, all entries should be temporarily saved and run immediately before changing files (turn off the connection to the mini application library and do not allow it to be opened again until the change is completed).*/
    private val beforeReplace: () -> Unit = {},
    /** [beforeReplace] will be run after it has been run, and will be run if the change is successful or if the change fails halfway (the mini application is restarted; notification monitoring and alarm clocks are aligned according to the data on the disk). Errors are ignored.*/
    private val afterImport: () -> Unit = {},
    /**
     * Runs after the files are swapped and before [afterImport]: preferences already open in the process are still the pre-import ones, so have them re-read from the files on disk (see [BackupEngine.create]).
     * The parameter is the preference file names to re-read (without `.xml`): everything that appeared on disk before or after the import is included, and those deleted by "replace all" must also be re-read as empty. Errors are ignored.
     */
    private val reloadPrefs: (Set<String>) -> Unit = {},
    /** Run after changing the file and importing successfully (note that this process has already restored a backup, see [BackupRestoreGate]).*/
    private val onRestored: (BackupManifest) -> Unit = {},
    /** [beforeExport] Error (used for logging).*/
    private val onHookError: (Throwable) -> Unit = {},
    /** Where the temp directory for spooling entries one by one during export/import is created (the app's cache directory); if not given, the system temp directory is used. Deleted after use. */
    private val spoolRoot: File? = null,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     * Directories under [filesDir] that are deliberately not backed up (large or not transferable; voice packs are
     * re-downloaded after restore; run screenshots are bulky media that only serve the local device).
     * Paths are relative to [filesDir]; `*` matches one directory name. Replace-on-import also leaves these alone.
     */
    private val excludedDirs = listOf(
        "sandbox", "library-attachments", "voice-models", "call-recordings", "runs/*/screens",
    )

    private fun excluded(dir: File): Boolean {
        val parts = dir.relativeTo(filesDir).invariantSeparatorsPath.split('/')
        return excludedDirs.any { pattern ->
            val want = pattern.split('/')
            want.size == parts.size && want.zip(parts).all { (w, p) -> w == "*" || w == p }
        }
    }

    companion object {
        /**
         * Largest backup the import will unpack: the summed uncompressed size of every ZIP entry,
         * manifest.json included, checked while unpacking. Export charges the same entries against the same
         * limit, so a backup this install exports is never refused by its own import. Neither side holds the
         * whole backup in memory: entries are spooled to a temporary directory one at a time.
         */
        const val MAX_BACKUP_BYTES: Long = 128L * 1024 * 1024
        private const val MANIFEST_PATH = "manifest.json"
        private const val SPOOL_PREFIX = "mika-backup-"

        // Shared by backup instances and startup cleanup: creating and registering staging directories must happen under the same lock.
        private val activeSpools = mutableSetOf<File>()

        /** Delete all staging directories in [root] left behind when the process was killed halfway through a previous export or import (they hold unzipped plaintext); clean once at startup, no need to wait until the backup page is opened next time. */
        internal fun cleanStaleSpool(root: File) {
            val stale = synchronized(activeSpools) {
                root.listFiles { f -> f.name.startsWith(SPOOL_PREFIX) && f.absoluteFile !in activeSpools }.orEmpty()
            }
            stale.forEach { it.deleteRecursively() }
        }
        internal const val PROVIDER_KEYS_PATH = "settings/provider-keys.json"
        internal const val PROVIDER_HEADERS_PATH = "settings/provider-headers.json"
        internal const val PROVIDER_KEYS_ALIAS = "mika-provider-keys"

        /**
         * Secret files encrypted as a whole with a keystore key (relative to [filesDir]) -> alias. These are excluded from Android's system backup,
         * and must be excluded in both `res/xml/data_extraction_rules.xml` and `backup_rules.xml` (checked by BackupAliasRegistryTest).
         */
        internal val SECRET_FILES: Map<String, String> = mapOf(
            "settings/net-proxy.bin" to "mika-net-proxy",
            "settings/container-proxy.bin" to "mika-container-proxy",
            "settings/mcp-token.bin" to "mika-mcp-token",
            "settings/remote-relay.bin" to "mika-remote-relay",
            "settings/remote-oauth.bin" to "mika-remote-oauth",
            "settings/device-access.bin" to "mika-device-access",
            "settings/mcp-server-secrets.bin" to "mika-mcp-servers",
            "settings/decision-model.bin" to "mika-decision-key",
            "proactive/journal.bin" to "mika-proactive-journal",
            "wechat/account.enc" to "mika-wechat-account",
            "telegram/account.enc" to "mika-telegram-account",
            "discord/account.enc" to "mika-discord-account",
            "slack/account.enc" to "mika-slack-account",
            "settings/skydive.bin" to "mika-skydive-account",
        )

        /**
         * Files under [filesDir] read through a per-alias [KeyCipher]: real secrets ([SECRET_FILES]) are one Keystore
         * ciphertext (IV + data); the [PlainData.FILES] ones are plain now, their alias maps to [PlainData.codec]
         * (reads a not-yet-migrated ciphertext too).
         */
        internal val ENCRYPTED_FILES: Map<String, String> = SECRET_FILES + PlainData.FILES

        /**
   * Each Keystore alias that will be backed up: the entire encrypted file above, provider-keys.json, and project environment changes。
   * Encrypted shared_prefs values ​​are registered in [BackupPrefs.encryptedKeys]. BackupAliasRegistryTest will fail when new encrypted storage is missed to be registered.fail。
         */
        internal val FILE_ALIASES: Set<String>
            get() = ENCRYPTED_FILES.values.toSet() + PROVIDER_KEYS_ALIAS + ProjectEnvStore.KEY_ALIAS

        fun create(context: android.content.Context): BackupEngine {
            val app = context.applicationContext
            val prefsDir = File(app.applicationInfo.dataDir, "shared_prefs")
            return BackupEngine(
                filesDir = app.filesDir,
                sharedPrefsDir = prefsDir,
                // The plaintext-stored ones (see PlainData) are exported and imported in plaintext; the rest still use the keystore key
                cipherFor = PlainData::cipher,
                appVersionName = com.wangzan101.mika.BuildConfig.VERSION_NAME,
                appVersionCode = com.wangzan101.mika.BuildConfig.VERSION_CODE.toLong(),
                readAppLanguage = { com.wangzan101.mika.i18n.AppLanguage.current(app).tag },
                applyAppLanguage = { tag -> com.wangzan101.mika.i18n.AppLanguage.restoreTag(app, tag) },
                beforeExport = { com.wangzan101.mika.miniapp.MiniApps.get(app).checkpointAll() },
                beforeReplace = { com.wangzan101.mika.miniapp.MiniApps.get(app).releaseForRestore() },
                // The system caches opened preferences in the process; it won't re-read them when the files on disk change: any later write will
                // write the pre-import copy back wholesale, overwriting the settings just restored. Fetch them again in multi-process mode; the system
                // notices the files on disk changed (mtime or size mismatch, or no file info when deleted also counts as changed, re-read as empty)
                // and re-reads, returning the same instance the process is using. For ones never opened, fetching just loads them and affects nothing else
                reloadPrefs = { names ->
                    @Suppress("DEPRECATION")
                    names.forEach { app.getSharedPreferences(it, android.content.Context.MODE_MULTI_PROCESS) }
                },
                afterImport = {
                    com.wangzan101.mika.miniapp.MiniApps.get(app).restored()
                    // The planned files and data were restored together: the alarm clock was scheduled according to the restored plan, not according to the original schedule of this machine.
                    com.wangzan101.mika.task.TriggerRuntime.rearm(app)
                },
                onRestored = { manifest -> BackupRestoreGate.markRestored(manifest) },
                onHookError = { MikaLog.w("BackupEngine", "mini app checkpoint before export failed", it) },
                spoolRoot = app.cacheDir,
            )
        }
    }

    private fun hasChatsOrProviders(): Boolean {
        val conversations = File(filesDir, "conversations")
        if (conversations.isDirectory && conversations.listFiles()?.isNotEmpty() == true) return true
        return File(filesDir, "settings/providers.json").isFile
    }

    /**
     * Write a backup ZIP to the stream [openOutput] makes and return its manifest. [openOutput] runs
     * only after every file has been read and the size checked, so an export refused as too large
     * never opens (and never truncates) the destination the user picked in the file picker.
     *
     * The ZIP holds the decrypted plaintext of every file; callers must not upload or log it. A file
     * that cannot be decrypted fails the whole export, except provider keys (see
     * [BackupManifest.skippedProviderKeys]).
     */
    fun export(openOutput: () -> OutputStream): BackupManifest {
        // Something went wrong when writing back the small application library, which should not make the backup of the entire app impossible. Export according to the file on the disk.
        runCatching(beforeExport).onFailure(onHookError)
        return withSpool { spool -> export(spool, openOutput) }
    }

    /** Each file is read (decrypted if needed) and stored in [spool] first; only after all are read and sizes checked is the target opened for writing: only one file in memory at a time. */
    private fun export(spool: File, openOutput: () -> OutputStream): BackupManifest {
        val entries = mutableListOf<BackupEntryInfo>()
        val decryptedPrefs = mutableMapOf<String, Map<String, String>>()
        val skippedProviderKeys = mutableListOf<String>()
        val skippedPrefs = mutableMapOf<String, List<String>>()
        val spooled = mutableListOf<Pair<String, File>>()
        var totalBytes = 0L
        fun charge(bytes: Long, label: String) {
            totalBytes += bytes
            if (totalBytes > MAX_BACKUP_BYTES) throw BackupTooLargeException(MAX_BACKUP_BYTES, label)
        }
        fun refuseOversize(file: File, label: String) {
            if (totalBytes + file.length() > MAX_BACKUP_BYTES) throw BackupTooLargeException(MAX_BACKUP_BYTES, label)
        }
        fun keep(zipPath: String, plain: ByteArray) {
            charge(plain.size.toLong(), zipPath)
            spooled += zipPath to File(spool, spooled.size.toString()).also { it.writeBytes(plain) }
        }
        fun read(file: File): ByteArray = try {
            file.readBytes()
        } catch (e: Exception) {
            throw BackupException("Could not read ${file.name}: ${e.message}")
        }

        collectFiles().forEach { (zipPath, file) ->
            val rel = zipPath.removePrefix("files/")
            val alias = if (ProjectEnvStore.isEnvironmentFile(rel)) ProjectEnvStore.KEY_ALIAS else ENCRYPTED_FILES[rel]
            refuseOversize(file, zipPath)
            when {
                rel == PROVIDER_KEYS_PATH || rel == PROVIDER_HEADERS_PATH -> {
                    val (plain, skipped) = decryptProviderKeys(read(file), rel)
                    skippedProviderKeys += skipped
                    keep(zipPath, plain)
                    entries += BackupEntryInfo(zipPath, encrypted = true, alias = PROVIDER_KEYS_ALIAS)
                }
                alias != null -> {
                    val bytes = read(file)
                    val plain = try {
                        cipherFor(alias).decrypt(bytes)
                    } catch (_: Exception) {
                        throw BackupException("Could not decrypt $rel: the backup cannot be completed")
                    }
                    keep(zipPath, plain)
                    entries += BackupEntryInfo(zipPath, encrypted = true, alias = alias)
                }
                else -> {
                    // Files that go into the backup as-is (the bulk) aren't read fully into memory; read, store and size them as we go
                    val copy = File(spool, spooled.size.toString())
                    try {
                        file.inputStream().use { input -> copy.outputStream().use { out -> copyCharged(input, out) { charge(it, zipPath) } } }
                    } catch (e: BackupException) {
                        throw e
                    } catch (e: Exception) {
                        throw BackupException("Could not read ${file.name}: ${e.message}")
                    }
                    spooled += zipPath to copy
                    entries += BackupEntryInfo(zipPath, encrypted = false)
                }
            }
        }

        sharedPrefsDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".xml") }
            ?.sortedBy { it.name }
            ?.forEach { file ->
                val zipPath = "shared_prefs/${file.name}"
                refuseOversize(file, zipPath)
                val (plain, transformed, skipped) = BackupPrefs.transformForExport(read(file), file.name, cipherFor)
                if (transformed.isNotEmpty()) decryptedPrefs[file.name] = transformed
                if (skipped.isNotEmpty()) skippedPrefs[file.name] = skipped
                keep(zipPath, plain)
                entries += BackupEntryInfo(zipPath, encrypted = transformed.isNotEmpty())
            }

        val manifest = BackupManifest(
            appVersionName = appVersionName,
            appVersionCode = appVersionCode,
            exportedAtEpochMs = clock(),
            entries = entries,
            decryptedPrefs = decryptedPrefs,
            skippedProviderKeys = skippedProviderKeys,
            skippedPrefs = skippedPrefs,
            excluded = excludedDirs.map { "$it/ (large, not included)" } +
                listOf("noBackupFilesDir/adb/ (wireless-debugging key, must re-pair)"),
            appLanguageTag = readAppLanguage(),
        )
        val manifestBytes = json.encodeToString(manifest).toByteArray(Charsets.UTF_8)
        // Import counts the manifest toward the limit too (see readBackup); same here
        charge(manifestBytes.size.toLong(), MANIFEST_PATH)
        ZipOutputStream(openOutput()).use { zip ->
            zip.putNextEntry(ZipEntry(MANIFEST_PATH))
            zip.write(manifestBytes)
            zip.closeEntry()
            spooled.forEach { (path, file) ->
                zip.putNextEntry(ZipEntry(path))
                file.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        return manifest
    }

    /** Creates a temp directory for [block] to spool entries, deleted on exit (holds decrypted plaintext). */
    private fun <T> withSpool(block: (File) -> T): T {
        // Clear any spool left over from a previous run that was killed mid-way (also cleared at startup, see [cleanStaleSpool])
        spoolRoot?.let(::cleanStaleSpool)
        val spool = synchronized(activeSpools) {
            val path = spoolRoot?.also { it.mkdirs() }?.let { Files.createTempDirectory(it.toPath(), SPOOL_PREFIX) }
                ?: Files.createTempDirectory(SPOOL_PREFIX)
            path.toFile().absoluteFile.also { activeSpools.add(it) }
        }
        try {
            return block(spool)
        } finally {
            try {
                spool.deleteRecursively()
            } finally {
                synchronized(activeSpools) { activeSpools.remove(spool) }
            }
        }
    }

    /** Read and write in chunks; each chunk goes to [charge] first (it throws when over limit), without waiting for the whole read. */
    private fun copyCharged(input: InputStream, out: OutputStream, charge: (Long) -> Unit) {
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            charge(n.toLong())
            out.write(buffer, 0, n)
        }
    }

    /** Preference file names in shared_prefs on disk (without `.xml`). */
    private fun prefsFileNames(): Set<String> =
        sharedPrefsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".xml") }
            ?.mapTo(mutableSetOf()) { it.name.removeSuffix(".xml") }.orEmpty()

    /**
     * Restore a backup. Validates the whole ZIP (manifest, version, entry list, paths) before
     * writing anything. When [replace] is false, refuses if the install has chats or providers,
     * or if an incoming file would overwrite a local one with different content (preferences
     * compared by value).
     * Returns the manifest of the restored backup, after [onRestored] has reported it.
     */
    fun import(input: InputStream, replace: Boolean): BackupManifest =
        import(input, if (replace) BackupImportMode.REPLACE_ALL else BackupImportMode.UNCONFIRMED)

    internal fun import(input: InputStream, mode: BackupImportMode): BackupManifest =
        withSpool { spool -> import(spool, input, mode) }

    private fun import(spool: File, input: InputStream, mode: BackupImportMode): BackupManifest {
        val (manifest, payloads) = readBackup(input, spool)
        val byPath = payloads.toMap()
        // Validate all destination paths before staging, and snapshot obsolete files
        // before temporary imports appear in the tree. Excluded data stays outside
        // the replacement scope, just as it is outside the export scope.
        val targets = manifest.entries.associate { it.path to targetFile(it.path) }
        if (mode != BackupImportMode.REPLACE_ALL && hasChatsOrProviders()) {
            throw BackupReplaceRequiredException(BackupImportMode.REPLACE_ALL)
        }
        if (mode == BackupImportMode.UNCONFIRMED && overwritesLocal(manifest, byPath, targets)) {
            throw BackupReplaceRequiredException(BackupImportMode.OVERWRITE_MATCHING)
        }
        // Preference files on disk before import: "replace all" deletes those not in the backup, so after the swap they are gone and in-process caches must re-read too
        val prefsBefore = prefsFileNames()
        val obsolete = if (mode == BackupImportMode.REPLACE_ALL) {
            val retained = targets.values.toSet()
            val prefs = sharedPrefsDir.listFiles()?.filter { it.isFile && it.name.endsWith(".xml") }.orEmpty()
            (collectFiles().map { it.second } + prefs).filter { it.canonicalFile !in retained }
        } else emptyList()
        // Stage every entry before replacing anything: a corrupt payload or a full
        // disk then fails with the install's existing data untouched.
        val staged = mutableListOf<Pair<File, File>>()
        // Old files renamed aside during the swap (aside -> original name) and new files already placed, used to restore on failure
        val aside = mutableListOf<Pair<File, File>>()
        val placed = mutableListOf<File>()
        // Once the connection has been released (started to change files), you must be notified to reopen. The same is true if the change fails in the middle: the small application is aligned according to the existing files on the disk.
        var released = false
        try {
            try {
                manifest.entries.forEach { info ->
                    val bytes = byPath[info.path]?.readBytes()
                        ?: throw BackupException("Backup is missing ${info.path}")
                    val target = targets.getValue(info.path)
                    val out: ByteArray = when {
                        info.path.removePrefix("files/") == PROVIDER_KEYS_PATH ||
                            info.path.removePrefix("files/") == PROVIDER_HEADERS_PATH -> {
                            val alias = info.alias ?: PROVIDER_KEYS_ALIAS
                            encryptProviderKeys(bytes, alias, info.path.removePrefix("files/"))
                        }
                        // Prefs files go before the generic encrypted branch: their entries carry
                        // no single alias (each decrypted key has its own, in manifest.decryptedPrefs).
                        info.path.startsWith("shared_prefs/") -> {
                            val fileName = info.path.removePrefix("shared_prefs/")
                            val aliases = manifest.decryptedPrefs[fileName].orEmpty()
                            if (aliases.isEmpty()) bytes
                            else BackupPrefs.transformForImport(bytes, fileName, aliases, cipherFor)
                        }
                        info.encrypted -> {
                            val alias = info.alias
                                ?: throw BackupException("Backup entry ${info.path} has no KeyStore alias")
                            try {
                                cipherFor(alias).encrypt(bytes)
                            } catch (e: Exception) {
                                throw BackupException("Could not encrypt ${info.path}: ${e.message}")
                            }
                        }
                        else -> bytes
                    }
                    target.parentFile?.mkdirs()
                    // Any suffix in the same directory may be real data. Both staging and rollback use exclusive new files and never occupy a user file name.
                    val tmp = Files.createTempFile(target.parentFile!!.toPath(), "mika-import-", ".tmp").toFile()
                    staged += tmp to target
                    tmp.writeBytes(out)
                }
                released = true
                beforeReplace()
                // Old files are renamed aside first and deleted only after all new ones are placed and obsolete ones moved away; on mid-way failure, remove placed files and rename the kept ones back
                fun setAside(file: File, failure: String) {
                    val kept = Files.createTempFile(file.parentFile!!.toPath(), "mika-old-", ".tmp").toFile()
                    try {
                        Files.move(file.toPath(), kept.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    } catch (e: java.io.IOException) {
                        kept.delete()
                        throw BackupException("$failure ${file.name}: ${e.message}")
                    }
                    aside += kept to file
                }
                staged.forEach { (tmp, target) ->
                    // Target is a directory: only an empty one can be replaced (nothing inside to keep), non-empty still fails as before
                    if (target.isDirectory) {
                        if (!target.delete()) throw BackupException("Could not replace ${target.name}")
                    } else if (target.exists()) setAside(target, "Could not replace")
                    if (!tmp.renameTo(target)) throw BackupException("Could not write ${target.name}")
                    placed += target
                }
                // Do not delete old-only data if validation, encryption or staging fails.
                obsolete.forEach { old -> if (old.exists()) setAside(old, "Could not remove") }
                aside.forEach { (kept, _) -> kept.delete() }
            } catch (e: Exception) {
                staged.forEach { (tmp, _) -> tmp.delete() }
                placed.forEach { it.delete() }
                aside.asReversed().forEach { (kept, original) -> kept.renameTo(original) }
                if (e is BackupException) throw e
                throw BackupException("Import failed: ${e.message}")
            }
            if (manifest.appLanguageTag != null) applyAppLanguage(manifest.appLanguageTag)
        } finally {
            if (released) {
                runCatching { reloadPrefs(prefsBefore + prefsFileNames()) }
                // Files are already swapped (or partly): a reopen error is not an import failure, nor does it mask the swap error
                runCatching(afterImport)
            }
        }
        // The recovered data is already on the disk, and the process is still the same as before the import: After writing it down, the interface only leaves an exit of "Close Claire"
        onRestored(manifest)
        return manifest
    }

    /**
     * Whether any entry in the archive would overwrite an existing local file with different content: prefs compared by value (see [BackupPrefs.wouldOverwrite]),
     * other files compared against the plaintext in the backup, local encrypted ones first decrypted with this device's key; undecryptable or unreadable also counts as different.
     */
    private fun overwritesLocal(
        manifest: BackupManifest,
        payloads: Map<String, File>,
        targets: Map<String, File>,
    ): Boolean = manifest.entries.any { info ->
        val target = targets.getValue(info.path)
        // Only read the backup copy when the local file exists, one at a time
        val incoming by lazy { payloads.getValue(info.path).readBytes() }
        when {
            !target.isFile -> false
            info.path.startsWith("shared_prefs/") -> BackupPrefs.wouldOverwrite(
                target,
                incoming,
                manifest.decryptedPrefs[info.path.removePrefix("shared_prefs/")].orEmpty().keys,
            )
            else -> runCatching {
                val local = target.readBytes()
                when {
                    info.path.removePrefix("files/") == PROVIDER_KEYS_PATH ||
                        info.path.removePrefix("files/") == PROVIDER_HEADERS_PATH -> decryptProviderKeys(local, info.path.removePrefix("files/")).first
                    info.encrypted -> cipherFor(info.alias!!).decrypt(local)
                    else -> local
                }
            }.getOrNull()?.contentEquals(incoming) != true
        }
    }

    /** Files to include, as (ZIP path, file), in deterministic order. */
    private fun collectFiles(): List<Pair<String, File>> {
        if (!filesDir.isDirectory) return emptyList()
        return filesDir.walkTopDown()
            .onEnter { dir -> dir == filesDir || !excluded(dir) }
            .filter { it.isFile && !it.name.endsWith(".tmp") }
            .map { file -> "files/${file.relativeTo(filesDir).invariantSeparatorsPath}" to file }
            .sortedBy { it.first }
            .toList()
    }

    private fun targetFile(zipPath: String): File {
        val root = when {
            zipPath.startsWith("files/") -> filesDir
            zipPath.startsWith("shared_prefs/") -> sharedPrefsDir
            else -> throw BackupException("Backup entry has an unexpected path: $zipPath")
        }
        val rel = zipPath.substringAfter('/')
        val target = File(root, rel)
        val canonicalRoot = root.canonicalFile
        val canonicalTarget = target.canonicalFile
        if (!canonicalTarget.path.startsWith(canonicalRoot.path + File.separator)) {
            throw BackupException("Backup entry escapes its directory: $zipPath")
        }
        return canonicalTarget
    }

    private fun writeAtomically(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        try {
            check(AtomicFiles.write(file, bytes, durable = false, move = AtomicFiles.Move.Rename, fallback = AtomicFiles.Fallback.DeleteAndRetry, temp = tmp)) { "cannot write ${file.name}" }
        } catch (e: Exception) {
            tmp.delete()
            throw BackupException("Could not write ${file.name}: ${e.message}")
        }
    }

    /** Provider secrets: JSON map providerId -> base64(ciphertext). Returns plaintext JSON + skipped ids. */
    private fun decryptProviderKeys(bytes: ByteArray, fileName: String): Pair<ByteArray, List<String>> {
        val root = try {
            json.decodeFromString<JsonObject>(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            throw BackupException("$fileName is not valid JSON")
        }
        val cipher = cipherFor(PROVIDER_KEYS_ALIAS)
        val skipped = mutableListOf<String>()
        val plain = buildJsonObject {
            root.entries.forEach { (id, value) ->
                val decrypted = runCatching {
                    String(cipher.decrypt(Base64.getDecoder().decode(value.jsonPrimitive.content)), Charsets.UTF_8)
                }.getOrNull()
                if (decrypted == null) skipped += id else put(id, decrypted)
            }
        }
        return json.encodeToString(plain).toByteArray(Charsets.UTF_8) to skipped
    }

    /** Re-encrypt a plaintext provider secret map (as written by [decryptProviderKeys]) for this install. */
    private fun encryptProviderKeys(bytes: ByteArray, alias: String, fileName: String): ByteArray {
        val root = try {
            json.decodeFromString<JsonObject>(String(bytes, Charsets.UTF_8))
        } catch (_: Exception) {
            throw BackupException("$fileName in the backup is not valid JSON")
        }
        val cipher = cipherFor(alias)
        val encrypted = buildJsonObject {
            root.entries.forEach { (id, value) ->
                val plain = value.jsonPrimitive.content.toByteArray(Charsets.UTF_8)
                put(id, Base64.getEncoder().encodeToString(cipher.encrypt(plain)))
            }
        }
        return json.encodeToString(encrypted).toByteArray(Charsets.UTF_8)
    }

    /**
     * Unpack a whole backup into [spool] (one file per entry; only the manifest stays in memory) and validate it.
     * The size limit is checked while unpacking, so an oversized or bomb entry stops at the limit instead of
     * being inflated first. Returns (manifest, entry path -> unpacked file).
     */
    private fun readBackup(input: InputStream, spool: File): Pair<BackupManifest, List<Pair<String, File>>> {
        val payloads = mutableListOf<Pair<String, File>>()
        var total = 0L
        var manifestBytes: ByteArray? = null
        try {
            ZipInputStream(input).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    val name = entry.name
                    // A parent directory is a whole path segment. Filenames such as report..txt are valid.
                    if (name.isBlank() || name.contains('\\') || name.startsWith("/") || name.endsWith("/") ||
                        name.split('/').any { it == ".." }
                    ) {
                        throw BackupException("Backup has an unsafe entry name: $name")
                    }
                    fun charge(bytes: Long) {
                        total += bytes
                        if (total > MAX_BACKUP_BYTES) throw BackupTooLargeException(MAX_BACKUP_BYTES, name)
                    }
                    if (name == MANIFEST_PATH) {
                        manifestBytes = ByteArrayOutputStream().also { out -> copyCharged(zip, out, ::charge) }.toByteArray()
                    } else {
                        val file = File(spool, payloads.size.toString())
                        file.outputStream().use { out -> copyCharged(zip, out, ::charge) }
                        payloads += name to file
                    }
                    zip.closeEntry()
                }
            }
        } catch (e: BackupException) {
            throw e
        } catch (e: Exception) {
            throw BackupException("Could not read the backup file: ${e.message}")
        }
        val manifest = try {
            json.decodeFromString<BackupManifest>(String(manifestBytes ?: throw BackupException("Backup has no manifest.json"), Charsets.UTF_8))
        } catch (e: BackupException) {
            throw e
        } catch (e: Exception) {
            throw BackupException("Backup manifest is not valid: ${e.message}")
        }
        if (manifest.formatVersion != BackupManifest.CURRENT_FORMAT_VERSION) {
            throw BackupException(
                "This backup is format version ${manifest.formatVersion}, this build only understands version ${BackupManifest.CURRENT_FORMAT_VERSION}",
            )
        }
        // appVersionCode is 0, which means that the caller did not provide the current version (the engine in the test), which is no better than
        if (appVersionCode > 0 && manifest.appVersionCode > appVersionCode) {
            throw BackupFromNewerAppException(manifest.appVersionCode, appVersionCode)
        }
        if (manifest.entries.any { it.path == MANIFEST_PATH }) {
            throw BackupException("Backup manifest lists manifest.json as data")
        }
        val seen = mutableSetOf<String>()
        manifest.entries.forEach { info ->
            if (!seen.add(info.path)) throw BackupException("Backup lists ${info.path} twice")
            if (!info.path.startsWith("files/") && !info.path.startsWith("shared_prefs/")) {
                throw BackupException("Backup entry has an unexpected path: ${info.path}")
            }
            if (info.encrypted && info.alias == null && !info.path.startsWith("shared_prefs/")) {
                throw BackupException("Backup entry ${info.path} is marked encrypted but has no KeyStore alias")
            }
        }
        val payloadPaths = payloads.map { it.first }.toSet()
        val manifestPaths = manifest.entries.map { it.path }.toSet()
        if (payloadPaths != manifestPaths) {
            val missing = (manifestPaths - payloadPaths).firstOrNull()
            val extra = (payloadPaths - manifestPaths).firstOrNull()
            throw BackupException(
                "Backup file list does not match its manifest" +
                    (missing?.let { ": missing $it" } ?: extra?.let { ": unexpected $it" } ?: ""),
            )
        }
        payloads.forEach { (path, file) ->
            if (path.startsWith("shared_prefs/")) BackupPrefs.validateXml(file.readBytes())
        }
        return manifest to payloads
    }
}
