package com.wangzan101.mika.core.cap.phone

import com.wangzan101.mika.core.screen.uistate.ScreenPort
import com.wangzan101.mika.core.screen.uistate.SkipNode
import com.wangzan101.mika.core.screen.uistate.SkipScan
import com.wangzan101.mika.core.screen.uistate.SplashMemory
import com.wangzan101.mika.core.screen.uistate.VisibleTextLine
import com.wangzan101.mika.core.screen.uistate.screenAttempt
import com.wangzan101.mika.core.screen.words.UiText
import com.wangzan101.mika.core.screen.words.UiWord
import com.wangzan101.mika.core.screen.words.UiWords
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

/**
 *Open-screen ads: The "skip" button on the screen during the first few seconds after the app is opened. After opening the App and before handing over the interface to the model, recognize it locally and click it directly.,
 *Save one step of model calling and advertising countdown. Only watch during the period when you first open it. "Skip" elsewhere (guide page, video title) is not under its control.。
 *
 *Search method (general to Android, regardless of brand): Do not read the entire tree, let the system perform a directed search by word and control id ([ScreenPort.skipScan]), and only get back a few hit controls。
 * Recognition: text or description is the Chinese word for "skip", "skip 3", "3s skip", "Skip Ad", the Chinese for "close ad" and the like (wordings in each language are in the word list [UiWords]); or a small button with no text whose id contains skip.
 *The buttons should be small (less than half the screen width and one-eighth of the screen height), and there should not be many elements on the entire page (only a few on the opening page)。
 *When the control tree cannot be read (the advertisement is painted on the canvas or on the web page) and there is almost nothing on the entire page, use native literacy to find the same word and click on the position.。
 */
object SplashAd {
    /**One important point to "skip": pixel coordinates, [how] is the way to recognize it (tree / ocr).*/
    data class Target(val x: Int, val y: Int, val label: String, val how: String)

    /** Regex branch built from one class of wordings in the word list; text first goes through [UiText.compact] (folds traditional, full-width and case), and words are also taken with whitespace removed. */
    private fun words(w: UiWord) = UiWords.compact(UiWords.of(w)).joinToString("|", "(", ")") { Regex.escape(it) }
    private val SKIP_WORD = words(UiWord.SKIP)
    private val COUNT = "(\\d{1,2}(s|秒|sec)?)"
    private val AD_WORD = words(UiWord.AD)
    private val CLOSE_WORD = words(UiWord.CLOSE)
    private val SKIP_TEXT = Regex("^$COUNT?$SKIP_WORD$AD_WORD?$COUNT?$")
    private val CLOSE_AD_TEXT = Regex("^$COUNT?$CLOSE_WORD$AD_WORD$COUNT?$|^$COUNT$CLOSE_WORD$")
    /** Character limit after removing punctuation and whitespace: the longest wording ("Пропустить рекламу") plus a countdown. */
    private const val MAX_CHARS = 20
    private val PUNCT = Regex("[\\s|｜/()（）\\[\\]【】<>《》·•:：,，.。>»›-]+")
    private val SKIP_ID = Regex("skip|splash_?close|ad_?close|close_?ad", RegexOption.IGNORE_CASE)

    /**Only when there are no more than this number of meaningful elements on the entire page can the text be read (the control tree is basically unreadable).*/
    const val OCR_PAGE_ELEMENTS = 10

    fun isSkipText(raw: String): Boolean {
        val t = UiText.compact(raw).replace(PUNCT, "")
        if (t.isEmpty() || t.length > MAX_CHARS) return false
        return SKIP_TEXT.matches(t) || CLOSE_AD_TEXT.matches(t)
    }

    /**
     *Select "[pkg]" in the directional search results. It is the app you just opened. If it is not on the screen, just click it. Not satisfied without reading the entire page: Some advertisements are placed on the already loaded home page.,
     *Rely on the words (only "skip" plus countdown/"advertisement") and small buttons to prevent misclicks。
     */
    fun pick(scan: SkipScan, pkg: String): SkipNode? {
        if (scan.packageName != pkg) return null
        return scan.nodes.firstOrNull { n ->
            small(n.bounds) && (isSkipText(n.text) || (n.text.isBlank() && n.id?.substringAfterLast('/')?.let(SKIP_ID::containsMatchIn) == true))
        }
    }

    /**Find by literacy results; the boundary of [lines] is 0-999, converted to pixels.*/
    fun findInText(lines: List<VisibleTextLine>, width: Int, height: Int): Target? =
        lines.firstOrNull { isSkipText(it.text) && it.bounds.size == 4 && small(it.bounds) }?.let { l ->
            Target(px((l.bounds[0] + l.bounds[2]) / 2, width), px((l.bounds[1] + l.bounds[3]) / 2, height), l.text, "ocr")
        }

