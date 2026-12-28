package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random

/**Where do small applications come from: created by yourself, imported, or installed from a directory.*/
@Serializable
enum class AppOrigin { Own, Imported, Directory }

/**The on/off status of a data source of a small application; [apps] is the application bound by the notification class, and [triggerId] is the trigger on the row.*/
@Serializable
data class FeedState(val enabled: Boolean = false, val apps: List<String> = emptyList(), val triggerId: String? = null)

/**An improvement suggestion drafted by Claire (Design Draft §11.5): [text] is shown to others, [goal] can be directly used as the iteration target, and [signal] is the cause.*/
@Serializable
data class Suggestion(val id: String, val text: String, val goal: String, val signal: String, val atMs: Long)

/**
 *A registration in index.json; [version] is the current version, [feeds] is based on the data source id。
 *[suggestions] are improvement suggestions that have not yet been processed; [drafted] is the last time a suggestion was drafted for each signal (the suggestion is still remembered even if it is deleted, and it will not be repeated for 7 days)。
 */
@Serializable
data class MiniAppEntry(
    val id: String,
    val name: String,
    val version: Int,
    val createdMs: Long,
    val updatedMs: Long,
    val usedMs: Long,
    val origin: AppOrigin,
    val conversationId: String? = null,
    val feeds: Map<String, FeedState> = emptyMap(),
    val suggestions: List<Suggestion> = emptyList(),
    val shortcut: Boolean = false,
    val drafted: Map<String, Long> = emptyMap(),
)

/**An item in the version list exists `versions/<n>/note.json`.*/
data class VersionInfo(val version: Int, val atMs: Long, val note: String)

/**The result of rollback (Design Draft §11.4).*/
sealed interface RollbackResult {
    data object Done : RollbackResult

    /**That version of the table structure is not a subset of the current version: if you want to restore the snapshot at [atMs], the [newerRows] entries recorded later will be lost. Use useSnapshot after the user agrees.*/
    data class NeedsSnapshot(val atMs: Long, val newerRows: Int) : RollbackResult

    /**Not a subset, and no snapshot is available.*/
    data object NoSnapshot : RollbackResult
}

/**
 *File layout of small application (design draft §6.1)：
 * ```
 * <root>/index.json Register all
 * <root>/<id>/versions/<n>/ Version n: app.json, note.json, interface and script files
 * <root>/<id>/current current version number
 *<root>/<id>/data/app.db database (does not depend on the version)）
 * <root>/<id>/data/files/ file listed files
 * <root>/<id>/data/snapshots/<n>.db Snapshot before migration from version n
 * ```
 *Registration, file and version reading and writing are all in a lock; action writing goes through [engine] without going through this lock。
 */
