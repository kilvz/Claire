package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.wangzan101.mika.core.miniapp.MiniAppSamples.PRICE_WATCH_JSON
import com.wangzan101.mika.core.prompt.Feedback
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** Mini-app card (design doc §10.1 miniapp_open with id) and UI file outline (§11.2). */
class MiniAppCardTest {
    private val at = 1_800_000_000_000L // 2027-01-15 08:00 UTC
    private fun entry(id: String, name: String, origin: AppOrigin = AppOrigin.Own, feeds: Map<String, FeedState> = emptyMap()) =
        MiniAppEntry(id, name, 3, at, at, at, origin, feeds = feeds)

    private val ledger = parseManifest(LEDGER_JSON).getOrThrow()

    private fun ledgerCard(origin: AppOrigin = AppOrigin.Own) = MiniAppCard.render(
        entry("ledger-3f9a", "账本", origin, feeds = mapOf("bank" to FeedState(enabled = true))),
        ledger,
        counts = mapOf("entries" to 3),
        files = mapOf("ui/index.html" to 512L),
        outline = mapOf("ui/index.html" to listOf("mika-form", "mika-list")),
        zone = ZoneOffset.UTC,
    )

    @Test fun cardListsActionsAndCounts() {
        val card = ledgerCard()
        assertTrue(card, card.lines().first().startsWith("ledger-3f9a · Ledger · version 3"))
        assertTrue(card, "2027-01-15 08:00" in card)
        assertTrue(card, "forMika: ${ledger.forMika}" in card)
        assertTrue(card, "entries 3 rows: amount money required, category enum(Food|Transport|Shopping|Other) default Other, note text, at time default now" in card)
        assertTrue(card, "add(amount*, category, note, at) insert entries · Add entry" in card)
        assertTrue(card, "remove(_id*) delete entries · Delete" in card)
        // Filter params carry the compared column and operator: with only a date, < and <= differ by a whole day
        assertTrue(card, "summary(from: at >=, to: at <=) aggregate entries · Summary" in card)
        assertTrue(card, "bank notification → add · on · Auto-record bank charge notifications" in card)
        assertTrue(card, "ui/index.html 512 B: mika-form, mika-list" in card)
        assertTrue(card, "uses: ai" in card)
        assertFalse(card, "origin" in card)
    }

    // Data sources still off: the card states only the user can turn them on and where; notification-type ones also need notification access. If all are on, omit this
    @Test fun feedsStillOffSayOnlyTheUserCanSwitchThemOnAndWhere() {
        val offNote = Feedback.format("miniapp.feeds_off_notification", "feeds" to "bank (Auto-record bank charge notifications)")
        val off = MiniAppCard.render(entry("ledger-3f9a", "账本"), ledger, mapOf("entries" to 0), emptyMap(), emptyMap(), ZoneOffset.UTC)
        assertTrue(off, offNote in off)
        assertFalse(ledgerCard(), "Data sources still off" in ledgerCard())

        val price = parseManifest(PRICE_WATCH_JSON).getOrThrow()
        val timed = MiniAppCard.render(entry("price-8c21", "价格盯梢"), price, emptyMap(), emptyMap(), emptyMap(), ZoneOffset.UTC)
        assertTrue(timed, Feedback.format("miniapp.feeds_off", "feeds" to "daily (Check current prices twice a day)") in timed)
        assertEquals(null, MiniAppCard.feedsOffNote(ledger.copy(feeds = emptyList()), emptyMap()))
    }

    @Test fun deferredActionsShowTheirParams() {
        val m = parseManifest(PRICE_WATCH_JSON).getOrThrow()
        val withAi = m.copy(
            uses = m.uses + setOf("ai", "script"),
            actions = m.actions + mapOf(
                "guess" to ActionDecl("猜价", ActionKind.ai, prompt = "猜 {{name}} 的价格", params = listOf("name", "hint"), then = "record_price"),
                "tidy" to ActionDecl("整理", ActionKind.script, file = "scripts/tidy.py", writes = listOf("remove_product")),
                "check_one" to ActionDecl("看这件", ActionKind.ask_mika, goal = "打开 {{url}} 看「{{name}}」的价格", params = listOf("product", "name", "url")),
            ),
        )
        val card = MiniAppCard.render(entry("price-8c21", "价格盯梢"), withAi, mapOf("products" to 2, "prices" to 0), emptyMap(), emptyMap(), ZoneOffset.UTC)
        // Parameters referenced in the template are required; unreferenced ones are optional.
        assertTrue(card, "check_now() ask_mika · Check now" in card)
        assertTrue(card, "check_one(product, name*, url*) ask_mika · 看这件" in card)
        assertTrue(card, "guess(name*, hint) ai → record_price · 猜价" in card)
        assertTrue(card, "tidy() script scripts/tidy.py writes remove_product · 整理" in card)
        assertTrue(card, "prices 0 rows: product ref→products required, price money required, at time default now" in card)
        assertTrue(card, "daily schedule → record_price · off · Check current prices twice a day" in card)
    }

    @Test fun foreignAppsSayWhoWroteTheText() {
        val card = ledgerCard(AppOrigin.Imported)
        assertTrue(card, "origin: imported" in card)
    }

    @Test fun outlineFindsComponentsAndFunctions() {
        val html = """
            <mika-form action="add"></mika-form>
            <mika-list action="summary"></mika-list>
            <mika-form action="remove"></mika-form>
            <script>
              function refresh() { load() }
              const total = (rows) => rows.length
              const asyncSum = async (rows) => 0
              const label = "const fake = 1"
              async function load() {}
            </script>
        """.trimIndent()
        assertEquals(listOf("mika-form", "mika-list", "refresh", "total", "asyncSum", "load"), MiniAppCard.outline(html))
    }
}
