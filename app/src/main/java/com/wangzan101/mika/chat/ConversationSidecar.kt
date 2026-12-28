package com.wangzan101.mika.chat

import com.wangzan101.mika.core.workspace.AtomicFiles
import java.io.File

/**
 * Registry of sidecar files next to the conversation file `<id>.json`: the on-disk name is `<id><suffix>`, and writes always go to `<name>.tmp` first before being swapped in.
 * [ConversationStore] consults this table for file names, writes, deletes, the first-time summary table, and "which `.json` files are conversations";
 * Adding a new kind of sidecar file means adding one entry here only, no need to patch suffixes everywhere. The suffix is the on-disk format; existing ones must not change.
 */
internal enum class ConversationSidecar(
    val suffix: String,
    private val durable: Boolean = false,
    private val move: AtomicFiles.Move = AtomicFiles.Move.Rename,
    private val fallback: AtomicFiles.Fallback = AtomicFiles.Fallback.WriteDirect,
    /** Kept when a conversation is deleted (the epoch must outlive deletion so old tasks' back-writes can still be recognized). */
    val keptOnDelete: Boolean = false,
) {
    /** Title (model-generated or user-edited). */
    TITLE(".title"),
    /** Marker that the title was model-generated (empty file). */
    TITLE_AUTO(".json.title_auto"),
    /** Pin time. */
    PIN(".pin"),
    /** Which page it started from. */
    PAGE(".page"),
    /** Branch source. */
    BRANCH(".branch"),
    /** Archive time. */
    ARCHIVE(".archive"),
    /** Time of the most recent manual unarchive. */
    RESTORED(".restored"),
    /** Persona and switch history. */
    PERSONA(".persona"),
    /** Owning project. */
    PROJECT(".project", move = AtomicFiles.Move.AtomicThenRename),
    /** Which front desk conversation a sub-conversation dispatched by the front desk belongs to. */
    DESK_PARENT(".desk_parent"),
    /** The conversation's own run settings; ends with `.json` but is not a conversation of turns. */
    SETTINGS(".settings.json", move = AtomicFiles.Move.Atomic, fallback = AtomicFiles.Fallback.None),
    /** Usage. */
    USAGE(".json.usage", move = AtomicFiles.Move.Atomic, fallback = AtomicFiles.Fallback.None),
    /** Voice call records. */
    CALLS(".json.calls", move = AtomicFiles.Move.Atomic, fallback = AtomicFiles.Fallback.None),
    /** Durable epoch: incremented on every delete. */
    EPOCH(".epoch", durable = true, move = AtomicFiles.Move.Atomic, fallback = AtomicFiles.Fallback.None, keptOnDelete = true),
    ;

    /** [id] must be a conversation id already filtered to safe characters. */
    fun name(id: String): String = id + suffix

    fun file(dir: File, id: String): File = File(dir, name(id))

    /** Writes this sidecar file; returns whether the content is already at the target, and throws as [AtomicFiles.write] does when the swap fails with no fallback. Does not create parent directories. */
    fun write(dir: File, id: String, text: String): Boolean =
        AtomicFiles.write(file(dir, id), text, durable = durable, move = move, fallback = fallback)

    companion object {
        const val MAIN_SUFFIX = ".json"

        fun mainName(id: String): String = id + MAIN_SUFFIX

        /** Whether [fileName] is a conversation file (ends with `.json` and is not any kind of sidecar file). */
        fun isMain(fileName: String): Boolean =
            fileName.endsWith(MAIN_SUFFIX) && entries.none { fileName.endsWith(it.suffix) }

        /** Names to delete along with conversation [id]: the conversation file, anything starting with `<conversation file>.` (temp files, corrupted files moved aside), and sidecar files not kept by the table plus their temp files. */
        fun removedWith(id: String): (String) -> Boolean {
            val main = mainName(id)
            val names = entries.filterNot { it.keptOnDelete }.flatMapTo(mutableSetOf()) { listOf(it.name(id), it.name(id) + ".tmp") }
            return { name -> name == main || name.startsWith("$main.") || name in names }
        }
    }
}
