package com.wangzan101.mika.chat.ui

import android.content.Context
import org.json.JSONObject
import java.util.Locale

/**
 * Example library for the empty conversation (`assets/chat/empty_ideas.json`): a curated showcase list, not more is better. One set per UI language:
 * Chinese UI uses the domestic app set (both Simplified and Traditional forms), Uyghur also uses the domestic app set, other languages use the overseas app set, with text in that language.
 * Each entry binds a specific app's package name and only shows if it is installed on the phone. Selection rules: one sentence makes clear it runs an errand in an app for you, fits on one line,
 * no coin-collecting or check-in type; scenes (food, shopping, travel...) are kept apart, and the empty conversation picks three from different scenes each time.
 */
internal object IdeaLibrary {
    private const val ASSET_PATH = "chat/empty_ideas.json"

    /** One entry: scene (food, shopping..., used to spread out similar ones and pick an icon), package names that can handle it (take the first installed one in order), and the sentence. */
    data class Entry(val scene: String, val packages: List<String>, val text: String)

    @Volatile private var cached: JSONObject? = null

    private fun root(context: Context): JSONObject =
        cached ?: JSONObject(context.assets.open(ASSET_PATH).use { it.readBytes().toString(Charsets.UTF_8) }).also { cached = it }

    fun load(context: Context, locale: Locale): List<Entry> = runCatching {
        val root = root(context)
        val (set, key) = setFor(locale)
        val list = root.getJSONArray(set)
        (0 until list.length()).mapNotNull { i ->
            val e = list.getJSONObject(i)
            val texts = e.getJSONObject("text")
            val text = texts.optString(key).ifEmpty { texts.optString(if (set == "zh") "zh-Hans" else "en") }
            val pkgs = e.getJSONArray("packages").let { a -> (0 until a.length()).map(a::getString) }
            text.takeIf { it.isNotEmpty() }?.let { Entry(e.getString("scene"), pkgs, it) }
        }
    }.getOrDefault(emptyList())

    /** UI language → (which set, which text variant). Chinese is split into Simplified/Traditional by script or region; the old Indonesian code in is treated as id. */
    internal fun setFor(locale: Locale): Pair<String, String> {
        val lang = locale.language.let { if (it == "in") "id" else it }
        if (lang == "zh") {
            val hant = locale.script == "Hant" || (locale.script.isEmpty() && locale.country in setOf("TW", "HK", "MO"))
            return "zh" to (if (hant) "zh-Hant" else "zh-Hans")
        }
        if (lang == "ug") return "zh" to (if (locale.script == "Latn") "ug-Latn" else "ug")
        return "intl" to lang
    }
}
