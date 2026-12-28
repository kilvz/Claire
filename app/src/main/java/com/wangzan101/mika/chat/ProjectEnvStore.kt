package com.wangzan101.mika.chat

import com.wangzan101.mika.cap.sandbox.ProcRunner
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.settings.KeyCipher
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.nio.file.Files

/**
 *Project-level environment variables: Each dialogue in the project, the tasks it dispatches, and the commands run by subtasks in the sandbox (one-time commands, background commands, MCP processes, terminals) have。
 * The value is mostly a key, and the entire copy is encrypted and stored in `files/projects/env/<project>.bin`; it only enters the sandbox through the process environment, without entering the command line or writing logs.
 *The name is verified according to [ProcRunner.isAllowedEnvName]. Those filled in by Claire (PATH, HOME, proxy...) cannot be changed。
 */
class ProjectEnvStore(private val dir: File, private val cipher: KeyCipher) {
    private val cache = HashMap<String, Map<String, String>>()

    @Synchronized
    fun get(projectId: String): Map<String, String> {
        if (!ProjectStore.isValidId(projectId)) return emptyMap()
        cache[projectId]?.let { return it }
        val read = runCatching {
            val f = file(projectId).takeIf { it.isFile } ?: return@runCatching emptyMap()
            val o = Json.parseToJsonElement(String(cipher.decrypt(f.readBytes()), Charsets.UTF_8)) as JsonObject
            o.mapNotNull { (k, v) -> v.jsonPrimitive.contentOrNull?.let { k to it } }.toMap()
        }.getOrDefault(emptyMap())
        cache[projectId] = read
        return read
    }

    /** Replace the entire copy with [vars]; delete files from empty tables. If the name or value is illegal, the entire copy will not be saved and failure will be returned (the first illegal name is in the message).*/
    @Synchronized
    fun set(projectId: String, vars: Map<String, String>): Result<Unit> = runCatching {
        require(ProjectStore.isValidId(projectId)) { "invalid project id" }
        vars.forEach { (k, v) ->
            require(ProcRunner.isAllowedEnvName(k)) { k }
            require('\u0000' !in v) { k }
        }
        val f = file(projectId)
        if (vars.isEmpty()) {
            Files.deleteIfExists(f.toPath())
        } else {
            dir.mkdirs()
            val plain = JsonObject(vars.mapValues { JsonPrimitive(it.value) }).toString().toByteArray(Charsets.UTF_8)
            AtomicFiles.write(f, cipher.encrypt(plain), durable = true)
        }
        cache[projectId] = vars.toMap()
    }

    @Synchronized
    fun delete(projectId: String) {
        if (!ProjectStore.isValidId(projectId)) return
        cache.remove(projectId)
        file(projectId).delete()
    }

    private fun file(projectId: String) = File(dir, "$projectId.bin")

    companion object {
        internal const val DIRECTORY = "projects/env"
        internal const val KEY_ALIAS = "mika-project-env"

        internal fun isEnvironmentFile(relativePath: String): Boolean =
            relativePath.startsWith("$DIRECTORY/") && relativePath.endsWith(".bin") &&
                ProjectStore.isValidId(relativePath.removePrefix("$DIRECTORY/").removeSuffix(".bin"))

        /**
   * The text in the edit box is parsed into variables: each line is `name=value`, blank lines and lines starting with `#` are skipped, the blanks on both sides of the name are removed, and the values ​​are retained as they are. remain。
   * If a line is illegal, a failure will be returned. The message is the line number of that line (starting from 1)。
         */
        fun parse(text: String): Result<Map<String, String>> = runCatching {
            val out = LinkedHashMap<String, String>()
            text.lines().forEachIndexed { i, line ->
                if (line.isBlank() || line.trimStart().startsWith("#")) return@forEachIndexed
                val eq = line.indexOf('=')
                val name = if (eq > 0) line.substring(0, eq).trim() else ""
                require(ProcRunner.isAllowedEnvName(name)) { (i + 1).toString() }
                out[name] = line.substring(eq + 1)
            }
            out
        }

        fun format(vars: Map<String, String>): String = vars.entries.joinToString("\n") { "${it.key}=${it.value}" }
    }
}
