package com.wangzan101.mika.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 *Parameters called by tools in history are passed here when passed back to the model. The parameters given by the model may not be legal JSON objects (truncation, extra text, arrays...),
 *Returning the request as it is will cause the next round of requests to be rejected by the server with a 400 error and the task will be stuck; all four adapters will replace it with an empty object `{}` and then send it again.。
 *The fact that the parameters are incorrect has been told to the model in the tool results of this step.。
 */
internal object ToolArgs {
    /**Parameters as JSON objects (Anthropic `input`, Gemini `args`).*/
    fun obj(argsJson: String): JsonObject =
        runCatching { Json.parseToJsonElement(argsJson).jsonObject }.getOrDefault(JsonObject(emptyMap()))

    /**Parameters as JSON strings (OpenAI compatible, `arguments` for Responses): legal objects are sent as is, otherwise `{}`.*/
    fun wire(argsJson: String): String =
        if (runCatching { Json.parseToJsonElement(argsJson).jsonObject }.isSuccess) argsJson else "{}"
}
