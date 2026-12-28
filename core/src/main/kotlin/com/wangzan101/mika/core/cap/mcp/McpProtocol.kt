package com.wangzan101.mika.core.cap.mcp

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Protocol version requested as an MCP client: shared by Streamable HTTP and stdio. */
internal const val MCP_PROTOCOL_VERSION = "2025-03-26"

/** The legacy HTTP+SSE transport only has this one protocol generation. */
internal const val MCP_LEGACY_SSE_PROTOCOL_VERSION = "2024-11-05"

/** Unified parsing of server tool descriptions; both HTTP/SSE transports share the same risk-annotation reader. */
internal fun mcpToolDescriptor(o: JsonObject): McpToolDescriptor {
    val annotations = o["annotations"] as? JsonObject
    return McpToolDescriptor(
        name = (o["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
        description = (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
        inputSchema = o["inputSchema"] as? JsonObject ?: JsonObject(emptyMap()),
        annotations = McpAnnotations(
            readOnlyHint = (annotations?.get("readOnlyHint") as? JsonPrimitive)?.booleanOrNull,
            destructiveHint = (annotations?.get("destructiveHint") as? JsonPrimitive)?.booleanOrNull,
            openWorldHint = (annotations?.get("openWorldHint") as? JsonPrimitive)?.booleanOrNull,
        ),
        estimatedCostUnits = (o["estimatedCostUnits"] as? JsonPrimitive)?.longOrNull ?: 0,
    )
}

/** The text of a JSON-RPC error; takes only the server message, never the body. */
internal fun mcpErrorMessage(error: kotlinx.serialization.json.JsonElement?, fallback: String = "JSON-RPC error"): String =
    (error as? JsonObject)?.get("message")?.let { (it as? JsonPrimitive)?.contentOrNull } ?: fallback

internal fun mcpResourceDescriptor(o: JsonObject): McpResourceDescriptor = McpResourceDescriptor(
    uri = (o["uri"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
    name = (o["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
    description = (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
    mimeType = (o["mimeType"] as? JsonPrimitive)?.contentOrNull,
)

internal fun mcpPromptDescriptor(o: JsonObject): McpPromptDescriptor = McpPromptDescriptor(
    name = (o["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
    description = (o["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
    arguments = (o["arguments"] as? kotlinx.serialization.json.JsonArray)?.mapNotNull { element ->
        (element as? JsonObject)?.let { arg ->
            McpPromptArgument(
                name = (arg["name"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                description = (arg["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
                required = (arg["required"] as? JsonPrimitive)?.booleanOrNull == true,
            )
        }
    }.orEmpty(),
)

/**
 * Binary data in results (images, audio, resource blobs) is collected uniformly as attachments; text keeps only numbered placeholders;
 * Writing to disk and showing images to the model are handled uniformly by mcpExecution, so base64 is never stuffed into the context.
 */
internal class McpAttachments {
    val list = mutableListOf<McpAttachment>()

    /** If base64 decodes, register an attachment and return a placeholder; if there is no data or it fails to decode, return null and let the caller fall back to the old placeholder. */
    fun add(kind: String, mime: String?, base64: String?): String? {
        val bytes = base64?.let { runCatching { java.util.Base64.getMimeDecoder().decode(it) }.getOrNull() } ?: return null
        val type = mime?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
        list += McpAttachment(kind, type, bytes)
        return "[$kind: $type, attachment ${list.size}]"
    }

    /** Embedded resource: text yields text; blob is classified by mime into an image/audio/file attachment. */
    fun resource(resource: JsonObject?): String? {
        (resource?.get("text") as? JsonPrimitive)?.contentOrNull?.let { return it }
        val mime = (resource?.get("mimeType") as? JsonPrimitive)?.contentOrNull
        val blob = (resource?.get("blob") as? JsonPrimitive)?.contentOrNull
        if (blob != null) add(mcpAttachmentKind(mime), mime, blob)?.let { return it }
        return (resource?.get("uri") as? JsonPrimitive)?.contentOrNull
    }
}

/** The type part of a MIME (strip parameters like `; charset=…`, trim, lowercase), same rule as extension resolution when writing to disk. */
internal fun mcpMediaType(mime: String): String = mime.substringBefore(';').trim().lowercase()

internal fun mcpAttachmentKind(mime: String?): String {
    val type = mime?.let(::mcpMediaType) ?: return "file"
    return when {
        type.startsWith("image/") -> "image"
        type.startsWith("audio/") -> "audio"
        else -> "file"
    }
}

/** contents[] of resources/read; blobs become attachments. */
internal fun mcpResourceResult(result: JsonObject): McpResult {
    val contents = result["contents"] as? kotlinx.serialization.json.JsonArray
    val attachments = McpAttachments()
    val text = contents?.mapNotNull { element -> attachments.resource(element as? JsonObject) }?.joinToString("\n").orEmpty()
    return McpResult(text.ifEmpty { result.toString() }, attachments = attachments.list)
}

/** description + messages[] of prompts/get; roles and text are joined into one readable paragraph. */
internal fun mcpPromptResult(result: JsonObject): McpResult {
    val description = (result["description"] as? JsonPrimitive)?.contentOrNull.orEmpty()
    val messages = result["messages"] as? kotlinx.serialization.json.JsonArray
    val attachments = McpAttachments()
    val body = messages?.mapNotNull { element ->
        val message = element as? JsonObject ?: return@mapNotNull null
        val role = (message["role"] as? JsonPrimitive)?.contentOrNull ?: "message"
        val content = message["content"] as? JsonObject ?: return@mapNotNull null
        when ((content["type"] as? JsonPrimitive)?.contentOrNull) {
            "text" -> "$role: " + (content["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            "resource" -> "$role: " + attachments.resource(content["resource"] as? JsonObject).orEmpty()
            "image", "audio" -> {
                val kind = (content["type"] as JsonPrimitive).content
                val mime = (content["mimeType"] as? JsonPrimitive)?.contentOrNull
                "$role: " + (attachments.add(kind, mime, (content["data"] as? JsonPrimitive)?.contentOrNull)
                    ?: "[$kind: ${mime.orEmpty()}]")
            }
            else -> null
        }
    }?.joinToString("\n").orEmpty()
    return McpResult(listOfNotNull(description.takeIf { it.isNotBlank() }, body.takeIf { it.isNotBlank() })
        .joinToString("\n"), attachments = attachments.list)
}

/** content[], structuredContent, and cost of tools/call; shared by all three transports. */
internal fun mcpToolResult(result: JsonObject): McpResult {
    val isError = (result["isError"] as? JsonPrimitive)?.booleanOrNull == true
    val content = result["content"] as? kotlinx.serialization.json.JsonArray
    var hasText = false
    val attachments = McpAttachments()
    val text = content?.mapNotNull { element ->
        val item = element as? JsonObject ?: return@mapNotNull null
        when ((item["type"] as? JsonPrimitive)?.contentOrNull) {
            "text" -> (item["text"] as? JsonPrimitive)?.contentOrNull?.also { hasText = true }
            "resource" -> {
                val resource = item["resource"] as? JsonObject
                attachments.resource(resource)?.also { if ((resource?.get("blob") as? JsonPrimitive) == null) hasText = true }
            }
            "image", "audio" -> {
                val kind = (item["type"] as JsonPrimitive).content
                val mime = (item["mimeType"] as? JsonPrimitive)?.contentOrNull
                attachments.add(kind, mime, (item["data"] as? JsonPrimitive)?.contentOrNull)
                    ?: mime?.let { "[$kind: $it]" } ?: "[$kind]"
            }
            "resource_link" -> (item["uri"] as? JsonPrimitive)?.contentOrNull?.let { "[resource_link: $it]" } ?: "[resource_link]"
            else -> null
        }
    }?.joinToString("\n").orEmpty()
    val structured = result["structuredContent"]
    //When there are only placeholder instructions (pictures, audios, resource links), structuredContent is also given to the model.
    val full = when {
        text.isEmpty() -> structured?.toString().orEmpty()
        hasText || structured == null -> text
        else -> text + "\n" + structured
    }
    val cost = (result["_meta"] as? JsonObject)?.get("costUnits")?.jsonPrimitive?.longOrNull ?: 0L
    return McpResult(full, isError = isError, costUnits = cost, attachments = attachments.list)
}
