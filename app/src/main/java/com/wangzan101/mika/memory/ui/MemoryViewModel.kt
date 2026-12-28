package com.wangzan101.mika.memory.ui

import java.util.Locale
import com.wangzan101.mika.settings.ui.models.edit
import com.wangzan101.mika.R
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.core.learn.memory.MemoryIndex
import com.wangzan101.mika.core.learn.memory.MemoryItem
import com.wangzan101.mika.core.learn.memory.MemoryKind
import com.wangzan101.mika.core.learn.memory.MemoryRejected
import com.wangzan101.mika.core.learn.memory.MemorySource
import com.wangzan101.mika.core.learn.memory.MemoryStatus
import com.wangzan101.mika.core.learn.memory.MemoryStore
import com.wangzan101.mika.core.learn.knowledge.FrontMatter
import com.wangzan101.mika.core.learn.skills.SkillDrafter
import com.wangzan101.mika.core.learn.skills.SkillMeta
import com.wangzan101.mika.skills.SkillImportFlow
import com.wangzan101.mika.core.assembly.knownToolNames
import com.wangzan101.mika.core.learn.skills.PersonalSkill
import com.wangzan101.mika.core.learn.skills.PersonalSkills
import com.wangzan101.mika.core.learn.skills.SkillStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import com.wangzan101.mika.i18n.uiLocale
import com.wangzan101.mika.core.assembly.knownTools
import com.wangzan101.mika.core.tool.Verb
import com.wangzan101.mika.voice.ui.nameOf

/** One memory in the list; [source] is "You said on October 23: '…'" or "you wrote it by hand". */
data class Row(
    val id: String, val kind: MemoryKind, val content: String, val keywords: List<String>, val source: String,
    val pinned: Boolean, val pending: Boolean, val replaces: String?,
)

/** [message] is a one-time hint (e.g. "I won't remember this kind of information"). */
data class MemoryUi(
    val query: String = "",
    val rows: List<Row> = emptyList(),
    val brokenNotice: String? = null,
    val message: String? = null,
    val skills: SkillsUi = SkillsUi(),
)

/**
 * State of the memory page and skills page: search (empty query sorts by update time descending), edit, pin, delete, manual add. See [SkillsUi] for skills.
 */
