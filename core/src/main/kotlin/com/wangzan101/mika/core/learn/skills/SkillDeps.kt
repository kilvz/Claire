package com.wangzan101.mika.core.learn.skills

import com.wangzan101.mika.core.learn.knowledge.ScriptEntry

/**
 *What are the requirements for imported skills to work well: Scan the script when importing (shebang, Python import, requirements.txt, package.json, JS require/import)
 *With the commands mentioned in the text, generate this skill's own script list (written in the sandbox synchronization copy, the original text remains unchanged)。
 *The dependencies are written as `apk:<package>`, `py:<pip name>=<import name>`, `npm:<package>`; they are reinstalled by [installScript] when running the script for the first time.。
 */
object SkillDeps {
    private const val PYTHON = "/usr/bin/python3"
    private const val NODE = "/usr/bin/node"
    private const val BASH = "/bin/bash"
    private const val SH = "/bin/sh"
    /**The npm package is here: You will find it when you look up node_modules in the skill directory (both CommonJS and ESM recognize it).*/
    const val NODE_PREFIX = "/opt/mika"

    /**Scripts in the skills directory → Interpreter; not Script is null.*/
    fun interpreter(rel: String, bytes: ByteArray): String? {
        val ext = rel.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        val shebang = bytes.take(200).toByteArray().decodeToString().lineSequence().firstOrNull()?.takeIf { it.startsWith("#!") }.orEmpty()
        return when {
            ext == "py" -> PYTHON
            ext == "js" || ext == "mjs" || ext == "cjs" -> NODE
            ext == "bash" -> BASH
            ext == "sh" -> if ("bash" in shebang) BASH else SH
            shebang.isEmpty() -> null
            "python" in shebang -> PYTHON
            "node" in shebang -> NODE
            "bash" in shebang -> BASH
            shebang.endsWith("/sh") || shebang.endsWith(" sh") -> SH
            else -> null
        }
    }

    /**List of scripts to import skills: one for each script, and dependencies on the entire skill (whichever one is run for the first time must be completed first).*/
    fun manifest(markdown: String, files: Map<String, ByteArray>): List<ScriptEntry> {
        val scripts = files.filter { (rel, _) -> rel.split('/').none { it == "node_modules" || it == "__pycache__" } }
            .mapNotNull { (rel, bytes) -> interpreter(rel, bytes)?.let { rel to it } }
        if (scripts.isEmpty()) return emptyList()
        val needs = needs(markdown, files, scripts.map { it.second }.toSet())
        return scripts.sortedBy { it.first }.map { (rel, interp) ->
            ScriptEntry(file = rel, runnable = true, needs = needs, interpreter = interp)
        }
    }

    fun needs(markdown: String, files: Map<String, ByteArray>, interpreters: Set<String>): List<String> {
        val out = linkedSetOf<String>()
        if (BASH in interpreters) out += "apk:bash"
        val localPy = files.keys.flatMap { k -> k.split('/').let { parts -> listOf(parts.last().removeSuffix(".py")) + parts.dropLast(1) } }.toSet()
        for ((rel, bytes) in files) {
            val text by lazy { bytes.decodeToString() }
            val name = rel.substringAfterLast('/').lowercase()
            when {
                name == "requirements.txt" -> text.lines().map { it.substringBefore('#').trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("-") }.forEach { out += "py:$it" }
                name == "package.json" -> PKG_DEPS.findAll(text.substringAfter("\"dependencies\"", "").substringBefore('}'))
                    .forEach { out += "npm:${it.groupValues[1]}" }
                rel.endsWith(".py") -> PY_IMPORT.findAll(text).map { it.groupValues[1] }
                    .filter { it !in PY_STDLIB && it !in localPy }.forEach { m -> out += "py:${PIP_NAMES[m] ?: m}=$m" }
                rel.endsWith(".js") || rel.endsWith(".mjs") || rel.endsWith(".cjs") -> JS_IMPORT.findAll(text)
                    .map { it.groupValues[1].ifEmpty { it.groupValues[2] } }
                    .filter { !it.startsWith(".") && !it.startsWith("/") && !it.startsWith("node:") }
                    .map { if (it.startsWith("@")) it.split('/').take(2).joinToString("/") else it.substringBefore('/') }
                    .filter { it !in NODE_BUILTINS }.forEach { out += "npm:$it" }
            }
            if (interpreter(rel, bytes) != null) commands(text, out) else if (rel.endsWith(".md")) commands(code(text), out)
        }
        commands(code(markdown), out)
        //The same Python library will come in from both import and pip install (`py:x=x` and `py:x`): leave the one with the import name
        val py = out.filter { it.startsWith("py:") }.groupBy { pipBase(it.removePrefix("py:")).lowercase() }
        val drop = py.values.flatMap { same -> (same.firstOrNull { '=' in it.removePrefix("py:").replace("==", "") } ?: same.first()).let { keep -> same - keep } }.toSet()
        return out.filter { it !in drop }
    }

