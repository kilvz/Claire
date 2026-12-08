package com.wangzan101.mika.core

import com.wangzan101.mika.core.assembly.knownToolNames
import com.wangzan101.mika.core.frontdesk.DeskToolSet
import com.wangzan101.mika.core.frontdesk.DeskTools
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The docs and the code must not drift apart: file paths, Kotlin class names and tool names wrapped in backticks in the docs must really exist in the repo.
 * Scope: README.md, every .md under docs/ (including the per-language READMEs in docs/readme/), eval/README.md, tools/sandbox/README.md.
 * Also, these same docs must not hard-code counts of things that change (how many built-in knowledge entries, tools, providers or eval tasks), see [docsDoNotHardCodeCounts].
 *
 * Only the form "the whole backticked span is one identifier" is checked; none of the following are checked (these are rules, not a whitelist):
 *  - fenced code blocks (```) are skipped as a whole; an inline backticked span containing whitespace is a command or code fragment;
 *  - spans containing < > * … { } ( ) = : " ' $ , ; | # are placeholders, wildcards, calls, key/value pairs or example values;
 *  - spans starting with / or ~ are device or system paths, and ones containing :// are URLs;
 *  - paths: for ones containing /, only check when the first segment is a directory or file that really exists at the repo root (`files/sandbox/rootfs`, `read/system` and the like are runtime artifacts or category names);
 *    for ones without /, only check code-like extensions (kt, py, xml, etc.); json, md, txt and the like are usually runtime artifacts;
 *    when checking: it exists directly under the root, or it is the "module/package path/file" shorthand (`app/task/X.kt`), or the middle is elided with ... (`core/.../X.kt`), or the short file name appears anywhere in the repo;
 *  - class names: upper camel case with at least two uppercase letters (a word like `Claire` does not count as a class); the core and app sources (tests included) must have a class/object/interface/typealias
 *    declaration, a top-level function declaration, or a file of the same name; classes imported from packages outside this repo (Android, JDK, library classes) are not this repo's concern;
 *    a display name that appears as a string literal in the sources (such as the provider name `DeepSeek`) is not a class either, see [displayNames];
 *  - tool names: only check snake_case whose first segment is the first segment of an existing tool name (parameter names like `max_seconds` are not checked), against [knownToolNames],
 *    which is the list at the tool registry, not a golden snapshot; Android string resource names (`R.string.*`, such as `settings_all_ready_detail`)
 *    look like tool names but are not tools, see [stringResourceNames], not checked.
 */
class DocsConsistencyTest {
    private val root = File("..").canonicalFile
    private val skipDirs = setOf("build", ".gradle", ".git", ".kotlin", ".idea", "reference", "dist", ".claude", ".omc", "node_modules")

    private val repoFiles: List<String> by lazy {
        root.walkTopDown().onEnter { it.name !in skipDirs }.filter { it.isFile }
            .map { it.relativeTo(root).invariantSeparatorsPath }.toList()
    }
    private val repoFileNames: Set<String> by lazy { repoFiles.map { it.substringAfterLast('/') }.toSet() }
    private val repoDirs: List<String> by lazy {
        root.walkTopDown().onEnter { it.name !in skipDirs }.filter { it.isDirectory && it != root }
            .map { it.relativeTo(root).invariantSeparatorsPath }.toList()
    }

    private val sourceFiles: List<File> by lazy {
        listOf("core/src", "app/src").map { File(root, it) }.filter { it.isDirectory }
            .flatMap { d -> d.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.toList() }
    }
    private val sourceText: String by lazy { sourceFiles.joinToString("\n") { it.readText() } }
    private val sourceNames: Set<String> by lazy { sourceFiles.map { it.nameWithoutExtension }.toSet() }

    /** 源码里 class/object/interface/typealias 声明过的名字。先扫一遍成集合,不为每个类名重扫整份源码。 */
    private val declaredNames: Set<String> by lazy {
        Regex("""\b(?:class|object|interface|typealias)\s+(\w+)\b""").findAll(sourceText).map { it.groupValues[1] }.toSet()
    }

    /** 从本仓库以外的包导入过的名字:`import a.b.C.D` 里第一段以后的每一段(C、D)。 */
    private val outsideImportNames: Set<String> by lazy {
        Regex("""(?m)^import\s+(?!com\.wangzan101\.mika\.)([\w.]+)""").findAll(sourceText)
            .flatMap { it.groupValues[1].split('.').drop(1) }.filter { it.isNotEmpty() }.toSet()
    }

    private fun docs(): List<File> {
        val list = mutableListOf(File(root, "README.md"), File(root, "eval/README.md"), File(root, "tools/sandbox/README.md"))
        File(root, "docs").takeIf { it.isDirectory }?.walkTopDown()?.filter { it.isFile && it.extension == "md" }?.let { list += it }
        return list.filter { it.isFile }
    }

    /** Strip fenced code blocks, then collect the contents of every inline backticked span. */
    private fun spans(text: String): List<String> {
        var fenced = false
        val prose = text.lines().filter { line ->
            if (line.trimStart().startsWith("```")) { fenced = !fenced; false } else !fenced
        }.joinToString("\n")
        return Regex("`([^`\n]+)`").findAll(prose).map { it.groupValues[1].trim() }.toList()
    }

    private val notIdentifier = Regex("""[\s<>*…{}()=:"'$,;|#]""")
    private val pathExtensions = setOf("kt", "kts", "java", "md", "json", "xml", "txt", "yml", "yaml", "gradle", "toml", "properties", "py", "sh", "js", "html", "pro", "aidl", "cpp", "h")
    private val tool = Regex("""[a-z][a-z0-9]*(_[a-z0-9]+)+""")
    // 状态码不是模型工具名,即使其前缀与工具相同;微信消息里的字段名、评测题的核对项类型(eval/README.md)也一样(不是发给模型的工具)。
    private val nonToolNames = setOf("copy_not_found", "copy_not_opened", "task_progress", "image_item", "miniapp_has")

    /**
     * Tools the front desk (chat, calls) registers for the model: defined in [DeskTools], not in the Agent's tool table; when the docs mention them, treat them as really existing.
     * Also add `mika_request` from the earlier call design draft: it has since been replaced by these tools once the front desk shipped; the draft records the plan of that time, so leave it unchanged.
     */
    private val sessionToolNames: Set<String> =
        DeskToolSet.entries.flatMap(DeskTools::specs).map { it["name"]!!.jsonPrimitive.content }.toSet() + "mika_request"
    private val classLike = Regex("""[A-Z][A-Za-z0-9]*""")

    private val toolNames: Set<String> by lazy { knownToolNames() }
    private val toolPrefixes: Set<String> by lazy { toolNames.map { it.substringBefore('_') }.toSet() }

    /**
     * Names of the computer/remote API, not tool names exposed to the model. `mika_` is now the prefix of our own tools,
     * so these remote call names in the docs can no longer pass automatically by "unknown prefix"; list them one by one.
     */
    /** 电脑经 MCP 调的工具名:从 core/mcp 源码里的 `"mika_…"` 字面量取,新增工具不用再回来登记。 */
    private val mcpToolNames: Set<String> by lazy {
        File(root, "core/src/main/kotlin/com/wangzan101/mika/core/mcp").walkTopDown().filter { it.extension == "kt" }
            .flatMap { Regex("\"(mika_[a-z_]+)\"").findAll(it.readText()).map { m -> m.groupValues[1] } }.toSet()
    }

    private val remoteApiNames: Set<String> by lazy {
        mcpToolNames + setOf(
            // 电脑侧控制 API 的名字(不是发给模型的工具);`task_` 因 task_memory_* 成了工具前缀后也要逐个列出。
            "task_steer", "task_id", "task_recovery", "task_files", "task_interrupted", "task_result_v2",
        )
    }

    private fun isPath(s: String): Boolean =
        !s.startsWith("/") && !s.startsWith("~") && "://" !in s &&
            ('/' in s || s.substringAfterLast('.', "").let { it in pathExtensions && s.length > it.length + 1 })

    /** What these docs describe are things that only exist while the app runs (directories and files on the device), not in the repo; spell out the reason for each. */
    private val runtimeOnly = mapOf(
        "eval/logged-in.txt" to "manual eval login marker, kept in the app's external files directory on the device, not in the repo",
        "usb-start.sh" to "the phone assistant start script is written by the app to the device's external files directory, not in the repo",
        "connect-computer.sh" to "the computer connection script is written by the app to the device's external files directory, not in the repo",
    )

    /** Only paths that start with a top-level directory or file that really exists under the repo root, and code-like short file names, point at something in the repo; the rest are runtime artifacts or relative notations. */
    private val topLevel: Set<String> by lazy { File(root, ".").list().orEmpty().filter { it !in skipDirs }.toSet() }
    private val codeExtensions = setOf("kt", "kts", "java", "py", "sh", "gradle", "xml", "aidl", "cpp", "h")

    private fun pathExists(rel: String): Boolean {
        val clean = rel.removePrefix("./").trimEnd('/')
        if (clean.isEmpty() || clean in runtimeOnly) return true
        // 经过 build/、dist/ 这类目录的是构建产物,不在仓库里,不核对;
        // 不能拿磁盘上有没有来判断,否则本机编译过就通过、CI 的干净检出就失败
        if (clean.split('/').any { it in skipDirs }) return true
        val dir = rel.endsWith("/")
        // The "..." elision form: the head is a real directory prefix, the tail is the end of some file path (the extension may be left off)
        if ("..." in clean) {
            val head = clean.substringBefore("...").trimEnd('/')
            val tail = clean.substringAfterLast("...").trimStart('/')
            return repoFiles.any { f -> f.startsWith(head) && (f.endsWith("/$tail") || f.substringBeforeLast('.').endsWith("/$tail")) }
        }
        if ('/' !in clean) {
            return if (clean.substringAfterLast('.', "") in codeExtensions) clean in repoFileNames else true
        }
        val first = clean.substringBefore('/')
        if (first !in topLevel) return true
        if (File(root, clean).exists()) return true
        // The "module/package path/file" shorthand (e.g. app/task/X.kt means app/src/main/java/.../task/X.kt): any path under the module that ends with the remainder matches
        val rest = clean.substringAfter('/')
        return if (dir) repoDirs.any { it.startsWith("$first/") && (it.endsWith("/$rest")) }
        else repoFiles.any { it.startsWith("$first/") && it.endsWith("/$rest") }
    }

    private fun classExists(name: String): Boolean =
        name in sourceNames || name in declaredNames

    private fun importedFromOutside(name: String): Boolean = name in outsideImportNames

    /**
     * A display name that appears as a string literal in the sources is not a class: provider/brand names (such as `DeepSeek`
     * shown on the settings screen) appear only in UI text; the docs mentioning one assert that this text exists, not that a class is referenced.
     */
    private val displayNames = setOf("DeepSeek")

    /**
     * Android string resource names (`R.string.*`): underscore-joined resource names like `settings_all_ready_detail`
     * and `phone_repair_sub` often have a first segment that collides with a tool prefix (`settings`, `phone`), but they are not model tools.
     * Checked against the name declared in strings*.xml in each values directory under app/src/main/res.
     */
    private val stringResourceNames: Set<String> by lazy {
        File(root, "app/src/main/res").walkTopDown()
            .filter { it.isFile && it.extension == "xml" && it.name.startsWith("strings") }
            .flatMap { Regex("""name="([^"]+)"""").findAll(it.readText()).map { m -> m.groupValues[1] } }
            .toSet()
    }

    private fun problems(doc: File): List<String> {
        val rel = doc.relativeTo(root).invariantSeparatorsPath
        return spans(doc.readText()).distinct().mapNotNull { s ->
            if (notIdentifier.containsMatchIn(s)) return@mapNotNull null
            when {
                isPath(s) -> if (pathExists(s)) null else "$rel: path `$s` not found in the repo"
                tool.matches(s) -> if (s in remoteApiNames || s in nonToolNames || s in sessionToolNames || s in stringResourceNames || s.substringBefore('_') !in toolPrefixes || s in toolNames) null else "$rel: tool name `$s` is not one of the existing tools"
                classLike.matches(s) && s.count { it.isUpperCase() } >= 2 && s.any { it.isLowerCase() } ->
                    if (classExists(s) || importedFromOutside(s) || s in displayNames) null else "$rel: class name `$s` not found in core/app sources"
                else -> null
            }
        }
    }

    /**
     * Things that change must not be pinned to a fixed count: phrasings like "18 apps", "60+ tools" or "128 eval tasks" (in Chinese, a numeral plus a measure word) go stale as soon as content is added.
     * To list things, use the generated sections in the README (`./gradlew updateReadme`); if a line really must state a count, append [countOk] to it and say why.
     */
    private val hardCount = Regex(
        """\d+\s*多?\s*(份|个|道|家)\s*(内置)?\s*(App|app|网站|站点|技能|工具|服务商|预设|(真机)?评测题)""" +
            """|\b\d+\+?\s+(built-in\s+)?(apps?|websites?|sites?|skills?|tools?|providers?|presets?|(on-device\s+)?eval\s+tasks?)\b""",
        RegexOption.IGNORE_CASE,
    )
    private val countOk = "<!-- count-ok -->"

    @Test fun docsDoNotHardCodeCounts() {
        val bad = docs().flatMap { doc ->
            val rel = doc.relativeTo(root).invariantSeparatorsPath
            doc.readLines().withIndex().filter { (_, line) -> countOk !in line && hardCount.containsMatchIn(line) }
                .map { (i, line) -> "$rel:${i + 1}: 「${hardCount.find(line)!!.value}」" }
        }
        assertTrue("docs hard-code counts that change; use wording without a count (use README's generated sections for lists):\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun countPatternCatchesTypicalWording() {
        listOf("18 份 App", "12 份网站", "4 份技能", "60 多个工具", "128 道真机评测题", "7 家服务商",
            "18 apps", "12 websites", "4 skills", "60 tools", "60+ tools", "7 providers", "18 built-in apps", "128 eval tasks").forEach {
            assertTrue(it, hardCount.containsMatchIn(it))
        }
        listOf("最多 3 条知识", "一次最多 9 个", "每个任务最多 3 份,关联的技能",
            "Android 13 and later", "python3 tools/x.py", "up to 3 notes", "arm64 devices").forEach {
            assertTrue(it, !hardCount.containsMatchIn(it))
        }
    }

    @Test fun inputsAreFound() {
        assertTrue("repo root not found (the working directory should be core/)", File(root, "settings.gradle.kts").isFile)
        assertTrue("no docs found", docs().size >= 5)
        assertTrue(toolNames.contains("knowledge_read"))
        assertTrue(classExists("ToolDef"))
        // Front-desk tools (registered for both chat and calls) count as existing when mentioned in the docs
        assertTrue(sessionToolNames.containsAll(listOf("dispatch_task", "add_to_task", "answer_task", "cancel_task", "ask_owner")))
        assertTrue(spans(docs().joinToString("\n") { it.readText() }).size > 50)
    }

    @Test fun buildOutputsAreNotCheckedAgainstTheDisk() {
        // 本机编译过和 CI 干净检出的结果要一样:构建产物的路径一律不核对,真的源码路径照样核对
        listOf("app/build/outputs/apk/release/", "core/build/reports/tests/repoTest/index.html", "app/build/nope.apk").forEach {
            assertTrue(it, pathExists(it))
        }
        assertTrue(pathExists("app/build.gradle.kts"))
        assertTrue(!pathExists("app/src/main/java/NoSuchFile.kt"))
    }

    @Test fun docsMentionOnlyThingsThatExist() {
        // Implementation plans intentionally name files and classes that later tasks will create.
        val bad = docs().filterNot {
            it.relativeTo(root).invariantSeparatorsPath.startsWith("docs/design/plans/")
        }.flatMap(::problems)
        assertTrue("docs mention things that are not in the repo:\n" + bad.joinToString("\n"), bad.isEmpty())
    }
}