    /**bounds are normalized to 0–999.*/
    private fun small(b: List<Int>): Boolean =
        b.size == 4 && (b[2] - b[0]) in 1..500 && (b[3] - b[1]) in 1..125

    private fun px(n: Int, size: Int) = if (size <= 1) 0 else (n * (size - 1) / 999.0).toInt()
}

/**
 *Open [pkg] and run it again: when the interface changes, check it once in a direction (cheap, do not read the whole tree; check every [POLL_MS] when there is no change), click "skip" if there is one, and click the second one in succession.;
 *It is already a normal page, or it will stop after waiting enough. Ports without directed search are returned directly.。
 *Literacy (more than one second) is placed aside and does not block search and clicks; errors in literacy are treated as not being recognized and are not counted as opening failures.。
 * Every clock here is the timing clock, by default the system monotonic clock; tests supply a virtual-time clock on the same timeline as delay.
 */
object SplashAdSkipper {
    /**Before the interface changes, check it once every so long at most (when the App first starts with a white screen, almost no events are sent, and it only takes a few milliseconds to check).*/
    const val POLL_MS = 100L
    /**The interval between two searches is at least this long: events come one after another during startup, and each search will occupy the main thread of the App.*/
    const val MIN_GAP_MS = 40L
    /**After opening (or after clicking), the page will be released if there are no ads for a long time; it will be released as soon as the page is full (normal page), so it will only wait for the page to be full when the screen is still empty.*/
    const val APPEAR_MS = 4_000L
    const val AFTER_TAP_MS = 1_200L
    /**Open it in a few clicks at most.*/
    const val MAX_TAPS = 3
    /**Normal page: There are so many meaningful controls, it’s as if there are no ads.*/
    const val LOADED_ELEMENTS = 25
    /**It takes so long to open at most.*/
    const val MAX_MS = 5_000L
    /**Looking at it for so long after seeing a normal page.*/
    const val LINGER_MS = 600L
    /**
     *The maximum waiting time for counting the whole page control is this long. If the counting is not completed, the page will be considered to be large (normal page). Don't check "skip" when counting: put it aside to count and search to grab the main thread of the App,
     *The search time drags from tens of milliseconds to more than one second (tried on a real machine), so I would rather stop here briefly.。
     */
    const val COUNT_BUDGET_MS = 250L
    /**Check all words and control IDs every few rounds, and only check the most common ones in the remaining rounds.*/
    const val THOROUGH_EVERY = 3
    /**It can take up to this long for the interface to respond after clicking; if the same spot is still there, use gestures to click again.*/
    const val TAP_SETTLE_MS = 500L

    /**It takes more than a second to read a word at a time: the most you can read at once is so many times, and the page can be read for so long and there is almost nothing you can read.*/
    const val MAX_OCR = 2
    const val OCR_AFTER_SPARSE_MS = 1_000L
    const val OCR_TIMEOUT_MS = 1_500L

    data class Result(val tapped: List<SplashAd.Target>)

    /**After handing over the screen, stare at the background for so long (some ads wait until the homepage comes out, such as four or five seconds after opening).*/
    const val WATCH_MS = 6_000L
    const val WATCH_POLL_MS = 200L
    const val WATCH_TAPS = 2

    /**The things you need to watch ads: directional search, click on the control, click on the coordinates, and wait after clicking. There is one copy each for Claire's screen and the user's own screen.*/
    interface Port {
        suspend fun skipScan(thorough: Boolean, ids: List<String>): SkipScan?
        val memory: SplashMemory
        suspend fun clickSkip(key: Int): Boolean
        /** Tap at the coordinates; returns false when the gesture was not sent, so this round is not marked as clicked and watching continues. */
        suspend fun tap(x: Int, y: Int): Boolean
        suspend fun settle(ms: Long)
        /**A signal that the interface has changed.*/
        fun changes(): Flow<Unit>
    }

    /**
     *Waiting for the next time to check: wake up as soon as the interface changes (make up when [MIN_GAP_MS] cannot be found since the last time), if it has not changed, wait until [maxMs]。
     *It has been listened to since it was built, and changes made during the search period will not be missed.。
     */
    class Waker(scope: CoroutineScope, changes: Flow<Unit>, private val clock: TimeSource = TimeSource.Monotonic) {
        private val ch = Channel<Unit>(Channel.CONFLATED)
        private val job = scope.launch(start = CoroutineStart.UNDISPATCHED) { changes.collect { ch.trySend(Unit) } }
        private var last = clock.markNow()

