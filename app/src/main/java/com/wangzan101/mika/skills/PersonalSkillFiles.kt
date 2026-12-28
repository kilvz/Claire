package com.wangzan101.mika.skills

import com.wangzan101.mika.core.learn.knowledge.ScriptManifest
import com.wangzan101.mika.core.learn.skills.ImportedSkillNote
import com.wangzan101.mika.core.learn.skills.PersonalSkill
import com.wangzan101.mika.core.learn.skills.PersonalSkills
import com.wangzan101.mika.core.learn.skills.SkillDeps
import com.wangzan101.mika.core.learn.skills.SkillOrigin
import com.wangzan101.mika.core.learn.skills.SkillTree
import com.wangzan101.mika.core.learn.skills.SkillStatus
import com.wangzan101.mika.core.learn.skills.SkillRevision
import com.wangzan101.mika.core.learn.teach.TeachSkill
import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Personal skills `skills/personal/<name>/`, draft to be received `skills/pending/<id>/`, each contains `SKILL.md` + `meta.json`, plain text
 *(Personal information has been removed during precipitation to facilitate viewing and debugging). SKILL.md will still be listed if it cannot be read or is missing. It will report "broken" in the skill directory and will not disappear silently.。
 *The entire directory of imported standard skills from other companies exists in the same place (in addition to SKILL.md, there are also scripts/, references/ and other attachments), and the source is written in `origin` of meta.json;
 *The files of these skills in use and trial are synchronized into the sandbox `/opt/mika/skills/imported/<name>/` through [importedFiles]。
 */
class PersonalSkillFiles(dir: File) : PersonalSkills {
    private val root = File(dir, "skills")
    private val personalDir = File(root, "personal")
    private val pendingDir = File(root, "pending")
    private val archiveDir = File(root, "archive")
    private val journal = File(root, "changes.jsonl")

    private val restoreDir = File(root, "restore-staging")

    init {
        restoreDir.listFiles().orEmpty()
            .filter { it.isDirectory && PersonalSkills.NAME.matches(it.name) }
            .forEach { finishRestore(it) }
        // Older versions left skills drafted by Claire itself waiting for the user to accept them on the skills page; that page is gone now: accept them into trial per the new rule. If left, they aren't injected,
        // aren't visible on the skills page, and still hold the name (saving or re-drafting with the same name steps aside). Demo-teaching drafts have their own review UI; leave them alone.
        // Update drafts drafted against an old version whose original skill has since changed can't be accepted: dismiss them as "don't want" so they stop holding the name.
        drafts().forEach { (id, draft) -> if (!TeachSkill.isDemonstrated(draft)) approve(id) ?: reject(id) }
    }

    @Synchronized override fun list(): List<PersonalSkill> = readAll(personalDir)

    @Synchronized override fun get(name: String): PersonalSkill? =
        if (PersonalSkills.NAME.matches(name)) read(File(personalDir, name), name) else null

    @Synchronized override fun put(s: PersonalSkill) {
        require(PersonalSkills.NAME.matches(s.name)) { "invalid skill name: ${s.name}" }
        archive(s.name, "put")
        write(File(personalDir, s.name), s)
        changed()
    }

    @Synchronized override fun update(name: String, transform: (PersonalSkill) -> PersonalSkill?): PersonalSkill? {
        val current = get(name) ?: return null
        val next = transform(current) ?: return null
        require(next.name == name) { "update must keep the name" }
        //Every time a mission is completed, a result will be recorded (trial to regular, deactivated); only the result/status changes does not count as changing the skill content.
        //Do not copy the entire skill directory or write a change log - otherwise the entire imported skill (maximum 10MB/1000 files) will be archived every time it is used.
        //changes.jsonl also grows infinitely.
        val sameContent = next.copy(outcomes = current.outcomes, status = current.status) == current
        if (!sameContent) archive(name, "update")
        write(File(personalDir, name), next)
        changed()
        return next
    }

    @Synchronized override fun remove(name: String) {
        if (PersonalSkills.NAME.matches(name)) {
            archive(name, "remove")
            File(personalDir, name).deleteRecursively()
            changed()
        }
    }

