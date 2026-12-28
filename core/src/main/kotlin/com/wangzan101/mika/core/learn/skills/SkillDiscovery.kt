package com.wangzan101.mika.core.learn.skills

import com.wangzan101.mika.core.learn.memory.SensitiveFilter
import com.wangzan101.mika.core.model.takeWhole
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.security.MessageDigest

/**A file tree: relative path (`/` separated, not starting with `/`) → content.*/
object SkillTree {
    /**The upper limit of each skill is the same as `npx skills`.*/
    const val MAX_BYTES = 10L shl 20
    const val MAX_FILES = 1000

    /**Fingerprint of the entire directory: sorted by path, and the path, length, and content are entered into SHA-256 in sequence.*/
    fun hash(files: Map<String, ByteArray>): String {
        val md = MessageDigest.getInstance("SHA-256")
        for ((rel, bytes) in files.toSortedMap()) {
            md.update(rel.toByteArray(Charsets.UTF_8)); md.update(0)
            md.update(bytes.size.toString().toByteArray()); md.update(0)
            md.update(bytes)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /**Path safety: relative, no `..`, no empty segments, not a hidden repository directory.*/
    fun safe(rel: String): Boolean =
        rel.isNotEmpty() && !rel.startsWith("/") && '\\' !in rel && '\u0000' !in rel &&
            rel.split('/').none { it.isEmpty() || it == "." || it == ".." } && !rel.startsWith(".git/")
}

/**A skill found during import, used for previewing and adding. [files] are files other than SKILL.md in the skill directory (relative to the skill directory).*/
data class ImportCandidate(
    /**The normalized name (also the storage directory name).*/
    val name: String,
    /**The name as written in the original text (before normalization).*/
    val originalName: String?,
    /**The location of the skill in the source tree: directory, or the file path of a single-file skill; the root directory is an empty string.*/
    val path: String,
    /**The original main file content is saved as SKILL.md.*/
    val markdown: String,
    val files: Map<String, ByteArray>,
    val meta: SkillMeta,
    /**Correction code: Complement according to the rules when importing, and what has been changed (complements that do not change the original text are also recorded).*/
    val fixes: List<String>,
    /**Prompt code: Do not block, only show it to users (sensitive content, long text, MCP required...).*/
    val warnings: List<String>,
    /**Standard writing method (SKILL.md is in the directory); false is adapted from commands, rules, and README.*/
    val standard: Boolean,
    /**If it is too large or has no text, it cannot be added.*/
    val blocked: String? = null,
    /**The display name written in Codex `agents/openai.yaml`, whether it can only be called manually, and MCP dependency.*/
    val codexDisplay: String? = null,
    val codexManualOnly: Boolean = false,
    val codexMcp: List<String> = emptyList(),
) {
    val display: String get() = meta.display ?: codexDisplay ?: originalName?.takeIf { it != name } ?: name
    val manualOnly: Boolean get() = meta.manualOnly || codexManualOnly
    val mcp: List<String> get() = (meta.mcp + codexMcp).distinct()
    val totalBytes: Long get() = markdown.toByteArray().size.toLong() + files.values.sumOf { it.size.toLong() }
    /**Fingerprint of the entire skill (SKILL.md + attachment).*/
    val treeHash: String get() = SkillTree.hash(files + (SKILL_FILE to markdown.toByteArray(Charsets.UTF_8)))

    companion object { const val SKILL_FILE = "SKILL.md" }
}

/**
 *Find skills from a file tree, the rules are as follows `npx skills` (consistent with the ecology):
 *1. Skill directory declared by `.claude-plugin/marketplace.json` / `plugin.json`;
 *2. SKILL.md in the root directory;
 *3. The agreed directory (`skills/`, `.claude/skills/`, `.agents/skills/`...) should be at most 3 levels down, with the shallower ones covering the deeper ones.;
 *4. Recursively search for SKILL.md in the whole tree (not case sensitive, skip node_modules, .git, and test samples);
 *5. Not yet: Non-standard writing methods are adapted one by one (Claude command and sub-agent, Cursor `.mdc` rules, tiled md with header, warehouse with only README)。
 *Press [build] to fill in the name and description of each skill, and record the correction code in [ImportCandidate.fixes]。
 */
object SkillDiscovery {
    private val CONVENTIONAL = listOf(
        "skills", "skills/.curated", "skills/.experimental", "skills/.system", ".claude/skills", ".agents/skills", ".codex/skills",
        ".github/skills", ".cursor/skills", ".opencode/skills", ".gemini/skills", ".windsurf/skills", ".roo/skills", ".cline/skills",
        ".goose/skills", ".kiro/skills", ".trae/skills", ".qwen/skills", ".continue/skills", ".augment/skills", ".amp/skills",
        "agent-skills", "claude-skills", "plugins", "src/skills", "public/skills", "examples/skills", "document-skills",
    )
    private val SKIP_DIRS = setOf("node_modules", ".git", "__pycache__", ".venv", "venv", "dist", "build", "target", "test-fixtures", "fixtures", "__tests__")
    private val NOT_SKILL_MD = setOf("readme.md", "license.md", "changelog.md", "contributing.md", "code_of_conduct.md", "security.md", "claude.md", "agents.md", "gemini.md")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
   *[focus] is the subpath specified by the source (GitHub `/tree/<ref>/<path>`, `/blob/.../SKILL.md`), only look for it below it;
     *When pointing to a document, it refers to that copy。
     */
    fun discover(tree: Map<String, ByteArray>, focus: String = ""): List<ImportCandidate> {
        val all = tree.filterKeys(SkillTree::safe)
        val f = focus.trim('/')
        if (f.isNotEmpty() && f in all) {
            val dir = f.substringBeforeLast('/', "")
            return if (f.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, true)) listOf(build(all, dir, f, standard = true, taken = emptySet()))
            else listOf(build(all, f, f, standard = false, taken = emptySet()))
        }
        val scoped = if (f.isEmpty()) all else all.filterKeys { it.startsWith("$f/") }.mapKeys { it.key.removePrefix("$f/") }
        val dirs = declared(scoped) ?: rootSkill(scoped) ?: conventional(scoped) ?: recursive(scoped)
        val candidates = if (dirs.isNotEmpty()) {
            dirs.map { d -> d to skillFileIn(scoped, d)!! }.let { found ->
                val taken = found.map { it.first }.toSet()
                found.map { (d, file) -> build(scoped, d, file, standard = true, taken = taken, rootName = f.substringAfterLast('/')) }
            }
        } else nonStandard(scoped)
        val prefix = if (f.isEmpty()) "" else "$f/"
        return unique(candidates.map { it.copy(path = (prefix + it.path).trimEnd('/')) })
    }

    /**Add serial numbers for duplicate names in the same import.*/
    private fun unique(list: List<ImportCandidate>): List<ImportCandidate> {
        val seen = HashMap<String, Int>()
        return list.map { c ->
            val n = seen.merge(c.name, 1, Int::plus)!!
            if (n == 1) c else c.copy(name = "${c.name.takeWhole(60)}-$n", fixes = c.fixes + "name_deduplicated")
        }
    }

    private fun skillFileIn(tree: Map<String, ByteArray>, dir: String): String? {
        val p = if (dir.isEmpty()) "" else "$dir/"
        return tree.keys.firstOrNull { it.startsWith(p) && it.removePrefix(p).equals(ImportCandidate.SKILL_FILE, true) }
    }

    private fun hasSkill(tree: Map<String, ByteArray>, dir: String) = skillFileIn(tree, dir) != null

    private fun declared(tree: Map<String, ByteArray>): List<String>? {
        val dirs = linkedSetOf<String>()
        //Remove empty segments and `.` segments: `./` and `.` are root directories, `./plugins/x/` is `plugins/x`
        fun norm(p: String) = p.split('/').filter { it.isNotEmpty() && it != "." }.joinToString("/")
        fun addSkillsOf(root: String, skills: kotlinx.serialization.json.JsonElement?) {
            val base = norm(root)
            val listed = when (skills) {
                is JsonPrimitive -> listOfNotNull(skills.contentOrNull)
                is JsonArray -> skills.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                else -> emptyList()
            }
            val roots = listed.ifEmpty { listOf("skills") }.map { s -> listOf(base, norm(s)).filter { it.isNotEmpty() }.joinToString("/") }
            for (r in roots) {
                if (hasSkill(tree, r)) dirs += r else dirs += within(tree, r, 2)
            }
        }
        tree[".claude-plugin/marketplace.json"]?.let { bytes ->
            val doc = runCatching { json.parseToJsonElement(bytes.decodeToString()) as? JsonObject }.getOrNull()
            (doc?.get("plugins") as? JsonArray)?.forEach { p ->
                val o = p as? JsonObject ?: return@forEach
                val src = when (val s = o["source"]) {
                    is JsonPrimitive -> s.contentOrNull
                    is JsonObject -> (s["path"] as? JsonPrimitive)?.contentOrNull
                    else -> null
                } ?: ""
                if (src.startsWith("http") || src.contains("github.com")) return@forEach
                addSkillsOf(src, o["skills"])
            }
        }
        tree[".claude-plugin/plugin.json"]?.let { bytes ->
            val doc = runCatching { json.parseToJsonElement(bytes.decodeToString()) as? JsonObject }.getOrNull()
            addSkillsOf("", doc?.get("skills"))
        }
        return dirs.filter { hasSkill(tree, it) }.takeIf { it.isNotEmpty() }
    }

    private fun rootSkill(tree: Map<String, ByteArray>): List<String>? = if (hasSkill(tree, "")) listOf("") else null

    private fun conventional(tree: Map<String, ByteArray>): List<String>? =
        CONVENTIONAL.flatMap { within(tree, it, 3) }.distinct().let(::shadow).takeIf { it.isNotEmpty() }

    private fun recursive(tree: Map<String, ByteArray>): List<String> =
        tree.keys.filter { it.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, true) }
            .map { it.substringBeforeLast('/', "") }
            .filter { d -> d.split('/').none { it in SKIP_DIRS } }
            .let(::shadow)

