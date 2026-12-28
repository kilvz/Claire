package com.wangzan101.mika.proactive

import com.wangzan101.mika.core.proactive.DigestData
import com.wangzan101.mika.core.proactive.DigestPool
import com.wangzan101.mika.core.proactive.LearnTuning
import com.wangzan101.mika.core.proactive.ProactiveCall
import com.wangzan101.mika.core.proactive.NoticeDay
import com.wangzan101.mika.core.proactive.DigestLevel
import com.wangzan101.mika.core.proactive.DigestLine
import com.wangzan101.mika.core.proactive.DigestView
import com.wangzan101.mika.core.proactive.DigestViewLine
import com.wangzan101.mika.core.proactive.DigestsView
import com.wangzan101.mika.core.proactive.NoticeSpan
import com.wangzan101.mika.core.proactive.SpanKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import com.wangzan101.mika.proactive.LearnRunner.Companion.MARK_ALL
import com.wangzan101.mika.proactive.LearnRunner.Companion.AUTO_SPANS_MAX

// Learning: reading, writing and triggering of day/week/month digests
/**
 * Digests stored for tasks to read ([NoticeSource.digests]): per-day (per-week, per-month) digests, newest first; each one only gives sentences whose backing apps are all still selected,
 * a digest that can give no sentence at all is not listed. Same conditions as [notices]; null when the stored one cannot be read. Call on a serial coroutine.
 */
internal fun LearnRunner.digests(which: DigestLevel): DigestsView? {
    if (!on()) return null
    val ok: (String) -> Boolean = { eligible(it) }
    val pool = freshDigest() ?: return null
    var withheld = 0
    fun view(start: Long, end: Long, madeAtMs: Long, partial: Boolean, lines: List<DigestLine>, leftOut: Int): DigestView? {
        val (given, rest) = lines.filter { it.apps.isNotEmpty() }.partition { it.apps.all(ok) }
        withheld += rest.size
        return if (given.isEmpty()) null else DigestView(start, end, madeAtMs, partial, given.map { DigestViewLine(it.text, it.apps) }, leftOut)
    }
    val out = when (which) {
        DigestLevel.Day -> pool.days().mapNotNull { view(it.day, it.day, it.madeAtMs, it.partial, it.lines, it.leftOut) }
        DigestLevel.Week -> pool.spans(SpanKind.Week).mapNotNull { view(it.start, it.start + 6, it.madeAtMs, it.partial, it.lines, it.leftOut) }
        DigestLevel.Month -> pool.spans(SpanKind.Month).mapNotNull {
            val cover = DigestPool.monthCover(it.start)
            view(cover.first, cover.last, it.madeAtMs, it.partial, it.lines, it.leftOut)
        }
    }
    return DigestsView(out, withheld)
}

/**
 * Before using digests (giving them to tasks, picking which one to make): first drop the ones past retention, and save if anything was dropped.
 * Expiry does not rely on a timer (nothing runs with the screen off); whoever reads clears first — otherwise expired digests would still be carried into tasks.
 */
internal fun LearnRunner.freshDigest(): DigestPool? = loadedDigest()?.also { if (it.expire(dayOf(clock()))) saveDigest(it) }

