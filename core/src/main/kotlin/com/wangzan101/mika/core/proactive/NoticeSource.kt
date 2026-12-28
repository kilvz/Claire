package com.wangzan101.mika.core.proactive

import java.time.ZoneId

/**
 * 任务读通知用的来源(只读):这两天的通知原文和分段归纳,以及存着的各天、各周、各月的归纳(留得比原文久,月归纳留两年)。由 App 给(见 ProactiveRuntime):只在主动能力开着时才有;
 * 没给时读通知的工具不出现。给出来的只有用户选了的 App 的。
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
     * 存着的各天(各周、各月)的归纳,新的在前;只有依据的 App 都还选着的句子。读不出来为 null(同 [read])。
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

/** [withheldLines]:因为依据的 App 不再选着而没给出来的句子有几句(只给个数)。 */
class DigestsView(val digests: List<DigestView>, val withheldLines: Int = 0)

/**
 * [sinceMs] is from when the notification record is complete (nothing earlier, or part of it was pushed out for being too much); [entries] are the notification originals (oldest to newest)
 * and [notes] are the segmented notes for this span (oldest to newest). All text was written by other apps and other people (the segmented notes are written by the model from them).
 * [withheldApps]:这段时间有通知、但没给出来的 App 有几个(只给个数)。
 * [notesUnavailable]: the segmented notes could not be read right now — [notes] is empty, but that means "unknown", not "none".
 */
class NoticeView(
    val sinceMs: Long, val entries: List<NoticeEntry>, val notes: List<DigestNote>, val withheldApps: Int = 0,
    val notesUnavailable: Boolean = false,
)
