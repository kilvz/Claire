package com.wangzan101.mika.core.model

import com.wangzan101.mika.core.net.jsonObjectOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * Reads the JSON the model is supposed to return (verification verdicts, route matches, memory changes, …). Models vary:
 * code fences, surrounding sentences, a preamble, an object followed by a braced explanation, keys spelled differently —
 * all tolerated here; if it still cannot be read, ask again explicitly for JSON only ([completeParsed]).
 */
object ModelJson {
    private val lenient = Json { isLenient = true; ignoreUnknownKeys = true }

    /** The first brace-balanced fragment in the reply that parses as a JSON object (braces inside strings do not count); null if none. */
    fun firstObject(text: String): JsonObject? {
        var from = text.indexOf('{')
        while (from >= 0) {
            val end = balancedEnd(text, from)
            if (end > from) {
                val obj = lenient.jsonObjectOrNull(text.substring(from, end + 1))
                if (obj != null) return obj
            }
            from = text.indexOf('{', from + 1)
        }
        return null
    }

    /**
     * 回复里最后一个 [accept] 认的 JSON 对象:从结尾往前找,每个 `}` 配它前面的每个 `{` 试一遍。
     * 给结论写在最后的回复用(判定者复述材料时带出的对象在前面);[accept] 不认的(读得成、但不是要的那个)接着往前找。
     */
    fun <T : Any> lastObject(text: String, accept: (JsonObject) -> T?): T? {
        var end = text.lastIndexOf('}')
        while (end >= 0) {
            var start = text.lastIndexOf('{', end)
            while (start >= 0) {
                lenient.jsonObjectOrNull(text.substring(start, end + 1))?.let(accept)?.let { return it }
                start = if (start == 0) -1 else text.lastIndexOf('{', start - 1)
            }
            end = if (end == 0) -1 else text.lastIndexOf('}', end - 1)
        }
        return null
    }

    /** 回复里第一个能读成 JSON 数组的、括号配平的片段(字符串里的括号不算);没有为 null。 */
    fun firstArray(text: String): JsonArray? {
        var from = text.indexOf('[')
        while (from >= 0) {
            val end = balancedEnd(text, from, '[', ']')
            if (end > from) {
                // 解析器会把没加引号的词也读成值,说明里的「[goal, label]」不算数组
                val array = try { Json.parseToJsonElement(text.substring(from, end + 1)) as? JsonArray } catch (e: Exception) { null }
                if (array != null && array.none(::bareWord)) return array
            }
            from = text.indexOf('[', from + 1)
        }
        return null
    }

    /** 没加引号、又不是数字 / true / false / null 的词。 */
    private fun bareWord(e: JsonElement): Boolean =
        e is JsonPrimitive && e !is JsonNull && !e.isString && e.booleanOrNull == null && e.doubleOrNull == null

    private val FENCE = Regex("```(?:json\\b|[A-Za-z0-9_-]*\\n)?([\\s\\S]*?)(?:```|\\z)")

    /**
     * 去掉代码块标记:回复里有 ``` 围起来的一段(前后可以带话,结尾的 ``` 可以没写完)时取里面的字,没有时取整段;都去掉首尾空白。
     * 给不按 JSON 读、自己用正则认的地方用(看图定位的框);按 JSON 读的用 [firstObject] / [firstArray]。
     */
    fun unfenced(text: String): String = FENCE.find(text)?.groupValues?.get(1)?.trim() ?: text.trim()

    /** 从 [start] 的 [open] 起,配平的 [close] 的位置;配不平为 -1。 */
    private fun balancedEnd(s: String, start: Int, open: Char = '{', close: Char = '}'): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until s.length) {
            val c = s[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                continue
            }
            when (c) {
                '"' -> inString = true
                open -> depth++
                close -> if (--depth == 0) return i
            }
        }
        return -1
    }

    /** Compared after stripping case, underscores, hyphens and spaces (verdict, Verdict and final_verdict count as the same). */
    private fun key(k: String) = k.lowercase().filter { it.isLetterOrDigit() }

    /** Looks up each of [names] in order (spelling variants accepted); null if none match. */
    fun JsonObject.field(vararg names: String): JsonElement? {
        for (n in names) {
            this[n]?.let { return it }
            val want = key(n)
            entries.firstOrNull { key(it.key) == want }?.let { return it.value }
        }
        return null
    }

    /** The sentence appended when the first attempt cannot be parsed. */
    const val JSON_ONLY = "The previous reply could not be read as JSON. Output only one JSON object, with no code fence and no other text, in the format from the system prompt."

    /**
     * Calls the model once and parses the reply with [parse]; if that fails, appends that reply plus [JSON_ONLY] and asks again.
     * Null if both attempts fail. Model errors (exceptions) are thrown to the caller as usual.
     */
    suspend fun <T : Any> completeParsed(model: ChatModel, system: String, messages: List<Message>, parse: (String) -> T?): T? {
        val first = model.complete(system, messages, emptyList())
        val firstText = first.parts.filterIsInstance<Part.Text>().joinToString("") { it.text }
        parse(firstText)?.let { return it }
        val retry = messages + Message(Role.Assistant, listOf(Part.Text(firstText.ifBlank { "(empty)" })), Author.Mika) +
            Message(Role.User, listOf(Part.Text(JSON_ONLY)), Author.Mika)
        val second = model.complete(system, retry, emptyList())
        return parse(second.parts.filterIsInstance<Part.Text>().joinToString("") { it.text })
    }
}
