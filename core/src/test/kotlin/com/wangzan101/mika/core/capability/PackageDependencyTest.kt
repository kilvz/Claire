package com.wangzan101.mika.core.capability

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Dependency direction: capability → core; core references no capability, and capabilities do not reference each other; only the assembly layer knows several capabilities at once.
 * The tool engine (core/tool) does not reference UI state (core/screen/uistate): UI state belongs to the capabilities that have a UI, and the engine only uses it through SurfaceLayer.
 * Directories of capabilities under cap/ in App likewise do not reference each other (except the corresponding capability packages in core); App's capability layer also does not reference UI or other business features.
 * Computer connection: core/mcp (JSON-RPC adapter) depends on core/remote (gateway, task service, phone tools), and core/remote does not reference core/mcp.
 * Checked by imports and fully qualified names in the source; whole-line comments are not counted.
 */
class PackageDependencyTest {
    private val core = File("src/main/kotlin/com/wangzan101/mika/core")
    private val app = File("../app/src/main/java/com/wangzan101/mika")
    private val ref = Regex("""com\.wangzan101\.mika\.(core\.)?(cap\.([a-z0-9_]+)|assembly|screen\.uistate)\b""")

    private class Use(val file: File, val line: Int, val text: String, val target: String)

    /** The capability packages and assembly layer referenced by sources under [root] ([Use.target] is something like cap.<capability> or core.assembly). */
    private fun uses(root: File): List<Use> = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
        f.readLines().asSequence().mapIndexedNotNull { i, line ->
            val t = line.trim()
            if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || t.startsWith("package ")) null else Triple(i, line, t)
        }.flatMap { (i, line, _) ->
            ref.findAll(line).map { m -> Use(f, i + 1, line.trim(), (m.groupValues[1] + m.groupValues[2]).removeSuffix(".")) }
        }.toList()
    }.toList()

    /** The capability directory name that contains [f]; null if it is not under cap/. */
    private fun capOf(root: File, f: File): String? {
        val rel = f.relativeTo(root).invariantSeparatorsPath
        return if (rel.startsWith("cap/")) rel.removePrefix("cap/").substringBefore('/') else null
    }

    private fun report(bad: List<Use>, root: File) = bad.joinToString("\n") { "${it.file.relativeTo(root)}:${it.line}: ${it.text}" }

    @Test fun sourcesAreFound() {
        assertTrue("cannot find the source directory (the working directory should be core/)", core.isDirectory && File(core, "cap").isDirectory)
    }

    @Test fun coreDoesNotKnowCapabilities() {
        val bad = uses(core).filter { u ->
            val rel = u.file.relativeTo(core).invariantSeparatorsPath
            !rel.startsWith("cap/") && !rel.startsWith("assembly/") && (u.target.startsWith("core.cap.") || u.target == "core.assembly")
        }
        assertTrue("core references the capability or assembly layer:\n" + report(bad, core), bad.isEmpty())
    }

    @Test fun toolEngineDoesNotKnowInterfaceState() {
        val bad = uses(core).filter { u -> u.file.relativeTo(core).invariantSeparatorsPath.startsWith("tool/") && u.target == "core.screen.uistate" }
        assertTrue("the tool engine references UI state:\n" + report(bad, core), bad.isEmpty())
    }

    @Test fun capabilitiesDoNotKnowEachOther() {
        val bad = uses(core).filter { u ->
            val own = capOf(core, u.file) ?: return@filter false
            u.target == "core.assembly" || (u.target.startsWith("core.cap.") && u.target != "core.cap.$own")
        }
        assertTrue("capabilities reference each other, or reference the assembly layer:\n" + report(bad, core), bad.isEmpty())
    }

    @Test fun remoteDoesNotKnowMcp() {
        val mcp = Regex("""com\.wangzan101\.mika\.core\.mcp\b""")
        val bad = File(core, "remote").walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().mapIndexedNotNull { i, line ->
                val t = line.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || !mcp.containsMatchIn(line)) null
                else "${f.relativeTo(core)}:${i + 1}: $t"
            }
        }.toList()
        assertTrue("core/remote 引用了 core/mcp(MCP 经 ProtocolEndpoint 挂进来):\n" + bad.joinToString("\n"), bad.isEmpty())
    }

    @Test fun appCapabilitiesDoNotKnowEachOther() {
        if (!File(app, "cap").isDirectory) return
        val bad = uses(app).filter { u ->
            val own = capOf(app, u.file) ?: return@filter false
            val other = u.target.removePrefix("core.").removePrefix("cap.")
            u.target.contains("cap.") && other != own
        }
        assertTrue("capability directories in the app reference each other:\n" + report(bad, app), bad.isEmpty())
    }

    /** Packages the App capability layer (cap/) may use: core, the capabilities themselves, resources and build info, the App itself, logging, i18n, media, settings, device, plus the entry package reserved for manifest components. */
    private val capAllowed = setOf(
        "cap", "core", "R", "BuildConfig", "MikaApp", "diag", "i18n", "media", "settings", "device", "shell",
        "a11y", "assist", "sandbox", "setup", "web", "ui.theme",
    )
    private val appRef = Regex("""com\.wangzan101\.mika\.([A-Za-z_][A-Za-z0-9_]*(?:\.[a-z][a-z0-9_]*)*)""")

    /**
     * The App capability layer (cap/) must not depend back on UI or other business features: it does not reference ui/ (except the shared ui.theme) or any feature's ui subpackage (e.g. settings.ui),
     * nor does it reference the conversation, call, task, tutorial, capsule, or takeover feature packages. What it needs from upper layers is injected by those layers (constructor params, callbacks) or registered with the capability layer
     * (e.g. ScreenAccessibility.addEventListener); to open the main screen, use the component name (SystemIntents.MAIN_PAGE_CLASS). Component names inside strings do not count.
     */
    @Test fun appCapabilitiesDoNotKnowFeatures() {
        val cap = File(app, "cap")
        if (!cap.isDirectory) return
        val bad = cap.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { f ->
            f.readLines().asSequence().mapIndexedNotNull { i, line ->
                val t = line.trim()
                if (t.startsWith("//") || t.startsWith("*") || t.startsWith("/*") || t.startsWith("package ")) return@mapIndexedNotNull null
                val code = t.replace(Regex(""""(?:[^"\\]|\\.)*""""), "\"\"").substringBefore("//")
                appRef.findAll(code).map { it.groupValues[1] }.firstOrNull { path ->
                    val parts = path.split('.')
                    val allowed = if (parts[0] == "ui") path == "ui.theme" || path.startsWith("ui.theme.") else parts[0] in capAllowed && "ui" !in parts
                    !allowed
                }?.let { "${f.relativeTo(app)}:${i + 1}: $t" }
            }.toList()
        }.toList()
        assertTrue(
            "App 的能力层(cap/)引用了界面或别的业务功能。能力层在下、功能在上:要用上层的东西改成由上层注入(构造参数、回调)" +
                "或向能力层注册;文案、纯数据类挪到能力层或 core;打开界面按组件名。可用的包见 capAllowed。\n" + bad.joinToString("\n"),
            bad.isEmpty(),
        )
    }
}
