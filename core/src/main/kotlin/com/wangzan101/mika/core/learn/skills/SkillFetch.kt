package com.wangzan101.mika.core.learn.skills

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 *Turn various sources into a file tree ([SkillTree]) and hand it over to [SkillDiscovery]:
 *GitHub(`owner/repo`, `owner/repo@tag`, `github.com/o/r`, `/tree/<ref>/<path>`, `/blob/<ref>/<path>`, raw link)
 *First ask the API to get the commit, and then download the zip of the entire warehouse from codeload; any https link can identify zip (including `.skill` exported by Claude), tar.gz, and single md by content.;
 * The locally selected file and the pasted full text are directly converted into a tree. [http] (with Mika's network proxy settings) given by the network caller.
 */
class SkillFetch(private val http: OkHttpClient) {
    data class Fetched(val tree: Map<String, ByteArray>, val focus: String, val origin: SkillOrigin)

    data class GitHubRef(val owner: String, val repo: String, val ref: String?, val path: String)

    /**[source] is a link or `owner/repo`; [IllegalArgumentException] is thrown if it is not recognized, and [IOException] is thrown if the download fails.*/
    fun fetch(source: String, now: Long, kind: String? = null): Fetched {
        val s = source.trim()
        github(s)?.let { return fetchGitHub(it, now, kind) }
        require(s.startsWith("https://") || s.startsWith("http://")) { "unsupported source" }
        val bytes = download(s, MAX_DOWNLOAD)
        val name = s.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
        return fromBytes(name, bytes, now, kind ?: SkillOrigin.KIND_URL, url = s)
    }

    /**Local files, shared files, and conversation attachments: identify zip and tar.gz by content, otherwise treat them as Markdown.*/
    fun fromBytes(name: String, bytes: ByteArray, now: Long, kind: String, url: String? = null): Fetched {
        val tree = unpack(bytes) ?: mapOf((name.takeIf { it.endsWith(".md", true) || it.endsWith(".mdc", true) } ?: ImportCandidate.SKILL_FILE) to bytes)
        return Fetched(tree, "", SkillOrigin(kind = kind, url = url ?: name, importedAt = now))
    }

    /**Pasted full text.*/
    fun fromText(text: String, now: Long, kind: String = SkillOrigin.KIND_PASTE): Fetched =
        Fetched(mapOf(ImportCandidate.SKILL_FILE to text.toByteArray(Charsets.UTF_8)), "", SkillOrigin(kind = kind, importedAt = now))

    /**A local folder: relative path → content.*/
    fun fromFolder(name: String, files: Map<String, ByteArray>, now: Long): Fetched =
        Fetched(files.filterKeys(SkillTree::safe), "", SkillOrigin(kind = SkillOrigin.KIND_FOLDER, url = name, importedAt = now))

    /**The current commit of the upstream (used for checking updates); if it is not a GitHub source or cannot be found, it is null.*/
    fun latestCommit(origin: SkillOrigin): String? {
        val g = origin.url?.let(::github) ?: return null
        return runCatching { commitOf(g.owner, g.repo, origin.ref ?: defaultBranch(g.owner, g.repo)) }.getOrNull()
    }

    private fun fetchGitHub(g: GitHubRef, now: Long, kind: String?): Fetched {
        val ref = g.ref ?: runCatching { defaultBranch(g.owner, g.repo) }.getOrNull()
        val commit = runCatching { commitOf(g.owner, g.repo, ref ?: "HEAD") }.getOrNull()
        val zip = download("https://codeload.github.com/${g.owner}/${g.repo}/zip/${commit ?: ref ?: "HEAD"}", MAX_DOWNLOAD)
        val tree = unpack(zip) ?: throw IOException("not a zip archive")
        val root = stripRoot(tree)
        //When raw / blob points to SKILL.md, take the directory where it is located (together with attachments), and when pointing to other files, it will be that copy.
        val focus = g.path.trim('/').let { p -> if (p.substringAfterLast('/').equals(ImportCandidate.SKILL_FILE, true)) p.substringBeforeLast('/', "") else p }
        return Fetched(root, focus, SkillOrigin(
            kind = kind ?: SkillOrigin.KIND_GITHUB, url = "https://github.com/${g.owner}/${g.repo}", ref = ref, commit = commit, importedAt = now,
        ))
    }

    private fun defaultBranch(owner: String, repo: String): String {
        val doc = Json.parseToJsonElement(get("https://api.github.com/repos/$owner/$repo", "application/vnd.github+json", 256 * 1024).decodeToString()) as JsonObject
        return (doc["default_branch"] as? JsonPrimitive)?.contentOrNull ?: throw IOException("no default branch")
    }

    private fun commitOf(owner: String, repo: String, ref: String): String =
        get("https://api.github.com/repos/$owner/$repo/commits/$ref", "application/vnd.github.sha", 1024).decodeToString().trim()
            .takeIf { SHA.matches(it) } ?: throw IOException("no commit")

    private fun download(url: String, limit: Long): ByteArray = get(url, null, limit)

    private fun get(url: String, accept: String?, limit: Long): ByteArray {
        val req = Request.Builder().url(url).header("User-Agent", "Mika").apply { accept?.let { header("Accept", it) } }.build()
        return http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            val src = r.body?.source() ?: throw IOException("empty response")
            if (src.request(limit + 1)) throw IOException("too large")
            src.readByteArray()
        }
    }

    companion object {
        const val MAX_DOWNLOAD = 64L shl 20
        /**The upper limit of the entire tree after unlocking (a warehouse may have hundreds of skills, each with [SkillTree.MAX_BYTES]).*/
        const val MAX_UNPACKED = 200L shl 20
        const val MAX_ENTRIES = 20_000
        private val SHA = Regex("[0-9a-f]{40}")
        private val OWNER_REPO = Regex("([A-Za-z0-9][A-Za-z0-9-]{0,38})/([A-Za-z0-9_.-]{1,100}?)(?:\\.git)?(?:@(\\S+))?")
        private val SKIP = setOf("node_modules", ".git", "__pycache__", ".venv", "venv")

        /**
   *Identifiles the GitHub source; is not null. Package download (`/archive/<ref>.zip`, `/archive/refs/tags/<tag>.tar.gz`) according to the warehouse, bring the ref;
   *Publish attachments (`/releases/download/<tag>/<file>`, `/releases/latest/download/<file>`) with http(s):// are null and can be downloaded via normal links.file>`) are null and can be downloaded via normal links.
         */
        fun github(source: String): GitHubRef? {
            val s = source.trim().removeSuffix("/")
            OWNER_REPO.matchEntire(s)?.let { m -> return GitHubRef(m.groupValues[1], m.groupValues[2], m.groupValues[3].ifEmpty { null }, "") }
            val u = s.removePrefix("https://").removePrefix("http://").removePrefix("www.")
            val parts = u.substringBefore('?').substringBefore('#').split('/')
            return when (parts.firstOrNull()) {
                "github.com" -> {
                    if (parts.size < 3) return null
                    val repo = parts[2].removeSuffix(".git")
                    val mode = parts.getOrNull(3)
                    val link = s.startsWith("https://") || s.startsWith("http://")
                    val sub = parts.drop(4)
                    if (mode == "tree" || mode == "blob") GitHubRef(parts[1], repo, parts.getOrNull(4), parts.drop(5).joinToString("/"))
                    else if (mode == "archive") GitHubRef(parts[1], repo, sub.drop(if (sub.firstOrNull() == "refs") 2 else 0).joinToString("/")
                        .removeSuffix(".zip").removeSuffix(".tar.gz").ifEmpty { null }, "")
                    else if (link && mode == "releases" && (sub.firstOrNull() == "download" || sub.take(2) == listOf("latest", "download"))) null
                    else GitHubRef(parts[1], repo, null, "")
                }
                "raw.githubusercontent.com" -> if (parts.size < 5) null
                    else GitHubRef(parts[1], parts[2], parts[3].takeIf { it != "refs" } ?: parts.getOrNull(5), parts.drop(if (parts[3] == "refs") 6 else 4).joinToString("/"))
                else -> null
            }
        }

        /**zip or tar.gz into a tree; neither is null. Only take ordinary files, skip node_modules, .git, and discard unsafe paths.*/
        fun unpack(bytes: ByteArray): Map<String, ByteArray>? = when {
            bytes.size > 3 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() -> unzip(bytes)
            bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte() -> untar(GzipCompressorInputStream(ByteArrayInputStream(bytes)))
            else -> null
        }

        private fun unzip(bytes: ByteArray): Map<String, ByteArray> {
            val out = LinkedHashMap<String, ByteArray>()
            var total = 0L
            ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    if (e.isDirectory) continue
                    val name = e.name.replace('\\', '/').removePrefix("./")
                    if (!SkillTree.safe(name) || name.split('/').any { it in SKIP } || name.startsWith("__MACOSX/")) continue
                    val data = readLimited(z, MAX_UNPACKED - total)
                    total += data.size
                    out[name] = data
                    if (out.size > MAX_ENTRIES) throw IOException("too many files")
                }
            }
            return out
        }

        private fun untar(input: InputStream): Map<String, ByteArray> {
            val out = LinkedHashMap<String, ByteArray>()
            var total = 0L
            TarArchiveInputStream(input).use { t ->
                while (true) {
                    val e = t.nextEntry ?: break
                    if (!e.isFile) continue
                    val name = e.name.removePrefix("./")
                    if (!SkillTree.safe(name) || name.split('/').any { it in SKIP }) continue
                    val data = readLimited(t, MAX_UNPACKED - total)
                    total += data.size
                    out[name] = data
                    if (out.size > MAX_ENTRIES) throw IOException("too many files")
                }
            }
            return out
        }

        private fun readLimited(input: InputStream, left: Long): ByteArray {
            val buf = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            var n = 0L
            while (true) {
                val r = input.read(chunk)
                if (r < 0) break
                n += r
                if (n > left) throw IOException("archive too large")
                buf.write(chunk, 0, r)
            }
            return buf.toByteArray()
        }

        /**Remove the outer layer of GitHub zip `repo-<sha>/`.*/
        fun stripRoot(tree: Map<String, ByteArray>): Map<String, ByteArray> {
            val first = tree.keys.firstOrNull()?.substringBefore('/', "") ?: return tree
            if (first.isEmpty() || tree.keys.any { !it.startsWith("$first/") }) return tree
            return tree.mapKeys { it.key.removePrefix("$first/") }
        }
    }
}
