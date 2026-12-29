package com.wangzan101.mika.core.miniapp

import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_HTML
import com.wangzan101.mika.core.miniapp.MiniAppSamples.LEDGER_JSON
import com.wangzan101.mika.core.miniapp.MiniAppSamples.PRICE_WATCH_JSON
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** JSON Patch subset for the manifest and find-and-replace for files: applied in order, one failure fails the whole operation, and failure messages indicate which op / which file's which edit failed. */
class PackagePatchTest {
    private val ledger = Json.parseToJsonElement(LEDGER_JSON).jsonObject
    private val priceWatch = Json.parseToJsonElement(PRICE_WATCH_JSON).jsonObject

    private fun ops(text: String) = Json.parseToJsonElement(text) as JsonArray

    private fun columns(doc: JsonObject, table: String) =
        doc.getValue("tables").jsonObject.getValue(table).jsonObject.getValue("columns").jsonObject

    private fun failure(r: Result<*>): String = r.exceptionOrNull()?.message ?: error("expected failure, got ${r.getOrNull()}")

    private val base = mapOf(
        "app.json" to LEDGER_JSON.toByteArray(),
        "ui/index.html" to LEDGER_HTML.toByteArray(),
    )

    // ---- manifest ----

    @Test fun addColumnByPatch() {
        val (doc, renames) = PackagePatch.manifest(ledger, ops("""
            [{ "op": "add", "path": "/tables/entries/columns/shop", "value": { "type": "text" } }]
        """)).getOrThrow()
        assertEquals("text", columns(doc, "entries").getValue("shop").jsonObject.getValue("type").jsonPrimitive.content)
        assertTrue(renames.isEmpty())
        // The result is still a valid manifest
        val parsed = parseManifest(doc.toString()).getOrThrow()
        assertEquals(listOf("amount", "category", "note", "at", "shop"), parsed.tables.getValue("entries").columns.keys.toList())
        // The original document is left untouched
        assertFalse("shop" in columns(ledger, "entries"))
    }

    @Test fun moveColumnYieldsRename() {
        val (doc, renames) = PackagePatch.manifest(ledger, ops("""
            [{ "op": "move", "from": "/tables/entries/columns/note", "path": "/tables/entries/columns/memo" }]
        """)).getOrThrow()
        assertEquals(listOf(Rename("entries", "note", "memo")), renames)
        val cols = columns(doc, "entries")
        assertFalse("note" in cols)
        assertEquals("text", cols.getValue("memo").jsonObject.getValue("type").jsonPrimitive.content)
    }

    @Test fun chainedMovesCollapseIntoOneRename() {
        val (_, renames) = PackagePatch.manifest(ledger, ops("""
            [{ "op": "move", "from": "/tables/entries/columns/note", "path": "/tables/entries/columns/memo" },
             { "op": "move", "from": "/tables/entries/columns/memo", "path": "/tables/entries/columns/remark" }]
        """)).getOrThrow()
        assertEquals(listOf(Rename("entries", "note", "remark")), renames)
        // Renaming back to the original name counts as no change
        val (_, back) = PackagePatch.manifest(ledger, ops("""
            [{ "op": "move", "from": "/tables/entries/columns/note", "path": "/tables/entries/columns/memo" },
             { "op": "move", "from": "/tables/entries/columns/memo", "path": "/tables/entries/columns/note" }]
        """)).getOrThrow()
        assertTrue(back.isEmpty())
    }

    @Test fun renamesOnlyCoverColumnsThatSurvive() {
        // Renaming a column added in this patch: the old column doesn't exist in the database, so it isn't a rename
        val (_, added) = PackagePatch.manifest(ledger, ops("""
            [{ "op": "add", "path": "/tables/entries/columns/shop", "value": { "type": "text" } },
             { "op": "move", "from": "/tables/entries/columns/shop", "path": "/tables/entries/columns/store" }]
        """)).getOrThrow()
        assertTrue(added.isEmpty())
        // Renamed and then deleted: equivalent to deleting the old column
        val (_, removed) = PackagePatch.manifest(ledger, ops("""
            [{ "op": "move", "from": "/tables/entries/columns/note", "path": "/tables/entries/columns/memo" },
             { "op": "remove", "path": "/tables/entries/columns/memo" }]
        """)).getOrThrow()
        assertTrue(removed.isEmpty())
    }

