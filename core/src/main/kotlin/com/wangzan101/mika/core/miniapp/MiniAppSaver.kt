package com.wangzan101.mika.core.miniapp

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.time.ZoneId

/**Test run the new version of the interface (Design Draft §11.3 Step 4): Return the original text of script errors, bridge call failures, etc. An empty list is no problem.*/
fun interface UiProbe {
    suspend fun probe(manifest: MiniAppManifest, files: Map<String, ByteArray>): List<String>
}

/**
 *A save of miniapp_save. If [id] is null, it is a new one: the entire [manifest] is required, and [files] is all content.；
 *To change an existing one, [baseVersion] must be equal to the current version, and the list should be given to the entire copy, [manifestPatch], or none (only the interface is changed)。
 *app.json can only be modified through the manifest and cannot appear in [files]. [conversationId] is only recorded as a bound conversation when creating a new one。
 */
data class SaveRequest(
    val id: String?,
    val baseVersion: Int?,
    val manifest: JsonObject?,
    val manifestPatch: JsonArray?,
    val files: List<FileChange>,
    val note: String,
    val confirmDestructive: Boolean,
    val conversationId: String?,
    val origin: AppOrigin = AppOrigin.Own,
)

sealed interface SaveOutcome {
    /**Created or saved as a new version; [steps] is the migration done, with one sentence in English for each step. If there is no migration, it will be empty.*/
    data class Saved(val entry: MiniAppEntry, val created: Boolean, val steps: List<String>) : SaveOutcome

    /**If there is an error in the request itself or the list, the original English words will be sent one by one (the patch and list check messages will be forwarded as they are).*/
    data class Invalid(val issues: List<String>) : SaveOutcome

    /**Data will be lost: first use ask_user to ask the user, and then use confirmDestructive to save again.*/
    data class NeedsConfirm(val destructive: List<Destructive>) : SaveOutcome

    /**baseVersion does not match: it was modified elsewhere and the model was reopened.*/
    data class Conflict(val current: Int) : SaveOutcome

    /**An error occurred during the trial run and no new version was generated.*/
    data class ProbeFailed(val errors: List<String>) : SaveOutcome
}

/**
 *Save process (design draft §11.1, §11.3): synthesize new manifest and new file → [ManifestCheck] → [SchemaDiff.plan]→
 *Data will be lost and stopped without confirmation → Trial run → [MiniAppStore.create] or [MiniAppStore.commit] (snapshots, migrations, and written versions are all in the storage)。
 *The local time in the default value of migration is explained by [zone]。
 *After the existing small application has been changed to the current version (the new version is saved and the rollback is successful), [onVersionChanged] is called (the app side rearranges the data sources according to the new list)；
 *It throws only its own: the version has been changed, and the result is still returned。
 */
