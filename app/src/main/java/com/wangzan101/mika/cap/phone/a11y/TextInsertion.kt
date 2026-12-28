package com.wangzan101.mika.cap.phone.a11y

/**
 * What the whole field should be after typing at the caret. [TextInput.typeField] writes the whole field's text and verifies by reading the whole field back,
 * so "continue typing" (keyboard semantics, keeping existing text) first computes the whole field text here, then hands it over.
 */
internal object TextInsertion {
    /** [text]: the whole field text after typing; [caret]: where the caret should be after typing; [atEnd]: the caret is at the end (after a whole-field write the caret already lands at the end, no need to place it). */
    data class Planned(val text: String, val caret: Int) {
        val atEnd: Boolean get() = caret == text.length
    }

    /**
     * Types [typed] into the selection [selStart]..[selEnd] of [before] (equal values mean a caret; a selected range is replaced).
     * If the selection can't be read (-1) or is out of the text's range, append at the end.
     */
    fun at(before: String, selStart: Int, selEnd: Int, typed: String): Planned {
        val from = minOf(selStart, selEnd)
        val to = maxOf(selStart, selEnd)
        if (from < 0 || to > before.length) return Planned(before + typed, before.length + typed.length)
        return Planned(before.replaceRange(from, to, typed), from + typed.length)
    }
}