    @Synchronized override fun pending(): List<PersonalSkill> = drafts().values.toList()

    @Synchronized override fun drafts(): Map<String, PersonalSkill> =
        pendingDir.listFiles { f -> f.isDirectory && ID.matches(f.name) }.orEmpty().sortedBy { it.name }
            .mapNotNull { d -> read(d, null)?.let { d.name to it.copy(status = SkillStatus.pending) } }.toMap()

    @Synchronized override fun putPending(id: String, s: PersonalSkill) {
        require(ID.matches(id)) { "invalid draft id: $id" }
        require(PersonalSkills.NAME.matches(s.name)) { "invalid skill name: ${s.name}" }
        write(File(pendingDir, id), s.copy(status = SkillStatus.pending))
    }

    @Synchronized override fun approve(id: String, editedMarkdown: String?): PersonalSkill? {
        if (!ID.matches(id)) return null
        val draftDir = File(pendingDir, id)
        val draft = read(draftDir, null) ?: return null
        // Accepting an update draft overwrites the existing skill it points at
        val name = draft.replacesDraftOf?.takeIf { PersonalSkills.NAME.matches(it) } ?: draft.name
        if (draft.replacesDraftOf != null && draft.baseHash != null &&
            get(name)?.markdown?.let { PersonalSkills.fingerprint(it) } != draft.baseHash) return null
        //The header name follows the stored name: the updated draft or the full text modified by the user may not match; other companies’ standard formats are saved as they are without changing the header.
        val text = editedMarkdown ?: draft.markdown
        val markdown = if (draft.standardImport) text else PersonalSkills.withName(text, name)
        val skill = draft.copy(name = name, markdown = markdown, status = SkillStatus.trial, replacesDraftOf = null, baseHash = null,
            origin = draft.origin?.let { o -> if (editedMarkdown != null && editedMarkdown != draft.markdown) o.copy(edited = true) else o })
        val attachments = filesOf(draftDir)
        archive(name, "approve")
        val target = File(personalDir, name)
        if (attachments.isNotEmpty() || draft.standardImport) target.deleteRecursively()
        write(target, skill)
        writeFiles(target, attachments)
        draftDir.deleteRecursively()
        changed()
        return skill
    }

    @Synchronized override fun reject(id: String) {
        if (ID.matches(id)) {
            val d = File(pendingDir, id)
            if (d.exists()) {
                val revision = UUID.randomUUID().toString()
                d.copyRecursively(File(archiveDir, revision), overwrite = true)
                log(revision, "reject", id, false)
                d.deleteRecursively()
            }
        }
    }

