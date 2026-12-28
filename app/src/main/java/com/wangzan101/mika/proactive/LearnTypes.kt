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
    /** Distillation is on, but proactive capability isn't watching. */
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
    /** How many raw notification texts are currently kept in the notification journal. */
    val journal: Int = 0,
)

/**
 * Where the topic pool lives and how it is read and written: [TopicPoolFile] in production, an in-memory one in tests. Read, write and
 * delete errors are all thrown and caught by [LearnRunner].
 */
interface TopicPoolStore {
    fun load(): TopicPoolData
    fun save(data: TopicPoolData)
    /** Delete the old file saved aside when it couldn't be read: after clearing, those invisible copies may still hold data. */
    fun dropBroken()
    /** Delete everything (the file, temp files, old files saved aside): so "clear all" works even when the store cannot be read. */
    fun wipe()
}

/**
 * Where contacts live and how they are read/written: [ContactPoolFile] in production. Kept separate from the topic pool: unreadable contacts don't hold up topic distillation.
 * Not the other way round: when the topic pool can't be read, this batch isn't sent (contacts ride on the same request).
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
 * Deletions not yet persisted: when it was time to delete (clearing when proactive capability is turned off, unchecking an app, recognising a status display) that copy couldn't be read, or the delete wasn't saved.
 * Record it: redo it first when it becomes readable or on next launch, and cross it off only once saved. Without recording, if the delete isn't saved and the process dies, the file still has the old data,
 * and what was deleted comes back on next launch.
 *
 * [ProactivePrefs] in production (survives process death). It holds package names (minus this app's) and markers starting with a colon (package names never contain a colon,
 * see [LearnRunner.Companion]); a marker holds only an id, a date and a hash, no content. Recording this is best-effort:
 * if saving fails it's usually because storage is full, and then preferences usually can't be written either.
 *
 * The topic and contact lists are ordered by when they were recorded (the collection's iteration order is that order), and redo follows that order: an older version's "delete" and "merge into another"
 * on the same topic name, the later one wins. Implementations must persist the order too.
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
