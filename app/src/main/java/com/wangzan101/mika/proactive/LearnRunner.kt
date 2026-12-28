package com.wangzan101.mika.proactive

import android.service.notification.NotificationListenerService
import com.wangzan101.mika.core.proactive.ContactPool
import com.wangzan101.mika.core.proactive.ContactPoolData
import com.wangzan101.mika.core.proactive.DigestData
import com.wangzan101.mika.core.proactive.DigestPool
import com.wangzan101.mika.core.proactive.LearnBuffer
import com.wangzan101.mika.core.proactive.LearnOutcome
import com.wangzan101.mika.core.proactive.LearnTuning
import com.wangzan101.mika.core.proactive.NoticeJournal
import com.wangzan101.mika.core.proactive.NoticeJournalData
import com.wangzan101.mika.core.proactive.SpanKind
import com.wangzan101.mika.core.proactive.NoticeMessage
import com.wangzan101.mika.core.proactive.NoticeRecord
import com.wangzan101.mika.core.proactive.ObservedContact
import com.wangzan101.mika.core.proactive.TopicPool
import com.wangzan101.mika.core.proactive.TriageConsent
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The scheduler for "learn from notifications": like [TriageRunner] it runs on the serial coroutine of [ProactiveRuntime] and lives only
 * while the watchman runs ([watch]).
 *
 * Power saving: no timers, no polling. It looks only when something happens ([evaluate]): the buffer changed (a new notification came in),
 * the lock state changed, [TriageHooks.busy] changed, the switches/consent/budget/excluded Apps changed ([poke]). "The oldest entry is over
 * 30 minutes old" is only noticed at those moments too. While locked, the request in flight is cancelled and that batch stays pending as before.
 * One batch at a time, and a batch is a single App with at most 12 entries. After a failed digest (one failure recorded) it pauses before the
 * next batch, and the more consecutive failures the longer the pause ([LearnTuning.FAILURE_HOLD_MS]): otherwise, once the model has a problem,
 * every due App would be sent and fail batch after batch. When the pause is over it still waits for the next event before looking.
 * As for the batch itself: a model error, a timeout or an unreadable reply means it is dropped without retry (digesting is just accumulating
 * statistics); a total failure to reach the model (the model is only reachable on the home network and the person is out, etc.) keeps it
 * until the connection is back. Budget exhausted: stop quietly, keep the events, send nothing more that day (recomputed only when the budget is changed).
 * The log ([log]) records only categories and counts, never notification text or topic names.
 *
 * Contacts and relations ride on the same request (when contacts can be read, the request says they may be given), no separate request is
 * made. When applying the result, identities are computed from this batch's events (titles still present) and then topics are linked; after
 * that titles and bodies are cleared as usual.
 *
 * Switch and stored data: [on] is the master switch; when on, notification text is recorded in the journal (tasks can ask about notifications, see [notices]) and digests at every level are made.
 * Turning it off only stops collecting and sending, and deletes the notification text; what was already digested (topics, contacts, sentences from span digests, digests at every level) is cleared together by [clearAll],
 * or deleted on expiry. So clearing and expiry still run when the switch is off; do not assume "off means nothing is stored".
 */
