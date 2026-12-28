package com.wangzan101.mika.media

import android.webkit.MimeTypeMap

/**
 * The single place that infers MIME from file name or extension. Ask the system table (MimeTypeMap) first; for what the system doesn't recognize (tables differ across versions and brands), check [EXTRA].
 * To recognize another extension, add it to [EXTRA], don't patch it at each call site; call sites only decide "what to use when it's not the kind I want" (e.g. `?.takeIf { it.startsWith("audio/") } ?: "audio/wav"`).
 */
internal object Mimes {
    /** Extensions often missing from the system table. */
    private val EXTRA = mapOf(
        "md" to "text/markdown",
        "json" to "application/json",
    )

    /** [ext] has no dot, case-insensitive; null if unrecognized. [system] is the system table, swapped out in tests. */
    fun ofExtension(ext: String, system: (String) -> String? = { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }): String? {
        val e = ext.lowercase()
        if (e.isEmpty()) return null
        return system(e) ?: EXTRA[e]
    }

    /** MIME for the extension after the last dot of a file name or path; null if there is no extension or it is unrecognized. */
    fun ofName(name: String, system: (String) -> String? = { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }): String? =
        ofExtension(name.substringAfterLast('.', ""), system)
}
