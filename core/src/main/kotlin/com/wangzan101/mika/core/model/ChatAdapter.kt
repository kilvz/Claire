package com.wangzan101.mika.core.model

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Shared base for the four chat adapters (Chat Completions, Responses, Anthropic, Gemini): protocol-agnostic work is done once here,
 * each adapter only handles its own protocol ([send], [sendStreaming]).
 *
 * Replies always go out through here: a model leaking tool-call markup into the body is the model's fault, not the protocol's (the same model does it through any compatible endpoint),
 * so the final reply is uniformly repaired / stripped here ([LeakedToolMarkup.repair]), and streaming previews are uniformly stripped here ([LeakedToolMarkup.stripMarkup]),
 * adapters don't need to care.
 */
abstract class ChatAdapter : StreamingChatModel {
    protected val json = Json { ignoreUnknownKeys = true }

    final override suspend fun complete(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply =
        LeakedToolMarkup.repair(send(system, messages, tools))

    final override suspend fun completeStreaming(
        system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
    ): ModelReply =
        // The preview receives the full generated text, stripped as a whole each time: even a half markup before it lands won't stream garbage to the user
        LeakedToolMarkup.repair(sendStreaming(system, messages, tools) { onText(LeakedToolMarkup.stripMarkup(it)) })

    /** One non-streaming request, parsed into a reply per protocol; the body is returned as-is, leaked markup is not handled here. */
    protected abstract suspend fun send(system: String, messages: List<Message>, tools: List<ToolSpec>): ModelReply

    /** One streaming request; [onText] receives the full generated visible text. */
    protected abstract suspend fun sendStreaming(
        system: String, messages: List<Message>, tools: List<ToolSpec>, onText: (String) -> Unit,
    ): ModelReply

    /** A streaming request that returned a whole reply (some servers don't stream): hand the entire body out as one preview. */
    protected fun whole(reply: ModelReply, onText: (String) -> Unit): ModelReply = reply.also {
        it.parts.filterIsInstance<Part.Text>().joinToString("") { part -> part.text }.takeIf(String::isNotEmpty)?.let(onText)
    }

    /** A tool's parameter schema; invalid JSON means the tool definition is wrong. */
    protected fun schemaOf(t: ToolSpec): JsonElement =
        try { json.parseToJsonElement(t.parametersJsonSchema) } catch (e: Exception) {
            throw IllegalArgumentException("Tool ${t.name} parameter schema is not valid JSON", e)
        }

    /**
     * For protocols without a system role message (Anthropic, Gemini): System messages from history are merged into the system prompt, blanks are skipped, and sections are separated by a blank line.
     * The other two protocols keep System messages in place and do not go through here.
     */
    protected fun systemText(system: String, messages: List<Message>): String =
        (listOf(system) + messages.filter { it.role == Role.System }
            .map { m -> m.parts.filterIsInstance<Part.Text>().joinToString("\n") { it.text } })
            .filter { it.isNotBlank() }.joinToString("\n\n")

    protected companion object {
        /** The sentence that replaces an image when the current model cannot see images. */
        const val IMAGE_OMITTED = "[screenshot omitted: the current model cannot see images]"
    }
}
