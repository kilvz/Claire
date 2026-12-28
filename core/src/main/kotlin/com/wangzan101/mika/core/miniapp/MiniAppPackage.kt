package com.wangzan101.mika.core.miniapp

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**Meta.json in the package: [format] is the package format version, [lib] is the component library version, [note] is the change description, and [withData] means data.db is included.*/
@Serializable
data class PackageMeta(val format: Int = 1, val mikaVersion: String, val lib: Int, val note: String, val withData: Boolean)

/**The entire contents of a package; [files] is the files under ui/, scripts/ and icon.png (relative path → bytes), [data] is data.db.*/
data class PackageContent(val manifest: MiniAppManifest, val files: Map<String, ByteArray>, val meta: PackageMeta, val data: ByteArray?)

/**
 *The result of installing a package (the import page, the computer imports the same path through MCP): [outcome] is the result of the saver; when it is completed and the package contains data, [dataRows] is the number of rows copied in，
 *[dataError] is the reason why the data cannot be used (the small application is still installed at this time, but it is empty; English details are only entered in the log)。
 */
data class InstallResult(val outcome: SaveOutcome, val dataRows: Int? = null, val dataError: DataProblem? = null)

/**Why the package cannot be received: Press the interface to give an explanation in the local language.*/
enum class PackageProblem {
    /**It is not a qualified package (zip is broken, entries are incorrect, list or meta cannot be read, etc.).*/
    Invalid,

    /**The package itself or unpacked exceeds 5 MB.*/
    TooLarge,

    /**The format of the package is newer than this version Claire recognizes.*/
    NewerFormat,

    /**This address is not allowed to be opened from here (for application layer use).*/
    NotAllowed,

    /**Didn't get the package (for application layer).*/
    Empty,
}

/**Failed to read the package; [problem] For the interface, the message is only English details entered in the log.*/
class PackageException(message: String, val problem: PackageProblem = PackageProblem.Invalid) : Exception(message)

/**
 *.mikaapp package for sharing (design draft §12): a zip containing app.json, meta.json, ui/…, scripts/…, icon.png, and data.db when containing data。
 *Reading packages is faced with files given by others: paths are checked one by one, and upper limits are set based on the actual number of bytes decompressed and the number of files. If anything is wrong, the entire file will fail and part of the content will not be given.。
 */
object MiniAppPackage {
    const val MAX_BYTES = 5L * 1024 * 1024
    const val MAX_FILES = 200
    const val FORMAT = 1

    private const val APP_JSON = "app.json"
    private const val META_JSON = "meta.json"
    private const val ICON = "icon.png"
    private const val DATA_DB = "data.db"
    private val DIRS = listOf("ui/", "scripts/")
    private val TOP_FILES = setOf(APP_JSON, META_JSON, ICON, DATA_DB)

    /**meta.json first looks at the format version and then parses it according to the current format; no error will be reported for unrecognized keys, and the format version will be checked.*/
    private val META_CODEC = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /**
     *Pack. Fixed order of entries (app.json, meta.json, icon.png, ui/ and scripts/ sorted by path, data.db last)，
     *The time is always written as the same value, so the same content is printed in the same bytes. The binding items must be cleared first using [stripBindings], so write them as they are here.。
     */
    fun export(content: PackageContent): ByteArray {
        content.files.keys.forEach { p -> fileIssue(p)?.let { throw IllegalArgumentException("bad file path \"$p\": $it") } }
        require(content.meta.withData == (content.data != null)) { "meta.withData must match whether data is given" }
        val entries = buildList {
            add(APP_JSON to MiniAppJson.encodeToString(MiniAppManifest.serializer(), content.manifest).toByteArray())
            add(META_JSON to META_CODEC.encodeToString(PackageMeta.serializer(), content.meta).toByteArray())
            content.files[ICON]?.let { add(ICON to it) }
            content.files.filterKeys { it != ICON }.toSortedMap().forEach { (p, b) -> add(p to b) }
            content.data?.let { add(DATA_DB to it) }
        }
        //A fixed time converted according to the local time zone. When written as DOS time, it is 2000-01-01 00:00 in any time zone without an extended timestamp.
        val fixedTime = LocalDateTime.of(2000, 1, 1, 0, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name).apply { time = fixedTime })
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /**Read a package given by someone else. Any checks will return a failure (a message indicating something is wrong), and the half-read content will not be returned.*/
    fun read(bytes: ByteArray): Result<PackageContent> = try {
        Result.success(readChecked(bytes))
    } catch (e: PackageException) {
        Result.failure(e)
    } catch (e: Exception) {
        //The zip structure is broken (ZipException, EOF, name is not legal UTF-8, etc.)
        Result.failure(PackageException("not a valid package: ${e.message ?: e.javaClass.simpleName}"))
    }

    /**Clear bindings related to this machine: apps for each notification data source. Nothing else moves.*/
    fun stripBindings(m: MiniAppManifest): MiniAppManifest = m.copy(
        feeds = m.feeds.map { f ->
            val n = f.on.notification ?: return@map f
            f.copy(on = f.on.copy(notification = n.copy(apps = emptyList())))
        },
    )

