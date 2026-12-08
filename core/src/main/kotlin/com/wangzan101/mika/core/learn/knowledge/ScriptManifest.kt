package com.wangzan101.mika.core.learn.knowledge

import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import com.wangzan101.mika.core.workspace.SandboxPaths

/**
 *An item in the skill script list (`scripts/manifest.json`); [file] is the relative path in the skill directory。
 *[interpreter] Only imported skills are available (according to extension and shebang, see SkillDeps); in [needs], those starting with `apk:`, `py:`, `npm:`, imported skills will be reinstalled when running for the first time.。
 */
@Serializable
data class ScriptEntry(
    val file: String, val runnable: Boolean, val needs: List<String> = emptyList(), val network: Boolean = false, val reason: String? = null,
    val interpreter: String? = null,
)

/**
 * `scripts/manifest.json` under a skill directory: `[{file, runnable, needs, network, reason?}]`, where [ScriptEntry.file] is a path relative to the skill directory.
 * run_bundled_script, knowledge_read and skill_read all treat it as the source of truth.
 */
object ScriptManifest {
    const val NEEDS_NETWORK = "needs network access: the user can turn on \\\"Allow scripts to go online\\\" in Mika's settings"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

    fun encode(entries: List<ScriptEntry>): String = json.encodeToString(kotlinx.serialization.builtins.ListSerializer(ScriptEntry.serializer()), entries)
    private val INTERPRETERS = mapOf("py" to "/usr/bin/python3", "mjs" to "/usr/bin/node", "js" to "/usr/bin/node", "sh" to "/bin/sh", "bash" to "/bin/bash", "cjs" to "/usr/bin/node")

    /** Empty when it cannot be read; entries whose path is not relative to the skill directory are dropped. */
    fun parse(text: String): List<ScriptEntry> = try {
        json.decodeFromString<List<ScriptEntry>>(text).filter { safe(it.file) }
    } catch (e: SerializationException) {
        emptyList()
    } catch (e: IllegalArgumentException) {
        emptyList()
    }

    /** Use absolute paths: unaffected by a same-named file in the workspace or by PATH. */
    fun interpreterFor(file: String): String? = INTERPRETERS[file.substringAfterLast('.', "").lowercase()]

    /** Whether it can run right now, and the reason when it cannot: one marked not runnable uses its own reason; one that needs the network while networking is off is told to turn it on in settings. */
    fun effectiveRunnable(e: ScriptEntry, networkAllowed: Boolean): Pair<Boolean, String?> = when {
        !e.runnable -> false to (e.reason ?: "cannot be run for now")
        (e.interpreter ?: interpreterFor(e.file)) == null -> false to "unsupported script type"
        e.network && !networkAllowed -> false to NEEDS_NETWORK
        else -> true to null
    }

    private fun safe(rel: String): Boolean {
        if (rel.isBlank() || rel.startsWith("/")) return false
        val base = "${SandboxPaths.SKILLS}/x"
        return SandboxPaths.normalize(rel, base)?.startsWith("$base/") == true
    }
}
