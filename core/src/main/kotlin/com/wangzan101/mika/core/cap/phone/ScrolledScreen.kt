package com.wangzan101.mika.core.cap.phone

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * phone_collect calls phone_list_elements again after every scroll, but when the phone_scroll result has a large enough diff it already carries the whole screen after scrolling
 * (`screen.full = true`, with elements and visibleText the same as the immediately following read).
 * Here that screen is converted to the same shape as a read, so collecting the next screen uses it directly and saves one read per round.
 * Only full screens with no truncation, elements and currentApp present, and a real scroll (changed = true) qualify; anything else (diff, truncated, unmoved, protected page) returns null -> read again as before.
 */
internal object ScrolledScreen {
    fun asRead(scroll: JsonObject): JsonObject? {
        if (scroll["ok"] != JsonPrimitive(true) || scroll["changed"] != JsonPrimitive(true)) return null
        val screen = scroll["screen"] as? JsonObject ?: return null
        if (screen["full"] != JsonPrimitive(true) || screen["truncated"] == JsonPrimitive(true)) return null
        if ((screen["elements"] as? JsonArray).isNullOrEmpty()) return null
        if (screen["currentApp"] !is JsonPrimitive) return null
        return JsonObject(screen + ("ok" to JsonPrimitive(true)))
    }
}