internal class LearnRunner(
    internal val hooks: TriageHooks,
    internal val on: () -> Boolean,
    internal val consent: () -> TriageConsent?,
    internal val budgetLimit: () -> Long,
    internal val language: () -> String,
    /**
     * Whether this app can be digested right now: selected, and not disabled in "App access". Only used to decide whether to collect and send;
     * not used to delete stored data (when the list can't be read every app is "ineligible", which is not the user cancelling) - deletion is done by naming apps in [forgetApps].
     */
    internal val eligible: (String) -> Boolean,
    /** The request slot shared with the decision pass (only one background request at a time); if not given, this gets its own. */
    internal val slot: RequestSlot = RequestSlot(),
    internal val store: TopicPoolStore,
    internal val contactStore: ContactPoolStore = NoContacts,
    internal val purges: LearnPurges = MemoryPurges(),
    internal val journalStore: NoticeJournalStore = NoJournal,
    internal val digestStore: DigestStore = NoDigest,
    /** The App's name (read from the system by package name): used in the daily digest input so the model can say "in WeChat". */
    internal val appLabel: (String) -> String = { it },
    internal val clock: () -> Long = System::currentTimeMillis,
    internal val zone: () -> ZoneId = ZoneId::systemDefault,
    internal val log: (String) -> Unit = {},
) {
    internal val buffer = LearnBuffer()
    internal var pool: TopicPool? = null
    internal var contactPool: ContactPool? = null
    internal val feed = HashMap<String, LearnFeed>()
    internal var lastDistilledAtMs: Long? = null
    internal var budgetOutDay: Long? = null
    /** How many consecutive batches failed to digest, and therefore until when it is paused (see [held]). */
    internal var failures = 0
    internal var holdUntilMs = 0L
    /** Pending deletes already applied in memory but not yet saved (see [purge]): cleared from the record at the moment they are saved. */
    internal var topicPurgesApplied: Set<String> = emptySet()
    /** The ids of topics present in the file (captured on load and on every save): extra ones in memory (just distilled, not yet saved) are not in it. */
    internal var savedTopics: Set<String> = emptySet()
    internal var contactPurgesApplied: Set<String> = emptySet()
    internal var digestPurgesApplied: Set<String> = emptySet()
    internal var journalPurgesApplied: Set<String> = emptySet()
    /**
     * The digest failed to save last time: memory is newer than the file. Before sending any segmented, daily, weekly or monthly digest
     * request, save it first; if it still cannot be saved, do not send — the result could not be kept, so sending would just waste a model call.
     */
    internal var digestUnsaved = false
    /** The notification journal: read on first use ([loadedJournal]); [journalUnsaved] is the number of changes not yet saved. */
    internal var journal: NoticeJournal? = null
    internal var journalUnsaved = 0
    /** Sentences accumulated by segmented digests: read on first use ([loadedDigest]). */
    internal var digestPool: DigestPool? = null
    /** Which App the segmented digest batch in flight belongs to (null when none); it shares [inFlight] with the topic-digest batch, only one at a time. */
    internal var notesApp: String? = null
    /** Which day the daily digest being made belongs to (null when none); it also occupies [inFlight]. */
    internal var dayInFlight: Long? = null
    /** How many times each day's daily digest has been tried in this process (so an unreadable reply is not retried forever). */
    internal val dayTries = HashMap<Long, Int>()
    /**
     * How many times the "so far" (automatic) one has failed in this process, tracked separately: it must not count toward [dayTries] -
     * otherwise if today's automatic tries were all unreadable, tomorrow's full digest for today would not be tried, and later days would wait behind it.
     */
    internal val partialTries = HashMap<Long, Int>()
    /** Which week (month) the weekly (monthly) digest being made belongs to (null when none); it also occupies [inFlight]. */
    internal var spanInFlight: Pair<SpanKind, Long>? = null
    /** How many times each week's/month's digest has been tried in this process. */
    internal val spanTries = HashMap<Pair<SpanKind, Long>, Int>()
    internal var status = LearnStatus.Off

    internal val mutable = MutableStateFlow(LearnState())
    val state: StateFlow<LearnState> = mutable.asStateFlow()
    internal val contactsFlow = MutableStateFlow<List<ObservedContact>>(emptyList())
    /** Contacts as they are now (for the diagnostics page); empty when not yet read or unreadable. */
    val contacts: StateFlow<List<ObservedContact>> = contactsFlow.asStateFlow()

    internal var host: CoroutineScope? = null
    internal var readLocked: () -> Boolean = { true }
    internal var inFlight: Job? = null

    internal val requestActive: Boolean get() = inFlight?.isActive == true

    suspend fun watch(locked: StateFlow<Boolean>, readLocked: () -> Boolean) {
        var mine: CoroutineScope? = null
        try {
            coroutineScope {
                mine = this
                inFlight?.cancel()
                inFlight = null
                slot.release(this@LearnRunner)
                slot.listen(this@LearnRunner) { evaluate() }
                // Also clear "whose request is in flight" left over from the previous watch: keeping it would make another request sent now be taken for it and cancelled by mistake
                notesApp = null
                dayInFlight = null
                spanInFlight = null
                buffer.abort()
                host = this
                this@LearnRunner.readLocked = readLocked
                launch { buffer.state.collect { evaluate() } }
                launch { locked.collect { evaluate() } }
                // The journal has no timer: on every lock and unlock, delete expired entries and save what is unsaved (the process is usually reaped by the system after the screen locks)
                launch { locked.collect { tendJournal() } }
                launch { hooks.busy.collect { evaluate() } }
                awaitCancellation()
            }
        } finally {
            if (host === mine) {
                host = null
                inFlight = null
                notesApp = null
                dayInFlight = null
                spanInFlight = null
                // No longer watching (Claire off): save what is not yet in the journal
                if (on()) saveJournal()
                buffer.abort()
                publish(if (on()) LearnStatus.Paused else LearnStatus.Off)
                slot.unlisten(this)
                slot.release(this)
                slot.wakeOthers(this)
            }
        }
    }

    /**
     * The inbox took one entry (already cleaned, filtered and deduplicated). Not captured while the master switch is off or this App is not
     * learned from; also not captured before the user has consented to sending notifications to the model — without consent nothing is
     * accumulated for learning and no raw text is persisted either (master switch on but no model configured, waiting for user confirmation).
     * If consent was given and only the provider or model changed, pending re-confirmation, capture as usual: learning resumes after confirmation.
     */
    fun capture(record: NoticeRecord, newMessages: List<NoticeMessage> = emptyList()) {
        if (!on() || consent() == null || !eligible(record.packageName)) return
        // The notification journal only keeps what summarization keeps
        record(record)
        if (buffer.capture(record, newMessages)) bump(record.packageName) { it.copy(captured = it.captured + 1) }
    }

    /**
     * This notification key is really a status display reposted over and over (navigation prompts and the like, see [LiveUpdates]): the
     * entries captured under it from [sinceMs] on (this burst of reposts) that have not been digested yet are removed, and so are those in the
     * raw notification journal. Earlier ones under the same key are left alone — many Apps use a single notification key for all pushes.
     */
    fun dropLive(key: String, packageName: String, sinceMs: Long) {
        // The request in flight may contain exactly these: the segmented digest batch being written for this App, or this key's entries for
        // this burst inside the topic-digest batch. Cancel it (as when clearing an App): otherwise, when the reply comes back, the sentences
        // written from them and the topics distilled from them would still be saved. After cancelling, the topic-digest batch returns to
        // pending and is cleaned up below too (otherwise a second cancellation, from a screen lock and the like, would send them out again);
        // the rest is sent as usual
        val stopped = notesApp == packageName || buffer.sending().any { it.key == key && it.postedAtMs >= sinceMs }
        if (stopped) stopRequest()
        buffer.forgetKey(key, sinceMs)
        if (on()) {
            // The raw notification journal: record it first like a per-App delete (see [LearnPurges.journalPurges]). Ones unreadable right now,
            // or removed without being saved, are redone once readable — otherwise they would still count as undigested and be sent to the model again with the next segmented digest
            val keyId = com.wangzan101.mika.core.proactive.NoticeDedup.idOf(key)
            val mark = MARK_KEY + keyId + KEY_SINCE + sinceMs
            val j = loadedJournal()
            if (j == null) {
                purges.journalPurges = purges.journalPurges + mark
            } else if (j.removeKey(keyId, sinceMs, sinceMs + LIVE_WINDOW_MS)) {
                purges.journalPurges = purges.journalPurges + mark
                journalPurgesApplied = journalPurgesApplied + mark
                saveJournal()
            }
        }
        if (stopped && host != null) evaluate()
    }

    /** A recorded "remove this notification key for this burst": the key's hash and since when; null for other markers or malformed ones. */
    internal fun keyIn(mark: String): Pair<String, Long>? {
        if (!mark.startsWith(MARK_KEY)) return null
        val parts = mark.removePrefix(MARK_KEY).split(KEY_SINCE)
        val since = parts.getOrNull(1)?.toLongOrNull()
        return if (parts.size == 2 && parts[0].isNotEmpty() && since != null) parts[0] to since else null
    }

    /** Record into the notification journal; once [JOURNAL_FLUSH_EVERY] unsaved entries have piled up, save once (if the process dies between saves, at most that many entries are lost, or those since the last screen lock). */
    internal fun record(record: NoticeRecord) {
        val j = loadedJournal() ?: return
        val added = j.add(record)
        if (added == 0) return
        journalUnsaved += added
        if (journalUnsaved >= JOURNAL_FLUSH_EVERY) saveJournal() else publish(status)
    }

    /** The system says this notification was removed: record an open or a dismissal; "clear all" says nothing. For already-digested ones, add it to the topic it was assigned to. */
    fun removed(key: String, reason: Int) {
        val outcome = outcomeOf(reason)
        val late = buffer.outcome(key, outcome)
        if (late.isEmpty()) return
        val p = loadedPool() ?: return
        if (p.addOutcome(late, outcome)) save(p)
    }

    /**
     * These apps are no longer summarized (user unchecked them, or disabled them in "App access"): the raw notification text they stored, the sentences from segmented summarization,
     * and the sentences in digests at every level that relied on them are removed; topics and contacts are left alone. Done even when the master switch is off.
     * Delete by name, not "delete everything that is not eligible now": when the list of which apps to read cannot be read, no app is eligible, and that would wipe everything accumulated.
     * If the digest file cannot be read right now, record it and do it later when it can be read. Must be called on the serial coroutine.
     */
    fun forgetApps(packages: Set<String>) {
        if (packages.isNotEmpty()) {
            if (on()) journalRemove(packages)
            // The daily (weekly, monthly) digest being made may contain sentences from the App just removed: cancel it, then redo it from what is left
            digestRemove(packages, stopRequests = true)
        }
        poke()
    }

    /** The switch, consent, or the apps not to summarize changed: drop events of apps no longer collected, stop in-flight requests that should stop, and re-evaluate. Must be called on the serial coroutine. */
    fun poke() {
        val sending = buffer.sending().firstOrNull()?.packageName
        if (sending != null && (!on() || !eligible(sending))) stopRequest()
        notesApp?.let { if (!on() || !eligible(it)) stopRequest() }
        if ((dayInFlight != null || spanInFlight != null) && !on()) stopRequest()
        buffer.purge(eligible)
        // Raw notifications: when the master switch is off, delete the whole thing. Already summarized sentences and digests at every level are not deleted here;
        // when an app is no longer summarized, what it stored is removed by name in forgetApps; nothing is deleted here based on eligibility
        if (!on()) dropJournal()
        if (host != null) evaluate() else publish(if (on()) LearnStatus.Paused else LearnStatus.Off)
    }

    /**
     * Turn off proactive capability: cancel requests, clear unprocessed events, raw notifications and counts. What has already been summarized (topics, contacts, sentences, digests at every level)
     * is cleared by [clearAll].
     */
    fun clear() {
        stopRequest()
        buffer.clear()
        dropJournal()
        feed.clear()
        lastDistilledAtMs = null
        failures = 0
        holdUntilMs = 0L
        publish(if (on()) LearnStatus.Paused else LearnStatus.Off)
    }

    companion object {
        /** A recorded "wipe all": the whole thing could not be deleted (cannot save, the file cannot be deleted either); once readable, clear everything inside it. */
        internal const val MARK_ALL = ":all"
        // [PURGE_SENSITIVE]、[MARK_TOPIC]、[MARK_CONTACT]、[MARK_MERGE]、[MARK_NOTE]、[MARK_DAY]、[MARK_WEEK]、[MARK_MONTH]
        // No path records these any more: they were left by deletes and merges on the old "What Claire knows" page, and are only replayed when reading old-version records not yet flushed to disk
        // (see purgeTopics, purgeContacts, applyDigestPurges). Anything not starting with a colon is a package name (package names contain no colon).
        /** "Delete the sensitive category". */
        internal const val PURGE_SENSITIVE = ":sensitive"
        /** Single delete: followed by an id (topic, contact, one segmented sentence) or an epoch day (the starting day of a day, week or month digest). */
        internal const val MARK_TOPIC = ":topic:"
        internal const val MARK_CONTACT = ":contact:"
        /** On the raw notification journal: the entries of a notification key for one burst. Followed by the key's hash, [KEY_SINCE], and since when (ms). */
        internal const val MARK_KEY = ":key:"
        internal const val KEY_SINCE = "@"
        /** How long a burst is: the window looked back at when recognizing a status display. */
        internal const val LIVE_WINDOW_MS = com.wangzan101.mika.core.proactive.LiveUpdates.WINDOW_MS
        /** A merge: followed by the merged-away topic id, [MERGE_INTO], and the topic id merged into. May be recorded on both the topic and contact stores. */
        internal const val MARK_MERGE = ":merge:"
        internal const val MERGE_INTO = ">"
        internal const val MARK_NOTE = ":note:"
        internal const val MARK_DAY = ":day:"
        internal const val MARK_WEEK = ":week:"
        internal const val MARK_MONTH = ":month:"

        /** Used when contacts are not stored (tests, or no store provided): always loads empty, and saving keeps nothing. */
        internal object NoContacts : ContactPoolStore {
            override fun load() = ContactPoolData()
            override fun save(data: ContactPoolData) {}
            override fun dropBroken() {}
            override fun wipe() {}
        }

        /** How many "nothing to merge" weekly (monthly) digests may be recorded directly in a row (a guard against a bug that never terminates). */
        internal const val AUTO_SPANS_MAX = 64

        /** Save the journal once this many unsaved entries have piled up. */
        const val JOURNAL_FLUSH_EVERY = 20

        /** Used when the daily notification digest is not stored (tests, or no store provided). */
        internal object NoDigest : DigestStore {
            override fun load() = DigestData()
            override fun save(data: DigestData) {}
            override fun wipe() {}
        }

        /** Used when the notification journal is not stored (tests, or no store provided). */
        internal object NoJournal : NoticeJournalStore {
            override fun load(): NoticeJournalData? = null
            override fun save(data: NoticeJournalData) {}
            override fun wipe() {}
        }

        /** Kept in memory only (for tests; the real one is [ProactivePrefs]). */
        internal class MemoryPurges : LearnPurges {
            override var topicPurges: Set<String> = emptySet()
            override var contactPurges: Set<String> = emptySet()
            override var digestPurges: Set<String> = emptySet()
            override var journalPurges: Set<String> = emptySet()
        }

        /** The system's removal reason → what the user did. Only an open or a single dismissal counts; "clear all" and the rest say nothing. */
        fun outcomeOf(reason: Int): LearnOutcome = when (reason) {
            NotificationListenerService.REASON_CLICK -> LearnOutcome.Opened
            NotificationListenerService.REASON_CANCEL -> LearnOutcome.Dismissed
            else -> LearnOutcome.None
        }
    }
}
