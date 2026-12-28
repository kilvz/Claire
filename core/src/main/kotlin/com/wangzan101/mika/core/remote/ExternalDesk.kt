package com.wangzan101.mika.core.remote

/**
 * Words handed to Claire by another AI (via MCP) come through here: they enter a conversation's front desk, the same path and the same reply queue as the user typing in Claire,
 * tasks dispatched, things said and files all live in that conversation; open it on the phone and keep chatting. Implemented in app.
 * An authorized source is the owner themselves: it can do the same things as on the phone.
 */
interface ExternalDesk {
    /**
     * Hand over one utterance [text] (the user's own words). When [conversation] is empty, continue this AI's most recent conversation (when [new] is true, start a new one).
     * Wait until the front desk finishes this turn before returning, at most [waitMs] (set by [holdMs]); if not finished, [Reply.replying] is true, use [read] to keep fetching.
     * [attachments] are the finished upload ids; an utterance with attachments is dispatched directly as a task, same as in Claire.
     */
    suspend fun send(caller: Caller, text: String, conversation: String?, new: Boolean, attachments: List<String>, waitMs: Long): Reply

    /**
     * New things in a conversation after cursor [cursor]; without a cursor, the whole conversation. If there is nothing worth telling, wait, at most [waitMs]:
     * return immediately when Claire has spoken, something awaits the user, or work is done; ordinary step-by-step progress does not wake the caller separately, it comes with the next reply, not a step missing.
     */
    suspend fun read(caller: Caller, conversation: String, cursor: String?, waitMs: Long): Reply

    /** Recent conversations (including ones opened on the phone), newest first. */
    fun list(caller: Caller): List<Line>

    /** A file in a conversation, read a chunk starting at [offset]. */
    fun file(conversation: String, id: String, offset: Long): FileChunk

    /** Upload files in: the same chunked upload as the task API; null when the phone does not support files. */
    val uploads: RemoteUploads?

    /** How long one call from [caller] may be held without a reply (see [ClientHolds]); not filled in by the caller. */
    fun holdMs(caller: Caller): Long = ClientHolds.START_MS

    /** [caller]'s client gave up after waiting [afterMs] on one call (closed the connection). */
    fun gaveUp(caller: Caller, afterMs: Long) {}

    /** Who is speaking: [key] identifies which AI (continues its most recent conversation), [label] is the human-readable name ("via Claude"). */
    data class Caller(val key: String, val label: String)

    /**
     * One reply: [conversation] is the conversation id; [text] is what is new in the conversation during this period (format see DeskTranscript); [cursor] is passed back next time.
     * [note] is a sentence to be relayed to the user verbatim (e.g. the previous conversation has been deleted).
     */
    data class Reply(
        val conversation: String,
        val text: String,
        val cursor: String,
        val replying: Boolean = false,
        val note: String? = null,
    )

    /** A conversation in the list: title, where it came from (null if opened on the phone), last changed time, work in progress (the task board rows). */
    data class Line(val conversation: String, val title: String, val via: String?, val updatedAt: Long?, val active: String?)

    /** A chunk read out: when [nextOffset] is null it is finished; when [mime] is an image the whole file is given at once, the other AI views it directly as an image. */
    class FileChunk(val name: String, val mime: String, val size: Long, val sha256: String?, val offset: Long, val data: ByteArray, val nextOffset: Long?)

    /** A sentence that can be relayed to the user verbatim (no model configured, conversation not found...). */
    class Refused(message: String) : Exception(message)
}