    /**
     *Undo a deletion or overwrite: only accept old versions in the local change log, do not read from external paths。
     *Only the rows that can be restored by [restore] are listed (the archive directory is still there); the current copy saved during restore is also recorded as a row, so restore again and return to the copy before restoration.。
     */
    @Synchronized override fun revisions(name: String): List<SkillRevision> {
        if (!PersonalSkills.NAME.matches(name)) return emptyList()
        return journal.takeIf { it.exists() }?.useLines { lines -> lines.mapNotNull { line ->
            val row = runCatching { Json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return@mapNotNull null
            if ((row["name"] as? JsonPrimitive)?.contentOrNull != name || row["hadPrevious"] != JsonPrimitive(true)) return@mapNotNull null
            SkillRevision((row["revision"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null,
                (row["operation"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                (row["at"] as? JsonPrimitive)?.longOrNull ?: 0L)
        }.filter { ID.matches(it.id) && File(archiveDir, it.id).isDirectory }.toList() }?.asReversed() ?: emptyList()
    }

    @Synchronized override fun restore(revision: String): Boolean = try {
        restoreRevision(revision)
    } catch (_: IOException) {
        false
    }

    private fun restoreRevision(revision: String): Boolean {
        if (!ID.matches(revision)) return false
        val row = journal.takeIf { it.exists() }?.useLines { lines -> lines.mapNotNull {
            runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull()
        }.firstOrNull { (it["revision"] as? JsonPrimitive)?.contentOrNull == revision } } ?: return false
        if (row["hadPrevious"] != JsonPrimitive(true)) return false
        val name = (row["name"] as? JsonPrimitive)?.contentOrNull?.takeIf(PersonalSkills.NAME::matches) ?: return false
        val before = File(archiveDir, revision)
        if (!before.isDirectory || read(before, name) == null) return false
        val target = File(personalDir, name)
        val stage = File(restoreDir, name)
        if (!finishRestore(stage)) return false
        try {
            val next = File(stage, "next")
            if (!before.copyRecursively(next)) return false
            val existed = target.exists()
            val undo = UUID.randomUUID().toString()
            if (existed && !target.copyRecursively(File(archiveDir, undo))) return false
            log(undo, "restore", name, existed, protect = revision)

            personalDir.mkdirs()
            if (existed && !target.renameTo(File(stage, "previous"))) return false
            if (!next.renameTo(target)) return false
            changed()
            return true
        } finally {
            finishRestore(stage)
        }
    }

    /** If the replacement did not finish (including the process exiting midway), put the moved-aside version back. */
    private fun finishRestore(stage: File): Boolean {
        val previous = File(stage, "previous")
        val target = File(personalDir, stage.name)
        if (previous.exists() && !target.exists() && !previous.renameTo(target)) return false
        return stage.deleteRecursively()
    }

    /**
     * "Clear all": delete the entire skill directory (skills, drafts, archive, change log, and any staging left behind by an interrupted "restore previous version").
     * Imported skill files placed in the cache ([importedFiles]) are invalidated as well; the copy in the sandbox at `/opt/mika/skills/imported/` disappears on the next sync.
     */
    @Synchronized fun clearAll() {
        root.deleteRecursively()
        changed()
    }

    @Synchronized override fun files(name: String): List<String> =
        if (PersonalSkills.NAME.matches(name)) filesOf(File(personalDir, name)).keys.sorted() else emptyList()

    @Synchronized override fun readFile(name: String, rel: String): ByteArray? {
        if (!PersonalSkills.NAME.matches(name) || !SkillTree.safe(rel) || rel == SKILL_FILE || rel == META) return null
        return File(File(personalDir, name), rel).takeIf { it.isFile }?.readBytes()
    }

    @Synchronized override fun draftFiles(id: String): Map<String, ByteArray> =
        if (ID.matches(id)) filesOf(File(pendingDir, id)) else emptyMap()

    @Synchronized override fun putImported(s: PersonalSkill, files: Map<String, ByteArray>, pendingId: String?) {
        require(PersonalSkills.NAME.matches(s.name)) { "invalid skill name: ${s.name}" }
        val d = if (pendingId == null) {
            archive(s.name, "import")
            File(personalDir, s.name)
        } else {
            require(ID.matches(pendingId)) { "invalid draft id: $pendingId" }
            File(pendingDir, pendingId)
        }
        //Replace the entire copy: extra attachments from the previous version will not be retained.
        d.deleteRecursively()
        write(d, if (pendingId == null) s else s.copy(status = SkillStatus.pending))
        writeFiles(d, files)
        changed()
    }

    @Volatile private var generation = 0L
    @Volatile private var cached: Pair<Long, Map<String, ByteArray>>? = null

    private fun changed() { generation++ }

    /**
     * Files for imported standard skills in use and trial to be put into the sandbox: `imported/<name>/<relative path>`, plus a copy generated based on scripts and dependencies
     *`imported/<name>/scripts/manifest.json` (list recognized by run_bundled_script). Cache by change algebra。
     */
    fun importedFiles(): Map<String, ByteArray> {
        val g = generation
        cached?.takeIf { it.first == g }?.let { return it.second }
        val out = synchronized(this) {
            val map = LinkedHashMap<String, ByteArray>()
            for (s in list()) {
                if (!s.standardImport || s.status == SkillStatus.suspended || s.status == SkillStatus.pending) continue
                val files = filesOf(File(personalDir, s.name))
                val base = "${ImportedSkillNote.DIR}/${s.name}"
                map["$base/$SKILL_FILE"] = s.markdown.toByteArray(Charsets.UTF_8)
                for ((rel, bytes) in files) map["$base/$rel"] = bytes
                val entries = SkillDeps.manifest(s.markdown, files)
                if (entries.isNotEmpty()) map["$base/scripts/manifest.json"] = ScriptManifest.encode(entries).toByteArray(Charsets.UTF_8)
            }
            map
        }
        cached = g to out
        return out
    }

    /**Ordinary files other than SKILL.md and meta.json in the directory (relative path → content).*/
    private fun filesOf(d: File): Map<String, ByteArray> {
        if (!d.isDirectory) return emptyMap()
        val base = d.toPath()
        return d.walkTopDown().filter { it.isFile && !java.nio.file.Files.isSymbolicLink(it.toPath()) }
            .map { base.relativize(it.toPath()).joinToString("/") to it }
            .filter { (rel, _) -> rel != SKILL_FILE && rel != META }
            .associate { (rel, f) -> rel to f.readBytes() }
    }

    private fun writeFiles(d: File, files: Map<String, ByteArray>) {
        for ((rel, bytes) in files) {
            if (!SkillTree.safe(rel) || rel == SKILL_FILE || rel == META) continue
            val f = File(d, rel)
            f.parentFile?.mkdirs()
            f.writeBytes(bytes)
        }
    }

    private fun archive(name: String, operation: String) {
        val previous = File(personalDir, name)
        val revision = UUID.randomUUID().toString()
        val existed = previous.isDirectory
        if (existed) previous.copyRecursively(File(archiveDir, revision), overwrite = true)
        log(revision, operation, name, existed)
    }

    private fun log(revision: String, operation: String, name: String, existed: Boolean, protect: String? = null) {
        journal.parentFile.mkdirs()
        journal.appendText(buildJsonObject {
            put("revision", revision); put("at", System.currentTimeMillis()); put("operation", operation)
            put("name", name); put("hadPrevious", existed)
        }.toString() + "\n")
        prune(protect)
    }

    /**
     *The maximum retention limit for archives. The entire imported standard skill can be up to 10MB/1000 files. If you do not cut it, a copy will be kept for each change and will never be deleted.:
     *- Keep the most recent [KEEP_PER_SKILL] old versions of each skill that can be restored;
     *- There is no recovery entry for rejected drafts, only the most recent [KEEP_REJECTED] copies are retained;
     *- The total number of archive directories does not exceed [MAX_ARCHIVES]. If it exceeds, the oldest one will be deleted first, but the latest old version of each skill must be kept ("restore the previous version" depends on this);
     *- The archive directory that is not mentioned in the change log (copied halfway, or that line is not written) does not have a recovery entry, so clear it together.;
     *- The change log only retains the lines that still point to the archive - the lines that point to the deleted archive [revisions] are not listed and [restore] cannot be read.。
     *
     *Do your best throughout the process: nothing will be moved if the log cannot be read; change the log atoms first and then delete the archive directory. Failure in any step will not affect the write just now.,
     *The extra directories will be cleared next time. [protect] is the archive being read (during recovery), and this copy will remain unchanged.。
     */
    private fun prune(protect: String? = null) {
        runCatching {
            var total = 0
            val rows = journal.takeIf { it.exists() }?.useLines { lines -> lines.mapIndexedNotNull { i, line ->
                total = i + 1
                val row = runCatching { Json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return@mapIndexedNotNull null
                val revision = (row["revision"] as? JsonPrimitive)?.contentOrNull?.takeIf { ID.matches(it) } ?: return@mapIndexedNotNull null
                if (!File(archiveDir, revision).isDirectory) return@mapIndexedNotNull null
                ArchiveRow(i, line, revision, (row["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                    row["hadPrevious"] == JsonPrimitive(true))
            }.toList() } ?: return
            //Not a single line is recognized (the log is broken, or all points to deleted archives): it is unclear which archives are still being referenced, and nothing is moved.
            if (rows.isEmpty()) return
            val restorable = rows.filter { it.restorable }
            val keep = LinkedHashSet<String>()
            restorable.groupBy { it.name }.forEach { (_, list) -> keep += list.last().revision }
            protect?.let { keep += it }
            val candidates = (restorable.groupBy { it.name }.flatMap { (_, list) -> list.takeLast(KEEP_PER_SKILL) } +
                rows.filterNot { it.restorable }.takeLast(KEEP_REJECTED)).sortedByDescending { it.at }
            for (r in candidates) if (r.revision in keep || keep.size < MAX_ARCHIVES) keep += r.revision
            val doomed = archiveDir.listFiles().orEmpty().filter { it.isDirectory && it.name !in keep }
            val live = rows.filter { it.revision in keep }
            if (doomed.isEmpty() && live.size == total) return
            if (!AtomicFiles.write(journal, live.joinToString("\n", postfix = if (live.isEmpty()) "" else "\n") { it.raw }, durable = false)) return
            doomed.forEach { runCatching { it.deleteRecursively() } }
        }
    }

    /**There is also a line in the changelog that points to the archive directory. [at] is its order in the log (the original order is maintained when rewriting the log).*/
    private class ArchiveRow(val at: Int, val raw: String, val revision: String, val name: String, val restorable: Boolean)

    private fun readAll(root: File): List<PersonalSkill> =
        root.listFiles { f -> f.isDirectory }.orEmpty().sortedBy { it.name }.mapNotNull { read(it, null) }

    /** When [expectedName] is null the name comes from meta.json (draft directory names are IDs); if it is missing, the directory name is used. */
    private fun read(d: File, expectedName: String?): PersonalSkill? {
        if (!d.isDirectory) return null
        val meta = try {
            File(d, META).takeIf { it.exists() }?.readText()?.let { Json.parseToJsonElement(it) as? JsonObject }
        } catch (e: SerializationException) {
            null
        }
        fun str(k: String) = (meta?.get(k) as? JsonPrimitive)?.contentOrNull
        val md = File(d, SKILL_FILE).takeIf { it.exists() }?.readText() ?: ""
        return PersonalSkill(
            name = expectedName ?: str("name") ?: d.name,
            markdown = md,
            status = str("status")?.let { s -> SkillStatus.entries.find { it.name == s } } ?: SkillStatus.active,
            learnedFrom = str("learnedFrom"),
            replacesDraftOf = str("replacesDraftOf"),
            createdAt = (meta?.get("createdAt") as? JsonPrimitive)?.longOrNull ?: 0L,
            outcomes = (meta?.get("outcomes") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull } ?: emptyList(),
            baseHash = str("baseHash"),
            source = str("source"),
            origin = meta?.get("origin")?.toString()?.let(SkillOrigin::decode),
        )
    }

    private fun write(d: File, s: PersonalSkill) {
        d.mkdirs()
        val meta = buildJsonObject {
            put("name", s.name)
            put("status", s.status.name)
            s.learnedFrom?.let { put("learnedFrom", it) }
            s.replacesDraftOf?.let { put("replacesDraftOf", it) }
            put("createdAt", s.createdAt)
            put("outcomes", JsonArray(s.outcomes.map(::JsonPrimitive)))
            s.baseHash?.let { put("baseHash", it) }
            s.source?.let { put("source", it) }
            s.origin?.let { put("origin", Json.parseToJsonElement(it.encode())) }
        }
        atomicWrite(File(d, SKILL_FILE), s.markdown)
        atomicWrite(File(d, META), meta.toString())
    }

    private fun atomicWrite(f: File, text: String) {
        AtomicFiles.write(f, text, durable = false)
    }

    private companion object {
        const val SKILL_FILE = "SKILL.md"
        const val META = "meta.json"
        val ID = Regex("[A-Za-z0-9_-]+")
        /**Each skill retains several old versions that can be restored (the interface only provides "restore the previous version", and several extra versions are left for continuous restoration and undo restoration).*/
        const val KEEP_PER_SKILL = 5
        /**Rejected drafts are kept in the archive in their entirety. There is no recovery entry, only a bottom copy: a maximum of a few copies.*/
        const val KEEP_REJECTED = 3
        /**The upper limit of the total number of archive directories: when there are many skills and each copy has been modified many times (the latest old version of each skill must be kept).*/
        const val MAX_ARCHIVES = 50
    }
}
