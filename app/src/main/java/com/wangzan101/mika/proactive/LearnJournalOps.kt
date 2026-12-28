package com.wangzan101.mika.proactive

import com.wangzan101.mika.core.proactive.NoticeJournal
import com.wangzan101.mika.core.proactive.NoticeView
import kotlinx.coroutines.CancellationException
import com.wangzan101.mika.proactive.LearnRunner.Companion.MARK_ALL
import com.wangzan101.mika.proactive.LearnRunner.Companion.LIVE_WINDOW_MS

// Learning: reading/writing the notification journal and the raw observed data
/** Read once if it is not loaded yet (with no file, start recording from now on); null when it cannot be read (keystore temporarily unavailable, IO), retried next time, and nothing is recorded or saved meanwhile. */
internal fun LearnRunner.loadedJournal(): NoticeJournal? {
    journal?.let { return it }
    return try {
        NoticeJournal(journalStore.load(), clock = clock).also {
            journal = it
            // Pending per-App deletes that were recorded but not yet persisted (unreadable at the time, or deleted without being saved): redo them now, and clear them from the record only once saved (see saveJournal)
            val pending = purges.journalPurges
            if (pending.isNotEmpty()) {
                it.removePackages { p -> MARK_ALL !in pending && p !in pending }
                // Recorded status display (see dropLive): only remove that stretch — normal notifications under the same key afterwards are left alone
                for (w in pending) keyIn(w)?.let { (keyId, since) -> it.removeKey(keyId, since, since + LIVE_WINDOW_MS) }
                journalPurgesApplied = journalPurgesApplied + pending
            }
            // Already expired on load: removed from memory but still in the file — save right away (saving refreshes the numbers on the diagnostics page)
            if (it.expiredOnLoad || pending.isNotEmpty()) saveJournal() else publish(status)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn journal unavailable: ${e.javaClass.simpleName}")
        null
    }
}

/** Delete expired entries, save if changed or unsaved. Does nothing when the master switch is off. */
internal fun LearnRunner.tendJournal() {
    if (!on()) return
    val j = loadedJournal() ?: return
    if (j.expire() || journalUnsaved > 0) saveJournal()
}

internal fun LearnRunner.saveJournal() {
    val j = journal ?: return
    j.expire()
    try {
        journalStore.save(j.data())
        journalUnsaved = 0
        // The applied per-App deletes are saved: stop recording them, so that if this App is allowed again later, what is recorded after that is not deleted
        if (journalPurgesApplied.isNotEmpty()) {
            purges.journalPurges = purges.journalPurges - journalPurgesApplied
            journalPurgesApplied = emptySet()
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn journal save failed: ${e.javaClass.simpleName}")
        // Remember that something is unsaved: save again on the next tidy-up (otherwise the entries deleted on expiry would never reach disk without another change)
        if (journalUnsaved == 0) journalUnsaved = 1
    }
    publish(status)
}

/** Delete the whole thing: both in memory and on disk (also delete it when it cannot be read). The segmented digest batch in flight is cancelled. */
internal fun LearnRunner.dropJournal() {
    if (notesApp != null) stopRequest()
    val had = journal?.size ?: 0
    journal = null
    journalUnsaved = 0
    // Deleted as a whole, so nothing is left to redo. If it cannot be deleted (the file still holds the old data, the in-memory copy is already gone and would come back on the next read):
    // record a "wipe all" and apply it once it becomes readable
    journalPurgesApplied = emptySet()
    if (wipe("journal") { journalStore.wipe() }) {
        if (purges.journalPurges.isNotEmpty()) purges.journalPurges = emptySet()
    } else if (purges.journalPurges != setOf(MARK_ALL)) {
        purges.journalPurges = setOf(MARK_ALL)
    }
    if (had > 0) publish(status)
}

/**
 * Remove these Apps' raw notifications. Same approach as [digestRemove]: record the delete in [purges] before saving, and clear it only once
 * saved ([saveJournal]); when it cannot be read at that moment, record it and redo it once readable ([loadedJournal]). Without recording, a
 * failed read would mean no deletion at all, and if the delete was not saved and the process died, the file would still hold the old data —
 * then, once this App is allowed again, the raw notifications from the last two days could be read again and fed into digests.
 * It does not delete the whole thing just because it cannot be read: [forgetApps] brings the whole ineligible list on every roster change, so
 * a temporarily unavailable keystore would wipe out all accumulated raw notifications.
 */
internal fun LearnRunner.journalRemove(packages: Set<String>) {
    if (packages.isEmpty()) return
    val j = loadedJournal()
    if (j == null) {
        if (!purges.journalPurges.containsAll(packages)) purges.journalPurges = purges.journalPurges + packages
        return
    }
    if (j.removePackages { it !in packages }) {
        if (!purges.journalPurges.containsAll(packages)) purges.journalPurges = purges.journalPurges + packages
        journalPurgesApplied = journalPurgesApplied + packages
        saveJournal()
    } else if (packages.any { it in purges.journalPurges }) {
        saveJournal()
    }
}

/**
 * Task notification reading ([NoticeSource]): raw notifications and segmented summaries from selected apps between [fromMs] and [toMs]. What the user asked for in the task.
 * null when the master switch is off or the log can't be read. Call on a serial coroutine.
 */
internal fun LearnRunner.notices(fromMs: Long, toMs: Long): NoticeView? {
    if (!on()) return null
    val ok: (String) -> Boolean = { eligible(it) }
    val j = loadedJournal() ?: return null
    // Expire first: the reader should not see anything past its retention
    if (j.expire()) saveJournal()
    // When the digest cannot be read it must not be presented as "no sentences": give the raw notifications as usual and say the sentences are unavailable right now
    val pool = freshDigest()
    val notes = pool?.all().orEmpty()
        .filter { ok(it.packageName) && it.toMs in fromMs until toMs }.sortedBy { it.fromMs }
    val (given, rest) = j.between(fromMs, toMs).partition { ok(it.packageName) }
    // How many apps were withheld (count only): the reader uses it to say "there are still a few apps not looked at" instead of "nothing else today"
    val withheld = rest.filter { eligible(it.packageName) }.mapTo(HashSet()) { it.packageName }.size
    return NoticeView(j.completeSinceMs, given, notes, withheld, notesUnavailable = pool == null)
}