    /**Code in Markdown: fenced code blocks and inline backticks (the program name mentioned casually in the text does not need to be installed).*/
    private fun code(md: String): String = buildString {
        var fence = false
        for (line in md.lines()) {
            if (line.trimStart().startsWith("```")) { fence = !fence; continue }
            if (fence) appendLine(line) else INLINE_CODE.findAll(line).forEach { appendLine(it.groupValues[1]) }
        }
    }

    private fun pipBase(spec: String) = spec.split('<', '>', '=', '!', '~', ';', '[', ' ').first().trim()

    private fun commands(text: String, out: MutableSet<String>) {
        for ((word, pkg) in COMMANDS) if (Regex("(?<![\\w/.-])" + Regex.escape(word) + "(?![\\w-])").containsMatchIn(text)) out += pkg
        PIP_INSTALL.findAll(text).flatMap { args(it.groupValues[1], PIP_VALUE_OPTIONS) }
            .filter { it.isNotEmpty() && !it.startsWith("-") && it.first().isLetter() && PKG_TOKEN.matches(it) }.forEach { out += "py:$it" }
        NPM_INSTALL.findAll(text).flatMap { args(it.groupValues[1], NPM_VALUE_OPTIONS) }
            .filter { it.isNotEmpty() && !it.startsWith("-") && (it.first().isLetter() || it.startsWith("@")) && PKG_TOKEN.matches(it) }.forEach { out += "npm:$it" }
    }

    /**Parameters of packaging command: up to `#` comment; options in [valueOptions] are skipped together with subsequent parameters (file name, address).*/
    private fun args(text: String, valueOptions: Set<String>): List<String> {
        val out = mutableListOf<String>()
        var skip = false
        for (t in text.split(Regex("\\s+"))) {
            if (t.startsWith("#")) break
            if (skip) skip = false else if (t in valueOptions) skip = true else out += t
        }
        return out
    }

