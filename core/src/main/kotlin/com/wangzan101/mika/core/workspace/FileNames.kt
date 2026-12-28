package com.wangzan101.mika.core.workspace

import com.wangzan101.mika.core.model.takeWhole

/**
 * Filename cleaning, truncation, numbering on duplicates and adding extensions: every name from outside (web pages, channels, shared files, models) goes through here before becoming a file.
 * Each caller only states its own limit and fallback name; there is only this one set of rules.
 */
object FileNames {
    /** Filename limit is 255 bytes (UTF-8); normally truncated to 240, leaving room for a " (n)" sequence number. */
    const val MAX_BYTES = 240
    const val FS_MAX_BYTES = 255

    /** When a name contains path separators: [Drop] removes separators and joins the segments; [LastSegment] keeps only the last segment (a name may already be a path, e.g. a download). */
    enum class Separators { Drop, LastSegment }

    /** Characters the system public directories (FAT rules) do not accept. */
    private const val RESERVED = ":*?\"<>|"
    private const val MAX_EXT_BYTES = 32

    /**
     * Clean into a single filename: strip path separators, control characters and format characters (bidi overrides, zero-width, etc., see [SandboxPaths.hiddenChar]),
     * strip leading/trailing whitespace and dots, keeping Chinese and spaces; when [reserved] is true, replace `:*?"<>|` with underscores (names going into system public directories).
     * Use [fallback] when nothing is left. Length is handled separately by [fit].
     */
    fun clean(raw: String, fallback: String, separators: Separators = Separators.Drop, reserved: Boolean = false): String {
        val text = if (separators == Separators.LastSegment) raw.substringAfterLast('/').substringAfterLast('\\') else raw
        val sb = StringBuilder()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            if (cp == '/'.code || cp == '\\'.code || SandboxPaths.hiddenChar(cp)) continue
            if (reserved && cp < 0x80 && cp.toChar() in RESERVED) sb.append('_') else sb.appendCodePoint(cp)
        }
        return sb.toString().trim().trimStart('.').trimEnd('.').trim().ifEmpty { fallback }
    }

    /**
     * Truncate by UTF-8 byte count (and optional character count, by code point), keeping the extension (dropped if the extension itself is too long), never splitting a character.
     * [suffix] goes before the extension (duplicate sequence number); if given, it is always included.
     */
    fun fit(name: String, maxBytes: Int = MAX_BYTES, maxChars: Int = Int.MAX_VALUE, suffix: String = ""): String {
        if (suffix.isEmpty() && bytes(name) <= maxBytes && chars(name) <= maxChars) return name
        val dot = name.lastIndexOf('.')
        val ext = if (dot > 0) name.substring(dot) else ""
        val keepExt = ext.isNotEmpty() && bytes(ext) <= MAX_EXT_BYTES &&
            chars(ext) + chars(suffix) < maxChars && bytes(ext) + bytes(suffix) < maxBytes
        val tail = if (keepExt) suffix + ext else suffix
        val base = if (keepExt) name.substring(0, dot) else name
        val roomBytes = (maxBytes - bytes(tail)).coerceAtLeast(0)
        val roomChars = (if (maxChars == Int.MAX_VALUE) Int.MAX_VALUE else maxChars - chars(tail)).coerceAtLeast(0)
        // A UTF-16 unit is at least 1 byte and a code point at most 2 units: cut to the upper bound first, then step back one unit at a time until it fits
        var cut = base.takeWhole(minOf(base.length.toLong(), roomBytes.toLong(), roomChars * 2L).toInt())
        while (cut.isNotEmpty() && (bytes(cut) > roomBytes || chars(cut) > roomChars)) cut = cut.takeWhole(cut.length - 1)
        // takeWhole does not step back when only one unit remains: drop the leftover lone surrogate
        if (cut.isNotEmpty() && cut.last().isHighSurrogate()) cut = cut.dropLast(1)
        return (if (suffix.isEmpty()) cut else cut.trimEnd()) + tail
    }

    /** "a.csv" -> "a (2).csv"; names without an extension get it appended; returns as-is when [n] is not greater than 1. Stays within [maxBytes] even with the number. */
    fun numbered(name: String, n: Int, maxBytes: Int = FS_MAX_BYTES, maxChars: Int = Int.MAX_VALUE): String =
        if (n <= 1) name else fit(name, maxBytes, maxChars, suffix = " ($n)")

    /** When [name] is taken ([taken]), tries "name (2).ext", "name (3).ext", ... in order and returns the first free one. */
    fun unique(name: String, maxBytes: Int = FS_MAX_BYTES, maxChars: Int = Int.MAX_VALUE, taken: (String) -> Boolean): String {
        var n = 1
        while (true) {
            val candidate = numbered(name, n, maxBytes, maxChars)
            if (!taken(candidate)) return candidate
            n += 1
        }
    }

    /** Appends extension [ext] when the name has no '.'; returns as-is if it already has an extension or [ext] is empty. */
    fun withExtension(name: String, ext: String?): String = if ('.' in name || ext.isNullOrBlank()) name else "$name.$ext"

    private fun bytes(t: String) = t.toByteArray(Charsets.UTF_8).size
    private fun chars(t: String) = t.codePointCount(0, t.length)
}
