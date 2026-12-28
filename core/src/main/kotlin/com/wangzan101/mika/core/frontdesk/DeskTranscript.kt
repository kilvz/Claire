package com.wangzan101.mika.core.frontdesk

import com.wangzan101.mika.core.agent.DeskTurn
import com.wangzan101.mika.core.agent.Turn
import java.security.MessageDigest
import java.util.Base64

/**
 * Text for "what the conversation looks like": every stored turn and what is in progress right now, written as a passage for the model to read.
 * The history the front desk reads itself ([LlmBrain.seed] uses [user], [mika]), the task board ([active] is [DeskBoard]) and external entry points (other AIs) all get the same format;
 * when new cards are added later, as long as they are written as one line here, external callers see them automatically. No clipping, no fixed count: a turn is written as long as it is, and every step an in-progress task has taken is there.
 */
object DeskTranscript {
    /** Files carried in a turn: [id] is fetched with the file tool; [kind] is file, image, video, audio. */
    data class Item(val id: String, val name: String, val size: Long?, val kind: String = "file")

    /** A stored turn and the things it carries. */
    data class Row(val turn: Turn, val items: List<Item> = emptyList())

    /** What the user said; if said from another entry point, prefixed with where it came from ("(via Claude)"); the front desk and external callers see the same thing. */
    fun user(turn: Turn): String = turn.via?.let { "(via $it) ${turn.userText}" } ?: turn.userText

    /** What Claire said in this turn; a task report carries its id, which the front desk uses to read the whole result and documents when details are asked for. */
    fun mika(turn: Turn): String {
        val reportOf = turn.deskTasks.singleOrNull()?.takeIf { turn.status == DeskTurn.REPORT_STATUS }
        return reportOf?.let { "${turn.outcome}\n[task_id $it]" } ?: turn.outcome
    }

    /** A turn written as a few lines: who said what, what Claire said (with the reason when it failed or stopped halfway), the tasks dispatched in this turn, and the files carried. */
    fun row(row: Row): String = buildList {
        val turn = row.turn
        if (turn.userText.isNotBlank()) add("User${turn.via?.let { " (via $it)" } ?: ""}: ${turn.userText}")
        val failure = DeskTurn.failure(turn) ?: turn.note?.takeIf { !DeskTurn.isDesk(turn) && turn.outcome.isBlank() }
        when {
            // Spoke but did not finish replying (a later step failed): give both what was said and the reason, matching the failure shown in the UI
            turn.outcome.isNotBlank() -> {
                add("Claire: ${mika(turn)}")
                DeskTurn.failure(turn)?.let { add("Claire could not finish its reply: $it") }
            }
            failure != null -> add("Claire could not reply: $failure")
        }
        if (turn.status == DeskTurn.STATUS) turn.deskTasks.forEach { add("  started task_id $it") }
        row.items.forEach { add("  ${it.kind} ${it.id}: ${it.name}${it.size?.let { s -> " (${bytes(s)})" } ?: ""}") }
    }.joinToString("\n")

    /** What is in progress right now: the same task board the front desk sees each turn; null when there is none. */
    fun active(views: List<DeskTaskView>): String? = DeskBoard.render(views)

    /** The whole passage: the stored turns (oldest first) and what is in progress. */
    fun render(rows: List<Row>, views: List<DeskTaskView>): String = listOfNotNull(
        rows.map(::row).filter { it.isNotBlank() }.joinToString("\n").takeIf { it.isNotBlank() },
        active(views)?.let { "In progress:\n$it" },
    ).joinToString("\n\n")

    private fun bytes(n: Long): String = when {
        n >= 1L shl 20 -> String.format(java.util.Locale.ROOT, "%.1f MB", n / 1048576.0)
        n >= 1L shl 10 -> String.format(java.util.Locale.ROOT, "%.0f KB", n / 1024.0)
        else -> "$n B"
    }
}

/**
 * External entry points read "what is new since last time" by cursor: newly stored turns, new steps taken by in-progress tasks, state changes, and things waiting on the user. No step is dropped, and no fixed count.
 * The cursor records which turn was seen, and for each in-progress task which step and what state at the time; if the conversation was shortened (edited and resent, truncated), it is given from the start.
 */
object DeskFeed {
    /** How far it has seen. */
    data class Cursor(
        val turns: Int,
        val tasks: Map<String, Seen> = emptyMap(),
        val prefix: String? = null,
        val recent: List<String> = emptyList(),
    ) {
        data class Seen(val steps: Int, val state: String)

        /** Written as a string the caller carries back. */
        fun encode(): String {
            val body = buildString {
                append(turns)
                if (prefix != null) {
                    append(',').append(prefix)
                    recent.forEach { append(',').append(it) }
                }
                tasks.forEach { (id, s) -> append(';').append(id).append('=').append(s.steps).append(':').append(s.state) }
            }
            return Base64.getUrlEncoder().withoutPadding().encodeToString(body.toByteArray(Charsets.UTF_8))
        }

        companion object {
            /** An unrecognised cursor is treated as absent (given from the start). */
            fun decode(text: String?): Cursor? = runCatching {
                val body = String(Base64.getUrlDecoder().decode(text!!.trim()), Charsets.UTF_8)
                val parts = body.split(';')
                val tasks = parts.drop(1).associate { p ->
                    val (id, rest) = p.split('=', limit = 2)
                    val (steps, state) = rest.split(':', limit = 2)
                    id to Seen(steps.toInt(), state)
                }
                val history = parts[0].split(',')
                val count = history.first().toInt().also { require(it >= 0) }
                val recent = history.drop(2)
                require(recent.size <= minOf(count, WINDOW))
                Cursor(count, tasks, history.getOrNull(1), recent)
            }.getOrNull()
        }
    }

