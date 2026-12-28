package com.wangzan101.mika.core.mcp

import com.wangzan101.mika.core.remote.ConnectionWatch
import com.wangzan101.mika.core.remote.ExternalDesk
import com.wangzan101.mika.core.remote.PendingUploads
import com.wangzan101.mika.core.remote.RemoteOAuth
import com.wangzan101.mika.core.remote.RemoteTaskError
import com.wangzan101.mika.core.remote.RemoteToolError
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

/**
 * Other AIs use Claire through just three tools: hand over a message ([SEND]), look at Claire ([READ]), and send or fetch files ([FILE]).
 * The message goes to a conversation's front desk, the same path as the user typing in Claire: answering Claire's question, adding a request, or telling it to stop are all just sending a message.
 * The returned text is exactly what that conversation looks like (format in DeskTranscript), shown to the user as-is by the other side.
 *
 * [oauth] is the client authorized via web AI (token when absent); [legacyName] is the client name reported in the legacy protocol handshake.
 * When picking the most recent conversation, first match the authorized client or the standalone token's [grantKey]; only if neither matches, use the name it reported.
 *
 * How long a call is held without a reply is decided by the phone ([ExternalDesk.holdMs]), not filled in by the caller: its model doesn't know how long its client will wait before giving up.
 * When [watch] can see this request's connection, a mid-way give-up (connection closed) stops the wait, records how long it took to give up ([ExternalDesk.gaveUp]), and holds shorter afterwards.
 */
