package com.wangzan101.mika.proactive

import com.wangzan101.mika.core.proactive.ContactPool
import com.wangzan101.mika.core.proactive.DigestPool
import com.wangzan101.mika.core.proactive.SpanKind
import com.wangzan101.mika.core.proactive.TopicPool
import kotlinx.coroutines.CancellationException
import com.wangzan101.mika.proactive.LearnRunner.Companion.PURGE_SENSITIVE
import com.wangzan101.mika.proactive.LearnRunner.Companion.MARK_ALL
import com.wangzan101.mika.proactive.LearnRunner.Companion.MARK_TOPIC
import com.wangzan101.mika.proactive.LearnRunner.Companion.MARK_CONTACT
import com.wangzan101.mika.proactive.LearnRunner.Companion.MARK_MERGE
import com.wangzan101.mika.proactive.LearnRunner.Companion.MERGE_INTO
import com.wangzan101.mika.proactive.LearnRunner.Companion.MARK_NOTE
import com.wangzan101.mika.proactive.LearnRunner.Companion.MARK_DAY
import com.wangzan101.mika.proactive.LearnRunner.Companion.MARK_WEEK
import com.wangzan101.mika.proactive.LearnRunner.Companion.MARK_MONTH

// Learning: clear all, and redo deletions recorded but not yet persisted
/** A recorded merge: the merged-away topic id and the id merged into; null for non-merge markers or malformed ones. */
internal fun LearnRunner.mergeIn(mark: String): Pair<String, String>? {
    if (!mark.startsWith(MARK_MERGE)) return null
    val ids = mark.removePrefix(MARK_MERGE).split(MERGE_INTO)
    return if (ids.size == 2 && ids[0].isNotEmpty() && ids[1].isNotEmpty()) ids[0] to ids[1] else null
}

/**
 * Clear everything: topics and contacts (contacts do not go into "no longer recorded"; this is a fresh start). Whichever store cannot be
 * read, its file is deleted outright: clearing must not end up doing nothing just because it cannot be read (deleting the contacts file that
 * way also loses the "no longer recorded" list: unreadable means it cannot be kept). Ones that can be read are cleared and saved as usual,
 * and the old files saved aside are deleted too.
 */
internal fun LearnRunner.clearAll() {
    // Cancel the batch in flight and clear the unsent ones in the buffer: otherwise a reply coming back would add back what was just cleared, and the remaining notification text would still be sent to the model later
    stopRequest()
    buffer.clear()
    val p = loadedPool()
    val topicsCleared: Boolean
    if (p != null) {
        topicsGone(p.all().map { it.id }.toSet())
        p.clear()
        // Cleared but not saved: the file still holds the old data and it would come back on the next start. So delete the file
        topicsCleared = save(p) || wipe("topics") { store.wipe() }
    } else {
        topicsCleared = wipe("topics") { store.wipe() }
        pool = TopicPool()
    }
    val c = loadedContacts()
    val contactsCleared: Boolean
    if (c != null) {
        // Save even when memory is already empty: a previous delete may not have been saved and the file may still hold the old data — skipping
        // the save here, with the recorded pending deletes cleared below, would bring the old contacts back on the next start
        c.clear()
        contactsCleared = saveContacts(c) || wipe("contacts") { contactStore.wipe() }
    } else {
        contactsCleared = wipe("contacts") { contactStore.wipe() }
        contactPool = ContactPool()
        contactsFlow.value = emptyList()
    }
    dropBroken()
    // Cleared and persisted: no deletes are left to redo. When it was neither saved nor deleted (the file still holds the old data): record a
    // "wipe all"; memory is already empty, so it is cleared when the next save succeeds; if the process dies before that, it is applied on the
    // next load (see purgeTopics, purgeContacts)
    purges.topicPurges = if (topicsCleared) emptySet() else setOf(MARK_ALL)
    topicPurgesApplied = purges.topicPurges
    purges.contactPurges = if (contactsCleared) emptySet() else setOf(MARK_ALL)
    contactPurgesApplied = purges.contactPurges
    // Clear the raw notifications and the daily notification digest too (whatever cannot be deleted is recorded by each of them, see dropJournal, dropDigest)
    dropJournal()
    dropDigest()
    if (host != null) evaluate()
}

/**
 * Redo [what] on the topic pool (when reading out, after [clearAll] was not persisted): now only "clear all" ([MARK_ALL]) is still recorded;
 * the other kinds were recorded by older versions and not yet persisted (see the note above [LearnRunner.Companion.PURGE_SENSITIVE]); do them, save, and cross them off.
 */