class MemoryViewModel(
    private val store: MemoryStore,
    private val skills: PersonalSkills?,
    scope: CoroutineScope,
    brokenNotice: StateFlow<String?> = MutableStateFlow(null),
    private val clock: () -> Long = System::currentTimeMillis,
    /** A memory was deleted: hints in conversations that point to it are removed too. */
    private val onForgotten: (String) -> Unit = {},
    /** Validates the tool names mentioned when accepting an edited skill. */
    private val toolNames: Set<String> = knownToolNames(),
    /** Tool name for running skill scripts. */
    private val scriptTool: String? = knownTools().nameOf(Verb.RunBundledScript),
    /** When accepting an edited skill: if it mentions the script-running tool, the script must be marked runnable in the manifest. */
    private val runnableScripts: Set<String> = emptySet(),
    /** Names of built-in skills: imported skills cannot use them. */
    private val builtinSkillNames: Set<String> = emptySet(),
    /** Clears local traces after a demo draft is accepted, rejected or deleted. */
    private val onSkillRetired: (PersonalSkill) -> Unit = {},
) {
    private val local = MutableStateFlow(MemoryUi())
    private val skillsVersion = MutableStateFlow(0)

    val ui: StateFlow<MemoryUi> = combine(local, store.items, brokenNotice, skillsVersion) { l, items, broken, _ ->
        val all = filtered(items, l.query)
        l.copy(
            rows = all.filter { it.status == MemoryStatus.active }.map(::row),
            brokenNotice = broken,
            skills = skillsUi(),
        )
    }.stateIn(scope, SharingStarted.Eagerly, MemoryUi())

    fun search(q: String) = local.update { it.copy(query = q) }
    fun dismissMessage() = local.update { it.copy(message = null) }

    /** Add a new one by handwriting ([id] is null) or change one ([id] is given): if it is passed, null will be returned, if it is not passed, the reason for the return will be displayed in the input box itself (the box is still open, and the typed words will not be lost).*/
    fun save(id: String?, kind: MemoryKind, content: String, keywords: List<String>): String? {
        val source = MemorySource("manual", atMs = clock())
        // Handwritten by the user: store whatever they write
        val result = if (id == null) store.add(kind, content, keywords, source, userAsked = true) else store.update(id, content, keywords, source, userAsked = true)
        return when ((result.exceptionOrNull() as? MemoryRejected)?.code) {
            null -> null
            "too_long" -> tr(R.string.memory_too_long)
            "memory_full" -> tr(R.string.memory_full)
            "unavailable" -> tr(R.string.memory_unavailable)
            else -> tr(R.string.memory_not_changed)
        }
    }

    fun setPinned(id: String, pinned: Boolean) = store.setPinned(id, pinned)
    fun delete(id: String) {
        if (store.forget(id).isSuccess) onForgotten(id)
    }


    private fun filtered(items: List<MemoryItem>, query: String): List<MemoryItem> =
        if (query.isBlank()) items.sortedByDescending { it.updatedAt }
        // User-initiated search: list everything whose content or keywords contain the searched term
        else MemoryIndex(items).lookup(query, items.size.coerceAtLeast(1), includePending = true).map { it.first }

    private fun row(m: MemoryItem) = Row(m.id, m.kind, m.content, m.keywords, sourceLine(m.source), m.pinned, m.status == MemoryStatus.pending, m.replaces)

    // ---- Skills segment ----
    private fun skillsUi(): SkillsUi = skills?.let { SkillsUi.of(it) } ?: SkillsUi()
    private fun skillsChanged() = skillsVersion.update { it + 1 }

    /** Flow used by the "Import skills" page (find skills, add to trial, check updates, export zip). */
    val importFlow: SkillImportFlow? by lazy {
        skills?.let { SkillImportFlow(it, builtinSkillNames, toolNames, scriptTool, runnableScripts, clock = clock) }
    }

    /** The import page added [count] items: refresh the list and say so. */
    fun importedSkills(count: Int) {
        skillsChanged()
        if (count > 0) local.update { it.copy(message = tr(R.string.skill_import_added, count)) }
    }

    fun skill(name: String): PersonalSkill? = skills?.get(name)

    fun say(message: String) = local.update { it.copy(message = message) }

    fun suspendSkill(name: String) = changeSkill(name) { it.copy(status = SkillStatus.suspended) }

    /** Clear old outcomes when restoring, so it is not immediately suspended again on the next hiccup. */
    fun restoreSkill(name: String) = changeSkill(name) {
        it.copy(status = it.restoredStatus(), outcomes = emptyList())
    }

    fun deleteSkill(name: String) {
        val before = skills?.get(name)
        skills?.remove(name)
        before?.let(onSkillRetired)
        skillsChanged()
    }

    /**
   * Directly change the full text of the accepted skill (#956): pass and accept, import the same verification, but the reason for return (displayed in the edit box, no words are lost));
   * This header name is aligned with the directory name, and the source, result, and status remain unchanged; the old version is archived first by update, and "restore the previous version" can be used as usual。
     */
    fun editSkill(name: String, text: String): String? {
        val p = skills ?: return tr(R.string.skill_bad_format)
        // Imported standard skills: No matter how modified the original text is, it will be saved and marked as "modified on this machine" (the reminder will be replaced when checking for upstream updates)
        if (p.get(name)?.standardImport == true) {
            p.update(name) { it.copy(markdown = text, origin = it.origin?.copy(edited = true)) } ?: return tr(R.string.skill_changed)
            skillsChanged()
            return null
        }
        SkillDrafter.validate(text, toolNames, scriptTool, runnableScripts, userAsked = true)?.let { return SKILL_PROBLEMS[it] ?: tr(R.string.skill_bad_format) }
        p.update(name) { it.copy(markdown = PersonalSkills.withName(text, name)) } ?: return tr(R.string.skill_changed)
        skillsChanged()
        return null
    }

    fun restorePreviousSkill(name: String) {
        val p = skills ?: return
        val revision = p.revisions(name).firstOrNull() ?: return
        if (!p.restore(revision.id)) local.update { it.copy(message = tr(R.string.skill_restore_failed)) }
        skillsChanged()
    }

    private fun changeSkill(name: String, change: (PersonalSkill) -> PersonalSkill) {
        val p = skills ?: return
        p.get(name)?.let { p.put(change(it)) }
        skillsChanged()
    }

    companion object {
        private val SKILL_PROBLEMS get() = mapOf(
            "invalid_name" to tr(R.string.skill_invalid_name),
            "missing_description" to tr(R.string.skill_missing_description),
            "missing_section" to tr(R.string.skill_missing_section),
            "too_long" to tr(R.string.skill_too_long),
            "unknown_tool" to tr(R.string.skill_unknown_tool),
            "builtin_name" to tr(R.string.skill_builtin_name),
            "draft_pending" to tr(R.string.skill_draft_pending),
        )

        fun sourceLine(s: MemorySource): String =
            if (s.type == "manual") tr(R.string.memory_manual)
            else SimpleDateFormat(tr(R.string.date_pattern_md), uiLocale()).format(Date(s.atMs)).let { day ->
                // Summarized by Claire itself: it quotes the sentence where the user made the request, so it cannot be phrased as "what you said"
                if (s.type == com.wangzan101.mika.core.learn.memory.MemoryContext.INFERRED) tr(R.string.memory_inferred, day, s.quote.orEmpty())
                else if (s.channel != null && s.channel != "Ui") tr(R.string.memory_said_via, day, s.channel, s.quote.orEmpty())
                else tr(R.string.memory_said, day, s.quote.orEmpty())
            }
    }
}