        suspend fun next(maxMs: Long) {
            withTimeoutOrNull(maxMs) { ch.receive() }
            val since = last.elapsedNow().inWholeMilliseconds
            if (since < MIN_GAP_MS) delay(MIN_GAP_MS - since)
            last = clock.markNow()
        }

        fun close() = job.cancel()
    }

    /**
     *Remember the button you clicked: take out the App when opening it and give the remembered ID to each round of search; after clicking the button with the ID, the next search will still be in the same App、
     *The id is missing, even if it was clicked, write it down. After clicking, jump to other apps (clicked on ads) and don’t remember。
     */
    internal class Recall(private val memory: SplashMemory, private val pkg: String) {
        private val known = memory.ids(pkg)
        private var pending: String? = null

        /**The IDs to be checked first in this round: the ones you remember, plus the one you just clicked and haven’t verified yet (you can’t tell if it’s still there without checking it).*/
        fun ids(): List<String> = pending?.let { (known + it).distinct() } ?: known

        fun tapped(node: SkipNode?) { pending = node?.id?.takeIf { it.contains(":id/") } }

        fun seen(scan: SkipScan) {
            val id = pending ?: return
            pending = null
            if (scan.packageName == pkg && scan.nodes.none { it.id == id }) memory.remember(pkg, id)
        }
    }

    fun port(screen: ScreenPort) = object : Port {
        override suspend fun skipScan(thorough: Boolean, ids: List<String>) = screen.skipScan(thorough, ids)
        override val memory get() = screen.splashMemory
        override suspend fun clickSkip(key: Int) = screen.clickSkip(key)
        override suspend fun tap(x: Int, y: Int) = screen.tapSkip(x, y)
        override suspend fun settle(ms: Long) { screen.awaitChange(ms) }
        override fun changes() = screen.uiChanges()
    }

    fun watch(
        scope: CoroutineScope, screen: ScreenPort, pkg: String, clock: TimeSource = TimeSource.Monotonic, onTap: (SplashAd.Target) -> Unit = {},
    ): Job = watch(scope, port(screen), pkg, WATCH_MS, clock, onTap)