    /**
     *Reinstall dependent shell scripts: skip existing ones; package index is only downloaded once, system programs and Alpine precompiled `py3-*` (no on-site compilation is required on musl) `apk add` are installed at one time,
     *For Python libraries that are not in the warehouse, use pip. When pip is required to compile, install the compilation tool first and try again; npm packages it in [NODE_PREFIX]. The missing ones are finally listed in the `MISSING:` line, exit code 3。
     */
    fun installScript(needs: List<String>): String {
        fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"
        val apk = needs.filter { it.startsWith("apk:") }.map { it.removePrefix("apk:") }
        val py = needs.filter { it.startsWith("py:") }.map { it.removePrefix("py:") }
        val npm = needs.filter { it.startsWith("npm:") }.map { it.removePrefix("npm:") }
        return buildString {
            appendLine("fail=''; want=''; pyrest=''")
            appendLine("export PIP_DISABLE_PIP_VERSION_CHECK=1 PIP_BREAK_SYSTEM_PACKAGES=1")
            //The package index is only downloaded once (after that, apk uses the local cached index); the missing system packages and the found py3-* are installed with one apk add.
            if (apk.isNotEmpty() || py.isNotEmpty()) appendLine("apk update -q >/dev/null 2>&1")
            if (apk.isNotEmpty()) appendLine("for p in ${apk.joinToString(" ", transform = ::q)}; do apk info -e \"\$p\" >/dev/null 2>&1 || want=\"\$want \$p\"; done")
            if (py.isNotEmpty()) {
                appendLine("has() { if [ -n \"\$2\" ]; then python3 -c \"import \$2\" >/dev/null 2>&1; else python3 -m pip show -q \"\$1\" >/dev/null 2>&1; fi; }")
                appendLine("for spec in ${py.joinToString(" ", transform = ::q)}; do")
                appendLine("  case \"\$spec\" in *=*) case \"\$spec\" in *==*|*'>='*|*'<='*|*'~='*|*'!='*) pip=\"\$spec\"; mod='';; *) pip=\"\${spec%=*}\"; mod=\"\${spec##*=}\";; esac;; *) pip=\"\$spec\"; mod='';; esac")
                appendLine("  base=\$(echo \"\$pip\" | sed 's/[<>=!~;\\[ ].*//')")
                appendLine("  has \"\$base\" \"\$mod\" && continue")
                appendLine("  low=\$(echo \"\$base\" | tr 'A-Z_.' 'a-z--')")
                appendLine("  for a in \"py3-\$low\" \"py3-\${low#python-}\" \${mod:+\"py3-\$mod\"}; do apk search -e \"\$a\" 2>/dev/null | grep -q \"^\$a-[0-9]\" && { want=\"\$want \$a\"; break; }; done")
                appendLine("  pyrest=\"\$pyrest \$base|\$mod|\$pip\"")
                appendLine("done")
            }
            appendLine("if [ -n \"\$want\" ]; then")
            appendLine("  echo \"installing\$want\"")
            appendLine("  apk add -q \$want >/dev/null 2>&1 || for p in \$want; do apk add -q \"\$p\" >/dev/null 2>&1 || case \"\$p\" in py3-*) ;; *) fail=\"\$fail apk:\$p\";; esac; done")
            appendLine("fi")
            if (py.isNotEmpty()) {
                appendLine("for e in \$pyrest; do")
                appendLine("  base=\${e%%|*}; r=\${e#*|}; mod=\${r%%|*}; pip=\${r#*|}")
                appendLine("  has \"\$base\" \"\$mod\" && continue")
                appendLine("  echo \"installing \$base\"")
                appendLine("  python3 -m pip install -q \"\$pip\" >/dev/null 2>&1 && continue")
                appendLine("  apk add -q build-base python3-dev musl-dev linux-headers libffi-dev >/dev/null 2>&1")
                appendLine("  python3 -m pip install -q \"\$pip\" >/dev/null 2>&1 || fail=\"\$fail py:\$base\"")
                appendLine("done")
            }
            if (npm.isNotEmpty()) {
                appendLine("mkdir -p $NODE_PREFIX")
                appendLine("for n in ${npm.joinToString(" ", transform = ::q)}; do")
                appendLine("  b=\$(echo \"\$n\" | sed 's/\\(.\\)@.*/\\1/')")
                appendLine("  [ -d \"$NODE_PREFIX/node_modules/\$b\" ] && continue")
                appendLine("  echo \"installing \$n\"; npm install --prefix $NODE_PREFIX --no-audit --no-fund --silent \"\$n\" >/dev/null 2>&1 || fail=\"\$fail npm:\$n\"")
                appendLine("done")
            }
            appendLine("[ -z \"\$fail\" ] || { echo \"MISSING:\$fail\"; exit 3; }")
        }
    }

    /**The dependency names shown to people (preview page): `apk:libreoffice` → `libreoffice`, `py:python-docx=docx` → `python-docx`.*/
    fun display(need: String): String = need.substringAfter(':').let { if (need.startsWith("py:")) pipBase(it) else it }

    private val PY_IMPORT = Regex("(?m)^[ \\t]*(?:from[ \\t]+|import[ \\t]+)([A-Za-z_]\\w*)")
    private val INLINE_CODE = Regex("`([^`]+)`")
    private val JS_IMPORT = Regex("(?:require\\(\\s*['\"]([^'\"]+)['\"]\\s*\\)|(?:^|\\s)(?:import|export)\\s[^'\"]*?from\\s*['\"]([^'\"]+)['\"])")
    private val PKG_DEPS = Regex("\"(@?[a-z0-9][\\w./-]*)\"\\s*:")
    private val PIP_INSTALL = Regex("pip3?[ \\t]+install[ \\t]+([^\\n`&|;]+)")
    /**pip install is an option followed by a parameter.*/
    private val PIP_VALUE_OPTIONS = setOf(
        "-r", "--requirement", "-c", "--constraint", "-e", "--editable", "-i", "--index-url", "--extra-index-url",
        "-f", "--find-links", "-t", "--target", "--prefix", "--root", "--trusted-host",
        "--root-user-action", "--upgrade-strategy", "--progress-bar", "--only-binary", "--no-binary", "--platform", "--implementation",
        "--abi", "--src", "--cache-dir", "--log", "--report", "--exists-action", "-C", "--config-settings", "--global-option",
    )
    /**npm install is an option followed by a parameter.*/
    private val NPM_VALUE_OPTIONS = setOf("--prefix", "-w", "--workspace", "--omit", "--loglevel", "--tag", "--registry")
    private val NPM_INSTALL = Regex("npm[ \\t]+(?:install|i)[ \\t]+(?:-g[ \\t]+)?([^\\n`&|;]+)")

