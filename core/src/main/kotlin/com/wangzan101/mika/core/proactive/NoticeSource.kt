package com.wangzan101.mika.core.proactive

import java.time.ZoneId

/**
 * Source for tasks to read notifications (read-only): the last two days of notification originals and segmented notes, plus stored daily, weekly and monthly digests (kept longer than originals; monthly digests kept for two years). Provided by the App (see ProactiveRuntime): only available when the proactive capability is on;
 * when not provided, the notification-reading tool does not appear. Only apps the user has selected are provided.
 */
interface NoticeSource {
    val zone: ZoneId

    /** The current time ("today" and "yesterday" are computed from it and [zone]). */
    fun now(): Long = System.currentTimeMillis()

    /** The app's name (read from the system by package name, not from the notification). */
    fun appLabel(packageName: String): String

    /**
     * The notification originals and segmented notes between [fromMs] (inclusive) and [toMs] (exclusive).
     * Null when unreadable (turned off while the task is running, the stored copy temporarily unreadable, waited too long): this must not be taken as "nothing was received in this span".
     */
    suspend fun read(fromMs: Long, toMs: Long): NoticeView?

    /**
     * Stored daily (weekly, monthly) digests, newest first; only sentences whose source apps are all still selected. null if unreadable (same as [read]).
     */
    suspend fun digests(level: DigestLevel): DigestsView?
}

/** Which digest level: day, week or month. */
enum class DigestLevel { Day, Week, Month }

/**
 * One digest handed to a task: [start] to [end] are the days it covers (epoch days, both inclusive); [partial] true means it was made "up to now" before that span ended
 * ([madeAtMs] is how far it went); [lines] are the sentences that qualify to be shown, along with which apps (package names) each came from.
 * [leftOut]: how many next-level sentences did not fit and were not seen when this was made (greater than 0 means this digest was not written from all of them).
 */
class DigestView(val start: Long, val end: Long, val madeAtMs: Long, val partial: Boolean, val lines: List<DigestViewLine>, val leftOut: Int = 0)

class DigestViewLine(val text: String, val apps: List<String>)

/** [withheldLines]: how many sentences were withheld because their source apps are no longer selected (count only). */
class DigestsView(val digests: List<DigestView>, val withheldLines: Int = 0)

/**
 * [sinceMs] is from when the notification record is complete (nothing earlier, or part of it was pushed out for being too much); [entries] are the notification originals (oldest to newest)
 * and [notes] are the segmented notes for this span (oldest to newest). All text was written by other apps and other people (the segmented notes are written by the model from them).
 * [withheldApps]: how many apps had notifications in this span but were not provided (count only).
 * [notesUnavailable]: the segmented notes could not be read right now — [notes] is empty, but that means "unknown", not "none".
 */
class NoticeView(
    val sinceMs: Long, val entries: List<NoticeEntry>, val notes: List<DigestNote>, val withheldApps: Int = 0,
    val notesUnavailable: Boolean = false,
)