class MiniAppSaver(
    private val store: MiniAppStore,
    private val probe: UiProbe,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val onVersionChanged: (id: String) -> Unit = {},
) {
    //Only save one at a time: Both saves will be migrated according to the same baseVersion and submitted one after another. The second migration will be applied to the changed library.
    //Also take this lock when rolling back: Otherwise, if you roll back between the version verification and submission after the test run, the migration will be applied to the rolled back library.
    private val mutex = Mutex()

    suspend fun save(req: SaveRequest): SaveOutcome = mutex.withLock {
        requestIssue(req)?.let { return SaveOutcome.Invalid(listOf(it)) }
        if (req.id == null) create(req) else edit(req.id, req)
    }

    /**
     *Install an imported package (Design Draft §12.2 Step 3): Follow the same path as creating a new one - path check, [ManifestCheck] (including whether the file is present), and test run、
     *[MiniAppStore.create]; No dialogue tied. Files are collected by bytes ([FileChange] can only hold text, and binary files such as icons will be damaged)。
     *The bound items in the list are cleared first by the caller。
     */
    suspend fun install(m: MiniAppManifest, files: Map<String, ByteArray>, origin: AppOrigin, note: String): SaveOutcome = mutex.withLock {
        files.keys.firstNotNullOfOrNull { p -> MiniAppStore.pathIssue(p)?.let { "files: bad path \"$p\": $it" } }
            ?.let { return invalid(it) }
        createChecked(m, files, origin, conversationId = null, note = note)
    }

    /**Return to the [version] version ([MiniAppStore.rollback]), and save the queue: the current save will not be rolled back until the save is completed.*/
    suspend fun rollback(id: String, version: Int, useSnapshot: Boolean): RollbackResult = mutex.withLock {
        store.rollback(id, version, useSnapshot).also { if (it == RollbackResult.Done) versionChanged(id) }
    }

    /**Adjust in the lock: The next save or rollback will have to wait until the data source aligns with this version.*/
    private fun versionChanged(id: String) {
        try {
            onVersionChanged(id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            //The callback keeps the log by itself; the version has been changed and cannot be reported as successful or not.
        }
    }

    private suspend fun create(req: SaveRequest): SaveOutcome {
        val json = req.manifest
            ?: return invalid("manifest: required when creating a mini app (manifestPatch only changes an existing one)")
        req.files.firstOrNull { it.content == null || it.edits.isNotEmpty() || it.delete }
            ?.let { return invalid("files.${it.path}: only content is allowed when creating a mini app") }
        val m = decode(json).getOrElse { return invalid(it) }
        val files = PackagePatch.files(emptyMap(), req.files).getOrElse { return invalid(it) }
        return createChecked(m, files, req.origin, req.conversationId, req.note)
    }

    /**Common to new and imported: Checklist → Test Run → Build.*/
    private suspend fun createChecked(
        m: MiniAppManifest,
        files: Map<String, ByteArray>,
        origin: AppOrigin,
        conversationId: String?,
        note: String,
    ): SaveOutcome {
        ManifestCheck.issues(m, files.keys).ifNotEmpty { return SaveOutcome.Invalid(it) }
        probe.probe(m, files).ifNotEmpty { return SaveOutcome.ProbeFailed(it) }
        val entry = store.create(m, files, origin, conversationId, note)
        return SaveOutcome.Saved(entry, created = true, steps = emptyList())
    }

    private suspend fun edit(id: String, req: SaveRequest): SaveOutcome {
        val entryAtStart = store.entry(id) ?: return invalid("id: no mini app \"$id\"")
        val current = entryAtStart.version
        if (req.baseVersion != current) return SaveOutcome.Conflict(current)
        val old = store.manifest(id, current).copy(name = entryAtStart.name)
        val (json, renames) = when {
            req.manifest != null -> req.manifest to emptyList()
            req.manifestPatch != null -> {
                val base = MiniAppJson.encodeToJsonElement(MiniAppManifest.serializer(), old).jsonObject
                PackagePatch.manifest(base, req.manifestPatch).getOrElse { return invalid(it) }
            }
            //None: only the interface is changed, the list remains the same
            else -> null to emptyList()
        }
        val m = if (json == null) old else decode(json).getOrElse { return invalid(it) }
        val base = store.files(id, current).keys.associateWith { path ->
            store.read(id, path, current) ?: error("file $path of $id v$current vanished")
        }
        val files = PackagePatch.files(base, req.files).getOrElse { return invalid(it) }
        ManifestCheck.issues(m, files.keys).ifNotEmpty { return SaveOutcome.Invalid(it) }
        val plan = try {
            SchemaDiff.plan(old, m, renames, store.db(id))
        } catch (e: IllegalArgumentException) {
            return invalid(e)
        }
        if (plan.destructive.isNotEmpty() && !req.confirmDestructive) return SaveOutcome.NeedsConfirm(plan.destructive)
        probe.probe(m, files).ifNotEmpty { return SaveOutcome.ProbeFailed(it) }
        //During the few seconds of the trial run, the user may have rolled back in the version list: migration is calculated based on the old version, and it cannot be used if the version changes.
        val now = store.entry(id)?.version ?: return invalid("id: no mini app \"$id\"")
        if (now != current) return SaveOutcome.Conflict(now)
        val entry = store.commit(id, m, files, plan, req.note, zone)
        versionChanged(id)
        return SaveOutcome.Saved(entry, created = false, steps = plan.steps.map(::describe))
    }

    /**Request shape issues related to new creation and modification; null means no problem.*/
    private fun requestIssue(req: SaveRequest): String? {
        if (req.manifest != null && req.manifestPatch != null) return "give either manifest or manifestPatch, not both"
        if (req.files.any { it.path == APP_JSON }) return "files: app.json must be changed through manifest or manifestPatch"
        //The path must be checked before the test run: the test run will write the file to the temporary directory.
        return req.files.firstNotNullOfOrNull { c -> MiniAppStore.pathIssue(c.path)?.let { "files: bad path \"${c.path}\": $it" } }
    }

    /**The JSON of the manifest is converted into [MiniAppManifest]; only the first line of the failure message is left (the prompts such as "Change Json configuration" attached at the end of kotlinx are useless for the model).*/
    private fun decode(json: JsonObject): Result<MiniAppManifest> = try {
        Result.success(MiniAppJson.decodeFromJsonElement(MiniAppManifest.serializer(), json))
    } catch (e: SerializationException) {
        Result.failure(IllegalArgumentException("manifest: " + (e.message?.lineSequence()?.first() ?: "cannot be read")))
    }

    private fun invalid(message: String) = SaveOutcome.Invalid(listOf(message))

    private fun invalid(e: Throwable) = invalid(e.message ?: e.toString())

    private inline fun List<String>.ifNotEmpty(block: (List<String>) -> Nothing) {
        if (isNotEmpty()) block(this)
    }

    private companion object {
        const val APP_JSON = "app.json"

        /**English instructions for one-step migration.*/
        fun describe(step: SchemaStep): String = when (step) {
            is SchemaStep.AddTable -> "add table ${step.name}"
            is SchemaStep.AddColumn -> "add column ${step.table}.${step.column}"
            is SchemaStep.DropTable -> "drop table ${step.name}"
            is SchemaStep.Rebuild -> {
                val details = step.renames.map { (from, to) -> "rename $from→$to" } + step.dropped.map { "drop $it" }
                "rebuild table ${step.table}" + if (details.isEmpty()) "" else details.joinToString("; ", " (", ")")
            }
        }
    }
}