    /** What is new after [since]. When [text] is an empty string there is nothing new; [urgent]: something worth waking the caller immediately for (Claire spoke, something waits on the user, work finished). */
    data class Delta(val text: String, val urgent: Boolean, val cursor: Cursor)

    // The conversation is inserted by send time, so a late reply is not necessarily at the end. Only the most recent versions are recorded one by one, to keep the cursor from growing without bound with history.
    private const val WINDOW = 32
    private fun versions(rows: List<DeskTranscript.Row>): List<String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val encoder = Base64.getUrlEncoder().withoutPadding()
        return rows.map { row ->
            val content = "${row.turn.runId}\u0000${row.turn.atMs}\u0000${DeskTranscript.row(row)}"
            encoder.encodeToString(digest.digest(content.toByteArray()).copyOf(12))
        }
    }

    private fun prefixOf(versions: List<String>, count: Int): String {
        val hash = MessageDigest.getInstance("SHA-256")
        for (i in 0 until count) hash.update(versions[i].toByteArray())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hash.digest().copyOf(12))
    }

    /** Where it has seen up to right now. */
    fun cursor(rows: List<DeskTranscript.Row>, views: List<DeskTaskView>): Cursor =
        cursorOf(versions(rows), views)

    private fun cursorOf(versions: List<String>, views: List<DeskTaskView>): Cursor = Cursor(
        versions.size, views.associate { it.taskId to Cursor.Seen(it.steps.size, key(it)) },
        prefixOf(versions, (versions.size - WINDOW).coerceAtLeast(0)), versions.takeLast(WINDOW),
    )

    fun since(rows: List<DeskTranscript.Row>, views: List<DeskTaskView>, since: Cursor?): Delta {
        val versions = versions(rows)
        val now = cursorOf(versions, views)
        val from = if (since == null) 0 else since.turns - since.recent.size
        // If earlier history changed or the conversation got shorter, sync from the start. Old cursors only have a count; the first read keeps the old rule.
        val restart = since == null || since.turns > rows.size ||
            (since.prefix != null && prefixOf(versions, from) != since.prefix)
        val fresh = if (restart) rows else {
            // Each read version matches only once; duplicate messages with no id and identical content must still be delivered one by one.
            val seen = since.recent.toMutableList()
            rows.filterIndexed { i, _ -> i >= from && !seen.remove(versions[i]) }
        }
        val lines = mutableListOf<String>()
        var urgent = fresh.any { it.turn.outcome.isNotBlank() || DeskTurn.failure(it.turn) != null }
        fresh.map(DeskTranscript::row).filter { it.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { lines += it.joinToString("\n") }
        val changed = views.filter { v ->
            val seen = since?.tasks?.get(v.taskId)
            restart || seen == null || seen.state != key(v) || seen.steps != v.steps.size
        }
        changed.forEach { v ->
            val seen = since?.tasks?.get(v.taskId)
            if (!restart && seen != null && seen.state == key(v) && v.state != DeskTaskPhase.NeedsYou) {
                // Just a few more steps: list the new steps, don't wake separately
                v.steps.drop(seen.steps).takeIf { it.isNotEmpty() }?.let { steps ->
                    lines += "- task_id ${v.taskId} · ${v.title} · new steps: " + steps.joinToString(" → ") { it.text }
                }
            } else {
                if (v.state != DeskTaskPhase.Running && v.state != DeskTaskPhase.Queued) urgent = true
                DeskBoard.render(listOf(v))?.let { lines += it }
            }
        }
        // Was in progress last time, not on the board this time (closed): the outcome is in the newly stored turns
        return Delta(lines.joinToString("\n"), urgent, now)
    }

    /** Record a task's current state as one word; any change counts as something new: phase, position, what it's waiting on. */
    private fun key(v: DeskTaskView): String =
        listOfNotNull(v.state.name, v.position?.toString(), v.need?.let(::needKey)).joinToString(".")

    /** Same question text may come with different options. Encode in display order, keep each item's boundary, store only a digest in the cursor. */
    private fun needKey(need: DeskNeed): String {
        val question = buildString {
            for (part in listOf(need.prompt.orEmpty(), need.action?.name.orEmpty()) + need.options.orEmpty()) {
                append(part.length).append(':').append(part)
            }
        }
        val hash = java.security.MessageDigest.getInstance("SHA-256").digest(question.toByteArray())
        return Base64.getUrlEncoder().withoutPadding().encodeToString(hash.copyOf(12))
    }
}