class MiniAppStore(
    val root: File,
    private val opener: SqlOpener,
    /**The clock used for registration, version, and change records; it is also used for port refresh "recently used".*/
    val clock: () -> Long,
    private val random: Random = Random.Default,
) {
    /**The data of a certain small application has changed (action writing, undoing, saving a new version, rolling back); the open interface is refreshed by it.*/
    var onChange: (String) -> Unit = {}

    private val lock = Any()
    private val dbs = HashMap<String, SqlDb>()
    private val readDbs = HashMap<String, SqlDb>()
    private val dataVersions = ConcurrentHashMap<String, Long>()

    /**The backup and restore period ([beginRestore] to [endRestore]) is not null: the person who wants to open the library waits here and opens it after changing the files.*/
    @Volatile private var restoreGate: java.util.concurrent.CountDownLatch? = null

    //---- Register ----

    fun list(): List<MiniAppEntry> = synchronized(lock) { loadIndex() }

    fun entry(id: String): MiniAppEntry? = if (!ID.matches(id)) null else list().firstOrNull { it.id == id }

    /**
     *Change a registration (time used, data source switch, suggestions, etc.); the id cannot be changed。
     *When bound to another conversation, this line is moved to the end of the registration: the order of registration is the order of creation or binding, and [boundTo] uses it to select the closest one.。
     */
    fun update(id: String, f: (MiniAppEntry) -> MiniAppEntry): Unit = synchronized(lock) {
        known(id)
        val all = loadIndex()
        val old = all.firstOrNull { it.id == id } ?: throw NoSuchElementException("no mini app $id")
        val new = f(old)
        require(new.id == id) { "update cannot change the id of $id" }
        val rebound = new.conversationId != null && new.conversationId != old.conversationId
        saveIndex(if (rebound) all.filter { it.id != id } + new else all.map { if (it.id == id) new else it })
    }

    /**The small application that this dialog is bound to (Iterative Dialogue, Design Draft §11.2); when there are several bound, the most recently created or most recently bound one will be used.*/
    fun boundTo(conversationId: String): String? = list().lastOrNull { it.conversationId == conversationId }?.id

    /**Concatenate the Latin letters and numbers in the name into a string of lowercase dashes (use the app if you don’t have it), and add 4 random hexadecimal digits; it does not overlap with the existing ones.*/
    fun newId(name: String): String = synchronized(lock) {
        val slug = name.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }.joinToString("-")
            .takeWhole(MAX_SLUG).trimEnd('-').ifEmpty { "app" }
        val taken = loadIndex().map { it.id }.toSet()
        generateSequence { "$slug-" + "%04x".format(random.nextInt(0x10000)) }
            .first { it !in taken && !root.resolve(it).exists() }
    }

    /**
     *If the name collides with other small applications ([self] does not count), add "(2)" "(3)"..., and return it as it is without collision; do not look at the white space at both ends and capitalization when comparing.。
     *New creation, import, installation from directory, and renaming all go through here: users and models identify small applications by their names. If two people with the same name cannot be distinguished, they will check for errors and write the wrong one.。
     */
    private fun distinctName(m: MiniAppManifest, self: String?): MiniAppManifest {
        fun key(n: String) = n.trim().lowercase()
        val taken = loadIndex().filter { it.id != self }.map { key(it.name) }.toSet()
        if (key(m.name) !in taken) return m
        val base = m.name.trim()
        val name = generateSequence(2) { it + 1 }.map { "$base ($it)" }.first { key(it) !in taken }
        return m.copy(name = name)
    }

    //---- Version content ----

    /**The specified version reads the original list; the current list uses the registered name (the old name may have been occupied when rolling back).*/
    fun manifest(id: String, version: Int? = null): MiniAppManifest = synchronized(lock) {
        val n = version ?: currentVersion(known(id))
        val m = parseManifest(versionDir(known(id), n).resolve(APP_JSON).readText()).getOrThrow()
        val name = if (version == null) indexedName(id, n) else null
        if (name == null || name == m.name) m else m.copy(name = name)
    }

    private fun indexedName(id: String, version: Int): String? =
        loadIndex().firstOrNull { it.id == id && it.version == version }?.name

    /**[version] version of interface, scripts and other files: relative path → number of bytes (excluding app.json).*/
    fun files(id: String, version: Int? = null): Map<String, Long> {
        val dir = versionDir(known(id), version ?: currentVersion(id))
        return dir.walkTopDown().filter { it.isFile }
            .map { it.relativeTo(dir).invariantSeparatorsPath to it.length() }
            .filter { (path, _) -> path != APP_JSON && path != NOTE_JSON }
            .toMap(sortedMapOf())
    }

    /**Read a file in version [version]; null if the path is invalid or does not exist.*/
    fun read(id: String, path: String, version: Int? = null): ByteArray? {
        if (!ID.matches(id) || (pathIssue(path) != null && path != APP_JSON)) return null
        if (path == APP_JSON && version == null) return synchronized(lock) {
            val n = currentVersion(id)
            val raw = read(id, path, n) ?: return@synchronized null
            val name = indexedName(id, n) ?: return@synchronized raw
            val m = parseManifest(raw.decodeToString()).getOrNull() ?: return@synchronized raw
            if (m.name == name) raw
            else MiniAppJson.encodeToString(MiniAppManifest.serializer(), m.copy(name = name)).toByteArray()
        }
        val f = versionDir(id, version ?: currentVersion(id)).resolve(path)
        return if (f.isFile) f.readBytes() else null
    }

    /**Directory of the current version: The interface address `https://app.mika.local/` is mapped here, and the ui in the list is relative to it.ui in the manifest is relative to it. */
    fun uiDir(id: String): File = versionDir(known(id), currentVersion(id))

    /**Version list, sorted by version number from small to large.*/
    fun versions(id: String): List<VersionInfo> = synchronized(lock) {
        versionNumbers(known(id)).map { n ->
            val note = JSON.decodeFromString(VersionNote.serializer(), versionDir(id, n).resolve(NOTE_JSON).readText())
            VersionInfo(n, note.atMs, note.note)
        }
    }

    //---- Create and save new version ----

    /**
     *Create new: write the first version ([note] is the change description of this version), build the database, and register. If any step fails, delete the directory of this small application and then throw。
     *When the name hits an existing mini-application, save it as [requested] and add a name like "(2)". The returned registration shall prevail.。
     */
    fun create(
        requested: MiniAppManifest,
        files: Map<String, ByteArray>,
        origin: AppOrigin,
        conversationId: String?,
        note: String = "",
    ): MiniAppEntry {
        checkFiles(files)
        val entry = synchronized(lock) {
            val m = distinctName(requested, null)
            val id = newId(m.name)
            val now = clock()
            val dir = root.resolve(id)
            try {
                writeVersion(versionDir(id, 1), m, files, now, note)
                writeCurrent(id, 1)
                SchemaSql.init(db(id), m)
                MiniAppEntry(id, m.name, 1, now, now, now, origin, conversationId).also { saveIndex(loadIndex() + it) }
            } catch (e: Throwable) {
                closeDbs(id)
                dir.deleteRecursively()
                throw e
            }
        }
        return entry
    }

    /**
     *Save the new version (Design Draft §11.3 Steps 3 and 5): If there is migration, take a snapshot first → [SchemaDiff.apply] (with its own transaction, schema_version will also be increased by 1）
   *→ Write `versions/<maxnumber+1>/` → Change current and register; keep the latest 20 versions and 3 snapshots。
     *If any step fails: the library, file, current, and registration are all returned to before the call, and then thrown。
     *When the changed name hits other small applications, save it as [requested] and add a name like "(2)". The returned registration shall prevail.。
     */
    fun commit(
        id: String,
        requested: MiniAppManifest,
        files: Map<String, ByteArray>,
        plan: SchemaPlan,
        note: String,
        zone: ZoneId = ZoneId.systemDefault(),
    ): MiniAppEntry {
        known(id)
        checkFiles(files)
        val entry = synchronized(lock) {
            val m = distinctName(requested, id)
            val index = loadIndex()
            val old = index.firstOrNull { it.id == id } ?: throw NoSuchElementException("no mini app $id")
            val oldVersion = currentVersion(id)
            val newVersion = (versionNumbers(id).maxOrNull() ?: 0) + 1
            val now = clock()
            val staging = versionsDir(id).resolve("$newVersion$TMP")
            val final = versionDir(id, newVersion)
            val snapshot = snapshotFile(id, oldVersion)
            val snapshotTmp = File(snapshot.path + TMP)
            val snapshotBak = File(snapshot.path + BAK)
            val updated = old.copy(name = m.name, version = newVersion, updatedMs = now)
            var migrated = false
            var snapshotMoved = false
            try {
                staging.deleteRecursively()
                writeVersion(staging, m, files, now, note)
                if (plan.steps.isNotEmpty()) takeSnapshot(id, snapshotTmp, now)
                SchemaDiff.apply(db(id), plan, zone)
                migrated = plan.steps.isNotEmpty()
                move(staging, final)
                if (plan.steps.isNotEmpty()) {
                    if (snapshot.exists()) move(snapshot, snapshotBak)
                    move(snapshotTmp, snapshot)
                    snapshotMoved = true
                }
                writeCurrent(id, newVersion)
                saveIndex(index.map { if (it.id == id) updated else it })
            } catch (e: Throwable) {
                runCatching {
                    if (migrated) restoreDb(id, if (snapshotMoved) snapshot else snapshotTmp)
                    if (snapshotMoved) {
                        snapshot.delete()
                        if (snapshotBak.exists()) move(snapshotBak, snapshot)
                    }
                    snapshotTmp.delete()
                    staging.deleteRecursively()
                    final.deleteRecursively()
                    writeCurrent(id, oldVersion)
                    saveIndex(index)
                }.exceptionOrNull()?.let(e::addSuppressed)
                throw e
            }
            snapshotBak.delete()
            pruneVersions(id, newVersion)
            pruneSnapshots(id)
            updated
        }
        bump(id)
        return entry
    }

    //---- Fallback ----

    /**
     *Go back to version [version] (Draft §11.4). That version of the table structure is a subset of the existing structure in the library (only missing columns or tables added later) and is returned directly.，
     *The extra columns and tables are left undisplayed; if it is not a subset, the snapshot needs to be restored: when [useSnapshot] is false, only [RollbackResult.NeedsSnapshot] is returned。
     *Go back without creating a new version, just point current to the past。
     */
    fun rollback(id: String, version: Int, useSnapshot: Boolean): RollbackResult {
        val result = synchronized(lock) {
            require(version in versionNumbers(known(id))) { "no version $version of $id" }
            val target = manifest(id, version)
            if (isSubset(id, target)) {
                pointTo(id, version, target)
                return@synchronized RollbackResult.Done
            }
            val (file, atMs) = findSnapshot(id, target) ?: return@synchronized RollbackResult.NoSnapshot
            if (!useSnapshot) return@synchronized RollbackResult.NeedsSnapshot(atMs, newerRows(id, atMs))
            restoreDb(id, file)
            pointTo(id, version, target)
            RollbackResult.Done
        }
        if (result == RollbackResult.Done) bump(id)
        return result
    }

    //---- Library ----

    /**For read-write connections, each small application caches one cache; the caller does not need to turn it off.*/
    fun db(id: String): SqlDb = synchronized(lock) {
        known(id)
        awaitRestore()
        dbs.getOrPut(id) { opener.open(dbFile(id).also { it.parentFile.mkdirs() }, false) }
    }

    /**Read-only connection (for read-only SQL), cache one for each small application; the caller does not need to turn it off.*/
    fun readDb(id: String): SqlDb = synchronized(lock) {
        //First make sure that the write connection is opened: the library files and WAL settings are built by it
        db(id)
        readDbs.getOrPut(id) { opener.open(dbFile(id), true) }
    }

    /**An engine that performs actions based on the current version list; the data version number is incremented by one after each write or undo. You need to retrieve it again after rolling back or saving a new version.*/
    fun engine(id: String, zone: ZoneId): ActionEngine = ActionEngine(db(known(id)), manifest(id), clock, zone) { bump(id) }

    /**Notification writing shares this lock with switches and version changes to prevent the verified source from changing before writing.*/
    internal fun runIfNoticeFeedCurrent(
        id: String,
        version: Int,
        feed: FeedDecl,
        state: FeedState,
        write: () -> ActionResult,
    ): ActionResult? = synchronized(lock) {
        awaitRestore()
        val current = entry(id)
        if (current?.version != version || !state.enabled || current.feeds[feed.id] != state ||
            feed.on.notification == null || feed !in manifest(id).feeds
        ) return@synchronized null
        write()
    }

    /**The directory `data/files/` where the file stored in the file column is located (does not depend on the version; the path stored in the column is relative to it).*/
    fun filesDir(id: String): File = dataDir(known(id)).resolve("files")

    /**Data version number in memory: action writing, saving new version, plus one after rollback.*/
    fun dataVersion(id: String): Long = dataVersions[id] ?: 0L

    /**
     *Import the data in the package (Design Draft §12.2 Step 3): Copy the lines in [source] according to the current list into the library of this small application ([ImportedData.copy]：
     *Check first, only copy the columns declared in the list, all sources are imported), and add one to the data version number after copying. The library file itself is not changed, so there is no need to close the connection.；
     *[source] is the caller's temporary copy, which will be opened here. Returns the number of rows copied in; throws [IllegalArgumentException] when the data cannot be used, and the library remains unchanged。
     */
    fun importData(id: String, source: File): Int {
        known(id)
        val n = synchronized(lock) { ImportedData.copy(source, db(id), manifest(id), opener) }
        bump(id)
        return n
    }

    /**
     *Close all cached connections (before and after replacing the library file for backup and recovery): open connections will continue to read and write old files that have been replaced.。
     *Next time [db], [readDb] will reopen according to the file on the disk. When [reopened] is true (after file replacement), the version number of each registered mini-application data is increased by one.，
     *Reread the open interface and reconnect。
     */
    fun closeAll(reopened: Boolean = false) {
        val ids = synchronized(lock) {
            (dbs.keys + readDbs.keys).toSet().forEach(::closeDbs)
            if (reopened) loadIndex().map { it.id } else emptyList()
        }
        ids.forEach(::bump)
    }

    /**
     *Backup and restore require changing the library file: close all connections, and no one can open the library before [endRestore] ([db], [readDb], etc.)。
     *If not blocked, the connection opened at this time by notification distribution and data source will grab the old file that will be replaced. When it is closed after replacing it, the restored one will be deleted according to the path -wal, -shm.。
     */
    fun beginRestore(): Unit = synchronized(lock) {
        restoreGate = java.util.concurrent.CountDownLatch(1)
        (dbs.keys + readDbs.keys).toSet().forEach(::closeDbs)
    }

    /**
     *Restoring files after replacing them (or replacing them halfway): Let go of the people waiting to open the database (they open the replaced files on the disk), and add one to the version number of each registered small application data.，
     *Reread the open interface. No longer close the connection: no one can open the library when the door is closed, and the connections opened after releasing the door are all connected to new files. Closing it will disconnect those who are currently using it.。
     *Let go and not take [lock]: The person waiting is waiting in [lock]。
     */
    fun endRestore() {
        restoreGate?.countDown()
        restoreGate = null
        synchronized(lock) { loadIndex().map { it.id } }.forEach(::bump)
    }

    /**Delete this small application: close the connection, delete the directory, and go to registration.*/
    fun delete(id: String): Unit = synchronized(lock) {
        if (!ID.matches(id)) return
        closeDbs(id)
        root.resolve(id).deleteRecursively()
        val all = loadIndex()
        if (all.any { it.id == id }) saveIndex(all.filter { it.id != id })
    }

    //---- Internal ----

    /**
     *If the id is created by [newId], if it is not compliant, it means that there is no such small application (it will throw NoSuchElementException just like it cannot be found in the registration)，
     *Do not enter the path. Defense in depth: The caller (tool, bridge, MCP) has checked the registration first, and the storage itself does not rely on this。
     */
    private fun known(id: String): String = id.takeIf { ID.matches(it) } ?: throw NoSuchElementException("no mini app $id")

    private fun bump(id: String) {
        dataVersions.merge(id, 1L, Long::plus)
        onChange(id)
    }

    private fun versionsDir(id: String) = root.resolve(id).resolve("versions")
    private fun versionDir(id: String, n: Int) = versionsDir(id).resolve(n.toString())
    private fun dataDir(id: String) = root.resolve(id).resolve("data")
    private fun dbFile(id: String) = dataDir(id).resolve("app.db")
    private fun snapshotsDir(id: String) = dataDir(id).resolve("snapshots")
    private fun snapshotFile(id: String, n: Int) = snapshotsDir(id).resolve("$n.db")
    private fun indexFile() = root.resolve("index.json")

    private fun currentVersion(id: String): Int =
        root.resolve(id).resolve("current").readText().trim().toIntOrNull() ?: error("bad current version of $id")

    private fun writeCurrent(id: String, n: Int) {
        AtomicFiles.write(root.resolve(id).resolve("current"), n.toString(), durable = true)
    }

    /**The existing version number (directory names are purely numeric).*/
    private fun versionNumbers(id: String): List<Int> =
        versionsDir(id).list().orEmpty().mapNotNull { it.toIntOrNull() }.sorted()

    private fun writeVersion(dir: File, m: MiniAppManifest, files: Map<String, ByteArray>, atMs: Long, note: String) {
        dir.mkdirs()
        files.forEach { (path, bytes) -> dir.resolve(path).also { it.parentFile.mkdirs() }.writeBytes(bytes) }
        dir.resolve(APP_JSON).writeText(MiniAppJson.encodeToString(MiniAppManifest.serializer(), m))
        dir.resolve(NOTE_JSON).writeText(JSON.encodeToString(VersionNote.serializer(), VersionNote(atMs, note)))
    }

    /**current refers to the [version] version, register the version name and remove duplicates according to the rules when saving.*/
    private fun pointTo(id: String, version: Int, target: MiniAppManifest) {
        val name = distinctName(target, id).name
        val all = loadIndex()
        writeCurrent(id, version)
        saveIndex(all.map { if (it.id == id) it.copy(name = name, version = version, updatedMs = clock()) else it })
    }

    /**Only the most recent 20 versions are retained; the current version is not deleted.*/
    private fun pruneVersions(id: String, current: Int) {
        versionNumbers(id).dropLast(KEEP_VERSIONS).filter { it != current }.forEach { versionDir(id, it).deleteRecursively() }
    }

    /**Only the most recent 3 snapshots (by snapshot time) are retained.*/
    private fun pruneSnapshots(id: String) {
        snapshots(id).sortedByDescending { it.second }.drop(KEEP_SNAPSHOTS).forEach { (f, _) -> (sidecars(f) + f).forEach(File::delete) }
    }

    /**Existing snapshot: File → Snapshot Time.*/
    private fun snapshots(id: String): List<Pair<File, Long>> =
        snapshotsDir(id).listFiles().orEmpty().filter { it.isFile && SNAPSHOT_NAME.matches(it.name) }.map { it to snapshotAt(it) }

    /**VACUUM INTO Make a copy, and then record the snapshot time in the copied library (use the rollback prompt "Restore data at X").*/
    private fun takeSnapshot(id: String, target: File, now: Long) {
        target.parentFile.mkdirs()
        target.delete()
        db(id).vacuumInto(target)
        opener.open(target, false).use { snap ->
            snap.exec("INSERT OR REPLACE INTO _mika_meta (key, value) VALUES (?, ?)", listOf(SNAPSHOT_AT, now.toString()))
            //Change the snapshot back to the normal log mode: after opening it for read-only (check the snapshot time), -wal and -shm will no longer be left, and the snapshot will always have only one file.
            snap.exec("PRAGMA journal_mode=DELETE")
        }
        sidecars(target).forEach(File::delete)
    }

    private fun snapshotAt(file: File): Long = runCatching {
        opener.open(file, true).use { db ->
            (db.query("SELECT value FROM _mika_meta WHERE key = ?", listOf(SNAPSHOT_AT)).rows.single().single() as String).toLong()
        }
    }.getOrElse { file.lastModified() }

    /**
     *Use [source] to replace the library: first turn off the cached connection, delete WAL, copy it and then open it; delete the snapshot time。
     *Write down the largest revocation number issued before the change, and write it back to the new database after the change (take the larger one on both sides): the number issued to the user after the snapshot will not be issued again.。
     */
    private fun restoreDb(id: String, source: File) {
        val high = BatchNumbers.high(db(id))
        closeDbs(id)
        val target = dbFile(id)
        (sidecars(target) + target).forEach(File::delete)
        source.copyTo(target)
        val db = db(id)
        db.tx {
            db.exec("DELETE FROM _mika_meta WHERE key = ?", listOf(SNAPSHOT_AT))
            BatchNumbers.record(db, maxOf(high, BatchNumbers.high(db)))
        }
    }

    /**
     *Wait here during recovery (adjusted in [lock]; [endRestore] does not take the lock when released, so there will be no waiting)。
     *If you wait too long (the recovery is stuck), the error will be thrown, so that the person who opened the library will not be left hanging forever.。
     */
    private fun awaitRestore() {
        val gate = restoreGate ?: return
        check(gate.await(RESTORE_WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) { "The backup is being restored. The library of the mini application cannot be opened temporarily." }
    }

    private fun closeDbs(id: String) {
        listOfNotNull(readDbs.remove(id), dbs.remove(id)).forEach { runCatching { it.close() } }
    }

    private fun sidecars(db: File) = listOf(File(db.path + "-wal"), File(db.path + "-shm"), File(db.path + "-journal"))

    /**
     *Whether the table structure of [target] is a subset of the existing structure in the library: every table and column is available in the library, and the storage type is the same；
     *The columns also declared in the current list must have the same column type (money and time both store integers, and you can’t tell them apart just by looking at the storage type)。
     */
    private fun isSubset(id: String, target: MiniAppManifest): Boolean {
        val current = manifest(id)
        val db = db(id)
        return target.tables.all { (table, decl) ->
            val physical = db.query("PRAGMA table_info(${SchemaSql.quote(table)})").let { r ->
                val name = r.columns.indexOf("name")
                val type = r.columns.indexOf("type")
                r.rows.associate { it[name] as String to it[type] as String }
            }
            physical.isNotEmpty() && decl.columns.all { (col, d) ->
                physical[col].equals(SchemaSql.sqlType(d.type), ignoreCase = true) &&
                    current.tables[table]?.columns?.get(col)?.let { it.type == d.type } ?: true
            }
        }
    }

    /**
     *The library can be swapped back to a snapshot of the [target] version of the structure: the table declaration of the version to which the snapshot belongs is the same as [target] (including [target]'s version of its own snapshot)，
     *Get the latest one. The structure of a snapshot whose version directory has been cleared cannot be recognized, so there is no need to。
     */
    private fun findSnapshot(id: String, target: MiniAppManifest): Pair<File, Long>? =
        snapshots(id).filter { (file, _) ->
            val n = file.name.removeSuffix(".db").toInt()
            n in versionNumbers(id) && manifest(id, n).tables == target.tables
        }.maxByOrNull { it.second }

    /**The number of newly recorded or modified rows since the snapshot (will be lost when changing back to the snapshot).*/
    private fun newerRows(id: String, atMs: Long): Int {
        val db = db(id)
        val tables = db.query("SELECT name FROM sqlite_master WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE '\\_mika\\_%' ESCAPE '\\'")
            .rows.map { it.single() as String }
        return tables.sumOf { t ->
            (db.query("SELECT count(*) FROM ${SchemaSql.quote(t)} WHERE _created > ? OR _updated > ?", listOf(atMs, atMs)).rows.single().single() as Long).toInt()
        }
    }

    private fun loadIndex(): List<MiniAppEntry> {
        val f = indexFile()
        if (!f.isFile) return emptyList()
        return runCatching { JSON.decodeFromString(Index.serializer(), f.readText()).apps }.getOrElse {
            //The broken registration is kept on site to prevent the entire function from being activated; the directories of each small application are still there
            AtomicFiles.quarantine(f, AtomicFiles.Quarantine.RenameCorrupt, clock())
            emptyList()
        }
    }

    private fun saveIndex(apps: List<MiniAppEntry>) {
        root.mkdirs()
        AtomicFiles.write(indexFile(), JSON.encodeToString(Index.serializer(), Index(apps)), durable = true)
    }

    private fun move(from: File, to: File) {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    @Serializable
    private data class Index(val apps: List<MiniAppEntry> = emptyList())

    @Serializable
    private data class VersionNote(val atMs: Long, val note: String)

    companion object {
        const val KEEP_VERSIONS = 20
        const val KEEP_SNAPSHOTS = 3
        /**During the recovery period, the maximum wait time to open the database is this long; changing the file requires renaming it several times, which is far from normal.*/
        private const val RESTORE_WAIT_MS = 30_000L
        private const val APP_JSON = "app.json"
        private const val NOTE_JSON = "note.json"
        private const val TMP = ".tmp"
        private const val BAK = ".bak"
        private const val SNAPSHOT_AT = "snapshot_at"
        private const val MAX_SLUG = 32
        private val SNAPSHOT_NAME = Regex("^[0-9]+\\.db$")

        /**[newId] The created id: a lowercase alphanumeric dash string, plus 4 hexadecimal digits.*/
        val ID = Regex("^[a-z0-9]+(-[a-z0-9]+)*-[0-9a-f]{4}$")
        private val PATH = Regex("^[a-zA-Z0-9_\\-./]+$")
        private val JSON = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        /**The file path in the version is not compliant; null means it is OK. app.json is written from the manifest, and note.json is the version note, neither of which is accepted.*/
        fun pathIssue(path: String): String? = when {
            !PATH.matches(path) -> "only letters, digits, _ - . / are allowed"
            path.startsWith("/") -> "must be relative"
            ".." in path -> "must not contain .."
            path.split('/').any { it.isEmpty() || it == "." } -> "empty or . segment"
            path == APP_JSON || path == NOTE_JSON -> "$path is reserved"
            else -> null
        }

        private fun checkFiles(files: Map<String, ByteArray>) {
            files.keys.forEach { p -> pathIssue(p)?.let { throw IllegalArgumentException("bad file path \"$p\": $it") } }
        }
    }
}