    @Test fun moveColumnBetweenTablesFails() {
        val r = PackagePatch.manifest(priceWatch, ops("""
            [{ "op": "add", "path": "/tables/products/columns/shop", "value": { "type": "text" } },
             { "op": "move", "from": "/tables/products/columns/url", "path": "/tables/prices/columns/url" }]
        """))
        assertEquals("ops[1]: cannot move a column between tables", failure(r))
    }

    @Test fun missingPathFails() {
        assertEquals("ops[2]: path /tables/x not found", failure(PackagePatch.manifest(ledger, ops("""
            [{ "op": "replace", "path": "/description", "value": "新说明" },
             { "op": "add", "path": "/uses/-", "value": "net" },
             { "op": "remove", "path": "/tables/x" }]
        """))))
        // add's parent does not exist: point out the first missing level
        assertEquals("ops[0]: path /tables/x not found", failure(PackagePatch.manifest(ledger, ops("""
            [{ "op": "add", "path": "/tables/x/columns/y", "value": { "type": "text" } }]
        """))))
        assertEquals("ops[0]: path /tables/entries/columns/nope not found", failure(PackagePatch.manifest(ledger, ops("""
            [{ "op": "replace", "path": "/tables/entries/columns/nope", "value": { "type": "text" } }]
        """))))
        assertEquals("ops[0]: from /tables/entries/columns/nope not found", failure(PackagePatch.manifest(ledger, ops("""
            [{ "op": "move", "from": "/tables/entries/columns/nope", "path": "/tables/entries/columns/x" }]
        """))))
    }

    @Test fun arrayIndexesAndAppend() {
        val (doc, _) = PackagePatch.manifest(ledger, ops("""
            [{ "op": "add", "path": "/uses/-", "value": "net" },
             { "op": "add", "path": "/uses/0", "value": "task" },
             { "op": "replace", "path": "/feeds/0/title", "value": "扣款通知" },
             { "op": "remove", "path": "/tables/entries/columns/category/values/3" }]
        """)).getOrThrow()
        assertEquals(listOf("task", "ai", "net"), doc.getValue("uses").jsonArray.map { it.jsonPrimitive.content })
        assertEquals("扣款通知", doc.getValue("feeds").jsonArray[0].jsonObject.getValue("title").jsonPrimitive.content)
        assertEquals(listOf("Food", "Transport", "Shopping"),
            columns(doc, "entries").getValue("category").jsonObject.getValue("values").jsonArray.map { it.jsonPrimitive.content })
        assertEquals("ops[0]: path /feeds/1 not found", failure(PackagePatch.manifest(ledger, ops("""
            [{ "op": "remove", "path": "/feeds/1" }]
        """))))
        assertEquals("ops[0]: path /uses/5 not found", failure(PackagePatch.manifest(ledger, ops("""
            [{ "op": "add", "path": "/uses/5", "value": "net" }]
        """))))
    }

    @Test fun escapedPointerTokens() {
        val (doc, _) = PackagePatch.manifest(ledger, ops("""
            [{ "op": "add", "path": "/actions/summary/filters/a~1b~0c", "value": "at >=" }]
        """)).getOrThrow()
        val filters = doc.getValue("actions").jsonObject.getValue("summary").jsonObject.getValue("filters").jsonObject
        assertEquals("at >=", filters.getValue("a/b~c").jsonPrimitive.content)
    }

    @Test fun addOnExistingKeyReplacesIt() {
        val (doc, _) = PackagePatch.manifest(ledger, ops("""
            [{ "op": "add", "path": "/description", "value": "新说明" }]
        """)).getOrThrow()
        assertEquals("新说明", doc.getValue("description").jsonPrimitive.content)
    }