    /**
     *Tap [ms] in [scope]: Once the interface changes, do a cheap directional search, click "Skip" when "Skip" appears, and click [onTap]。
     *It will stop when you switch to another app, the screen is gone, you clicked enough, or there is a port error when searching or clicking (for example, the front desk is changed to an app disabled by the user). The model may also be operating when it is on Claire's screen. If the advertisement is covered on the page, it cannot be clicked elsewhere.。
     */
    fun watch(
        scope: CoroutineScope, port: Port, pkg: String, ms: Long, clock: TimeSource = TimeSource.Monotonic, onTap: (SplashAd.Target) -> Unit = {},
    ): Job = scope.launch {
        val started = clock.markNow()
        var round = 0
        val tapped = mutableListOf<SplashAd.Target>()
        val wake = Waker(this, port.changes(), clock)
        val recall = Recall(port.memory, pkg)
        try { while (started.elapsedNow().inWholeMilliseconds < ms && tapped.size < WATCH_TAPS) {
            val scan = port.skipScan(thorough = round++ % THOROUGH_EVERY == 0, ids = recall.ids()) ?: break
            recall.seen(scan)
            if (scan.packageName != null && scan.packageName != pkg) break
            val node = SplashAd.pick(scan, pkg)
            if (node == null) { wake.next(WATCH_POLL_MS); continue }
            val t = SplashAd.Target(node.centerX, node.centerY, node.text.ifBlank { node.id.orEmpty() }, "watch")
            //Use barrier-free clicks for the first time, and use real gestures for the second time at the same place.
            val hit = if (tapped.none { it.x == t.x && it.y == t.y }) {
                port.clickSkip(node.key) || port.tap(t.x, t.y)
            } else port.tap(t.x, t.y)
            if (!hit) { wake.next(WATCH_POLL_MS); continue }
            recall.tapped(node)
            tapped += t
            onTap(t)
            port.settle(TAP_SETTLE_MS)
        } } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            //The error when staring in the background is not answered by the caller: it stops like changing the app, and does not throw it out of scope.
        } finally { wake.close() }
    }

    suspend fun run(screen: ScreenPort, pkg: String, clock: TimeSource = TimeSource.Monotonic, log: ((String) -> Unit)? = null): Result {
        //The literacy next to it will not wait after this call: even if you cancel it, you have to wait for it to finish reading, and you can't let the ending be delayed by it.
        val side = CoroutineScope(currentCoroutineContext().minusKey(Job) + SupervisorJob())
        try {
            return skip(screen, pkg, side, clock, log)
        } finally {
            side.cancel()
        }
    }

    private suspend fun skip(screen: ScreenPort, pkg: String, side: CoroutineScope, clock: TimeSource, log: ((String) -> Unit)?): Result {
        val tapped = mutableListOf<SplashAd.Target>()
        val started = clock.markNow()
        fun now() = started.elapsedNow().inWholeMilliseconds
        //The number of full-page controls counted in the previous round; not yet counted is -1
        var n = -1
        var ocr: Deferred<List<VisibleTextLine>?>? = null
        var ocrLeft = MAX_OCR
        var waitUntil = APPEAR_MS
        var sparseSince: Long? = null
        var round = 0
        var loadedAt: Long? = null
        val wake = Waker(side, screen.uiChanges(), clock)
        val recall = Recall(screen.splashMemory, pkg)
        while (tapped.size < MAX_TAPS && now() < MAX_MS && now() < waitUntil) {
            val at = now()
            val scan = screen.skipScan(thorough = round++ % THOROUGH_EVERY == 0, ids = recall.ids()) ?: return Result(tapped)
            recall.seen(scan)
            log?.invoke("t=$at scanMs=${now() - at} pkg=${scan.packageName} n=$n ids=${recall.ids().size} hits=${scan.nodes.map { it.text + "#" + it.id?.substringAfterLast('/') }}")
            val sameApp = scan.packageName == null || scan.packageName == pkg
            //After clicking it, I jumped to another app (advertising landing page) and stopped watching it.
            if (!sameApp && tapped.isNotEmpty()) break
            val node = SplashAd.pick(scan, pkg)
            var target = node?.let { SplashAd.Target(it.centerX, it.centerY, it.text.ifBlank { it.id.orEmpty() }, "a11y") }
            if (target == null) {
                //Only count the entire page of controls if there are no hits (count again after searching, and do not grab the main thread of the app with the search). If the count is full, it is a normal page. The trees on the open page are small and can be counted in one go;
                //If the counting is slow, it means that the page is large, and it should be treated as a normal page (don't wait for it to finish counting, let it end on its own next to it)
                if (loadedAt == null) {
                    val counting = side.async { screen.pageContent(LOADED_ELEMENTS) }
                    n = withTimeoutOrNull(COUNT_BUDGET_MS) { counting.await() ?: -1 } ?: LOADED_ELEMENTS.also { log?.invoke("count slow at ${now()}") }
                    //The normal page came out: Use cheap search to look at it for a while, and some advertisements were immediately covered on the home page.
                    if (sameApp && n >= LOADED_ELEMENTS) loadedAt = now()
                }
                if (loadedAt != null && now() - loadedAt >= LINGER_MS) break
                //The window can be read, but there is almost nothing (the advertisement is painted on the canvas or web page, and the control tree cannot be read): I can read the words next to it. When the window is still unreadable, it will probably show a white screen, and you will not be able to read it.
                sparseSince = if (scan.packageName == pkg && n in 0..SplashAd.OCR_PAGE_ELEMENTS) sparseSince ?: at else null
                val pending = ocr
                if (pending != null && pending.isCompleted) {
                    ocr = null
                    target = pending.await()?.let { SplashAd.findInText(it, scan.width, scan.height) }
                    log?.invoke("ocr done at ${now()} -> $target")
                } else if (pending == null && ocrLeft > 0 && sparseSince != null && at - sparseSince >= OCR_AFTER_SPARSE_MS) {
                    ocrLeft--
                    sparseSince = null
                    log?.invoke("ocr at $at")
                    //To read, you have to wait for the screen to calm down, and you can wait for tens of seconds when the screen is open and moving: give up when the point is reached; treat errors as if they were not recognized (cancellation and application access denial are still thrown out)
                    ocr = side.async { withTimeoutOrNull(OCR_TIMEOUT_MS) { screenAttempt { screen.readVisibleText() } } }
                }
                if (target == null) { wake.next(POLL_MS); continue }
            }
            val t = target ?: continue
            val before = tapped.count { it.x == t.x && it.y == t.y }
            //No response after clicking the same place twice (the button does not recognize the click and can only wait for the countdown), do not click again
            if (before >= 2) break
            //Use barrier-free clicks for the first time (fastest), and use real gestures for the second time in the same place.
            if (node != null && before == 0) {
                if (!screen.clickSkip(node.key)) screen.tapSkip(t.x, t.y)
            } else screen.tapSkip(t.x, t.y)
            recall.tapped(node)
            tapped += t
            log?.invoke("tap $t at ${now()}")
            ocr?.cancel()
            ocr = null
            n = -1
            loadedAt = null
            screen.awaitChange(TAP_SETTLE_MS)
            waitUntil = now() + AFTER_TAP_MS
            sparseSince = null
        }
        return Result(tapped)
    }
}
