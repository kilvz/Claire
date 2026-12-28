package com.wangzan101.mika.skills

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import com.wangzan101.mika.core.learn.skills.ImportCandidate
import com.wangzan101.mika.core.learn.skills.PersonalSkill
import com.wangzan101.mika.core.learn.skills.PersonalSkills
import com.wangzan101.mika.core.learn.skills.SkillDeps
import com.wangzan101.mika.core.learn.skills.SkillDiscovery
import com.wangzan101.mika.core.learn.skills.SkillFetch
import com.wangzan101.mika.core.learn.skills.SkillImport
import com.wangzan101.mika.core.learn.skills.SkillImporter
import com.wangzan101.mika.core.learn.skills.SkillOrigin
import com.wangzan101.mika.core.learn.skills.SkillStatus
import com.wangzan101.mika.core.learn.skills.SkillTree
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 *The process behind the "Import Skills" page: various sources → file tree ([SkillFetch]) → find skills ([SkillDiscovery]) → join the trial as is ([SkillImporter])。
 *Skill files shared from the skill market and system follow this same path. Check upstream updates and export imported skills into standard directory zips are also here.。
 */
class SkillImportFlow(
    private val store: PersonalSkills,
    private val builtinNames: Set<String>,
    private val toolNames: Set<String>,
    private val scriptTool: String?,
    private val runnableScripts: Set<String>,
    private val fetch: SkillFetch = SkillSources.fetch,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Loaded(val origin: SkillOrigin, val candidates: List<ImportCandidate>)

    /**An upstream comparison of imported skills: [changed] is the changed lines in SKILL.md, and [files] is the attachments that have been added, deleted, and changed.*/
    data class Update(val candidate: ImportCandidate, val origin: SkillOrigin, val changed: List<String>, val files: List<String>)

    /**The content in the input box: If it is a link (or owner/repo), download it, otherwise it will be treated as a full text of the skill.*/
    fun load(input: String, kind: String? = null): Loaded {
        val s = input.trim()
        val link = s.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList().singleOrNull()
            ?.takeIf { SkillFetch.github(it) != null || it.startsWith("https://") || it.startsWith("http://") }
        val fetched = if (link != null) fetch.fetch(link, clock(), kind) else fetch.fromText(s, clock())
        return Loaded(fetched.origin, SkillDiscovery.discover(fetched.tree, fetched.focus))
    }

    fun loadBytes(name: String, bytes: ByteArray, kind: String): Loaded {
        val fetched = fetch.fromBytes(name, bytes, clock(), kind)
        return Loaded(fetched.origin, SkillDiscovery.discover(fetched.tree, fetched.focus))
    }

    fun loadFolder(name: String, files: Map<String, ByteArray>): Loaded {
        val fetched = fetch.fromFolder(name, files, clock())
        return Loaded(fetched.origin, SkillDiscovery.discover(fetched.tree, fetched.focus))
    }

    /**Join and try it out directly; return the saved name (the one with the same name has been renamed, the one with the same source and the same path will be counted as updated).*/
    fun add(candidates: List<ImportCandidate>, origin: SkillOrigin): List<String> {
        val reserved = mutableSetOf<String>()
        return candidates.filter { it.blocked == null }.map { c ->
            val place = SkillImporter.place(c, origin, store, builtinNames, reserved)
            reserved += place.name
            val mika = SkillImporter.isMikaFormat(c, toolNames, scriptTool, runnableScripts)
            val (skill, files) = SkillImporter.build(c, origin, place.name, SkillStatus.trial, clock(), mika)
            store.putImported(skill, files)
            place.name
        }
    }

    /**Things to install when running for the first time (names to show to others).*/
    fun installs(c: ImportCandidate): List<String> =
        SkillDeps.manifest(c.markdown, c.files).flatMap { it.needs }.map(SkillDeps::display).distinct()

    /**Only those imported from links can be checked; the upstream skills have not changed (the fingerprints are the same) and are null.*/
    fun checkUpdate(skill: PersonalSkill): Update? {
        val origin = skill.origin ?: throw IllegalArgumentException("not imported")
        val url = origin.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: throw IllegalArgumentException("no link")
        val source = if (origin.kind == SkillOrigin.KIND_GITHUB || SkillFetch.github(url) != null) {
            //Follow the default branch (or the label specified when importing) and do not pin it to the commit when importing.
            SkillFetch.github(url)!!.let { g -> "${g.owner}/${g.repo}" + (origin.ref?.let { "@$it" } ?: "") }
        } else url
        val fetched = fetch.fetch(source, clock(), origin.kind)
        val found = SkillDiscovery.discover(fetched.tree, fetched.focus)
        val path = origin.path
        val c = if (path == null) {
            found.singleOrNull()
        } else {
            found.firstOrNull { it.path == path } ?: path.takeIf(String::isNotEmpty)?.let {
                //The skills at the warehouse root may cover the skills imported directly from the subdirectory. Go back to the original path and check again.
                SkillDiscovery.discover(fetched.tree, it).firstOrNull { candidate -> candidate.path == path }
            }
        } ?: throw IOException("skill not found upstream")
        val mine = store.files(skill.name).associateWith { store.readFile(skill.name, it) ?: ByteArray(0) }
        val current = SkillTree.hash(mine + (ImportCandidate.SKILL_FILE to skill.markdown.toByteArray(Charsets.UTF_8)))
        if (c.treeHash == origin.treeHash && c.treeHash == current) return null
        val files = (c.files.keys + mine.keys).filter { k -> !(c.files[k]?.contentEquals(mine[k]) ?: false) }.sorted()
        return Update(c, fetched.origin.copy(kind = origin.kind), changedLines(skill.markdown, c.markdown), files)
    }

    /**Replace the entire copy with the upstream one (the old version is archived and can be rolled back by "Restore Previous Version"); the status and result records remain unchanged.*/
    fun applyUpdate(skill: PersonalSkill, u: Update) {
        val (next, files) = SkillImporter.build(u.candidate, u.origin, skill.name, skill.status, clock(), mikaFormat = skill.origin?.standard == false)
        store.putImported(next.copy(createdAt = skill.createdAt, outcomes = skill.outcomes), files)
    }

    /**
     *Shared zip: a directory named after the skill name, which contains SKILL.md and attachments. Claude, Codex and the like can be installed directly.。
     *Claire's own skills move the header fields unique to Claire into `metadata`。
     */
    fun exportZip(skill: PersonalSkill): ByteArray {
        val md = if (skill.standardImport) skill.markdown else SkillImport.standardMarkdown(SkillImport.shareable(skill.markdown))
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            fun put(rel: String, bytes: ByteArray) { z.putNextEntry(ZipEntry("${skill.name}/$rel")); z.write(bytes); z.closeEntry() }
            put(ImportCandidate.SKILL_FILE, md.toByteArray(Charsets.UTF_8))
            for (rel in store.files(skill.name)) store.readFile(skill.name, rel)?.let { put(rel, it) }
        }
        return out.toByteArray()
    }

    companion object {
        fun changedLines(old: String, new: String): List<String> {
            val before = old.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            val after = new.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            return after.filter { it !in before }.map { "+ $it" } + before.filter { it !in after }.map { "- $it" }
        }

        /**A single file selected by the system file picker.*/
        fun readUri(context: Context, uri: Uri): Pair<String, ByteArray> {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "SKILL.md"
            val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                val buf = ByteArrayOutputStream()
                val chunk = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(chunk)
                    if (n < 0) break
                    buf.write(chunk, 0, n)
                    if (buf.size() > SkillFetch.MAX_DOWNLOAD) throw IOException("too large")
                }
                buf.toByteArray()
            } ?: throw IOException("cannot read")
            return name to bytes
        }

        /**Folder selected by system file selector: relative path → content (skipping node_modules, .git).*/
        fun readTree(context: Context, tree: Uri): Pair<String, Map<String, ByteArray>> {
            val resolver = context.contentResolver
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            val out = LinkedHashMap<String, ByteArray>()
            var total = 0L
            var rootName = "skill"
            fun walk(docId: String, prefix: String) {
                val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
                resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE), null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0); val name = c.getString(1); val mime = c.getString(2)
                        if (name in setOf("node_modules", ".git", "__pycache__", ".venv")) continue
                        val rel = prefix + name
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) walk(id, "$rel/")
                        else {
                            val bytes = resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, id))?.use { it.readBytes() } ?: continue
                            total += bytes.size
                            if (total > SkillFetch.MAX_UNPACKED || out.size > SkillFetch.MAX_ENTRIES) throw IOException("too large")
                            out[rel] = bytes
                        }
                    }
                }
            }
            resolver.query(DocumentsContract.buildDocumentUriUsingTree(tree, rootId), arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) rootName = c.getString(0) }
            walk(rootId, "")
            //What is selected is the skill directory itself: a layer of directory names, and the name is taken from the folder
            return rootName to (if (out.keys.any { it.equals(ImportCandidate.SKILL_FILE, true) }) out.mapKeys { "$rootName/${it.key}" } else out)
        }

        /**Shared files like skills: SKILL.md, `.skill`, or zip with SKILL.md in it.*/
        fun looksLikeSkill(name: String, bytes: ByteArray): Boolean {
            val lower = name.lowercase()
            if (lower == "skill.md" || lower.endsWith(".skill")) return true
            if (!lower.endsWith(".zip")) return false
            return runCatching { SkillFetch.unpack(bytes)?.keys?.any { it.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, true) } }.getOrNull() == true
        }
    }
}
