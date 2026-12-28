package com.wangzan101.mika.cap.phone.a11y

import android.view.accessibility.AccessibilityEvent
import com.wangzan101.mika.core.device.access.AppAccessState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class EventTextCacheTest {
    private data class FakeEvent(
        val id: Int,
        val nodeKey: String?,
        val windowId: Int = 10,
        val packageName: String? = "com.oem.calculator",
        val password: Boolean = false,
        val allowed: Boolean = true,
    )

    private fun newCache(
        maxPending: Int = 64,
        maxEntries: Int = 64,
        resolvedCount: AtomicInteger = AtomicInteger(0),
        disposed: MutableList<Int> = mutableListOf(),
        onResolve: ((FakeEvent) -> Unit)? = null,
    ): EventTextCache<FakeEvent, String> = EventTextCache(
        maxPending = maxPending,
        maxEntries = maxEntries,
        resolve = { event ->
            resolvedCount.incrementAndGet()
            onResolve?.invoke(event)
            event.nodeKey?.let { key ->
                EventTextCache.ResolvedNode(
                    key = key,
                    windowId = event.windowId,
                    packageName = event.packageName,
                    password = event.password,
                    allowed = event.allowed,
                )
            }
        },
        dispose = { event -> synchronized(disposed) { disposed += event.id } },
    )

    @Test fun resolvesLazilyAndReturnsLatestTextForEmptyNodes() {
        val resolves = AtomicInteger(0)
        val disposed = mutableListOf<Int>()
        val cache = newCache(resolvedCount = resolves, disposed = disposed)

        cache.record(10, "com.oem.calculator", "12", FakeEvent(1, "display"))
        cache.record(10, "com.oem.calculator", "12+34", FakeEvent(2, "display"))

        // Enqueueing alone does not trigger source node resolution, avoiding blocking the event callback thread
        assertEquals(0, resolves.get())
        assertTrue(disposed.isEmpty())

        // Only when the screen reader encounters an empty-text node does it lazily resolve and fill in the latest text
        assertEquals("12+34", cache.textFor("display", "com.oem.calculator"))
        assertEquals(2, resolves.get())
        assertEquals(listOf(1, 2), disposed)

        // With no new events afterward, the cache is hit directly without resolving again
        assertEquals("12+34", cache.textFor("display", "com.oem.calculator"))
        assertEquals(2, resolves.get())
    }

    @Test fun extractsTextAndClearSemanticsForTextAndSelectionEvents() {
        assertEquals(
            EventTextCache.Extraction.Update("42"),
            EventTextCache.extractText(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED, listOf("  42  ")),
        )
        assertEquals(
            EventTextCache.Extraction.Update("12 + 3"),
            EventTextCache.extractText(AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED, listOf("12", "+", "3"), itemCount = 6),
        )
        // When a text-changed event has empty text, it must be treated as a clear that overwrites the old cache
        assertEquals(
            EventTextCache.Extraction.Clear,
            EventTextCache.extractText(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED, emptyList()),
        )
        assertEquals(
            EventTextCache.Extraction.Clear,
            EventTextCache.extractText(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED, listOf("   ")),
        )
        // Selection-changed event: no text with itemCount <= 0 or an explicit empty string is treated as a clear; itemCount > 0 without text is ignored so old text is not wrongly cleared
        assertEquals(
            EventTextCache.Extraction.Clear,
            EventTextCache.extractText(AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED, emptyList(), itemCount = 0),
        )
        assertEquals(
            EventTextCache.Extraction.Clear,
            EventTextCache.extractText(AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED, emptyList(), itemCount = -1),
        )
        assertEquals(
            EventTextCache.Extraction.Clear,
            EventTextCache.extractText(AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED, listOf(""), itemCount = 5),
        )
        assertEquals(
            EventTextCache.Extraction.Ignore,
            EventTextCache.extractText(AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED, emptyList(), itemCount = 5),
        )
        assertEquals(
            EventTextCache.Extraction.Ignore,
            EventTextCache.extractText(AccessibilityEvent.TYPE_VIEW_CLICKED, listOf("7")),
        )
    }

    @Test fun clearingTextOverwritesOldCachedValue() {
        val cache = newCache()
        cache.record(10, "com.oem.calculator", "579", FakeEvent(1, "display"))
        assertEquals("579", cache.textFor("display", "com.oem.calculator"))

        // An explicit clear event must remove the old cache entry; stale content must not be retained
        cache.record(10, "com.oem.calculator", null, FakeEvent(2, "display"))
        assertNull(cache.textFor("display", "com.oem.calculator"))

        // After clearing, writing a new value can restore the fallback normally
        cache.record(10, "com.oem.calculator", "8", FakeEvent(3, "display"))
        assertEquals("8", cache.textFor("display", "com.oem.calculator"))
    }

    @Test fun unresolvedClearEventInvalidatesWindowToPreventStaleText() {
        val cache = newCache()
        cache.record(10, "com.oem.calculator", "999", FakeEvent(1, "display", windowId = 10))
        cache.record(20, "com.other.app", "keep", FakeEvent(2, "other", windowId = 20, packageName = "com.other.app"))
        assertEquals("999", cache.textFor("display", "com.oem.calculator"))
        assertEquals("keep", cache.textFor("other", "com.other.app"))

        // If a clear event cannot resolve the source node, conservatively invalidate the cache for that window only, without affecting other windows
        cache.record(10, "com.oem.calculator", null, FakeEvent(3, nodeKey = null, windowId = 10))
        assertNull(cache.textFor("display", "com.oem.calculator"))
        assertEquals("keep", cache.textFor("other", "com.other.app"))
    }

    @Test fun respectsPrivacyBoundariesForPasswordSensitiveUiAndBlockedApps() {
        val access = AppAccessState(blocked = setOf("com.bank.app"))
        // Password events are skipped
        assertFalse(
            EventTextCache.shouldCapture(
                eventType = AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
                isPassword = true,
                packageName = "com.oem.calculator",
                ownPackage = "com.wangzan101.mika",
                sensitiveUi = false,
                access = access,
            ),
        )
        // Skip this app and unknown package names on sensitive screens
        assertFalse(
            EventTextCache.shouldCapture(
                eventType = AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
                isPassword = false,
                packageName = "com.wangzan101.mika",
                ownPackage = "com.wangzan101.mika",
                sensitiveUi = true,
                access = AppAccessState(),
            ),
        )
        assertFalse(
            EventTextCache.shouldCapture(
                eventType = AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
                isPassword = false,
                packageName = null,
                ownPackage = "com.wangzan101.mika",
                sensitiveUi = true,
                access = AppAccessState(),
            ),
        )
        // Disabled packages and unknown package names are skipped when a disabled list exists
        assertFalse(
            EventTextCache.shouldCapture(
                eventType = AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
                isPassword = false,
                packageName = "com.bank.app",
                ownPackage = "com.wangzan101.mika",
                sensitiveUi = false,
                access = access,
            ),
        )
        assertFalse(
            EventTextCache.shouldCapture(
                eventType = AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
                isPassword = false,
                packageName = null,
                ownPackage = "com.wangzan101.mika",
                sensitiveUi = false,
                access = access,
            ),
        )
        // Allowed apps pass text changes and selection changes normally
        assertTrue(
            EventTextCache.shouldCapture(
                eventType = AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
                isPassword = false,
                packageName = "com.oem.calculator",
                ownPackage = "com.wangzan101.mika",
                sensitiveUi = false,
                access = access,
            ),
        )
        assertTrue(
            EventTextCache.shouldCapture(
                eventType = AccessibilityEvent.TYPE_VIEW_TEXT_SELECTION_CHANGED,
                isPassword = false,
                packageName = "com.oem.calculator",
                ownPackage = "com.wangzan101.mika",
                sensitiveUi = false,
                access = access,
            ),
        )
    }

    @Test fun lazyResolveAndReadTimeRecheckBlockPasswordAndNewlyDisabledApps() {
        val cache = newCache()
        cache.record(10, "com.app.one", "visible", FakeEvent(1, "field", packageName = "com.app.one"))
        assertEquals("visible", cache.textFor("field", "com.app.one"))

        // When the source node resolves to isPassword=true, not only is nothing written, but the node's old value is also cleared
        cache.record(10, "com.app.one", "secret123", FakeEvent(2, "field", packageName = "com.app.one", password = true))
        assertNull(cache.textFor("field", "com.app.one"))

        // Nothing is written when the source node resolves to a restricted package
        cache.record(10, "com.app.blocked", "private", FakeEvent(3, "blockedField", packageName = "com.app.blocked", allowed = false))
        assertNull(cache.textFor("blockedField", "com.app.blocked"))

        // After caching, the policy tightens (the app is disabled); reads re-check and block, removing the stale cache entry
        cache.record(10, "com.app.one", "cached", FakeEvent(4, "field", packageName = "com.app.one"))
        assertEquals("cached", cache.textFor("field", "com.app.one"))
        assertNull(cache.textFor("field", "com.app.one", allowRead = { it != "com.app.one" }))
        assertNull(cache.textFor("field", "com.app.one"))
    }

    @Test fun pendingOverflowInvalidatesDroppedWindowCacheOnly() {
        val disposed = mutableListOf<Int>()
        val cache = newCache(maxPending = 2, disposed = disposed)

        cache.record(10, "com.oem.calculator", "stale-in-w10", FakeEvent(1, "display", windowId = 10))
        cache.record(20, "com.other.app", "keep-in-w20", FakeEvent(2, "other", windowId = 20, packageName = "com.other.app"))
        assertEquals("stale-in-w10", cache.textFor("display", "com.oem.calculator"))
        assertEquals("keep-in-w20", cache.textFor("other", "com.other.app"))

        // The clear event for window 10 is enqueued first, then a burst of new events pushes it out of the queue
        cache.record(10, "com.oem.calculator", null, FakeEvent(3, "display", windowId = 10))
        cache.record(10, "com.oem.calculator", "fresh-b1", FakeEvent(4, "second", windowId = 10))
        cache.record(10, "com.oem.calculator", "fresh-b2", FakeEvent(5, "second", windowId = 10))

        // The dropped event #3 belongs to window 10: window 10's old cache is invalidated immediately, so stale-in-w10 no longer lingers;
        // The surviving new events (4/5) in window 10's queue take effect normally, and window 20 is unaffected
        assertNull(cache.textFor("display", "com.oem.calculator"))
        assertEquals("fresh-b2", cache.textFor("second", "com.oem.calculator"))
        assertEquals("keep-in-w20", cache.textFor("other", "com.other.app"))
        assertTrue(3 in disposed)
    }

    @Test fun unknownWindowOverflowInvalidatesAllWindows() {
        val cache = newCache(maxPending = 2)
        cache.record(10, "com.app.a", "a", FakeEvent(1, "nodeA", windowId = 10, packageName = "com.app.a"))
        cache.record(20, "com.app.b", "b", FakeEvent(2, "nodeB", windowId = 20, packageName = "com.app.b"))
        assertEquals("a", cache.textFor("nodeA", "com.app.a"))
        assertEquals("b", cache.textFor("nodeB", "com.app.b"))

        cache.record(EventTextCache.NO_WINDOW, "com.app.x", null, FakeEvent(3, "nodeX", windowId = EventTextCache.NO_WINDOW))
        cache.record(30, "com.app.c", "c1", FakeEvent(4, "nodeC", windowId = 30, packageName = "com.app.c"))
        cache.record(30, "com.app.c", "c2", FakeEvent(5, "nodeC", windowId = 30, packageName = "com.app.c"))

        assertNull(cache.textFor("nodeA", "com.app.a"))
        assertNull(cache.textFor("nodeB", "com.app.b"))
        assertEquals("c2", cache.textFor("nodeC", "com.app.c"))
    }

    @Test fun windowOverflowAlsoInvalidatesCachedEntriesWithoutWindowId() {
        val cache = newCache(maxPending = 2)
        cache.record(EventTextCache.NO_WINDOW, "com.app.u", "unknown-win", FakeEvent(1, "nodeU", windowId = EventTextCache.NO_WINDOW, packageName = "com.app.u"))
        cache.record(20, "com.app.b", "keep", FakeEvent(2, "nodeB", windowId = 20, packageName = "com.app.b"))
        assertEquals("unknown-win", cache.textFor("nodeU", "com.app.u"))
        assertEquals("keep", cache.textFor("nodeB", "com.app.b"))

        cache.record(10, "com.app.a", null, FakeEvent(3, "nodeA", windowId = 10, packageName = "com.app.a"))
        cache.record(10, "com.app.a", "a1", FakeEvent(4, "nodeA2", windowId = 10, packageName = "com.app.a"))
        cache.record(10, "com.app.a", "a2", FakeEvent(5, "nodeA2", windowId = 10, packageName = "com.app.a"))

        assertNull(cache.textFor("nodeU", "com.app.u"))
        assertEquals("keep", cache.textFor("nodeB", "com.app.b"))
        assertEquals("a2", cache.textFor("nodeA2", "com.app.a"))
    }

    @Test fun concurrentOverflowDuringFlushRejectsStaleInFlightCommit() {
        val enteredResolve = CountDownLatch(1)
        val allowResolveFinish = CountDownLatch(1)
        val cache = newCache(
            maxPending = 2,
            onResolve = { event ->
                if (event.id == 1) {
                    enteredResolve.countDown()
                    assertTrue(allowResolveFinish.await(5, TimeUnit.SECONDS))
                }
            },
        )

        cache.record(10, "com.oem.calculator", "old-in-flight", FakeEvent(1, "display", windowId = 10))
        var firstRead: String? = "uninitialized"
        val reader = Thread {
            firstRead = cache.textFor("display", "com.oem.calculator")
        }
        reader.start()
        assertTrue(enteredResolve.await(5, TimeUnit.SECONDS))

        // While the worker thread resolves event #1, the main thread writes and overflows the pending-resolve queue for window 10
        cache.record(10, "com.oem.calculator", null, FakeEvent(2, "display", windowId = 10))
        cache.record(20, "com.other.app", "x", FakeEvent(3, "other", windowId = 20, packageName = "com.other.app"))
        cache.record(20, "com.other.app", "y", FakeEvent(4, "other", windowId = 20, packageName = "com.other.app"))

        allowResolveFinish.countDown()
        reader.join(5_000)

        assertNull(firstRead)
        assertNull(cache.textFor("display", "com.oem.calculator"))
        assertEquals("y", cache.textFor("other", "com.other.app"))
    }

    @Test fun clearDropsPendingAndPreventsCrossPackageOrEvictedReads() {
        val disposed = mutableListOf<Int>()
        val cache = newCache(maxPending = 4, maxEntries = 2, disposed = disposed)

        cache.record(10, "com.app.a", "a", FakeEvent(1, "n1", windowId = 10, packageName = "com.app.a"))
        cache.record(10, "com.app.a", "b", FakeEvent(2, "n2", windowId = 10, packageName = "com.app.a"))
        cache.record(10, "com.app.a", "c", FakeEvent(3, "n3", windowId = 10, packageName = "com.app.a"))

        // maxEntries = 2: the oldest n1 is evicted, n2/n3 are kept; cross-package queries do not falsely hit
        assertNull(cache.textFor("n1", "com.app.a"))
        assertEquals("b", cache.textFor("n2", "com.app.a"))
        assertEquals("c", cache.textFor("n3", "com.app.a"))
        assertNull(cache.textFor("n3", "com.app.other"))

        cache.record(10, "com.app.a", "pending", FakeEvent(4, "n4", windowId = 10, packageName = "com.app.a"))
        cache.clear()
        assertTrue(4 in disposed)
        assertNull(cache.textFor("n2", "com.app.a"))
        assertNull(cache.textFor("n4", "com.app.a"))
    }

    @Test fun truncatesOversizedEventTextWithoutSplittingSurrogatePairs() {
        val prefix = "a".repeat(EventTextCache.MAX_TEXT_CHARS - 1)
        val emoji = "\uD83D\uDE00"
        val extracted = EventTextCache.extractText(
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED,
            listOf(prefix + emoji + "tail"),
        )
        assertEquals(EventTextCache.Extraction.Update(prefix), extracted)
    }

    @Test fun screenReaderFallbackRespectsOwnTextDescriptionPasswordAndHint() {
        var calls = 0
        val fallback: () -> String? = { calls++; "579" }

        // When the node has its own text, no fallback lookup is made and nothing interferes
        assertNull(ScreenReader.resolveFallbackText("123", null, isPassword = false, fallback = fallback))
        assertEquals(0, calls)
        assertEquals("123", ScreenReader.ownLabelFrom("123", null, "0", fallbackText = null))

        // When the node has its own contentDescription, no fallback lookup is made and nothing interferes
        assertNull(ScreenReader.resolveFallbackText(null, "Result 123", isPassword = false, fallback = fallback))
        assertEquals(0, calls)
        assertEquals("Result 123", ScreenReader.ownLabelFrom(null, "Result 123", "0", fallbackText = null))

        // Password nodes never query the fallback
        assertNull(ScreenReader.resolveFallbackText(null, null, isPassword = true, fallback = fallback))
        assertEquals(0, calls)

        // When the node has neither text nor contentDescription, the event fallback is used and takes precedence over hintText
        val fb = ScreenReader.resolveFallbackText("   ", "", isPassword = false, fallback = fallback)
        assertEquals(1, calls)
        assertEquals("579", fb)
        assertEquals("579", ScreenReader.ownLabelFrom("   ", "", "0", fallbackText = fb))
        assertFalse(ScreenReader.isShowingHint(false, null, null, "0", fallbackText = fb))

        // Without fallback text, falls back to hintText and keeps showingHint=true
        assertEquals("0", ScreenReader.ownLabelFrom(null, null, "0", fallbackText = null))
        assertTrue(ScreenReader.isShowingHint(false, null, null, "0", fallbackText = null))
    }

    @Test fun windowScopedFlushSkipsUnrelatedWindowsAndPreservesOtherInvalidations() {
        val resolvedIds = mutableListOf<Int>()
        val cache = newCache(onResolve = { resolvedIds += it.id })

        // Main-screen window 20 has a user input event, virtual-screen window 10 only has its own events; reading window 10 must not trigger resolve for window 20
        cache.record(20, "com.user.chat", "typing", FakeEvent(1, "chatInput", windowId = 20, packageName = "com.user.chat"))
        cache.record(10, "com.oem.calculator", "42", FakeEvent(2, "display", windowId = 10, packageName = "com.oem.calculator"))
        cache.record(EventTextCache.NO_WINDOW, "com.oem.calculator", "42+1", FakeEvent(3, "display", windowId = 10, packageName = "com.oem.calculator"))

        assertEquals("42+1", cache.textFor("display", "com.oem.calculator", windowId = 10))
        assertEquals(listOf(2, 3), resolvedIds)

        // Querying window 10 again finds no pending events, so window 20 is not resolved
        assertNull(cache.textFor("emptyLayout", "com.oem.calculator", windowId = 10))
        assertEquals(listOf(2, 3), resolvedIds)

        // Only when switching back to query window 20 are window 20's backlog events lazily resolved
        assertEquals("typing", cache.textFor("chatInput", "com.user.chat", windowId = 20))
        assertEquals(listOf(2, 3, 1), resolvedIds)

        // Verify that per-window local draining does not wrongly clear the invalidation watermark that other windows have not yet consumed:
        // Event 4 (older, parked on window 30, resolves to window 20) precedes window 20's unresolved clear event 5;
        // Draining window 20 first (recording window 20's invalidation watermark), then window 10, and finally window 30 must still block event 4
        cache.record(30, "com.user.chat", "stale-after-clear", FakeEvent(4, "chatInput", windowId = 20, packageName = "com.user.chat"))
        cache.record(20, "com.user.chat", null, FakeEvent(5, nodeKey = null, windowId = 20, packageName = "com.user.chat"))
        cache.record(10, "com.oem.calculator", "99", FakeEvent(6, "display", windowId = 10, packageName = "com.oem.calculator"))

        assertNull(cache.textFor("chatInput", "com.user.chat", windowId = 20))
        assertEquals("99", cache.textFor("display", "com.oem.calculator", windowId = 10))
        assertNull(cache.textFor("other", "com.user.chat", windowId = 30))
        assertNull(cache.textFor("chatInput", "com.user.chat", windowId = 20))
    }

    @Test fun emptyCacheFastPathSkipsResolveAndAllowReadChecks() {
        val resolves = AtomicInteger(0)
        val allowChecks = AtomicInteger(0)
        val cache = newCache(resolvedCount = resolves)

        assertTrue(cache.isEmpty)
        assertNull(
            cache.textFor("layout", "com.oem.calculator", windowId = 10) {
                allowChecks.incrementAndGet()
                true
            },
        )
        assertEquals(0, resolves.get())
        assertEquals(0, allowChecks.get())

        cache.record(10, "com.oem.calculator", "123", FakeEvent(1, "display", windowId = 10))
        assertFalse(cache.isEmpty)
        assertEquals("123", cache.textFor("display", "com.oem.calculator", windowId = 10))

        // After clearing event overrides and removing the only cache entry, returns to the empty-cache fast path
        cache.record(10, "com.oem.calculator", null, FakeEvent(2, "display", windowId = 10))
        assertNull(cache.textFor("display", "com.oem.calculator", windowId = 10))
        assertTrue(cache.isEmpty)

        val resolvesAfterClear = resolves.get()
        assertNull(
            cache.textFor("layout", "com.oem.calculator", windowId = 10) {
                allowChecks.incrementAndGet()
                true
            },
        )
        assertEquals(resolvesAfterClear, resolves.get())
        assertEquals(0, allowChecks.get())
    }

    @Test fun showingHintNodeSkipsEventTextFallback() {
        var calls = 0
        val fallback: () -> String? = { calls++; "stale-event-text" }

        // When the node explicitly sets isShowingHintText=true, never query or backfill historical event text, keeping hint semantics consistent
        val fb = ScreenReader.resolveFallbackText(
            text = null,
            description = null,
            isPassword = false,
            isShowingHintText = true,
            fallback = fallback,
        )
        assertNull(fb)
        assertEquals(0, calls)
        assertEquals("Search", ScreenReader.ownLabelFrom(null, null, "Search", fallbackText = fb))
        assertTrue(ScreenReader.isShowingHint(true, null, null, "Search", fallbackText = fb))
    }
}