    private val COMMANDS = listOf(
        "soffice" to "apk:libreoffice", "libreoffice" to "apk:libreoffice", "pandoc" to "apk:pandoc", "ffmpeg" to "apk:ffmpeg",
        "ffprobe" to "apk:ffmpeg", "tesseract" to "apk:tesseract-ocr", "qpdf" to "apk:qpdf", "magick" to "apk:imagemagick",
        "chromium" to "apk:chromium", "sqlite3" to "apk:sqlite", "wkhtmltopdf" to "apk:wkhtmltopdf",
        "ghostscript" to "apk:ghostscript", "yt-dlp" to "apk:yt-dlp", "exiftool" to "apk:exiftool", "rsvg-convert" to "apk:rsvg-convert",
        "markitdown" to "py:markitdown", "bash" to "apk:bash",
    )

    private val PIP_NAMES = mapOf(
        "PIL" to "pillow", "cv2" to "opencv-python-headless", "yaml" to "pyyaml", "docx" to "python-docx", "pptx" to "python-pptx",
        "bs4" to "beautifulsoup4", "sklearn" to "scikit-learn", "fitz" to "pymupdf", "dateutil" to "python-dateutil",
        "Crypto" to "pycryptodome", "dotenv" to "python-dotenv", "magic" to "python-magic", "pdfplumber" to "pdfplumber",
        "pypdf" to "pypdf", "PyPDF2" to "PyPDF2", "fpdf" to "fpdf2", "markdown" to "markdown", "jwt" to "pyjwt", "attr" to "attrs",
        "google" to "google-api-python-client", "skimage" to "scikit-image", "serial" to "pyserial", "usb" to "pyusb",
    )

    private val NODE_BUILTINS = setOf(
        "fs", "path", "os", "url", "util", "child_process", "crypto", "http", "https", "stream", "events", "zlib", "buffer",
        "readline", "assert", "net", "tls", "dns", "querystring", "string_decoder", "timers", "worker_threads", "process", "module", "vm",
    )

    /**A package name in the packaging command (can include version, extras); the brackets and quotes are the code, not the package name.*/
    private val PKG_TOKEN = Regex("[@A-Za-z0-9][\\w.@/\\[\\],=<>~!-]*")
    private val PY_STDLIB = setOf(
        "posixpath", "ntpath", "genericpath", "sre_compile", "sre_parse", "sre_constants", "_thread", "__main__",
        "__future__", "abc", "argparse", "array", "ast", "asyncio", "base64", "binascii", "bisect", "builtins", "bz2", "calendar", "cgi",
        "cmath", "codecs", "collections", "colorsys", "concurrent", "configparser", "contextlib", "copy", "csv", "ctypes", "dataclasses",
        "datetime", "decimal", "difflib", "dis", "email", "enum", "errno", "fcntl", "filecmp", "fileinput", "fnmatch", "fractions",
        "functools", "gc", "getopt", "getpass", "gettext", "glob", "gzip", "hashlib", "heapq", "hmac", "html", "http", "imaplib",
        "importlib", "inspect", "io", "ipaddress", "itertools", "json", "keyword", "locale", "logging", "lzma", "mailbox", "math",
        "mimetypes", "mmap", "multiprocessing", "numbers", "operator", "optparse", "os", "pathlib", "pickle", "pkgutil", "platform",
        "plistlib", "pprint", "profile", "pty", "queue", "random", "re", "reprlib", "resource", "sched", "secrets", "select", "selectors",
        "shelve", "shlex", "shutil", "signal", "site", "smtplib", "socket", "socketserver", "sqlite3", "ssl", "stat", "statistics",
        "string", "struct", "subprocess", "sys", "sysconfig", "tarfile", "tempfile", "termios", "textwrap", "threading", "time",
        "timeit", "token", "tokenize", "traceback", "tracemalloc", "tty", "types", "typing", "unicodedata", "unittest", "urllib",
        "uuid", "venv", "warnings", "wave", "weakref", "webbrowser", "xml", "xmlrpc", "zipfile", "zipimport", "zlib", "zoneinfo",
        "typing_extensions", "pip", "setuptools", "pkg_resources", "distutils", "this", "doctest", "graphlib", "tomllib", "curses",
    )
}
