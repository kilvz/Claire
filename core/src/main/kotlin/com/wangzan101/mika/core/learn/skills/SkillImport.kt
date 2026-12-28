package com.wangzan101.mika.core.learn.skills

import com.wangzan101.mika.core.learn.knowledge.FrontMatter
import com.wangzan101.mika.core.model.takeWhole

/**
 * A SKILL.md shared by someone else becomes a draft awaiting acceptance (#165). It does not go through the model and does not go straight into trial: the user must review it under "pending confirmation" and accept it before it is used.
 * The source is written by code as imported ([PersonalSkill.SOURCE_IMPORTED]) and the lines used only for self-learning are removed; format, size and sensitive content go through the same validation as self-learning drafts
 * ([SkillDrafter.validate]). Names of built-in skills cannot be used; when a personal skill with the same name already exists, the result becomes an update draft for it, so the changed lines can be seen before accepting.
 */
object SkillImport {
    sealed interface Result {
        /** The id to store it under while it awaits acceptance, and the draft. */
        data class Ready(val id: String, val skill: PersonalSkill) : Result
        /** Rejected: [problem] is a [SkillDrafter.validate] code, or `builtin_name` or `draft_pending`. */
        data class Rejected(val problem: String) : Result
    }

    /** Lines that only make sense on this device (source, which run it was learned from, what it updates); they are removed when sharing and rewritten by code on import. */
    private val LOCAL_FIELDS = listOf("updates", "learned_from", "source")

    /** The full text as shared: [LOCAL_FIELDS] are removed, everything else is left as-is. */
    fun shareable(markdown: String): String =
        LOCAL_FIELDS.fold(markdown.replace("\r\n", "\n")) { m, k -> PersonalSkills.withoutField(m, k) }

    /**Fields recognized in the standard SKILL.md header; Claire's extra fields (display, aliases...) are moved to `metadata` when exporting.*/
    private val STANDARD_FIELDS = setOf("name", "description", "license", "compatibility", "allowed-tools", "metadata")

    /**Export the full text to others: Claire's own header fields are moved to `metadata`, and the text remains unchanged.*/
    fun standardMarkdown(markdown: String): String {
        val p = SkillYaml.parse(markdown)
        if (!p.hadHeader) return markdown
        val extra = p.fields.filterKeys { it !in STANDARD_FIELDS }
        if (extra.isEmpty()) return markdown
        val metadata = LinkedHashMap(SkillYaml.map(p.fields, "metadata")).apply { putAll(extra) }
        val fields = LinkedHashMap(p.fields.filterKeys { it in STANDARD_FIELDS }).apply { put("metadata", metadata) }
        return SkillYaml.render(fields, p.body)
    }

    fun prepare(
        raw: String, store: PersonalSkills, builtinNames: Set<String>,
        toolNames: Set<String>, scriptTool: String?, runnableScripts: Set<String> = emptySet(),
        id: String, now: Long,
    ): Result {
        if (raw.length > SkillDrafter.MAX_CHARS * 2) return Result.Rejected("too_long")
        val md = PersonalSkills.withField(shareable(SkillDrafter.stripFence(raw)), "source", PersonalSkill.SOURCE_IMPORTED)
        SkillDrafter.validate(md, toolNames, scriptTool, runnableScripts)?.let { return Result.Rejected(it) }
        val name = FrontMatter.parse(md).first["name"] as String
        if (name in builtinNames) return Result.Rejected("builtin_name")
        if (store.pending().any { it.name == name || it.replacesDraftOf == name }) return Result.Rejected("draft_pending")
        val existing = store.get(name)
        return Result.Ready(id, PersonalSkill(
            name = name, markdown = md, status = SkillStatus.pending,
            learnedFrom = null, replacesDraftOf = existing?.name,
            createdAt = now, outcomes = emptyList(),
            baseHash = existing?.let { PersonalSkills.fingerprint(it.markdown) },
            source = PersonalSkill.SOURCE_IMPORTED,
        ))
    }
}

/**
 *Import the found skills ([SkillDiscovery]) into personal skills to be saved: save the entire directory as is in other companies' standard format (SKILL.md without changing a word),
 *The source and modifications during import are written into [SkillOrigin]; it is originally in Claire format (passes [SkillDrafter.validate], no attachments) and is still saved according to Claire's skills.。
 */
object SkillImporter {
    /**The name used when joining and its relationship to existing skills.*/
    data class Placement(val name: String, val replaces: Boolean, val renamed: Boolean)

    /**
     *Name: If it has the same name as a built-in skill, add `-imported`; if it has the same name as an existing personal skill, the one with the same source and path will be updated (the entire copy will be replaced, and the old version will be archived),
     *Otherwise add the serial number. [reserved] is a name already occupied in the same batch。
     */
    fun place(c: ImportCandidate, origin: SkillOrigin, store: PersonalSkills, builtinNames: Set<String>, reserved: Set<String> = emptySet()): Placement {
        var base = c.name
        var renamed = false
        if (base in builtinNames) { base = "${base.takeWhole(55)}-imported"; renamed = true }
        val existing = store.get(base)
        if (existing != null && base !in reserved && existing.origin?.url != null &&
            existing.origin.url == origin.url && existing.origin.path == c.path) return Placement(base, replaces = true, renamed = renamed)
        if (existing == null && base !in reserved && store.pending().none { it.name == base }) return Placement(base, replaces = false, renamed = renamed)
        var i = 2
        while (true) {
            val n = "${base.takeWhole(60)}-$i"
            if (store.get(n) == null && n !in reserved && n !in builtinNames && store.pending().none { it.name == n }) return Placement(n, replaces = false, renamed = true)
            i++
        }
    }

    /**It is originally in Claire format: no attachments, and passed Claire's own verification.*/
    fun isMikaFormat(c: ImportCandidate, toolNames: Set<String>, scriptTool: String?, runnableScripts: Set<String>): Boolean =
        c.files.isEmpty() && SkillDrafter.validate(c.markdown, toolNames, scriptTool, runnableScripts) == null

    /**Skills and attachments to save. [status] Generally, it is a trial (click on the preview page to join); the imported one in the dialogue needs to be confirmed.*/
    fun build(c: ImportCandidate, origin: SkillOrigin, name: String, status: SkillStatus, now: Long, mikaFormat: Boolean): Pair<PersonalSkill, Map<String, ByteArray>> {
        val o = origin.copy(
            path = c.path, treeHash = c.treeHash, license = c.meta.license, adapters = c.fixes,
            format = if (mikaFormat) SkillOrigin.FORMAT_MIKA else SkillOrigin.FORMAT_STANDARD,
            display = c.codexDisplay, manualOnly = c.manualOnly, mcp = c.mcp, importedAt = now,
        )
        val md = if (mikaFormat) PersonalSkills.withName(PersonalSkills.withField(SkillImport.shareable(c.markdown), "source", PersonalSkill.SOURCE_IMPORTED), name)
            else c.markdown
        return PersonalSkill(
            name = name, markdown = md, status = status, learnedFrom = null, replacesDraftOf = null,
            createdAt = now, outcomes = emptyList(), source = PersonalSkill.SOURCE_IMPORTED, origin = o,
        ) to (if (mikaFormat) emptyMap() else c.files)
    }
}
