package com.wangzan101.mika.proactive

import com.wangzan101.mika.core.proactive.ContactDrop
import com.wangzan101.mika.core.proactive.ContactPoolData
import com.wangzan101.mika.core.proactive.DigestData
import com.wangzan101.mika.core.proactive.LearnDrop
import com.wangzan101.mika.core.proactive.LearnTuning
import com.wangzan101.mika.core.proactive.NoticeJournal
import com.wangzan101.mika.core.proactive.NoticeJournalData
import com.wangzan101.mika.core.proactive.TopicPoolData

enum class LearnStatus {
    Off,
    /** 归纳开着,但主动能力没在看守。 */
    Paused,
    NoModel,
    NeedsConsent,
    Locked,
    /** A task is running; wait for it to finish. */
    Busy,
    BudgetUsedUp,
    /** The topic pool cannot be read (keystore temporarily unavailable or the like): send nothing, retry on the next event. */
    StoreUnavailable,
    /** There is pending work, but no App is due yet; or the previous batch failed and the pause is running (see [LearnTuning.FAILURE_HOLD_MS]). */
    Waiting,
    Sending,
    Idle,
}

/**
 * Counters for one App (in memory only, no content): how many captured, how many distilled, how many batches sent, how many failed, how
 * many accepted, how many dropped and why; for contact classification, how many accepted and how many dropped and why (counted separately
 * from topics).
 */
data class LearnFeed(
    val captured: Int = 0,
    val distilled: Int = 0,
    val batches: Int = 0,
    val failed: Int = 0,
    val accepted: Int = 0,
    val dropped: Map<LearnDrop, Int> = emptyMap(),
    val contactsAccepted: Int = 0,
    val contactDropped: Map<ContactDrop, Int> = emptyMap(),
) {
    val droppedTotal: Int get() = dropped.values.sum()
    val contactDroppedTotal: Int get() = contactDropped.values.sum()
}

data class LearnState(
    val status: LearnStatus = LearnStatus.Off,
    val buffered: Int = 0,
    val pending: Int = 0,
    val lastDistilledAtMs: Long? = null,
    val feed: Map<String, LearnFeed> = emptyMap(),
    /** 通知日志里现在留着几段通知原文。 */
    val journal: Int = 0,
)

/**
 * Where the topic pool lives and how it is read and written: [TopicPoolFile] in production, an in-memory one in tests. Read, write and
 * delete errors are all thrown and caught by [LearnRunner].
 */
interface TopicPoolStore {
    fun load(): TopicPoolData
    fun save(data: TopicPoolData)
    /** 删掉读不出来时另存下来的旧文件:清空之后,那些看不到的副本里可能还有。 */
    fun dropBroken()
    /** Delete everything (the file, temp files, old files saved aside): so "clear all" works even when the store cannot be read. */
    fun wipe()
}

/**
 * 联系人放在哪、怎么读写:正式用 [ContactPoolFile]。和话题池分开放:联系人读不出来不耽误归纳话题。
 * 反过来不成立:话题池读不出来时这一批不发(联系人是搭在同一个请求上的)。
 */
interface ContactPoolStore {
    fun load(): ContactPoolData
    fun save(data: ContactPoolData)
    /** Same as [TopicPoolStore.dropBroken]. */
    fun dropBroken()
    /** Same as [TopicPoolStore.wipe]. */
    fun wipe()
}

/**
 * Where the notification journal (raw notifications, see [NoticeJournal]) lives: [NoticeJournalFile] in production. Loading with nothing
 * returns null; read, write and delete errors are all thrown and caught by [LearnRunner].
 */
interface NoticeJournalStore {
    fun load(): NoticeJournalData?
    fun save(data: NoticeJournalData)
    /** Delete everything; also works when it cannot be read. */
    fun wipe()
}

/** Where the sentences accumulated by the daily notification digest live: [DigestFile] in production. Loading with nothing returns empty; read, write and delete errors are all thrown and caught by [LearnRunner]. */
interface DigestStore {
    fun load(): DigestData
    fun save(data: DigestData)
    /** Delete everything; also works when it cannot be read. */
    fun wipe()
}

/**
 * 还没落盘的删除:该删的时候(关掉主动能力时清空、取消勾选一个 App、认出一条状态显示)那一份却读不出来,或者删了却没存上。
 * 记下来:读得出来时、下次启动时先补做,存上了才划掉。不记的话,删了没存上、进程又没了,文件里还是旧的,
 * 删掉的东西下次启动又回来了。
 *
 * 正式用 [ProactivePrefs](进程没了也还记着)。里面是包名(去掉这个 App 的),和以冒号开头的记号(包名里不会有冒号,
 * 见 [LearnRunner.Companion]);记号里只有编号、日子、哈希,没有内容。记这一笔是尽力而为:
 * 存盘写不下去多半是存储满了,那时偏好多半也写不下去。
 *
 * 话题、联系人这两份是按记下的先后排着的(集合的遍历顺序就是先后),补做时照这个先后做:旧版本记下的「删掉」和「并进别的」
 * 在同一个话题名上是后做的算数。实现要把先后一起存下来。
 */
interface LearnPurges {
    /** Not yet persisted on the topic pool, in the order recorded. */
    var topicPurges: Set<String>
    /** Not yet persisted on contacts, in the order recorded. */
    var contactPurges: Set<String>
    /** Not yet persisted on the segmented digest sentences and the digests at each level. */
    var digestPurges: Set<String>
    /** Not yet persisted on the raw notification journal: package names whose raw notifications are all to be removed, and markers for "a notification key's entries in one burst" (only the key's hash and time). */
    var journalPurges: Set<String>
}
