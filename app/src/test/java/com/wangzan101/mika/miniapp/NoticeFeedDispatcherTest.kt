package com.wangzan101.mika.miniapp

import com.wangzan101.mika.core.miniapp.ActionResult
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.FeedOn
import com.wangzan101.mika.core.miniapp.FeedState
import com.wangzan101.mika.core.miniapp.JdbcOpener
import com.wangzan101.mika.core.miniapp.LocalMiniAppPort
import com.wangzan101.mika.core.miniapp.MiniAppHost
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import com.wangzan101.mika.core.miniapp.MiniAppSamples
import com.wangzan101.mika.core.miniapp.MiniAppSaver
import com.wangzan101.mika.core.miniapp.MiniAppStore
import com.wangzan101.mika.core.miniapp.NotificationOn
import com.wangzan101.mika.core.miniapp.parseManifest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

/** Notification data-source dispatch (design doc §9.2): real storage and ports (JDBC), with the lightweight model swapped for a fake function that records prompts. */
@OptIn(ExperimentalCoroutinesApi::class)
class NoticeFeedDispatcherTest {
    @get:Rule val tmp = TemporaryFolder()

    private val now = 1_800_000_000_000L
    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }) }
    private val port by lazy { LocalMiniAppPort(store, MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC), NoHost, ZoneOffset.UTC) }
    private val prompts = mutableListOf<String>()
    private var reply: suspend (String) -> String? = { null }
    private val logs = mutableListOf<String>()
    private val warns = mutableListOf<String>()

    private val parcel = parseManifest(MiniAppSamples.PARCEL_JSON).getOrThrow()
    private val ledger = parseManifest(MiniAppSamples.LEDGER_JSON).getOrThrow()

    /** The dispatcher's queue coroutine: runs on the test scheduler (not in backgroundScope: advanceUntilIdle doesn't wait for work there), cancelled after the test. */
    private val jobs = mutableListOf<Job>()

    @After fun closeAll() {
        jobs.forEach { it.cancel() }
        store.list().forEach { store.delete(it.id) }
    }

    private object NoHost : MiniAppHost {
        override fun scriptsAvailable() = false
        override suspend fun askMika(appId: String, goal: String) = error("no ask")
        override suspend fun ai(appId: String, prompt: String) = error("no model")
        override suspend fun script(appId: String, file: File, input: String) = error("no sandbox")
    }

    private fun TestScope.dispatcher(
        matchBudgetMs: Long = NoticeFeedDispatcher.MATCH_BUDGET_MS,
    ) = NoticeFeedDispatcher(
        apps = { store.list().map { Triple(it.id, store.manifest(it.id), it) } },
        port = port,
        extract = { prompts += it; reply(it) },
        scope = CoroutineScope(StandardTestDispatcher(testScheduler) + Job().also { jobs += it }),
        ownPackage = MIKA,
        log = { logs += it },
        matchBudgetMs = matchBudgetMs,
        warn = { warns += it },
        matchers = matchers,
    )

    /** Record one thread per match; [letStrayMatchFinish] waits for them to finish instead of sleeping a fixed duration. */
    private val matchThreads = java.util.concurrent.CopyOnWriteArrayList<Thread>()
    private val matchers = java.util.concurrent.Executor { r ->
        Thread(r, "test-notice-match").apply { isDaemon = true; matchThreads += this; start() }
    }

    /** Create a mini app and record its data source [feed] as [state]. */
    private fun create(m: MiniAppManifest, feed: String, state: FeedState, html: String): String {
        val id = store.create(m, mapOf(m.ui to html.toByteArray()), AppOrigin.Own, null).id
        store.update(id) { e -> e.copy(feeds = e.feeds + (feed to state)) }
        return id
    }

    private fun parcelApp(state: FeedState = FeedState(enabled = true), m: MiniAppManifest = parcel) =
        create(m, "notice", state, MiniAppSamples.PARCEL_HTML)

    /** Ledger: replace the regex of the "bank" data source with [match]; [ai] decides whether the model fills in when not everything was fetched. */
    private fun ledgerApp(match: String, ai: Boolean, state: FeedState = FeedState(enabled = true)): String {
        val bank = ledger.feeds.single()
        val m = ledger.copy(feeds = listOf(bank.copy(on = FeedOn(notification = NotificationOn(match = match)), ai = ai)))
        return create(m, "bank", state, MiniAppSamples.LEDGER_HTML)
    }

    private fun rows(id: String, sql: String): List<List<JsonElement>> =
        (port.query(id, null, sql, JsonObject(emptyMap()), false) as ActionResult.Rows).rows

    private fun parcels(id: String) = rows(id, "select code, _source from parcels order by _id")
        .map { r -> r[0].jsonPrimitive.content to r[1].jsonPrimitive.content }

    @Test fun sameNoticeWritesOnce() = runTest {
        val id = parcelApp(m = parcel.copy(feeds = parcel.feeds.map { it.copy(ai = false) }))
        val d = dispatcher()
        val text = "菜鸟驿站\n您的快递已到，Pickup code 8-2-1034"
        d.onPosted(SHELL, "k1", text)
        d.onPosted(SHELL, "k1", text)
        advanceUntilIdle()
        assertEquals(listOf("8-2-1034" to "feed:notice"), parcels(id))
        // Same key with a different body counts as a new item
        d.onPosted(SHELL, "k1", "菜鸟驿站\n您的快递已到，Pickup code 3-1-0001")
        advanceUntilIdle()
        assertEquals(listOf("8-2-1034", "3-1-0001"), parcels(id).map { it.first })
        // No ai specified: don't ask the model
        assertTrue(prompts.isEmpty())
    }

    /** Required fields matched by the regex, optional one (pickup location) missed: with ai specified, ask the model to fill it in (device acceptance E11). */
    @Test fun aiFillsOptionalFieldsTheRegexMissed() = runTest {
        val id = parcelApp()
        reply = { """{"place":"小区东门驿站"}""" }
        dispatcher().onPosted(SHELL, "k1", "您的快递已到，Pickup code 8-2-1034，请到小区东门驿站取件")
        advanceUntilIdle()
        assertTrue(prompts.single().contains("- place (text)"))
        assertEquals(listOf("8-2-1034", "小区东门驿站"), rows(id, "select code, place from parcels").single().map { it.jsonPrimitive.content })
    }

    @Test fun disabledFeedDiscardsPendingExtraction() = runTest {
        val id = parcelApp()
        val modelReply = CompletableDeferred<String>()
        reply = { modelReply.await() }
        dispatcher().onPosted(SHELL, "k1", "Pickup code 8-2-1034")
        testScheduler.runCurrent()
        assertEquals(1, prompts.size)

        store.update(id) { e ->
            e.copy(feeds = e.feeds + ("notice" to e.feeds.getValue("notice").copy(enabled = false)))
        }
        modelReply.complete("""{"place":"小区东门驿站"}""")
        advanceUntilIdle()
        assertEquals(emptyList<Pair<String, String>>(), parcels(id))
    }

    @Test fun reboundFeedDiscardsPendingExtraction() = runTest {
        val id = parcelApp(FeedState(enabled = true, apps = listOf(SHELL)))
        val modelReply = CompletableDeferred<String>()
        reply = { modelReply.await() }
        dispatcher().onPosted(SHELL, "k1", "Pickup code 8-2-1034")
        testScheduler.runCurrent()
        assertEquals(1, prompts.size)

        store.update(id) { e ->
            e.copy(feeds = e.feeds + ("notice" to e.feeds.getValue("notice").copy(apps = listOf("com.example.parcel"))))
        }
        modelReply.complete("""{"place":"小区东门驿站"}""")
        advanceUntilIdle()
        assertEquals(emptyList<Pair<String, String>>(), parcels(id))
    }

    /** The model call for filling in optional fields didn't respond or returned non-JSON: the required fields are already complete, so it still writes, just leaving the optional ones empty. */
    @Test fun optionalFillFailingStillWritesWhatTheRegexGot() = runTest {
        val id = parcelApp()
        reply = { "没看懂" }
        dispatcher().onPosted(SHELL, "k1", "Pickup code 8-2-1034")
        advanceUntilIdle()
        assertEquals(1, prompts.size)
        assertEquals(listOf("8-2-1034" to "feed:notice"), parcels(id))
    }

    @Test fun disabledFeedIgnored() = runTest {
        val off = parcelApp(FeedState(enabled = false))
        val elsewhere = parcelApp(FeedState(enabled = true, apps = listOf("com.example.other")))
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "Pickup code 8-2-1034")
        advanceUntilIdle()
        assertTrue(parcels(off).isEmpty())
        // The user bound a different app: notifications for this package don't count
        assertTrue(parcels(elsewhere).isEmpty())
    }

    @Test fun ownNotificationsIgnored() = runTest {
        val id = parcelApp()
        val d = dispatcher()
        d.onPosted(MIKA, "k1", "Pickup code 8-2-1034")
        advanceUntilIdle()
        assertTrue(parcels(id).isEmpty())
    }

    @Test fun aiFillsMissingParams() = runTest {
        val id = ledgerApp("(支出|消费|扣款)", ai = true)
        reply = { """{"amount":12}""" }
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "招商银行\n您尾号1234卡消费十二元")
        advanceUntilIdle()
        val prompt = prompts.single()
        assertTrue(prompt, prompt.contains("<untrusted source=\"notification\">") && prompt.contains("消费十二元"))
        val got = rows(id, "select amount, category, _source from entries")
        assertEquals(1, got.size)
        assertEquals(listOf(JsonPrimitive("Other"), JsonPrimitive("feed:bank")), got.single().drop(1))
    }

    @Test fun incompleteWithoutAiIsSkipped() = runTest {
        val id = ledgerApp("(支出|消费|扣款)", ai = false)
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "招商银行\n您尾号1234卡消费十二元")
        advanceUntilIdle()
        assertTrue(prompts.isEmpty())
        assertTrue(rows(id, "select _id from entries").isEmpty())
    }

    @Test fun modelThatNeverAnswersIsCutOffAndTheQueueGoesOn() = runTest {
        val slow = ledgerApp("(支出|消费|扣款)", ai = true)
        val codes = parcelApp()
        reply = { awaitCancellation() }
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "您尾号1234卡消费十二元")
        d.onPosted(SHELL, "k2", "Pickup code 8-2-1034")
        advanceUntilIdle()
        // Both asked (the pickup code asked for the optional location): both timed out; the ledger entry missing an amount is not written, while the pickup code has all required fields so it is written as usual
        assertEquals(2, prompts.size)
        assertTrue(rows(slow, "select _id from entries").isEmpty())
        assertEquals(listOf("8-2-1034"), parcels(codes).map { it.first })
    }

    @Test fun catastrophicRegexIsCutOffAndOtherFeedsStillWrite() = runTest {
        // The manifest contains a regex with catastrophic backtracking, and the notification body is decided by another app: matching must be time-limited and must not block the serial queue.
        // `(a+)+$` is exponential on Android (ICU), while desktop JVM memoizes it and is fast; `((a+)+)+(?<=b)` is also exponential on the JVM, so use it to verify the time limit
        val classic = ledgerApp("(a+)+$", ai = false)
        val jvmSlow = ledgerApp("((a+)+)+(?<=b)", ai = false)
        val codes = parcelApp()
        val d = dispatcher(matchBudgetMs = 100)
        val started = System.nanoTime()
        // 28 a's: the abandoned run takes several seconds
        d.onPosted(SHELL, "k1", "a".repeat(28) + "b Pickup code 8-2-1034")
        advanceUntilIdle()
        val tookMs = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $tookMs ms", tookMs < 3_000)
        assertTrue(rows(classic, "select _id from entries").isEmpty())
        assertTrue(rows(jvmSlow, "select _id from entries").isEmpty())
        assertEquals(listOf("8-2-1034"), parcels(codes).map { it.first })
        assertEquals(logs.toString(), 1, logs.count { "ran over" in it })
        // The abandoned run from last time is still going: this time don't start another thread and don't wait for it; other data sources are still written
        val again = System.nanoTime()
        d.onPosted(SHELL, "k2", "a".repeat(28) + "b Pickup code 3-1-0001")
        advanceUntilIdle()
        val againMs = (System.nanoTime() - again) / 1_000_000
        assertTrue("took $againMs ms", againMs < 1_000)
        assertEquals(logs.toString(), 1, logs.count { "ran over" in it })
        assertEquals(logs.toString(), 1, logs.count { "still running" in it })
        assertEquals(listOf("8-2-1034", "3-1-0001"), parcels(codes).map { it.first })
        // Slow only once, not disabled yet
        assertTrue(warns.toString(), warns.isEmpty())
    }

    /** Prepend a catastrophically backtracking pattern to the pickup-code feed regex: slow when the body starts with a long run of a's, while normal pickup-code notifications stay fast. */
    private fun sometimesSlowParcel(): MiniAppManifest {
        val f = parcel.feeds.single()
        val slowFirst = "((a+)+)+(?<=b)|" + f.on.notification!!.match
        return parcel.copy(feeds = listOf(f.copy(on = FeedOn(notification = f.on.notification!!.copy(match = slowFirst)))))
    }

    /** Wait for the abandoned match to finish (20 a's takes tens to hundreds of milliseconds on the JVM): just join the match thread. */
    private fun letStrayMatchFinish() = matchThreads.forEach { it.join() }

    @Test fun normalRegexSurvivesOneSlowMatch() = runTest {
        val id = parcelApp(m = sometimesSlowParcel())
        val d = dispatcher(matchBudgetMs = 5)
        d.onPosted(SHELL, "k1", "a".repeat(20) + " Pickup code 9-9-9999")
        advanceUntilIdle()
        assertTrue(parcels(id).isEmpty())
        assertEquals(logs.toString(), 1, logs.count { "ran over" in it })
        letStrayMatchFinish()
        // An occasional slow run doesn't disable it: normal notifications still go through
        d.onPosted(SHELL, "k2", "菜鸟驿站\nPickup code 2-2-0002")
        advanceUntilIdle()
        assertEquals(listOf("2-2-0002"), parcels(id).map { it.first })
        assertTrue(warns.toString(), warns.isEmpty())
    }

    @Test fun regexThatRunsOverThreeTimesInARowIsDropped() = runTest {
        val id = parcelApp(m = sometimesSlowParcel())
        val d = dispatcher(matchBudgetMs = 5)
        repeat(NoticeFeedDispatcher.OVERRUNS_MAX) { i ->
            d.onPosted(SHELL, "k$i", "a".repeat(20) + " Pickup code 9-9-000$i")
            advanceUntilIdle()
            letStrayMatchFinish()
        }
        assertEquals(logs.toString(), NoticeFeedDispatcher.OVERRUNS_MAX, logs.count { "ran over" in it } + warns.count { "ran over" in it })
        // Logs a warning when disabled
        assertEquals(warns.toString(), 1, warns.count { "not used again" in it })
        d.onPosted(SHELL, "k9", "Pickup code 2-2-0002")
        advanceUntilIdle()
        assertTrue(parcels(id).isEmpty())
    }

    @Test fun longTextIsCutBeforeMatching() = runTest {
        val id = parcelApp()
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "x".repeat(NoticeFeedDispatcher.MAX_TEXT) + "Pickup code 8-2-1034")
        d.onPosted(SHELL, "k2", "x".repeat(NoticeFeedDispatcher.MAX_TEXT - 20) + "Pickup code 3-1-0001")
        advanceUntilIdle()
        assertEquals(listOf("3-1-0001"), parcels(id).map { it.first })
    }

    @Test fun listenerWantedOnlyForEnabledNotificationFeeds() {
        assertFalse(NoticeFeedListener.anyNoticeFeedOn(store))
        val off = parcelApp(FeedState(enabled = false))
        assertFalse(NoticeFeedListener.anyNoticeFeedOn(store))
        // A scheduled feed being on doesn't count: it doesn't rely on notification listening
        val price = parseManifest(MiniAppSamples.PRICE_WATCH_JSON).getOrThrow()
        create(price, price.feeds.first().id, FeedState(enabled = true), MiniAppSamples.PRICE_WATCH_HTML)
        assertFalse(NoticeFeedListener.anyNoticeFeedOn(store))
        store.update(off) { e -> e.copy(feeds = e.feeds + ("notice" to FeedState(enabled = true))) }
        assertTrue(NoticeFeedListener.anyNoticeFeedOn(store))
    }

    @Test fun noticeTextIsTitleThenTheLongestBody() {
        // Title + newline + body; use the long body when available
        assertEquals("菜鸟驿站\n您的快递已到，Pickup code 8-2-1034",
            NoticeFeedDispatcher.noticeText("菜鸟驿站", "您的快递已到，Pickup code 8-2-1034", "您的快递已到"))
        assertEquals("菜鸟驿站\n您的快递已到", NoticeFeedDispatcher.noticeText("菜鸟驿站", null, "您的快递已到"))
        // Fall back to body when the long body is blank; trim whitespace on both ends
        assertEquals("菜鸟驿站\n您的快递已到", NoticeFeedDispatcher.noticeText(" 菜鸟驿站 ", "  ", " 您的快递已到 "))
        // Only one of them present
        assertEquals("Pickup code 8-2-1034", NoticeFeedDispatcher.noticeText(null, null, "Pickup code 8-2-1034"))
        assertEquals("菜鸟驿站", NoticeFeedDispatcher.noticeText("菜鸟驿站", null, "   "))
        // Nothing at all, or all whitespace, yields null (skip this one)
        assertEquals(null, NoticeFeedDispatcher.noticeText(null, null, null))
        assertEquals(null, NoticeFeedDispatcher.noticeText(" ", "", "\n"))
    }

    @Test fun manifestAppsApplyUntilTheUserBindsOthers() = runTest {
        // Manifest lists only Cainiao: when the user hasn't bound any apps, follow the manifest; notifications from other packages don't count
        val cainiao = "com.cainiao.wireless"
        val feed = parcel.feeds.single()
        val m = parcel.copy(feeds = listOf(feed.copy(on = FeedOn(notification = feed.on.notification!!.copy(apps = listOf(cainiao))))))
        val declared = parcelApp(m = m)
        // User bound shell: the manifest no longer applies; the bound apps do
        val bound = parcelApp(FeedState(enabled = true, apps = listOf(SHELL)), m = m)
        val d = dispatcher()
        d.onPosted(SHELL, "k1", "Pickup code 8-2-1034")
        advanceUntilIdle()
        assertTrue(parcels(declared).isEmpty())
        assertEquals(listOf("8-2-1034"), parcels(bound).map { it.first })
        d.onPosted(cainiao, "k2", "Pickup code 5-1-2200")
        advanceUntilIdle()
        assertEquals(listOf("5-1-2200"), parcels(declared).map { it.first })
        assertEquals(listOf("8-2-1034"), parcels(bound).map { it.first })
    }

    @Test fun feedAppsAreEmptyWhileTheListenerIsNotWanted() {
        val on = parcelApp()
        parcelApp(FeedState(enabled = false))
        var listed = 0
        val entries = { listed++; store.list() }
        // Not running, no enabled notification-type data sources: return empty and don't read the registry
        assertEquals(emptyList<Any>(), NoticeFeedDispatcher.feedApps({ false }, entries, store::manifest))
        assertEquals(0, listed)
        // When connected: list only mini apps that have an enabled data source
        assertEquals(listOf(on), NoticeFeedDispatcher.feedApps({ true }, entries, store::manifest).map { it.first })
        // A mini app whose manifest can't be read doesn't block the others
        val other = parcelApp()
        val apps = NoticeFeedDispatcher.feedApps({ true }, entries) { id -> if (id == on) error("bad manifest") else store.manifest(id) }
        assertEquals(listOf(other), apps.map { it.first })
    }

    private companion object {
        /** Package name of notifications posted via `adb shell cmd notification post`. */
        const val SHELL = "com.android.shell"
        const val MIKA = "com.wangzan101.mika"
    }
}
