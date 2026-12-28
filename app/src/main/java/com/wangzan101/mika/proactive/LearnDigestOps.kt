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

// 学习:日/周/月摘要的读写与触发
/**
 * 任务读存着的归纳用([NoticeSource.digests]):各天(各周、各月)的归纳,新的在前;每份只给依据的 App 都还选着的句子,
 * 一句都给不出来的那份不列。条件和 [notices] 一样;存着的那份读不出来时为 null。在串行协程上调。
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
 * 要拿归纳去用(给任务、挑该做哪一份)之前:过了留存期的先去掉,有去掉的就存。
 * 到期不靠定时器(息屏不干活),谁来读谁先清——不然过期的归纳照样会被带进任务。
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

/** 内存里的归纳退回到 [data] 那时的样子。记着的删除不受影响:它们已经做在 [data] 里了,存上之前一直记着。 */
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
 * 现在该做哪一天的当日归纳(第 2 级):今天之前、有句子、还没有完整归纳、那天的通知也都做过分段归纳的最早的一天;
 * 没有,再看今天「到现在为止」的要不要自动做一份([DigestPool.todayAutoDue];返回的第二项为 true)。
 * 在这个进程里试过 [LearnTuning.DAY_TRIES_MAX] 次还不成的不再试。没有为 null。
 */
internal fun LearnRunner.dayToDigest(now: Long): Pair<Long, Boolean>? {
    // 每次看有没有归纳要做,都先把到期的去掉:存着的归纳按期删,不靠任务来读
    val pool = freshDigest() ?: return null
    val today = dayOf(now)
    val j = journal
    pool.dueDay(today) { d ->
        (dayTries[d] ?: 0) < LearnTuning.DAY_TRIES_MAX && (j == null || !j.hasPending(startOf(d), startOf(d + 1), eligible))
    }?.let { return it to false }
    // 今天的:句子攒够了、离上一份够久了就自动做一份「到现在为止」的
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
 * 现在该做哪一周、哪个月的归纳(第 3、4 级):已经过完、下一级都做完了、还没有完整归纳的最早的一周,
 * 没有该做的周再看月。下一级一句话都没有的,不问模型,直接记成做过了。
 * 在这个进程里试过 [LearnTuning.SPAN_TRIES_MAX] 次还不成的不再试。没有为 null。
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
 * 当日消息归纳的第 3、4 级:把这一周各天的当日归纳(这个月各周的周归纳)合成一份。放进请求的只有下一级的句子,
 * 而且只拿完整的(这一周、这个月已经过完才做)。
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
