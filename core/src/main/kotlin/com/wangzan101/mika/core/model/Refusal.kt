package com.wangzan101.mika.core.model

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 *The unified understanding of "Content Rejected": Each company has different opinions. Click here to identify streaming, non-streaming, entire reply, and error frame, and they will all be settled [ModelError.ContentRefused]。
 *The rejected reply will not be accepted even if it contains a section of text or a call: it is a cut-off half, and it will not be correct when the answer is handed in or executed; an empty reply cannot be regarded as "nothing" and asked again.。
 *
 *- Gemini:`promptFeedback.blockReason`, or the candidate `finishReason` is one of [GEMINI_FINISHES] (conversation, drawing, reading aloud in the same group)。
 *- Chat Completions: `finish_reason = content_filter`, or `refusal` in the message/increment; the code of the HTTP error or error frame is one of [ERROR_CODES]。
 * - Anthropic:`stop_reason = refusal`。
 *- Responses: There are `refusal` blocks in the output, or `incomplete_details.reason = content_filter`。
 */
object Refusal {
    val GEMINI_FINISHES = setOf("SAFETY", "RECITATION", "PROHIBITED_CONTENT", "BLOCKLIST", "SPII", "IMAGE_SAFETY")
    const val CHAT_FINISH = "content_filter"
    const val ANTHROPIC_STOP = "refusal"
    /**OpenAI compatible interfaces (including Azure) use HTTP 400 or error frames to report error codes when content is rejected.*/
    val ERROR_CODES = setOf("content_filter", "content_policy_violation")

    /**The prompt word in Gemini's reply (entire or one frame) is blocked: `promptFeedback.blockReason`.*/
    fun geminiBlocked(root: JsonObject): Boolean =
        ((root["promptFeedback"] as? JsonObject)?.get("blockReason") as? JsonPrimitive)?.contentOrNull != null

    /**If [refused] is true, throw [ModelError.ContentRefused].*/
    fun check(refused: Boolean) {
        if (refused) throw ModelError.ContentRefused()
    }
}