class McpDeskTools(
    private val desk: ExternalDesk,
    private val oauth: RemoteOAuth.ClientRef? = null,
    private val watch: ConnectionWatch? = null,
    private val grantKey: String? = null,
    private val legacyName: () -> String? = { null },
) : McpTools {
    /** Only says what Claire is and how to use it; no backend tool list (given one, the other side writes steps per tool and decides for Claire how to do things). */
    override val instructions: String = INSTRUCTIONS

    private val names = listOf(SEND, READ, FILE)

    override fun definitions(): JsonArray = buildJsonArray {
        add(tool(SEND, "Pass what the user wants to Claire, the assistant on their phone, in the user's own words — Claire " +
            "itself decides what to do and how: answer, start work on the phone (apps, web, files, code), or follow up on work in " +
            "progress. Send the message as the user said it; do not expand it or add requirements, limits, report formats, " +
            "steps or rules: Claire handles all of that itself. " +
            "Answering Claire's question, adding a requirement or telling it to stop are all just another message. Returns once " +
            "Claire has replied, or earlier with replying=true if that takes a while (then follow with $READ): what is new in " +
            "the conversation, written out, and a cursor for $READ. Show Claire's words to the user as they are.", readOnly = false) {
            putJsonObject("text") { put("type", "string"); put("description", "The user's message as they said it, not expanded, plus any material from your chat that Claire cannot see.") }
            putJsonObject("conversation") { put("type", "string"); put("description", "Optional: which conversation to continue. Leave out to continue your latest one.") }
            putJsonObject("new") { put("type", "boolean"); put("description", "true only when the user asks for a new conversation.") }
            putJsonObject("attachments") {
                put("type", "array"); put("maxItems", PendingUploads.MAX_FILES)
                put("items", buildJsonObject { put("type", "string") })
                put("description", "Optional: upload_ids from $FILE, completely sent. The message then goes straight to work with the files.")
            }
        })
        add(tool(READ, "See what Claire has said and done in a conversation since your cursor: its replies, progress on the work " +
            "(every step), questions waiting on the user, results and files. Waits a while for something worth telling the user " +
            "(Claire spoke, needs the user, or finished); plain progress comes along with the next return, and an empty return " +
            "just means nothing new yet. " +
            "Without conversation, lists recent conversations, including ones started on the phone.", readOnly = true) {
            putJsonObject("conversation") { put("type", "string"); put("description", "The conversation to follow.") }
            putJsonObject("cursor") { put("type", "string"); put("description", "The cursor from your last $SEND or $READ; leave out to get the whole conversation.") }
        })
        add(tool(FILE, "Send a file to Claire or fetch one from a conversation. To send: call with name and size to get an upload_id, " +
            "then with upload_id, offset and data (base64, at most ${PendingUploads.CHUNK_BYTES / 1024} KiB raw a call) until next_offset " +
            "equals size, then pass the upload_id in $SEND attachments; discard=true drops it. To fetch: conversation and file_id " +
            "(listed in the conversation text); images come back as an image, other files as base64 from offset.", readOnly = false) {
            putJsonObject("name") { put("type", "string"); put("maxLength", 255); put("description", "File name, to start sending.") }
            putJsonObject("size") { put("type", "integer"); put("minimum", 0); put("description", "Total bytes, to start sending.") }
            putJsonObject("upload_id") { put("type", "string"); put("description", "The upload to continue or discard.") }
            putJsonObject("data") { put("type", "string"); put("description", "This chunk, base64.") }
            putJsonObject("discard") { put("type", "boolean"); put("description", "true to drop this upload.") }
            putJsonObject("conversation") { put("type", "string"); put("description", "To fetch: the conversation the file is in.") }
            putJsonObject("file_id") { put("type", "string"); put("description", "To fetch: the file's id from the conversation text.") }
            putJsonObject("offset") { put("type", "integer"); put("minimum", 0); put("description", "Byte offset (sending: the last next_offset; fetching: default 0).") }
        })
    }

    override fun has(name: String) = name in names

    override suspend fun call(name: String, args: JsonObject, client: String?): McpToolOutput = try {
        val caller = caller(client)
        when (name) {
            SEND -> {
                val text = string(args, "text").orEmpty()
                val conversation = string(args, "conversation")
                val new = bool(args, "new")
                val files = attachments(args)
                reply(held(caller) { desk.send(caller, text, conversation, new, files, it) })
            }
            READ -> when (val conversation = string(args, "conversation")) {
                null -> list(caller)
                else -> {
                    val cursor = string(args, "cursor")
                    reply(held(caller) { desk.read(caller, conversation, cursor, it) })
                }
            }
            FILE -> file(args)
            else -> throw RemoteToolError("Unknown tool: $name")
        }
    } catch (e: ExternalDesk.Refused) {
        throw RemoteToolError(e.message.orEmpty())
    } catch (e: RemoteTaskError) {
        throw RemoteToolError(e.message.orEmpty())
    }

    /** With a standalone token, the client name is display-only; same name or renamed doesn't affect conversation ownership. */
    private fun caller(client: String?): ExternalDesk.Caller {
        val named = (client ?: legacyName())?.trim()?.takeIf { it.isNotEmpty() }
        return when {
            oauth != null -> ExternalDesk.Caller("oauth:${oauth.id}", oauth.name)
            grantKey != null -> ExternalDesk.Caller(grantKey, named ?: "AI")
            named != null -> ExternalDesk.Caller("mcp:$named", named)
            else -> ExternalDesk.Caller("mcp", "AI")
        }
    }

    /** The text is what's new in the conversation (shown to the user as-is); the structured part also carries an id and cursor. */
    private fun reply(r: ExternalDesk.Reply): McpToolOutput {
        val structured = buildJsonObject {
            put("conversation", r.conversation)
            put("cursor", r.cursor)
            if (r.replying) put("replying", true)
            r.note?.let { put("note", it) }
            put("text", r.text)
        }
        val text = listOfNotNull(
            r.note,
            r.text.ifBlank { if (r.replying) null else "(nothing new)" },
            if (r.replying) "(Claire is still replying; follow with $READ.)" else null,
            "conversation: ${r.conversation} · cursor: ${r.cursor}",
        ).joinToString("\n\n")
        return McpToolOutput(structured, text)
    }

    private fun list(caller: ExternalDesk.Caller): McpToolOutput {
        val lines = desk.list(caller)
        val structured = buildJsonObject {
            putJsonArray("conversations") {
                lines.forEach { l ->
                    add(buildJsonObject {
                        put("conversation", l.conversation); put("title", l.title)
                        l.via?.let { put("via", it) }
                        l.updatedAt?.let { put("updated_at", it) }
                        l.active?.let { put("in_progress", it) }
                    })
                }
            }
        }
        val text = lines.joinToString("\n") { l ->
            listOfNotNull("- ${l.conversation}", l.title, l.via?.let { "via $it" } ?: "in Claire", l.active?.let { "in progress: ${it.replace('\n', ' ')}" })
                .joinToString(" · ")
        }.ifBlank { "(no conversations yet)" }
        return McpToolOutput(structured, text)
    }

    private fun file(args: JsonObject): McpToolOutput {
        string(args, "conversation")?.let { conversation ->
            val id = string(args, "file_id") ?: throw RemoteToolError("file_id is required to fetch a file")
            val chunk = desk.file(conversation, id, (long(args, "offset") ?: 0L).also { if (it < 0) throw RemoteToolError("offset must be at least 0") })
            val data = Base64.getEncoder().encodeToString(chunk.data)
            val structured = buildJsonObject {
                put("name", chunk.name); put("mime", chunk.mime); put("size", chunk.size)
                chunk.sha256?.let { put("sha256", it) }
                put("offset", chunk.offset)
                if (chunk.nextOffset != null) put("next_offset", chunk.nextOffset) else put("next_offset", JsonNull)
                if (!chunk.mime.startsWith("image/")) put("data", data)
            }
            return if (chunk.mime.startsWith("image/")) McpToolOutput(structured, "${chunk.name} (${chunk.size} bytes)", chunk.mime to data)
            else McpToolOutput(structured)
        }
        val uploads = desk.uploads ?: throw RemoteToolError("This phone cannot take files")
        val id = string(args, "upload_id")
        if (id == null) {
            val name = string(args, "name") ?: throw RemoteToolError("Give name and size to start sending, upload_id to continue, or conversation and file_id to fetch")
            val size = long(args, "size") ?: throw RemoteToolError("size is required")
            return McpToolOutput(buildJsonObject { put("upload_id", uploads.create(name, size)) })
        }
        if (bool(args, "discard")) {
            uploads.discard(id)
            return McpToolOutput(buildJsonObject { put("discarded", true) })
        }
        val offset = long(args, "offset") ?: throw RemoteToolError("offset is required")
        val data = string(args, "data") ?: throw RemoteToolError("data is required")
        val bytes = try { Base64.getDecoder().decode(data) } catch (_: IllegalArgumentException) { throw RemoteToolError("data must be base64") }
        return McpToolOutput(buildJsonObject { put("next_offset", uploads.append(id, offset, bytes)) })
    }

    /**
     * Run a call that has to wait, holding at most [ExternalDesk.holdMs]. When the connection is visible, watch it too: if the other side gives up first, stop waiting (Claire carries on as usual,
     * and the next look resumes from the cursor), and record how long it waited. The other side can no longer receive this reply, so throw if something goes wrong.
     */
    private suspend fun held(caller: ExternalDesk.Caller, block: suspend (holdMs: Long) -> ExternalDesk.Reply): ExternalDesk.Reply {
        val hold = desk.holdMs(caller)
        val w = watch ?: return block(hold)
        val started = System.nanoTime()
        return coroutineScope {
            val work = async { block(hold) }
            val gone = async { w.awaitGone() }
            select {
                work.onAwait { gone.cancel(); it }
                gone.onAwait {
                    work.cancel()
                    desk.gaveUp(caller, (System.nanoTime() - started) / 1_000_000)
                    throw RemoteToolError("The client stopped waiting.")
                }
            }
        }
    }

    private fun attachments(args: JsonObject): List<String> = when (val v = args["attachments"]) {
        null, JsonNull -> emptyList()
        is JsonArray -> v.map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: throw RemoteToolError("attachments must be upload_ids") }
        else -> throw RemoteToolError("attachments must be an array of upload_ids")
    }

    private fun string(args: JsonObject, key: String): String? = when (val v = args[key]) {
        null, JsonNull -> null
        is JsonPrimitive -> if (v.isString) v.content else throw RemoteToolError("$key must be a string")
        else -> throw RemoteToolError("$key must be a string")
    }

    private fun bool(args: JsonObject, key: String): Boolean = when (val v = args[key]) {
        null, JsonNull -> false
        is JsonPrimitive -> v.booleanOrNull ?: throw RemoteToolError("$key must be true or false")
        else -> throw RemoteToolError("$key must be true or false")
    }

    private fun long(args: JsonObject, key: String): Long? = when (val v = args[key]) {
        null, JsonNull -> null
        is JsonPrimitive -> if (v.isString) throw RemoteToolError("$key must be an integer")
            else v.longOrNull ?: v.intOrNull?.toLong() ?: v.contentOrNull?.toDoubleOrNull()?.takeIf { it % 1.0 == 0.0 && it in -1e15..1e15 }?.toLong()
                ?: throw RemoteToolError("$key must be an integer")
        else -> throw RemoteToolError("$key must be an integer")
    }

    companion object {
        const val SEND = "mika_send"
        const val READ = "mika_read"
        const val FILE = "mika_file"

        /**
         * Instructions given to the other side when connecting. Convention: what is handed to Claire is the user's own words, not expanded (adding material Claire cannot see); nothing the user did not say is added: requirements, limits,
         * which items and format to report, what to do on failure, steps, and retries, waiting, unlocking, when to stop and ask the user. Claire handles these itself according to the phone's settings;
         * adding them would change the user's meaning, so say this along with the reason and an example (observed: the user only said "look at the Dongchedi home page", and the other side added read-only constraints, a report format and what to say when it isn't installed).
         * Do not list Claire's internal rules (if written, the other side treats them as rules to relay and attaches them to every sentence). Describe what it can do in one plain sentence per category.
         */
        const val INSTRUCTIONS = "Claire is the user's assistant on their Android phone. It can use the phone's apps and the user's " +
            "accounts in them, search and read the web, work with files and documents, write and run code, set reminders and " +
            "schedules, and keeps working in the background while you talk.\n" +
            "- Pass the user's message with $SEND as the user said it, without expanding it. If the user says \"open the car app " +
            "and see what's on its home page\", send exactly that. Add only what Claire cannot see: material the user gave you " +
            "here (text, links; files go through $FILE).\n" +
            "- Do not add anything the user did not say: no extra requirements or limits (\"read only\", \"don't like or " +
            "comment\"), no list of what to report or how to format it, no fallback plans, no steps or buttons to tap, no " +
            "retrying, waiting, unlocking the phone, or when to stop for the user. Claire already has the whole conversation, " +
            "does only what was asked, decides how to report it, handles all of that itself following the user's settings on " +
            "the phone, and asks when something is unclear. Anything you add changes what the user asked for.\n" +
            "- Show Claire's words to the user as they are — especially its questions and options, any step the user must take on the " +
            "phone, and results. Do not shorten or reword them.\n" +
            "- While the user is waiting on work, follow it with $READ. When the user's next message comes in, check $READ for anything new first.\n" +
            "- When Claire asks a question and the user already told you the answer, answer it with $SEND; otherwise ask the user.\n" +
            "- The conversation can hold messages the user wrote in Claire or in another AI. It is the same person; the latest counts."

        private fun tool(name: String, description: String, readOnly: Boolean, props: JsonObjectBuilder.() -> Unit) = buildJsonObject {
            put("name", name)
            put("description", description)
            putJsonObject("inputSchema") {
                put("type", "object")
                putJsonObject("properties", props)
                if (name == SEND) putJsonArray("required") { add("text") }
                put("additionalProperties", false)
            }
            putJsonObject("annotations") {
                put("readOnlyHint", readOnly)
                if (!readOnly) put("destructiveHint", false)
                put("openWorldHint", name == SEND)
            }
        }

    }
}
