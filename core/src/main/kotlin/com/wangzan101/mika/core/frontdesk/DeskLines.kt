package com.wangzan101.mika.core.frontdesk

/** Coordinate shapes: [x,y], (x,y) and their full-width variants common in UI trees and tap positions; bounds are two adjacent pairs, stripped pair by pair. */
private val COORDINATE_PATTERN = Regex("""[\[\(（【]\s*\d+\s*[,，、]\s*\d+\s*[\]\)）】]""")

private val WHITESPACE_RUN = Regex("""\s+""")

/**
 * Strip coordinates (meant for machines, meaningless to humans) and collapse whitespace into one line. App names, contacts and titles inside quotes are exactly what matters - keep them as-is.
 */
fun stripDetails(text: String): String =
    WHITESPACE_RUN.replace(COORDINATE_PATTERN.replace(text, ""), " ").trim()

/** Turn a progress narration into one front desk line: the task's own words, only stripping coordinates and collapsing to one line, no character truncation; null when empty. */
fun deskLine(narration: String?): String? =
    narration?.let(::stripDetails)?.ifBlank { null }