/** Read once if it is not loaded yet; null when it cannot be read (keystore temporarily unavailable, IO) and retried next time — never overwrite the file with an empty one. */
internal fun LearnRunner.loadedDigest(): DigestPool? {
    digestPool?.let { return it }
    return try {
        DigestPool(digestStore.load()).also {
            digestPool = it
            // Pending deletes that were recorded but not yet persisted (unreadable at the time, or deleted without being saved): redo them now. Clear them from the record only once saved (see saveDigest)
            val pending = purges.digestPurges
            if (pending.isNotEmpty()) {
                applyDigestPurges(it, pending)
                digestPurgesApplied = digestPurgesApplied + pending
                saveDigest(it)
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn digest unavailable: ${e.javaClass.simpleName}")
        null
    }
}

/** Returns true when saved. */
internal fun LearnRunner.saveDigest(pool: DigestPool): Boolean {
    return try {
        digestStore.save(pool.data())
        digestUnsaved = false
        // The deletes that were performed are now saved: stop recording them, so they are not redone later and do not wipe out what has been added since
        if (digestPurgesApplied.isNotEmpty()) {
            purges.digestPurges = purges.digestPurges - digestPurgesApplied
            digestPurgesApplied = emptySet()
        }
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("learn digest save failed: ${e.javaClass.simpleName}")
        digestUnsaved = true
        false
    }
}

/** Rolls the in-memory digests back to how they were at [data]. Recorded deletions are unaffected: they are already applied in [data] and stay recorded until saved. */
internal fun LearnRunner.restoreDigest(data: DigestData) {
    digestPool = DigestPool(data)
}

/** Delete the whole thing: both in memory and on disk (also delete it when it cannot be read). */
internal fun LearnRunner.dropDigest() {
    if (notesApp != null || dayInFlight != null || spanInFlight != null) stopRequest()
    digestPool = null
    digestUnsaved = false
    dayTries.clear()
    partialTries.clear()
    spanTries.clear()
    // Same as dropJournal: once it is deleted there is nothing left to redo; if it cannot be deleted, record a "wipe all" and apply it once it is readable
    digestPurgesApplied = emptySet()
    purges.digestPurges = if (wipe("digest") { digestStore.wipe() }) emptySet() else setOf(MARK_ALL)
}

/** The topic is gone: nothing on events or contacts points to it anymore. */
internal fun LearnRunner.topicsGone(ids: Set<String>) {
    if (ids.isEmpty()) return
    buffer.forgetTopics(ids)
    val c = contactPool ?: loadedContacts() ?: return
    if (c.forgetTopics(ids)) saveContacts(c)
}

/**
 * Which day's daily digest (level 2) should be made now: the earliest day before today that has sentences, has no full digest yet, and whose notices have all had segment digests;
 * if none, check whether today's "so far" one should be made automatically ([DigestPool.todayAutoDue]; second item of the return is true).
 * Days already tried [LearnTuning.DAY_TRIES_MAX] times in this process without success are not tried again. Null when none.
 */
internal fun LearnRunner.dayToDigest(now: Long): Pair<Long, Boolean>? {
    // Every time we check for digests to make, first drop the expired ones: stored digests are deleted on schedule, not by tasks reading them
    val pool = freshDigest() ?: return null
    val today = dayOf(now)
    val j = journal
    pool.dueDay(today) { d ->
        (dayTries[d] ?: 0) < LearnTuning.DAY_TRIES_MAX && (j == null || !j.hasPending(startOf(d), startOf(d + 1), eligible))
    }?.let { return it to false }
    // Today's: once enough sentences have accumulated and enough time has passed since the last one, automatically make a "so far" digest
    if ((partialTries[today] ?: 0) < LearnTuning.DAY_TRIES_MAX && pool.todayAutoDue(today, now)) return today to true
    return null
}

internal fun LearnRunner.startOf(day: Long): Long = java.time.LocalDate.ofEpochDay(day).atStartOfDay(zone()).toInstant().toEpochMilli()

/**
 * Level 2 of the daily notification digest: merge the segmented digests of every App for [day] into one. Only level 1 sentences go into the
 * request, no raw notification text. Consent, model creation and the pause after a failure work the same as for the other batches.
 */
internal fun LearnRunner.sendDay(scope: CoroutineScope, day: Long, partial: Boolean) {
    val pool = loadedDigest() ?: return publish(LearnStatus.StoreUnavailable)
    if (consent() == null) return publish(LearnStatus.NeedsConsent)
    val input = pool.dayInput(day)
    if (input.isEmpty()) return publish(LearnStatus.Idle)
    sendRollup(
        scope, "day digest", ProactiveCall.Day, pool,
        begin = { dayInFlight = day },
        request = { model, lang, z -> NoticeDay(model, lang).digest(input, z, appLabel) },
        apply = {
            // Sentences of Apps that were cleared mid-flight: setDay drops every sentence that was based on them
            pool.setDay(day, input, it.lines, clock(), partial, it.brief)
            "${input.size} notes, ${pool.day(day)?.lines?.size ?: 0} lines, partial=$partial, brief=${pool.day(day)?.brief?.isNotEmpty() == true}"
        },
        tried = { (if (partial) partialTries else dayTries).let { it[day] = (it[day] ?: 0) + 1 } },
    )
}

/**
 * Which week or month to digest now (levels 3 and 4): the earliest week that has finished, whose lower level is all done, and that has no complete digest yet;
 * if no week is due, look at months. If the lower level has not a single sentence, don't ask the model, just record it as done.
 * Anything that failed [LearnTuning.SPAN_TRIES_MAX] tries in this process is not retried. Returns null if nothing is due.
 */
internal fun LearnRunner.spanToDigest(now: Long): Pair<SpanKind, Long>? {
    val pool = loadedDigest() ?: return null
    val today = dayOf(now)
    val j = journal
    fun given(kind: SpanKind, start: Long) = (spanTries[kind to start] ?: 0) >= LearnTuning.SPAN_TRIES_MAX
    // Automatic ones: only complete lower-level digests are taken as input; a period with no sentence at all is simply recorded (the level above does not have to wait for it)
    fun auto(kind: SpanKind, due: () -> Long?): Long? {
        repeat(AUTO_SPANS_MAX) {
            val start = due() ?: return null
            if (pool.spanInput(kind, start, withPartial = false).isNotEmpty()) return start
            pool.setSpan(kind, start, emptyList(), emptyList(), now, partial = false)
            saveDigest(pool)
            log("${kind.name.lowercase()} digest: nothing to merge, recorded empty")
        }
        return null
    }
    auto(SpanKind.Week) {
        pool.dueWeek(
            today,
            // Days that still owe a daily digest come first (those that failed a few times do not hold it up); days with notifications not yet segmented wait as well
            waitForDay = { d, owed ->
                (owed && (dayTries[d] ?: 0) < LearnTuning.DAY_TRIES_MAX) || (j != null && j.hasPending(startOf(d), startOf(d + 1), eligible))
            },
            skip = { given(SpanKind.Week, it) },
        )
    }?.let { return SpanKind.Week to it }
    auto(SpanKind.Month) {
        pool.dueMonth(today, waitForWeek = { w, owed -> owed && !given(SpanKind.Week, w) }, skip = { given(SpanKind.Month, it) })
    }?.let { return SpanKind.Month to it }
    return null
}

/**
 * Levels 3 and 4 of daily message digest: merge this week's daily digests (this month's weekly digests) into one. Only the lower level's sentences go into the request,
 * and only complete ones (done only once the week or month has finished).
 */
internal fun LearnRunner.sendSpan(scope: CoroutineScope, kind: SpanKind, start: Long) {
    val pool = loadedDigest() ?: return publish(LearnStatus.StoreUnavailable)
    if (consent() == null) return publish(LearnStatus.NeedsConsent)
    val input = pool.spanInput(kind, start, withPartial = false)
    if (input.isEmpty()) return publish(LearnStatus.Idle)
    val name = "${kind.name.lowercase()} digest"
    sendRollup(
        scope, name, ProactiveCall.Span, pool,
        begin = { spanInFlight = kind to start },
        request = { model, lang, _ -> NoticeSpan(model, lang).digest(kind, start, input, appLabel) },
        apply = {
            // Sentences deleted mid-flight or whose App was cleared: setSpan drops every sentence that was based on them
            pool.setSpan(kind, start, input, it.lines, clock(), partial = false, it.brief)
            "${input.size} lines in, ${pool.span(kind, start)?.lines?.size ?: 0} lines, brief=${pool.span(kind, start)?.brief?.isNotEmpty() == true}"
        },
        tried = { spanTries[kind to start] = (spanTries[kind to start] ?: 0) + 1 },
    )
}