/** Content of the skills page: accepted personal skills (in-use ones first). */
data class SkillsUi(val installed: List<SkillRow> = emptyList()) {
    companion object {
        fun of(skills: PersonalSkills): SkillsUi =
            SkillsUi(skills.list().sortedBy { it.status == SkillStatus.suspended }.map { row(it.name, it, skills) })

        private fun row(id: String, s: PersonalSkill, skills: PersonalSkills? = null): SkillRow {
            val origin = s.origin
            if (s.standardImport && origin != null) {
                val meta = SkillMeta.of(s.markdown)
                return SkillRow(
                    id, s.name, origin.display ?: meta.display ?: meta.name?.takeIf { it != s.name } ?: s.name, meta.description,
                    s.markdown, suspended = s.status == SkillStatus.suspended, trial = s.status == SkillStatus.trial,
                    canRestore = skills?.revisions(s.name)?.isNotEmpty() == true,
                    recent = s.outcomes.takeLast(3).map(::outcomeLabel), imported = true,
                    standard = true, origin = origin.label().takeIf { origin.url != null }, fixes = origin.adapters, edited = origin.edited,
                    files = skills?.files(s.name).orEmpty(), canUpdate = origin.url?.startsWith("http") == true,
                )
            }
            val meta = FrontMatter.parse(s.markdown).first
            return SkillRow(
                id, s.name, (meta["display"] as? String)?.takeIf { it.isNotBlank() } ?: s.name, meta["description"] as? String ?: "",
                s.markdown, suspended = s.status == SkillStatus.suspended, trial = s.status == SkillStatus.trial,
                canRestore = skills?.revisions(s.name)?.isNotEmpty() == true,
                recent = s.outcomes.takeLast(3).map(::outcomeLabel),
                userCreated = s.createdByUser,
                imported = s.imported,
                origin = origin?.label()?.takeIf { origin.url != null },
                canUpdate = origin?.url?.startsWith("http") == true,
            )
        }

        /** Lines changed in an updated draft relative to the original (skill or app knowledge supplement): lines added as "+ " and lines removed as "- " (blank lines not compared). */
        fun changedLines(old: String, new: String): List<String> {
            val before = old.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            val after = new.lines().map { it.trimEnd() }.filter { it.isNotBlank() }
            return after.filter { it !in before }.map { "+ $it" } + before.filter { it !in after }.map { "- $it" }
        }

        private fun outcomeLabel(o: String) = when (o) {
            "verified" -> tr(R.string.verify_passed)
            "unverified" -> tr(R.string.verify_unverified)
            "verifier_rejected" -> tr(R.string.verify_returned)
            else -> tr(R.string.capsule_failed)
        }
    }
}

/** [id] is the draft id (the skill name once accepted); [changedLines] are the lines changed in an updated draft relative to the original skill. */
data class SkillRow(
    val id: String, val name: String, val display: String, val description: String, val markdown: String,
    val suspended: Boolean = false, val trial: Boolean = false, val canRestore: Boolean = false,
    val recent: List<String> = emptyList(), val changedLines: List<String> = emptyList(),
    /** The user asked for this to be written down during a task (not learned from a completed task). */
    val userCreated: Boolean = false,
    /** Imported from the full text shared by someone else. */
    val imported: Boolean = false,
    /** Import skills of other companies’ standard format and preservation as it is.*/
    val standard: Boolean = false,
    /** Source (such as `github.com/anthropics/skills · skills/pdf`).*/
    val origin: String? = null,
    /** Correction code made during import.*/
    val fixes: List<String> = emptyList(),
    /** After importing, modify it locally.*/
    val edited: Boolean = false,
    /** Attachments other than SKILL.md.*/
    val files: List<String> = emptyList(),
    /** Import from a link and check upstream updates.*/
    val canUpdate: Boolean = false,
)
