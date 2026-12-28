package com.wangzan101.mika.core.cap.slack

import com.wangzan101.mika.core.run.ChannelFailure
import com.wangzan101.mika.core.run.ChannelHttp
import com.wangzan101.mika.core.run.ChannelHttpError
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.run.ChannelMarkup
import com.wangzan101.mika.core.run.ChannelText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

@Serializable
data class SlackBotIdentity(
    val url: String = "",
    val team: String = "",
    val user: String = "",
    @SerialName("team_id") val teamId: String = "",
    @SerialName("user_id") val userId: String = "",
    @SerialName("bot_id") val botId: String? = null,
)

@Serializable
data class SlackFile(
    val id: String = "",
    val name: String = "image.png",
    val mimetype: String = "",
    val size: Long = 0L,
    @SerialName("url_private_download") val urlPrivateDownload: String? = null,
    @SerialName("url_private") val urlPrivate: String? = null,
) {
    fun isImage(): Boolean {
        val ct = mimetype.lowercase()
        if (ct.startsWith("image/")) return true
        val lower = name.lowercase()
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
            lower.endsWith(".webp") || lower.endsWith(".gif")
    }
}

@Serializable
data class SlackMessage(
    val eventId: String,
    val channelId: String,
    val channelType: String,
    val userId: String,
    val teamId: String = "",
    val text: String = "",
    val ts: String = "",
    val threadTs: String? = null,
    val files: List<SlackFile> = emptyList(),
)

/** Top-level DMs fetched in one `conversations.history` call, plus thread metadata for messages in this batch that already have replies. */
data class SlackHistoryBatch(
    val messages: List<SlackMessage>,
    /** Threads found among top-level messages that already have replies: key is the parent message ts, value is `latest_reply` (empty string if the API didn't provide it). */
    val activeThreads: Map<String, String> = emptyMap(),
    /** All top-level message ts seen in this pagination (including bot messages), used to tell whether a follow-up has already been confirmed by the history API. */
    val inspectedParentTs: Set<String> = emptySet(),
)

/** Event type for @bot mentions in a channel; the converted [SlackMessage.channelType] is also recorded as this, separate from DM ("im"). */
const val SLACK_MENTION = "app_mention"

/**
 * Converts a DM message (a Socket event or an item from conversations.history) into [SlackMessage]:
 * Only plain messages and messages with files are accepted; bot messages, edits, deletions and similar subtypes are ignored. Both sources use the same rules.
 */
internal fun slackImMessageOf(json: Json, event: JsonObject, channelId: String, eventId: String?, teamId: String): SlackMessage? =
    slackMessageOf(json, event, channelId, eventId, teamId)

/** Rules of [slackImMessageOf], with the event type and recorded conversation type swappable (see [SLACK_MENTION] for @bot events in a channel). */
internal fun slackMessageOf(
    json: Json, event: JsonObject, channelId: String, eventId: String?, teamId: String,
    type: String = "message", channelType: String = "im",
): SlackMessage? {
    if (event["type"]?.jsonPrimitive?.contentOrNull != type) return null
    val subtype = event["subtype"]?.jsonPrimitive?.contentOrNull
    if (subtype != null && subtype != "file_share") return null
    if (event["bot_id"]?.jsonPrimitive?.contentOrNull != null) return null
    val userId = event["user"]?.jsonPrimitive?.contentOrNull ?: return null
    val ts = event["ts"]?.jsonPrimitive?.contentOrNull.orEmpty()
    val files = (event["files"] as? JsonArray)?.mapNotNull {
        runCatching { json.decodeFromJsonElement(SlackFile.serializer(), it) }.getOrNull()
    }.orEmpty()
    return SlackMessage(
        eventId = eventId ?: event["client_msg_id"]?.jsonPrimitive?.contentOrNull ?: "$channelId:$ts",
        channelId = channelId,
        channelType = channelType,
        userId = userId,
        teamId = teamId,
        text = event["text"]?.jsonPrimitive?.contentOrNull.orEmpty(),
        ts = ts,
        threadTs = event["thread_ts"]?.jsonPrimitive?.contentOrNull,
        files = files,
    )
}