    /**There are directories with SKILL.md in the [depth] layer at most under [root].*/
    private fun within(tree: Map<String, ByteArray>, root: String, depth: Int): List<String> {
        val p = if (root.isEmpty()) "" else "$root/"
        return tree.keys.filter { it.startsWith(p) && it.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, true) }
            .map { it.substringBeforeLast('/', "") }
            .filter { d -> d.removePrefix(p).split('/').size <= depth && d != root && d.split('/').none { it in SKIP_DIRS } }
            .let(::shadow)
    }

    /**The shallow one covers the deep one: SKILL.md embedded in a skill directory counts as its attachment.*/
    private fun shadow(dirs: List<String>): List<String> = dirs.sortedBy { it.count { c -> c == '/' } }.fold(mutableListOf()) { acc, d ->
        if (acc.none { a -> a.isEmpty() || d.startsWith("$a/") }) acc += d
        acc
    }

    /**When there is no SKILL.md: md / mdc with header (with description or name) are each counted as one; when there is neither, README is used.*/
    private fun nonStandard(tree: Map<String, ByteArray>): List<ImportCandidate> {
        val mds = tree.keys.filter { k ->
            val n = k.substringAfterLast('/').lowercase()
            (n.endsWith(".md") || n.endsWith(".mdc") || n.endsWith(".markdown")) && n !in NOT_SKILL_MD &&
                k.split('/').dropLast(1).none { it in SKIP_DIRS }
        }
        val withHeader = mds.filter { k ->
            val meta = SkillYaml.parse(tree[k]!!.decodeToString())
            meta.hadHeader && (meta.fields.containsKey("description") || meta.fields.containsKey("name"))
        }
        val picked = withHeader.ifEmpty {
            val readme = tree.keys.filter { it.substringAfterLast('/').equals("README.md", true) }.minByOrNull { it.count { c -> c == '/' } }
            listOfNotNull(readme ?: mds.singleOrNull())
        }
        return picked.map { file -> build(tree, file, file, standard = false, taken = emptySet()) }
    }

    /**
     *A skill: [dir] is the skill directory (single file skill is the file path itself, there is no attachment at this time), [file] is the main file。
     *[taken] is another skill directory found at the same time: the attachments embedded in this directory that are not included in this skill。
     *[rootName] is the directory name when [dir] is empty (the directory pointed to by the source; the root directory of the entire source has no name and is an empty string)。
     */
    private fun build(tree: Map<String, ByteArray>, dir: String, file: String, standard: Boolean, taken: Set<String>, rootName: String = ""): ImportCandidate {
        val fixes = mutableListOf<String>()
        val warnings = mutableListOf<String>()
        val single = dir == file
        val text = tree[file]!!.decodeToString().removePrefix("﻿")
        if (text.contains('\r')) fixes += "line_endings"
        val markdown = text.replace("\r\n", "\n").replace('\r', '\n')
        val meta = SkillMeta.of(markdown)
        val p = if (dir.isEmpty()) "" else "$dir/"
        val others = taken.filter { it != dir && (dir.isEmpty() || it.startsWith(p)) }
        val files = if (single) emptyMap() else tree.filterKeys { k ->
            k.startsWith(p) && k != file && others.none { o -> k.startsWith("$o/") }
        }.mapKeys { it.key.removePrefix(p) }
        if (!single && file.substringAfterLast('/') != ImportCandidate.SKILL_FILE) fixes += "skill_file_renamed"
        //Name: original name → directory name (single file is file name) → skill-<short fingerprint>
        val base = (if (single) file.substringAfterLast('/').substringBeforeLast('.') else dir.ifEmpty { rootName }.substringAfterLast('/'))
        val original = meta.name
        val fromName = original?.let(::normalizeName)?.takeIf { it.isNotEmpty() }
        val name = fromName ?: normalizeName(base).takeIf { it.isNotEmpty() && !it.equals("readme", true) }
            ?: "skill-" + SkillTree.hash(mapOf("" to markdown.toByteArray())).takeWhole(8)
        when {
            original == null -> fixes += "name_from_path"
            fromName == null -> fixes += "name_from_path"
            fromName != original -> fixes += "name_normalized"
        }
        if (!meta.hadHeader) fixes += "no_header"
        if (meta.lenient) fixes += "yaml_lenient"
        if (SkillYaml.text(meta.fields, "description") == null) fixes += if (SkillYaml.text(meta.fields, "summary", "desc") != null) "field_alias" else "description_from_body"
        if (SkillYaml.text(meta.fields, "title", "display_name", "displayName") != null) fixes += "field_alias"
        if (meta.whenToUse != null) fixes += "when_to_use_joined"
        val kind = sourceKind(file, single)
        kind?.let { fixes += it }
        if (meta.description.length > 1024) warnings += "description_long"
        if (meta.body.lines().size > 500) warnings += "body_long"
        if (SensitiveFilter.hit(markdown) != null) warnings += "sensitive"
        if (meta.mcp.isNotEmpty()) warnings += "needs_mcp"
        //The display name written in Codex:agents/openai.yaml, whether it can be automatically called, and MCP dependencies
        val openai = files["agents/openai.yaml"]?.decodeToString()?.let { SkillYaml.parse("---\n$it\n---\n").fields }.orEmpty()
        val iface = SkillYaml.map(openai, "interface")
        val policy = SkillYaml.map(openai, "policy")
        val deps = (SkillYaml.map(openai, "dependencies")["tools"] as? List<*>).orEmpty().mapNotNull { t ->
            @Suppress("UNCHECKED_CAST") (t as? Map<String, Any?>)?.let { m -> if (SkillYaml.text(m, "type") == "mcp") SkillYaml.text(m, "value", "name") else null }
        }
        if (openai.isNotEmpty()) fixes += "codex_metadata"
        val bytes = markdown.toByteArray().size.toLong() + files.values.sumOf { it.size.toLong() }
        val blocked = when {
            meta.body.isBlank() && meta.description.isBlank() -> "empty"
            bytes > SkillTree.MAX_BYTES -> "too_large"
            files.size + 1 > SkillTree.MAX_FILES -> "too_many_files"
            else -> null
        }
        return ImportCandidate(
            name = name, originalName = original, path = if (single) file else dir, markdown = markdown, files = files, meta = meta,
            fixes = fixes.distinct(), warnings = warnings.distinct(), standard = standard, blocked = blocked,
            codexDisplay = SkillYaml.text(iface, "display_name"),
            codexManualOnly = SkillYaml.flag(policy, "allow_implicit_invocation") == false,
            codexMcp = deps,
        )
    }

    /**Type of non-standard source (fix code).*/
    private fun sourceKind(file: String, single: Boolean): String? {
        if (!single) return null
        val lower = file.lowercase()
        return when {
            lower.endsWith(".mdc") -> "cursor_rule"
            "/commands/" in "/$lower" -> "claude_command"
            "/agents/" in "/$lower" -> "claude_agent"
            lower.substringAfterLast('/') == "readme.md" -> "readme_main"
            lower.substringAfterLast('/') == "skill.md" -> null
            else -> "single_markdown"
        }
    }

    /**Lowercase letters, numbers, and hyphens; those that do not contain ASCII letters and numbers (Chinese name) are empty strings and will be returned to the directory name by the caller.*/
    fun normalizeName(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').takeWhole(64).trim('-')
}