    /**
     *Export [db] into a library [target] that can be put into the package (cannot already exist): checkpoint first and then VACUUM INTO，
     *Then use [opener] to open the copy, delete _mika_log, change the _source of each user table to import, and _mika_meta to remove the records related to the log batch.，
     *Organize it one last time so that the deleted content does not remain on the free page. The original library remains unchanged。
     */
    fun exportData(db: SqlDb, target: File, opener: SqlOpener) {
        db.checkpoint()
        db.vacuumInto(target)
        opener.open(target, false).use { copy ->
            copy.tx {
                copy.exec("DROP TABLE IF EXISTS _mika_log")
                userTables(copy).forEach { t ->
                    val hasSource = copy.query("PRAGMA table_info(${SchemaSql.quote(t)})").rows.any { it[1] == "_source" }
                    if (hasSource) copy.exec("UPDATE ${SchemaSql.quote(t)} SET _source = 'import'")
                }
                copy.exec(
                    "DELETE FROM _mika_meta WHERE key LIKE 'undone:%' OR key = 'batch_high' OR key LIKE ?",
                    listOf(BatchNumbers.TABLE_DROP_PREFIX + "%"),
                )
            }
            copy.exec("VACUUM")
            copy.checkpoint()
        }
    }

    /**User tables: All tables except internal tables starting with _mika_ and system tables starting with sqlite_.*/
    private fun userTables(db: SqlDb): List<String> = db.query(
        "SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE '\\_mika\\_%' ESCAPE '\\' " +
            "AND name NOT LIKE 'sqlite\\_%' ESCAPE '\\' ORDER BY name",
    ).rows.map { it.single() as String }

    private fun readChecked(bytes: ByteArray): PackageContent {
        if (bytes.size > MAX_BYTES) fail("package is larger than 5 MB", PackageProblem.TooLarge)
        val entries = LinkedHashMap<String, ByteArray>()
        val dirs = HashSet<String>()
        var total = 0L
        var count = 0
        ZipInputStream(bytes.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val name = entry.name
                //Directories count as entries: otherwise tens of thousands of empty directory entries could be crammed into 5 MB
                if (++count > MAX_FILES) fail("package has more than $MAX_FILES entries")
                if (name in entries || name in dirs) fail("duplicate entry \"$name\"")
                if (entry.isDirectory) {
                    dirIssue(name)?.let { fail("bad entry \"$name\": $it") }
                    //Directory entries should have no content. If you skip without reading, nextEntry will decompress the entire data and not count it (a zip bomb in the form of a directory);
                    //Only try to read one byte, if there is any, it will fail directly.
                    if (zip.read() >= 0) fail("directory entry \"$name\" has data")
                    dirs += name
                    continue
                }
                entryIssue(name)?.let { fail("bad entry \"$name\": $it") }
                val data = readLimited(zip, MAX_BYTES - total)
                total += data.size
                entries[name] = data
            }
        }
        val appJson = entries.remove(APP_JSON) ?: fail("missing app.json")
        val metaJson = entries.remove(META_JSON) ?: fail("missing meta.json")
        val manifest = parseManifest(appJson.toString(Charsets.UTF_8))
            .getOrElse { fail("app.json is not a valid manifest: ${it.message}") }
        val meta = parseMeta(metaJson)
        val data = entries.remove(DATA_DB)
        if (meta.withData && data == null) fail("meta.json says withData but data.db is missing")
        if (!meta.withData && data != null) fail("data.db is present but meta.json says withData is false")
        return PackageContent(manifest, entries, meta, data)
    }

    private fun parseMeta(bytes: ByteArray): PackageMeta {
        val obj = runCatching { META_CODEC.parseToJsonElement(bytes.toString(Charsets.UTF_8)).jsonObject }
            .getOrElse { fail("meta.json is not a JSON object") }
        val format = obj["format"]?.let { e -> runCatching { e.jsonPrimitive.int }.getOrElse { fail("meta.json format is not a number") } } ?: FORMAT
        if (format < 1) fail("meta.json format $format is not valid")
        if (format > FORMAT) {
            fail("package format $format is newer than this version of Claire supports ($FORMAT); update Claire to import it", PackageProblem.NewerFormat)
        }
        return runCatching { META_CODEC.decodeFromJsonElement(PackageMeta.serializer(), obj) }
            .getOrElse { fail("meta.json is invalid: ${it.message}") }
    }

    /**
     *Read all bytes from the current entry, up to [budget]; failure if exceeded. Calculated based on the actual decompressed bytes, not the size written in the entry header.。
     */
    private fun readLimited(input: InputStream, budget: Long): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var read = 0L
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            read += n
            if (read > budget) fail("package unpacks to more than 5 MB", PackageProblem.TooLarge)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /**There is something wrong with the path to a file entry in the package; null means OK.*/
    private fun entryIssue(name: String): String? = when {
        name in TOP_FILES -> null
        else -> fileIssue(name)
    }

    /**Path rules for files under ui/, scripts/ and icon.png: follow the rules of the version directory [MiniAppStore.pathIssue], and then limit the top-level location.*/
    private fun fileIssue(path: String): String? {
        if (path == ICON) return null
        MiniAppStore.pathIssue(path)?.let { return it }
        return if (DIRS.any { path.startsWith(it) }) null else "only app.json, meta.json, icon.png, data.db, ui/ and scripts/ are allowed"
    }

    /**Directory entries can only be ui/, scripts/, or qualified subdirectories below them.*/
    private fun dirIssue(name: String): String? {
        val path = name.removeSuffix("/")
        if ("$path/" in DIRS) return null
        MiniAppStore.pathIssue(path)?.let { return it }
        return if (DIRS.any { path.startsWith(it) }) null else "only ui/ and scripts/ directories are allowed"
    }

    private fun fail(message: String, problem: PackageProblem = PackageProblem.Invalid): Nothing = throw PackageException(message, problem)
}