/** Slack ts ("seconds.microseconds") compared numerically. */
fun slackTsAfter(ts: String, other: String): Boolean =
    (ts.toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO) > (other.toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO)

class SlackApiException(
    val errorCode: String,
    override val message: String,
) : IOException(message), com.wangzan101.mika.core.run.ChannelRejection, ChannelHttpError {
    override val failure get() = ChannelFailure.Rejected
}

class SlackAuthException(
    val errorCode: String,
    message: String,
) : IOException(message), com.wangzan101.mika.core.run.ChannelRejection, ChannelHttpError {
    override val failure get() = ChannelFailure.CredentialRejected
}

/** HTTP 429: wait the seconds given by `Retry-After` (clamped to 1-15 seconds, 2 seconds if absent) and resend once; if it still returns 429, treat it as a normal HTTP error (delivery uncertain). */
class SlackRateLimitException(raw: String, retryAfterSec: Long?) :
    IOException("Slack HTTP 429: ${raw.takeWhole(200)}"), ChannelHttpError {
    override val failure get() = ChannelFailure.RateLimited
    override val retryAfterMs: Long = (retryAfterSec?.coerceIn(1L, 15L) ?: 2L) * 1000L
}

class SlackSocketDisabledException(message: String) : IOException(message)

/**Slack Web API. [http] is constructed by the caller according to the proxy settings (see SlackRuntime), and the client is not built here.*/
class SlackApi(
    private val http: OkHttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val formMedia = "application/x-www-form-urlencoded; charset=utf-8".toMediaType()
    private val octetMedia = "application/octet-stream".toMediaType()

    suspend fun authTest(rawBotToken: String): SlackBotIdentity = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawBotToken)
        val raw = postJson("$baseUrl/auth.test", token, "{}")
        json.decodeFromString(SlackBotIdentity.serializer(), raw)
    }

    suspend fun openSocketConnection(rawAppToken: String): String = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawAppToken)
        val raw = postJson("$baseUrl/apps.connections.open", token, "{}")
        val obj = json.parseToJsonElement(raw) as JsonObject
        obj["url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: throw IOException("Slack apps.connections.open returned no WebSocket URL")
    }

    suspend fun postMessage(
        rawBotToken: String,
        channelId: String,
        text: String,
        threadTs: String? = null,
    ): String? = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawBotToken)
        val chunks = ChannelText.prepare(text, ChannelMarkup.SlackMrkdwn, MAX_MESSAGE_CHARS).ifEmpty { listOf(" ") }
        var firstTs: String? = null
        chunks.forEachIndexed { idx, chunk ->
            val payload = buildJsonObject {
                put("channel", channelId)
                put("text", chunk)
                // When split into several messages, attach each to the same thread so later ones don't land at the channel top level
                if (!threadTs.isNullOrBlank()) {
                    put("thread_ts", threadTs)
                }
            }.toString()
            val raw = postJson("$baseUrl/chat.postMessage", token, payload)
            if (idx == 0) {
                firstTs = runCatching {
                    (json.parseToJsonElement(raw) as? JsonObject)?.get("ts")?.jsonPrimitive?.contentOrNull
                        ?.takeIf { it.isNotBlank() }
                }.getOrNull()
            }
        }
        firstTs
    }

    /**
     * Messages in DM [channelId] after [oldestTs] (exclusive), oldest to newest. Used to catch up on messages missed while offline.
     * The API returns at most [limit] items per call, newest to oldest; when there are more (`has_more`), use the oldest ts of this page as `latest` to page further back
     * (the time boundary excludes that message itself), until there are no more. Fetch everything first, then hand to the caller oldest to newest, so tasks start in the order the user sent them.
     * Also returns metadata for the threads that already have replies among these top-level messages (including follow-up questions sent by the bot), so reconnection catch-up can recover replies in those threads.
     */
    suspend fun historyAfterWithThreads(
        rawBotToken: String,
        channelId: String,
        oldestTs: String,
        limit: Int = 100,
    ): SlackHistoryBatch = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawBotToken)
        val collected = mutableListOf<SlackMessage>()
        val activeThreads = linkedMapOf<String, String>()
        val inspectedParents = linkedSetOf<String>()
        var latest: String? = null
        while (true) {
            val body = json.parseToJsonElement(
                executeSlackCall(
                    Request.Builder()
                        .url(buildString {
                            append("$baseUrl/conversations.history?channel=${urlEncode(channelId)}&oldest=${urlEncode(oldestTs)}&limit=$limit")
                            latest?.let { append("&latest=${urlEncode(it)}") }
                        })
                        .header("Authorization", "Bearer $token")
                        .get()
                        .build(),
                ),
            ) as? JsonObject ?: break
            val messages = body["messages"] as? JsonArray
            if (messages != null) {
                for (item in messages) {
                    val event = item as? JsonObject ?: continue
                    val rawTs = event["ts"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    if (rawTs != null) {
                        inspectedParents += rawTs
                        val replyCount = event["reply_count"]?.jsonPrimitive?.intOrNull ?: 0
                        val latestReply = event["latest_reply"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        if (replyCount > 0 || latestReply != null) {
                            val rootTs = event["thread_ts"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: rawTs
                            val prev = activeThreads[rootTs]
                            if (prev == null || (latestReply != null && (prev.isEmpty() || slackTsAfter(latestReply, prev)))) {
                                activeThreads[rootTs] = latestReply.orEmpty()
                            }
                        }
                    }
                    slackImMessageOf(json, event, channelId, eventId = null, teamId = "")?.let { collected += it }
                }
            }
            // No more pages, or this page has no ts usable as a boundary: stop here
            val oldest = messages?.mapNotNull { (it as? JsonObject)?.get("ts")?.jsonPrimitive?.contentOrNull }
                ?.minWithOrNull(compareBy<String> { it.toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO })
            if (body["has_more"]?.jsonPrimitive?.booleanOrNull != true || oldest == null) break
            val previous = latest
            latest = oldest
            // The boundary must move forward; stop if it doesn't, so the loop can't spin forever
            if (previous != null && !slackTsAfter(previous, oldest)) break
        }
        SlackHistoryBatch(
            messages = collected.filter { slackTsAfter(it.ts, oldestTs) }.sortedBy { it.ts.toBigDecimalOrNull() },
            activeThreads = activeThreads,
            inspectedParentTs = inspectedParents,
        )
    }

    /**
     * Replies in thread [threadTs] of DM [channelId] after [oldestTs] (excluding the parent message [threadTs] itself and [oldestTs]),
     * oldest to newest. `conversations.replies` always includes the parent message itself; to page across, pass `response_metadata.next_cursor`
     * as `cursor` to continue (pages may come newest to oldest); after fetching everything, dedupe by ts and sort oldest to newest.
     */
    suspend fun repliesAfter(
        rawBotToken: String,
        channelId: String,
        threadTs: String,
        oldestTs: String,
        limit: Int = 100,
    ): List<SlackMessage> = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawBotToken)
        val collected = linkedMapOf<String, SlackMessage>()
        val seenCursors = hashSetOf<String>()
        var cursor: String? = null
        var pages = 0
        while (pages < MAX_REPLIES_PAGES) {
            pages++
            val body = json.parseToJsonElement(
                executeSlackCall(
                    Request.Builder()
                        .url(buildString {
                            append("$baseUrl/conversations.replies?channel=${urlEncode(channelId)}")
                            append("&ts=${urlEncode(threadTs)}&oldest=${urlEncode(oldestTs)}&limit=$limit")
                            cursor?.let { append("&cursor=${urlEncode(it)}") }
                        })
                        .header("Authorization", "Bearer $token")
                        .get()
                        .build(),
                ),
            ) as? JsonObject ?: break
            val messages = body["messages"] as? JsonArray
            if (messages != null) {
                for (item in messages) {
                    val event = item as? JsonObject ?: continue
                    val rawTs = event["ts"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                    if (rawTs == threadTs) continue
                    val parsed = slackImMessageOf(json, event, channelId, eventId = null, teamId = "") ?: continue
                    if (slackTsAfter(parsed.ts, oldestTs) && parsed.ts !in collected) {
                        collected[parsed.ts] = parsed.copy(threadTs = parsed.threadTs ?: threadTs)
                    }
                }
            }
            if (body["has_more"]?.jsonPrimitive?.booleanOrNull != true) break
            val nextCursor = (body["response_metadata"] as? JsonObject)
                ?.get("next_cursor")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: break
            if (!seenCursors.add(nextCursor)) break
            cursor = nextCursor
        }
        collected.values.sortedBy { it.ts.toBigDecimalOrNull() }
    }

    suspend fun deleteMessage(rawBotToken: String, channelId: String, ts: String): Unit = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawBotToken)
        val payload = buildJsonObject {
            put("channel", channelId)
            put("ts", ts)
        }.toString()
        postJson("$baseUrl/chat.delete", token, payload)
    }

    suspend fun uploadImage(
        rawBotToken: String,
        channelId: String,
        bytes: ByteArray,
        fileName: String,
        caption: String = "",
        /** When set, posts into this message thread (same value as thread_ts for text). */
        threadTs: String? = null,
    ) = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawBotToken)
        val safeName = fileName.ifBlank { "image.jpg" }
        val formBody = "filename=${urlEncode(safeName)}&length=${bytes.size}"
        val req1 = Request.Builder()
            .url("$baseUrl/files.getUploadURLExternal")
            .header("Authorization", "Bearer $token")
            .post(formBody.toRequestBody(formMedia))
            .build()
        val res1 = json.parseToJsonElement(executeSlackCall(req1)) as JsonObject
        val uploadUrl = res1["upload_url"]?.jsonPrimitive?.contentOrNull
            ?: throw IOException("Missing upload_url from Slack")
        val fileId = res1["file_id"]?.jsonPrimitive?.contentOrNull
            ?: throw IOException("Missing file_id from Slack")

        val req2 = Request.Builder()
            .url(uploadUrl)
            .post(bytes.toRequestBody(octetMedia))
            .build()
        ChannelHttp.await(http, req2) { r ->
            if (!r.isSuccessful) throw IOException("Slack binary upload failed (${r.code})")
        }

        val completePayload = buildJsonObject {
            put("files", buildJsonArray {
                add(buildJsonObject {
                    put("id", fileId)
                    put("title", safeName)
                })
            })
            put("channel_id", channelId)
            if (!threadTs.isNullOrBlank()) put("thread_ts", threadTs)
            if (caption.isNotBlank()) put("initial_comment", ChannelText.format(caption, ChannelMarkup.SlackMrkdwn).takeWhole(MAX_MESSAGE_CHARS))
        }.toString()
        postJson("$baseUrl/files.completeUploadExternal", token, completePayload)
    }

    suspend fun downloadPrivateFile(
        rawBotToken: String,
        url: String,
        maxBytes: Long = MAX_DOWNLOAD_BYTES,
    ): ByteArray = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawBotToken)
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .get()
            .build()
        ChannelHttp.await(http, req) { res ->
            if (!res.isSuccessful) throw IOException("Slack file download failed (${res.code})")
            ChannelHttp.readAtMost(res.body ?: throw IOException("Empty Slack file body"), maxBytes, "Slack file")
        }
    }

    private suspend fun postJson(url: String, token: String, payload: String): String {
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .post(payload.toRequestBody(jsonMedia))
            .build()
        return executeSlackCall(req)
    }

    /** On rate limit (429), wait once and resend, see [ChannelHttp.retryRateLimited]; if the resend is still 429, throw as a normal HTTP error. */
    private suspend fun executeSlackCall(req: Request): String = ChannelHttp.retryRateLimited {
        ChannelHttp.await(http, req) { res ->
            if (res.code == 401) throw SlackAuthException("invalid_auth", "Slack HTTP 401")
            val raw = res.body?.string().orEmpty()
            if (res.code == 429) throw SlackRateLimitException(raw, res.header("Retry-After")?.toLongOrNull())
            if (!res.isSuccessful) throw IOException("Slack HTTP ${res.code}: ${raw.takeWhole(200)}")
            val obj = json.parseToJsonElement(raw) as? JsonObject
                ?: throw IOException("Invalid Slack JSON response")
            val ok = obj["ok"]?.jsonPrimitive?.booleanOrNull == true
            if (!ok) {
                val err = obj["error"]?.jsonPrimitive?.contentOrNull ?: "unknown_error"
                if (err in AUTH_ERRORS) throw SlackAuthException(err, "Slack auth error: $err")
                throw SlackApiException(err, "Slack API error: $err")
            }
            raw
        }
    }

    private fun urlEncode(value: String): String =
        java.net.URLEncoder.encode(value, Charsets.UTF_8.name())

    companion object {
        const val DEFAULT_BASE_URL = "https://slack.com/api"
        const val APPS_PORTAL_URL = "https://api.slack.com/apps"
        const val MAX_MESSAGE_CHARS = 3900
        const val MAX_DOWNLOAD_BYTES = 20L * 1024L * 1024L
        private const val MAX_REPLIES_PAGES = 50
        /**The token is rejected, revoked, expired, or the account/workspace is deactivated: Trying again will not help, and you need to rebind it.*/
        val AUTH_ERRORS = setOf(
            "invalid_auth", "not_authed", "token_revoked", "token_expired", "account_inactive",
            "team_disabled",
        )

        fun sanitizeToken(raw: String): String {
            val trimmed = raw.trim().trim('"', '\'')
            return if (trimmed.startsWith("Bearer ", ignoreCase = true)) trimmed.substring(7).trim() else trimmed
        }

        fun isValidBotTokenFormat(raw: String): Boolean {
            val clean = sanitizeToken(raw)
            return clean.startsWith("xoxb-") && clean.length >= 20 && clean.none { it.isWhitespace() }
        }

        fun isValidAppTokenFormat(raw: String): Boolean {
            val clean = sanitizeToken(raw)
            return clean.startsWith("xapp-") && clean.length >= 20 && clean.none { it.isWhitespace() }
        }

        fun dmDeepLink(teamId: String, botUserId: String): String =
            if (teamId.isNotBlank()) "https://slack.com/app_redirect?channel=${botUserId.trim()}&team=${teamId.trim()}"
            else "https://slack.com/app_redirect?channel=${botUserId.trim()}"

        fun appManifestJson(): String = """
            {
              "display_information": {
                "name": "Claire"
              },
              "features": {
                "app_home": {
                  "home_tab_enabled": false,
                  "messages_tab_enabled": true,
                  "messages_tab_read_only_enabled": false
                },
                "bot_user": {
                  "display_name": "Claire",
                  "always_online": true
                }
              },
              "oauth_config": {
                "scopes": {
                  "bot": [
                    "app_mentions:read",
                    "chat:write",
                    "im:history",
                    "files:read",
                    "files:write"
                  ]
                }
              },
              "settings": {
                "event_subscriptions": {
                  "bot_events": [
                    "app_mention",
                    "message.im"
                  ]
                },
                "interactivity": {
                  "is_enabled": false
                },
                "org_deploy_enabled": false,
                "socket_mode_enabled": true,
                "token_rotation_enabled": false
              }
            }
        """.trimIndent()
    }
}
