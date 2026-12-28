package com.wangzan101.mika.core.learn.skills

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 *Where the imported skills come from (stored in `origin` of meta.json): source address, branch or label, commit, path of the skill in the source、
 *The entire directory fingerprint ([SkillTree.hash]), permissions, and modifications made during import. In the future, I will rely on it to check upstream updates and indicate the source on the interface.。
 */
@Serializable
data class SkillOrigin(
    /** [KIND_GITHUB]、[KIND_URL]、[KIND_FILE]、[KIND_FOLDER]、[KIND_PASTE]、[KIND_SHARE]、[KIND_MARKET]、[KIND_CHAT]。 */
    val kind: String,
    /**Source address: GitHub warehouse address, download link, file name.*/
    val url: String? = null,
    val ref: String? = null,
    val commit: String? = null,
    /**The path of the skill directory in the source (the root directory is empty).*/
    val path: String? = null,
    val importedAt: Long = 0,
    val treeHash: String? = null,
    val license: String? = null,
    /**Corrections made during import ([SkillDiscovery] correction code).*/
    val adapters: List<String> = emptyList(),
    /**[FORMAT_STANDARD]: The standard skills of other companies, save them as they are and add notes when reading them; [FORMAT_MIKA]: They are originally in Claire's format.*/
    val format: String = FORMAT_STANDARD,
    /**After importing, the user can modify it locally.*/
    val edited: Boolean = false,
    /**The display name written in the source (interface.display_name of Codex `agents/openai.yaml`).*/
    val display: String? = null,
    /**The original text is marked and can only be called manually (Claude `disable-model-invocation`, Codex `allow_implicit_invocation: false`): it will not enter the opening index.*/
    val manualOnly: Boolean = false,
    /**Declare the MCP server to use.*/
    val mcp: List<String> = emptyList(),
) {
    val standard: Boolean get() = format == FORMAT_STANDARD

    /**A line of source that is displayed to people, such as `github.com/anthropics/skills · skills/pdf`.*/
    fun label(): String {
        val where = url?.removePrefix("https://")?.removePrefix("http://")?.removeSuffix(".git")?.trimEnd('/') ?: kind
        return listOfNotNull(where, path?.takeIf { it.isNotEmpty() }).joinToString(" · ")
    }

    fun encode(): String = json.encodeToString(serializer(), this)

    companion object {
        const val KIND_GITHUB = "github"
        const val KIND_URL = "url"
        const val KIND_FILE = "file"
        const val KIND_FOLDER = "folder"
        const val KIND_PASTE = "paste"
        const val KIND_SHARE = "share"
        const val KIND_MARKET = "market"
        const val KIND_CHAT = "chat"
        const val FORMAT_STANDARD = "standard"
        const val FORMAT_MIKA = "mika"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

        fun decode(text: String): SkillOrigin? = runCatching { json.decodeFromString(serializer(), text) }.getOrNull()
    }
}
