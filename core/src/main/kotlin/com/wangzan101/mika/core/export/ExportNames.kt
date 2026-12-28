package com.wangzan101.mika.core.export

import com.wangzan101.mika.core.workspace.FileNames

/** Sanitizing of file names and in-package paths; the rules follow the same direction as the existing share/attachment code, but nothing here depends on the sandbox capability package. */
object ExportNames {
    const val MAX_NAME = 120
    const val MAX_NAME_BYTES = 240

    fun safeFileName(name: String, fallback: String = "attachment"): String = fit(FileNames.clean(name, fallback))

    /** Truncates by character count and UTF-8 byte count, preserving the extension and character boundaries. */
    fun fit(name: String): String = FileNames.fit(name, MAX_NAME_BYTES, MAX_NAME)

    /** On duplicate names appends " (2)", " (3)", ... and keeps the extension at the end. */
    fun unique(name: String, used: MutableSet<String>): String =
        FileNames.unique(fit(name), MAX_NAME_BYTES, MAX_NAME) { it in used }.also { used += it }

    /** Zip entries accept relative paths only; absolute paths, backslashes, `.`/`..` segments, drive letters and empty segments are rejected. */
    fun entryPath(path: String): String {
        require(path.isNotBlank()) { "empty entry path" }
        require(!path.startsWith("/") && !path.startsWith("\\")) { "absolute entry path: $path" }
        require('\\' !in path) { "backslash in entry path: $path" }
        require(':' !in path.substringBefore('/')) { "drive or scheme in entry path: $path" }
        for (part in path.split('/')) {
            require(part.isNotEmpty() && part != "." && part != "..") { "bad entry path: $path" }
        }
        return path
    }
}