internal fun LearnRunner.purgeTopics(p: TopicPool, what: Set<String>) {
    if (what.isEmpty()) return
    val gone = HashSet<String>()
    // Follow the recorded order (see [LearnPurges]): when a delete came after a merge, it deletes the merged result, and the names merged into
    // it must enter "no longer recorded" as well; when a name was deleted first and another topic with the same name was later merged into
    // something else, that name counts as merged away. Re-applying ones already saved changes nothing: the merged-away or deleted id is gone,
    // and an id is never assigned to another topic
    for (w in what) when {
        w == MARK_ALL -> { gone += p.all().map { it.id }; p.clear() }
        w == PURGE_SENSITIVE -> gone += p.deleteSensitive()
        w.startsWith(MARK_MERGE) -> mergeIn(w)?.let { (from, into) -> p.merge(from, into) }
        w.startsWith(MARK_TOPIC) -> w.removePrefix(MARK_TOPIC).let { if (p.delete(it)) gone += it }
        // Other markers are not the topic pool's business (and must not be treated as package names to clear)
        w.startsWith(":") -> {}
        else -> gone += p.clearApp(w)
    }
    topicPurgesApplied = topicPurgesApplied + what
    topicsGone(gone)
    save(p)
}

internal fun LearnRunner.purgeContacts(c: ContactPool, what: Set<String>) {
    if (what.isEmpty()) return
    // Follow the recorded order. Recorded merges: links to the merged-away topic are repointed to the one merged into
    for (w in what) when {
        w == MARK_ALL -> c.clear()
        w == PURGE_SENSITIVE -> c.deleteSensitive()
        w.startsWith(MARK_MERGE) -> mergeIn(w)?.let { (from, into) -> c.remapTopic(from, into) }
        // Even if it is gone it must be recorded into "no longer recorded" (see [ContactPool.forget])
        w.startsWith(MARK_CONTACT) -> c.forget(w.removePrefix(MARK_CONTACT))
        w.startsWith(":") -> {}
        else -> c.clearApp(w)
    }
    contactPurgesApplied = contactPurgesApplied + what
    saveContacts(c)
}

/**
 * Run one delete pass over the digest store following [marks] (package name: remove this App's; markers: the single sentence, day, week or
 * month to delete). Returns the entries that actually deleted something.
 */
internal fun LearnRunner.applyDigestPurges(d: DigestPool, marks: Set<String>): Set<String> = marks.filterTo(HashSet()) { w ->
    when {
        w == MARK_ALL -> d.clear()
        w.startsWith(MARK_NOTE) -> d.delete(w.removePrefix(MARK_NOTE))
        w.startsWith(MARK_DAY) -> w.removePrefix(MARK_DAY).toLongOrNull()?.let(d::deleteDay) ?: false
        w.startsWith(MARK_WEEK) -> w.removePrefix(MARK_WEEK).toLongOrNull()?.let { d.deleteSpan(SpanKind.Week, it) } ?: false
        w.startsWith(MARK_MONTH) -> w.removePrefix(MARK_MONTH).toLongOrNull()?.let { d.deleteSpan(SpanKind.Month, it) } ?: false
        w.startsWith(":") -> false
        else -> d.removePackages { it != w }
    }
}

/**
 * Delete things from the digest store ([marks] format in [applyDigestPurges]). Whatever is deleted is recorded into [purges] before saving,
 * and cleared only once saved (see [saveDigest]): anything not saved before the process died is redone on the next load ([loadedDigest]).
 * When unreadable at the moment, everything is recorded and redone once readable. When nothing was deleted but some of it was left unsaved
 * last time: save once more. [stopRequests]: when something was deleted, cancel the daily (weekly, monthly) digest in progress.
 */
internal fun LearnRunner.digestRemove(marks: Set<String>, stopRequests: Boolean = false) {
    if (marks.isEmpty()) return
    val pending = purges.digestPurges
    val d = loadedDigest()
    if (d == null) {
        if (!pending.containsAll(marks)) purges.digestPurges = pending + marks
        return
    }
    val done = applyDigestPurges(d, marks)
    if (done.isNotEmpty()) {
        if (stopRequests && (dayInFlight != null || spanInFlight != null)) stopRequest()
        if (!purges.digestPurges.containsAll(done)) purges.digestPurges = purges.digestPurges + done
        digestPurgesApplied = digestPurgesApplied + done
        saveDigest(d)
    } else if (marks.any { it in purges.digestPurges }) {
        saveDigest(d)
    }
}

/** After clearing: delete both separately saved old files (unreadable copies may still hold what was just cleared). If deletion fails, just log it. */
internal fun LearnRunner.dropBroken() {
    wipe("topics copies") { store.dropBroken() }
    wipe("contacts copies") { contactStore.dropBroken() }
}

/** Returns true when deleted; when it cannot be deleted, it only logs and returns false. */
internal inline fun LearnRunner.wipe(what: String, block: () -> Unit): Boolean =
    try {
        block()
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn could not delete $what: ${e.javaClass.simpleName}")
        false
    }
