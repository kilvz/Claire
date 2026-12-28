package com.wangzan101.mika.core.miniapp

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Three sample mini-apps for testing (design doc §17). The only source is the examples of the built-in skill miniapp-authoring
 * (three JSON files under `skills/miniapp-authoring/examples/`, each being the miniapp_save arguments for one creation): the ledger copies the manifest from §6.2,
 * and the other two follow the same pattern; here we only extract the manifest and the UI entry file.
 */
object MiniAppSamples {
    private val pretty = Json { prettyPrint = true }

    private fun example(name: String): JsonObject {
        val path = "skills/miniapp-authoring/examples/$name.json"
        val text = MiniAppSamples::class.java.classLoader.getResourceAsStream(path)?.use { it.readBytes().toString(Charsets.UTF_8) }
            ?: error("missing resource $path")
        return Json.parseToJsonElement(text).jsonObject
    }

    private fun manifest(e: JsonObject): String = pretty.encodeToString(JsonObject.serializer(), e.getValue("manifest").jsonObject)

    private fun ui(e: JsonObject): String = e.getValue("files").jsonArray.map { it.jsonObject }
        .single { it.getValue("path").jsonPrimitive.content == "ui/index.html" }.getValue("content").jsonPrimitive.content

    private val ledger = example("ledger")
    private val priceWatch = example("price-watch")
    private val parcel = example("parcel-codes")

    /** Ledger: records expenses, summarizes by category, and auto-records entries from bank debit notifications. */
    val LEDGER_JSON: String = manifest(ledger)
    val LEDGER_HTML: String = ui(ledger)

    /** Price watch (design doc §17, item 2): track products to watch, periodically dispatch Claire to check current prices and write them to the database; the UI draws price trends. */
    val PRICE_WATCH_JSON: String = manifest(priceWatch)
    val PRICE_WATCH_HTML: String = ui(priceWatch)

    /** Parcel code panel (design doc §17, item 3): extracts pickup codes from delivery notifications, and crosses them off once picked up. */
    val PARCEL_JSON: String = manifest(parcel)
    val PARCEL_HTML: String = ui(parcel)
}
