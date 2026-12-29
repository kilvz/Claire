package com.wangzan101.mika.miniapp

import com.wangzan101.mika.core.miniapp.ActionDecl
import com.wangzan101.mika.core.miniapp.ActionKind
import com.wangzan101.mika.core.miniapp.AppOrigin
import com.wangzan101.mika.core.miniapp.JdbcOpener
import com.wangzan101.mika.core.miniapp.LocalMiniAppPort
import com.wangzan101.mika.core.miniapp.MiniAppHost
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import com.wangzan101.mika.core.miniapp.MiniAppSamples
import com.wangzan101.mika.core.miniapp.MiniAppSaver
import com.wangzan101.mika.core.miniapp.MiniAppStore
import com.wangzan101.mika.core.miniapp.PageCaller
import com.wangzan101.mika.core.miniapp.parseManifest
import com.wangzan101.mika.core.miniapp.PageValues
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.ZoneOffset

/** Bridge for pages: real ports and libraries (JDBC), collects scripts sent back to the page, parses them per the online contract at the top of mika-ui.js. */
class MiniAppBridgeTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = 1_800_000_000_000L
    private val store by lazy { MiniAppStore(tmp.root.resolve("miniapps"), JdbcOpener, { now }) }
    private val host = FakeHost()
    private val port by lazy { LocalMiniAppPort(store, MiniAppSaver(store, { _, _ -> emptyList() }, ZoneOffset.UTC), host, ZoneOffset.UTC) }
    private val posted = mutableListOf<String>()

    @After fun closeAll() = store.list().forEach { store.delete(it.id) }

    private class FakeHost : MiniAppHost {
        val asked = mutableListOf<String>()
        override fun scriptsAvailable() = false
        override suspend fun askMika(appId: String, goal: String) = "started".also { asked += goal }
        override suspend fun ai(appId: String, prompt: String) = error("no model")
        override suspend fun script(appId: String, file: File, input: String) = error("no sandbox")
    }

    private val ledger = parseManifest(MiniAppSamples.LEDGER_JSON).getOrThrow()
    private val files = mapOf("ui/index.html" to MiniAppSamples.LEDGER_HTML.toByteArray())

    private fun create(m: MiniAppManifest = ledger) = store.create(m, files, AppOrigin.Own, null).id

    private fun TestScope.bridge(id: String, ui: MiniAppBridge.Ui? = null, page: PageCaller = PageCaller { false }) =
        MiniAppBridge(id, port, this, { posted += it }, ui, page = page)

    /** Issue one call, run the coroutine to completion, and take this call's reply (`{"ok":…}`). */
    private fun TestScope.call(b: MiniAppBridge, method: String, args: String, id: String = "m${posted.size + 1}"): JsonObject {
        val before = posted.size
        b.call(id, method, args)
        advanceUntilIdle()
        val script = posted.drop(before).single()
        val (callId, json) = parseReply(script)
        assertEquals(id, callId)
        return Json.parseToJsonElement(json).jsonObject
    }

    private fun JsonObject.value(): JsonElement {
        assertEquals(this.toString(), JsonPrimitive(true), this["ok"])
        return getValue("value")
    }

    private fun JsonObject.errorCode(): String {
        assertEquals(this.toString(), JsonPrimitive(false), this["ok"])
        return getValue("error").jsonObject.getValue("code").jsonPrimitive.content
    }

    @Test fun runRepliesWithBatch() = runTest {
        val id = create()
        val b = bridge(id)
        val v = call(b, "run", """{"action":"add","params":{"amount":12.5,"note":"午饭"}}""").value().jsonObject
        assertEquals("insert", v.getValue("op").jsonPrimitive.content)
        assertEquals(listOf(1L), v.getValue("rows").jsonArray.map { it.jsonPrimitive.long })
        val batch = v.getValue("batch").jsonPrimitive.long
        assertTrue(batch > 0)
        // source is fixed to user; amount is received in yuan and stored in cents
        assertEquals(listOf<Any?>(1250L, "user"), store.db(id).query("SELECT amount, _source FROM entries").rows.single())
        // query and summary actions: rows are objects, money is in yuan
        val sum = call(b, "run", """{"action":"summary"}""").value().jsonObject
        assertEquals(listOf("category", "sum_amount"), sum.getValue("columns").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(Json.parseToJsonElement("""[{"category":"Other","sum_amount":12.5}]"""), sum.getValue("rows"))
        assertEquals(1L, sum.getValue("total").jsonPrimitive.long)
        // bad params: rejection code returned as-is
        assertEquals("bad_params", call(b, "run", """{"action":"add","params":{"nope":1}}""").errorCode())
        assertEquals("no_action", call(b, "run", """{"action":"nope"}""").errorCode())
    }

    @Test fun unknownMethodRepliesError() = runTest {
        val id = create()
        val b = bridge(id)
        assertEquals("unknown_method", call(b, "eval", "{}").errorCode())
        assertEquals("bad_args", call(b, "run", "not json").errorCode())
        assertEquals("bad_args", call(b, "run", """{"params":{}}""").errorCode())
        // without a UI side (dry run, unit tests), ui.* returns unsupported
        assertEquals("unsupported", call(b, "toast", """{"text":"hi"}""").errorCode())
        // the mini app is gone
        assertEquals("no_app", call(bridge("gone-0000"), "run", """{"action":"add","params":{"amount":1}}""").errorCode())
    }

    @Test fun askNeedsTaskUse() = runTest {
        val ask = mapOf("look_up" to ActionDecl("去查", ActionKind.ask_mika, goal = "查 {{what}}", params = listOf("what")))
        // The manifest check blocks ask_mika without a declared task; entries written straight into storage (imports, older versions) are blocked again at the port
        val bare = create(ledger.copy(uses = emptySet(), actions = ledger.actions + ask))
        val r = call(bridge(bare), "run", """{"action":"look_up","params":{"what":"牛奶"}}""")
        assertEquals("not_declared", r.errorCode())
        assertTrue(host.asked.isEmpty())
        val declared = create(ledger.copy(uses = setOf("task"), actions = ledger.actions + ask))
        call(bridge(declared, page = PageCaller { true }), "run", """{"action":"look_up","params":{"what":"牛奶"}}""").value()
        assertEquals(listOf("查 " + PageValues.mark("牛奶")), host.asked)
    }

    /**
     * ask_mika initiated by the bridge counts as page-initiated: if the user hasn't just tapped the page (the page script called it itself), return needs_gesture and dispatch nothing;
     * if tapped (the mika-ask button), dispatch as usual. Bridges that don't report a tap source are always treated as not tapped. Write actions are unaffected.
     */
    @Test fun askFromPageScriptWithoutTouchIsRefused() = runTest {
        val ask = mapOf("look_up" to ActionDecl("去查", ActionKind.ask_mika, goal = "查 {{what}}", params = listOf("what")))
        val id = create(ledger.copy(uses = setOf("task"), actions = ledger.actions + ask))
        var touched = false
        val b = bridge(id, page = PageCaller { touched.also { touched = false } })
        val args = """{"action":"look_up","params":{"what":"牛奶"}}"""
        assertEquals("needs_gesture", call(b, "run", args).errorCode())
        assertEquals("needs_gesture", call(bridge(id), "run", args).errorCode())
        assertTrue(host.asked.isEmpty())
        call(b, "run", """{"action":"add","params":{"amount":1}}""").value()
        touched = true
        call(b, "run", args).value()
        assertEquals(1, host.asked.size)
    }

    @Test fun queryIsNotModelCapped() = runTest {
        val id = create()
        store.db(id).exec(
            "WITH RECURSIVE n(x) AS (SELECT 1 UNION ALL SELECT x + 1 FROM n WHERE x < 1005) " +
                "INSERT INTO entries (amount, category, at, _created, _updated, _source) SELECT x, 'Other', $now, $now, $now, 'user' FROM n",
        )
        val b = bridge(id)
        val all = call(b, "query", """{"sql":"SELECT _id, amount FROM entries ORDER BY _id","args":[]}""").value().jsonArray
        assertEquals(1_000, all.size)
        // In the raw SQL, money is in cents; rows are objects
        assertEquals(Json.parseToJsonElement("""{"_id":1,"amount":1}"""), all.first())
        // args fill the ? placeholders in order
        val some = call(b, "query", """{"sql":"SELECT _id FROM entries WHERE amount > ? AND category = ?","args":[1000,"Other"]}""").value().jsonArray
        assertEquals(5, some.size)
        assertEquals("not_select", call(b, "query", """{"sql":"DELETE FROM entries"}""").errorCode())
        assertEquals("internal_table", call(b, "query", """{"sql":"SELECT * FROM _mika_log"}""").errorCode())
    }

    @Test fun schemaIsTablesAndActions() = runTest {
        val id = create()
        val v = call(bridge(id), "schema", "{}").value().jsonObject
        assertEquals(setOf("tables", "actions"), v.keys)
        assertEquals(MiniAppBridge.schema(ledger), v)
        assertEquals("money", v["tables"]!!.jsonObject["entries"]!!.jsonObject["columns"]!!.jsonObject["amount"]!!.jsonObject["type"]!!.jsonPrimitive.content)
    }

    @Test fun schemaMarksScriptActionsThisPhoneCannotRun() = runTest {
        val categorize = ActionDecl(
            "自动归类", ActionKind.script, file = "scripts/categorize.py",
            inputs = mapOf("rows" to "SELECT _id, note FROM entries"), writes = listOf("add"),
        )
        val m = ledger.copy(uses = setOf("script"), actions = ledger.actions + ("categorize" to categorize))
        val id = store.create(m, files + ("scripts/categorize.py" to "print('{}')".toByteArray()), AppOrigin.Own, null).id
        fun actions(scripts: Boolean) =
            call(MiniAppBridge(id, port, this, { posted += it }, scriptsAvailable = { scripts }), "schema", "{}").value().jsonObject["actions"]!!.jsonObject
        // No sandbox (non-arm64): the script action carries unavailable, so the UI greys out its button accordingly; other actions don't carry it
        val off = actions(scripts = false)
        assertEquals("no_sandbox", off["categorize"]!!.jsonObject["unavailable"]!!.jsonPrimitive.content)
        assertTrue(off.filterKeys { it != "categorize" }.values.none { "unavailable" in it.jsonObject })
        // Can run: identical to what's in app.json
        assertEquals(MiniAppBridge.schema(m)["actions"], actions(scripts = true))
    }

    @Test fun undoByBatchOrRow() = runTest {
        val id = create()
        val b = bridge(id)
        val first = call(b, "run", """{"action":"add","params":{"amount":1}}""").value().jsonObject.getValue("batch").jsonPrimitive.long
        call(b, "run", """{"action":"add","params":{"amount":2}}""")
        // By row: undo the batch that inserted row 2
        val byRow = call(b, "undo", """{"table":"entries","row":2}""").value().jsonObject
        assertEquals("undo", byRow.getValue("op").jsonPrimitive.content)
        assertEquals(listOf(listOf<Any?>(1L)), store.db(id).query("SELECT _id FROM entries").rows)
        // By batch
        call(b, "undo", """{"batch":$first}""").value()
        assertEquals(0, store.db(id).query("SELECT _id FROM entries").rows.size)
        assertEquals("already_undone", call(b, "undo", """{"batch":$first}""").errorCode())
        assertEquals("no_batch", call(b, "undo", """{"table":"entries","row":99}""").errorCode())
        assertEquals("bad_args", call(b, "undo", """{"table":"entries"}""").errorCode())
        // The source of the undo is user
        assertEquals(listOf("user"), store.db(id).query("SELECT DISTINCT source FROM _mika_log WHERE action LIKE 'undo:%'").rows.map { it.single() })
    }

    @Test fun uiCallsGoToTheScreen() = runTest {
        val id = create()
        val ui = object : MiniAppBridge.Ui {
            val seen = mutableListOf<String>()
            override suspend fun toast(text: String) { seen += "toast:$text" }
            override suspend fun shareText(text: String) { seen += "share:$text" }
            override suspend fun shareFile(path: String) { seen += "shareFile:$path" }
            override suspend fun openFile(path: String, asText: Boolean) { seen += "open:$path" + if (asText) " as text" else "" }
            override suspend fun head(path: String): ByteArray = ByteArray(0)
            override suspend fun pickFile(accept: String?): String? = "receipt.jpg".also { seen += "pick:$accept" }
        }
        val b = bridge(id, ui)
        assertEquals(JsonNull, call(b, "toast", """{"text":"已记下"}""").value())
        assertEquals(JsonNull, call(b, "share", """{"text":"本月 12 元"}""").value())
        assertEquals(JsonNull, call(b, "share", """{"path":"a/b.png"}""").value())
        assertEquals(JsonNull, call(b, "openFile", """{"path":"a/b.png"}""").value())
        assertEquals(JsonPrimitive("receipt.jpg"), call(b, "pickFile", """{"accept":"image/*"}""").value())
        assertEquals("bad_args", call(b, "openFile", """{"path":"../app.db"}""").errorCode())
        assertEquals("bad_args", call(b, "share", """{"path":"/etc/hosts"}""").errorCode())
        assertEquals(listOf("toast:已记下", "share:本月 12 元", "shareFile:a/b.png", "open:a/b.png", "pick:image/*"), ui.seen)
    }

    @Test fun openFileShowsActiveContentAsText() = runTest {
        val id = create()
        // Web pages and SVGs that imported data can bring into data/files: always treat them as text when opened, no script execution, no network access
        val heads = mapOf(
            "page.html" to "<p>hi</p>", "pic.svg" to "<svg/>", "feed.xml" to "x", "a.HTM" to "", "b.xhtml" to "",
            "noext" to "\uFEFF  <!doctype html><script>fetch('//x')</script>", "data.bin" to "<svg onload=alert(1)>",
            "photo.png" to "\u0089PNG", "notes.txt" to "plain", "report.pdf" to "%PDF-1.7",
        )
        val ui = object : MiniAppBridge.Ui {
            val seen = mutableListOf<String>()
            override suspend fun toast(text: String) = Unit
            override suspend fun shareText(text: String) = Unit
            override suspend fun shareFile(path: String) = Unit
            override suspend fun openFile(path: String, asText: Boolean) { seen += "$path:$asText" }
            override suspend fun head(path: String): ByteArray = heads.getValue(path).toByteArray()
            override suspend fun pickFile(accept: String?): String? = null
        }
        val b = bridge(id, ui)
        heads.keys.forEach { assertEquals(JsonNull, call(b, "openFile", """{"path":"$it"}""").value()) }
        assertEquals(
            listOf(
                "page.html:true", "pic.svg:true", "feed.xml:true", "a.HTM:true", "b.xhtml:true", "noext:true", "data.bin:true",
                "photo.png:false", "notes.txt:false", "report.pdf:false",
            ),
            ui.seen,
        )
    }

    @Test fun changesOfThisAppReachThePage() = runTest {
        val id = create()
        val changes = MutableStateFlow(mapOf(id to 3L, "other-0000" to 1L))
        val job = bridge(id).watch(changes)
        runCurrent()
        assertTrue(posted.isEmpty())
        changes.value = mapOf(id to 3L, "other-0000" to 2L)
        runCurrent()
        assertTrue(posted.isEmpty())
        changes.value = mapOf(id to 4L, "other-0000" to 2L)
        runCurrent()
        assertEquals(listOf("window.__mikaChanged && window.__mikaChanged()"), posted)
        job.cancel()
    }

    /** On cold start the mini-app's key isn't in changes yet: the first bump must still notify the page and must not be dropped as the "initial one". */
    @Test fun firstChangeAfterColdStartReachesThePage() = runTest {
        val id = create()
        val changes = MutableStateFlow(emptyMap<String, Long>())
        val job = bridge(id).watch(changes)
        runCurrent()
        assertTrue(posted.isEmpty())
        changes.value = mapOf("other-0000" to 1L)
        runCurrent()
        assertTrue(posted.isEmpty())
        changes.value = mapOf("other-0000" to 1L, id to 1L)
        runCurrent()
        assertEquals(listOf("window.__mikaChanged && window.__mikaChanged()"), posted)
        job.cancel()
    }

    @Test fun replyEscapesForJavaScript() {
        val tricky = "a\u2028b\u2029'\\"
        val s = MiniAppBridge.replyScript("m\"1</script>", JsonObject(mapOf("ok" to JsonPrimitive(true), "value" to JsonArray(listOf(JsonPrimitive(tricky))))))
        val (callId, json) = parseReply(s)
        assertEquals("m\"1</script>", callId)
        assertTrue(s, '\u2028' !in s && '\u2029' !in s && "</" !in s)
        assertEquals(tricky, Json.parseToJsonElement(json).jsonObject.value().jsonArray.single().jsonPrimitive.content)
    }

    private companion object {
        const val HEAD = "window.__mikaReply("

        /** `window.__mikaReply("id", "json")` → (id, json): both arguments are JSON string literals (the second is JSON text). */
        fun parseReply(script: String): Pair<String, String> {
            assertTrue(script, script.startsWith(HEAD) && script.endsWith(")"))
            val args = Json.parseToJsonElement("[" + script.substring(HEAD.length, script.length - 1) + "]").jsonArray
            assertEquals(script, 2, args.size)
            assertTrue(script, args.all { it is JsonPrimitive && it.isString })
            return args[0].jsonPrimitive.content to args[1].jsonPrimitive.content
        }
    }
}