    @Test fun badOpsFail() {
        assertEquals("ops[0]: unknown op \"copy\"", failure(PackagePatch.manifest(ledger, ops("""
            [{ "op": "copy", "from": "/name", "path": "/description" }]
        """))))
        assertEquals("ops[0]: missing value", failure(PackagePatch.manifest(ledger, ops("""
            [{ "op": "replace", "path": "/name" }]
        """))))
        assertEquals("ops[0]: bad path \"name\"", failure(PackagePatch.manifest(ledger, ops("""
            [{ "op": "replace", "path": "name", "value": "x" }]
        """))))
        assertEquals("ops[0]: cannot move /tables into itself", failure(PackagePatch.manifest(ledger, ops("""
            [{ "op": "move", "from": "/tables", "path": "/tables/entries/sub" }]
        """))))
    }

    // ---- files ----

    @Test fun editCountMismatchFails() {
        val r = PackagePatch.files(base, listOf(FileChange("ui/index.html", edits = listOf(FileEdit("<mika-", "<x-")))))
        assertEquals("ui/index.html edits[0]: found 4, expected 1", failure(r))
        val none = PackagePatch.files(base, listOf(FileChange("ui/index.html", edits = listOf(
            FileEdit("<title>Ledger</title>", "<title>Bookkeeping</title>"),
            FileEdit("nothing-here", "x"),
        ))))
        assertEquals("ui/index.html edits[1]: found 0, expected 1", failure(none))
        assertEquals("ui/index.html edits[0]: find is empty",
            failure(PackagePatch.files(base, listOf(FileChange("ui/index.html", edits = listOf(FileEdit("", "x")))))))
    }

    @Test fun editsApplyInOrder() {
        val out = PackagePatch.files(base, listOf(FileChange("ui/index.html", edits = listOf(
            FileEdit("<mika-", "<my-", expect = 4),
            // the second edit only sees the text already changed by the first
            FileEdit("<my-list", "<my-table"),
        )))).getOrThrow()
        val html = out.getValue("ui/index.html").decodeToString()
        assertTrue("<my-form table=\"entries\" action=\"add\"" in html)
        assertTrue("<my-table delete=\"remove\"" in html)
        assertFalse("<mika-form" in html)
        assertArrayEquals(base.getValue("app.json"), out.getValue("app.json"))
    }

    @Test fun deleteRemovesFile() {
        val out = PackagePatch.files(base, listOf(FileChange("ui/index.html", delete = true))).getOrThrow()
        assertEquals(setOf("app.json"), out.keys)
        assertEquals("ui/gone.js: not found",
            failure(PackagePatch.files(base, listOf(FileChange("ui/gone.js", delete = true)))))
        assertEquals("ui/gone.js: not found",
            failure(PackagePatch.files(base, listOf(FileChange("ui/gone.js", edits = listOf(FileEdit("a", "b")))))))
    }

    @Test fun contentReplacesFile() {
        val out = PackagePatch.files(base, listOf(
            FileChange("ui/index.html", content = "<p>新页面</p>"),
            FileChange("ui/app.js", content = "console.log(1)"),
        )).getOrThrow()
        assertEquals("<p>新页面</p>", out.getValue("ui/index.html").decodeToString())
        assertEquals("console.log(1)", out.getValue("ui/app.js").decodeToString())
        assertEquals(setOf("app.json", "ui/index.html", "ui/app.js"), out.keys)
    }

    @Test fun changeWithTwoModesFails() {
        val msg = "ui/index.html: give exactly one of content, edits, delete"
        assertEquals(msg, failure(PackagePatch.files(base, listOf(FileChange("ui/index.html", content = "x", delete = true)))))
        assertEquals(msg, failure(PackagePatch.files(base, listOf(
            FileChange("ui/index.html", content = "x", edits = listOf(FileEdit("a", "b")))))))
        assertEquals(msg, failure(PackagePatch.files(base, listOf(FileChange("ui/index.html")))))
    }

    @Test fun editsOnBinaryFileFail() {
        val bin = mapOf("ui/icon.png" to byteArrayOf(0x89.toByte(), 0x50, 0xC3.toByte(), 0x28))
        assertEquals("ui/icon.png: not UTF-8 text",
            failure(PackagePatch.files(bin, listOf(FileChange("ui/icon.png", edits = listOf(FileEdit("P", "Q")))))))
    }
}
