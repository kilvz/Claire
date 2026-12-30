package com.wangzan101.mika.core.cap.discord

import com.wangzan101.mika.core.run.ChannelFailure
import com.wangzan101.mika.core.run.ChannelHttp
import com.wangzan101.mika.core.run.ChannelHttpError
import com.wangzan101.mika.core.model.takeWhole
import com.wangzan101.mika.core.run.ChannelMarkup
import com.wangzan101.mika.core.run.ChannelText
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException

@Serializable
data class DiscordUser(
    val id: String,
    val username: String,
    @SerialName("global_name") val globalName: String? = null,
    val bot: Boolean = false,
) {
    fun displayLabel(): String = globalName?.takeIf { it.isNotBlank() } ?: "@$username"
}

@Serializable
data class DiscordApplication(
    val id: String,
    val name: String = "",
    val flags: Long = 0L,
)

@Serializable
data class DiscordAttachment(
    val id: String,
    val filename: String,
    val size: Long = 0L,
    val url: String,
    @SerialName("proxy_url") val proxyUrl: String? = null,
    @SerialName("content_type") val contentType: String? = null,
    val width: Int? = null,
    val height: Int? = null,
) {
    fun isImage(): Boolean {
        val ct = contentType?.lowercase().orEmpty()
        if (ct.startsWith("image/")) return true
        val lower = filename.lowercase()
        return lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
            lower.endsWith(".webp") || lower.endsWith(".gif")
    }
}

@Serializable
data class DiscordReferencedMessage(
    val id: String,
    val content: String = "",
    val author: DiscordUser? = null,
    val attachments: List<DiscordAttachment> = emptyList(),
)

@Serializable
data class DiscordMessage(
    val id: String,
    @SerialName("channel_id") val channelId: String,
    @SerialName("guild_id") val guildId: String? = null,
    val author: DiscordUser,
    val content: String = "",
    val attachments: List<DiscordAttachment> = emptyList(),
    /** Stickers are not in [attachments] (the protocol puts them in a separate array); only presence is checked, content does not enter the task. */
    val stickers: List<JsonElement> = emptyList(),
    @SerialName("referenced_message") val referencedMessage: DiscordReferencedMessage? = null,
    @SerialName("sticker_items") val stickerItems: List<JsonElement> = emptyList(),
)

@Serializable
private data class GatewayResponse(
    val url: String,
)

@Serializable
private data class RateLimitResponse(
    @SerialName("retry_after") val retryAfter: Double = 1.0,
)

@Serializable
private data class SentMessageId(
    val id: String? = null,
)

class DiscordApiException(
    val httpCode: Int,
    val apiCode: Int? = null,
    override val message: String,
    /** How long the server asks to wait when rate limited (429), clamped to 0.25 to 15 seconds; 0 for other errors. */
    override val retryAfterMs: Long = 0L,
) : IOException(message), com.wangzan101.mika.core.run.ChannelRejection, ChannelHttpError {
    override val failure get() = if (httpCode == 429) ChannelFailure.RateLimited else ChannelFailure.Rejected
}

class DiscordAuthException(message: String) : IOException(message), com.wangzan101.mika.core.run.ChannelRejection, ChannelHttpError {
    override val failure get() = ChannelFailure.CredentialRejected
}

data class DiscordBotIdentity(
    val user: DiscordUser,
    val application: DiscordApplication,
)

class DiscordApi(
    private val http: OkHttpClient,
    private val baseUrl: String = DEFAULT_BASE_URL,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    suspend fun verifyBot(rawToken: String): DiscordBotIdentity = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val user = getCurrentUser(token)
        val app = getCurrentApplication(token)
        DiscordBotIdentity(user, app)
    }

    suspend fun getCurrentUser(rawToken: String): DiscordUser = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val body = executeJson(
            Request.Builder()
                .url("$baseUrl/users/@me")
                .header("Authorization", "Bot $token")
                .header("User-Agent", USER_AGENT)
                .get()
                .build(),
        )
        json.decodeFromString(DiscordUser.serializer(), body)
    }

    suspend fun getCurrentApplication(rawToken: String): DiscordApplication = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val body = executeJson(
            Request.Builder()
                .url("$baseUrl/oauth2/applications/@me")
                .header("Authorization", "Bot $token")
                .header("User-Agent", USER_AGENT)
                .get()
                .build(),
        )
        json.decodeFromString(DiscordApplication.serializer(), body)
    }

    suspend fun getGatewayUrl(rawToken: String): String = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val body = executeJson(
            Request.Builder()
                .url("$baseUrl/gateway/bot")
                .header("Authorization", "Bot $token")
                .header("User-Agent", USER_AGENT)
                .get()
                .build(),
        )
        val raw = json.decodeFromString(GatewayResponse.serializer(), body).url.trimEnd('/')
        "$raw/?v=10&encoding=json"
    }

    /**
     * Messages in DM [channelId] after [afterId], oldest to newest. This fills in messages missed while offline.
     * With `after`, the API returns at most [limit] messages right after it (array newest to oldest); when a full page comes back, keep paging with `after=` set to the newest one on that page,
     * until a page is not full. Collect everything first, then hand it to the caller oldest to newest, so tasks start in the order the user sent them.
     */
    suspend fun messagesAfter(rawToken: String, channelId: String, afterId: String, limit: Int = 100): List<DiscordMessage> =
        withContext(Dispatchers.IO) {
            val token = sanitizeToken(rawToken)
            val collected = mutableListOf<DiscordMessage>()
            var cursor = afterId
            while (true) {
                val page = channelMessages(token, channelId, "after=$cursor", limit)
                val fresh = page.filter { snowflakeAfter(it.id, cursor) }
                collected += fresh
                // The cursor strictly advances each page (only newer ones are taken), so the loop always terminates
                val newest = fresh.maxWithOrNull(SNOWFLAKE_ORDER)?.id ?: break
                if (page.size < limit) break
                cursor = newest
            }
            collected.sortedWith(SNOWFLAKE_ORDER)
        }

    /** One page of DM history; the API returns it newest to oldest. [query] is `after=`. */
    private suspend fun channelMessages(token: String, channelId: String, query: String, limit: Int): List<DiscordMessage> =
        json.decodeFromString(
            ListSerializer(DiscordMessage.serializer()),
            executeJsonWithRateLimit(
                Request.Builder()
                    .url("$baseUrl/channels/$channelId/messages?$query&limit=$limit")
                    .header("Authorization", "Bot $token")
                    .header("User-Agent", USER_AGENT)
                    .get()
                    .build(),
            ),
        )

    /** Whether snowflake [id] is after [after]: more digits is newer, same length compares lexicographically. */
    private fun snowflakeAfter(id: String, after: String): Boolean =
        id.length > after.length || (id.length == after.length && id > after)

    suspend fun sendTyping(rawToken: String, channelId: String) = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val req = Request.Builder()
            .url("$baseUrl/channels/$channelId/typing")
            .header("Authorization", "Bot $token")
            .header("User-Agent", USER_AGENT)
            .post("".toRequestBody(null))
            .build()
        ChannelHttp.await(http, req) { /* best-effort typing indicator */ }
    }

    suspend fun sendMessage(
        rawToken: String,
        channelId: String,
        text: String,
        replyToMessageId: String? = null,
    ): String? = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val chunks = ChannelText.prepare(text, ChannelMarkup.Markdown, MAX_MESSAGE_CHARS).ifEmpty { listOf(" ") }
        var firstMessageId: String? = null
        chunks.forEachIndexed { idx, chunk ->
            val payload = buildJsonObject {
                put("content", chunk)
                // When split into several messages, each one references the same message, so the later ones don't become ordinary channel messages (same as Slack's message thread)
                if (!replyToMessageId.isNullOrBlank()) {
                    put("message_reference", buildJsonObject {
                        put("message_id", replyToMessageId)
                        put("fail_if_not_exists", false)
                    })
                }
            }.toString()
            val body = executeJsonWithRateLimit(
                Request.Builder()
                    .url("$baseUrl/channels/$channelId/messages")
                    .header("Authorization", "Bot $token")
                    .header("User-Agent", USER_AGENT)
                    .post(payload.toRequestBody(jsonMedia))
                    .build(),
            )
            if (idx == 0) {
                firstMessageId = runCatching {
                    json.decodeFromString(SentMessageId.serializer(), body).id?.takeIf { it.isNotBlank() }
                }.getOrNull()
            }
        }
        firstMessageId
    }

    suspend fun deleteMessage(rawToken: String, channelId: String, messageId: String): Unit = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        executeJsonWithRateLimit(
            Request.Builder()
                .url("$baseUrl/channels/$channelId/messages/$messageId")
                .header("Authorization", "Bot $token")
                .header("User-Agent", USER_AGENT)
                .delete()
                .build(),
        )
    }

    suspend fun sendPhoto(
        rawToken: String,
        channelId: String,
        bytes: ByteArray,
        fileName: String,
        caption: String = "",
        /** When set, references this message (same value as the text message_reference). */
        replyToMessageId: String? = null,
    ) = withContext(Dispatchers.IO) {
        val token = sanitizeToken(rawToken)
        val safeName = fileName.ifBlank { "image.jpg" }
        val mime = when {
            safeName.endsWith(".png", ignoreCase = true) -> "image/png"
            safeName.endsWith(".webp", ignoreCase = true) -> "image/webp"
            safeName.endsWith(".gif", ignoreCase = true) -> "image/gif"
            else -> "image/jpeg"
        }.toMediaType()
        val payloadJson = buildJsonObject {
            if (caption.isNotBlank()) put("content", caption.takeWhole(MAX_MESSAGE_CHARS))
            if (!replyToMessageId.isNullOrBlank()) {
                put("message_reference", buildJsonObject {
                    put("message_id", replyToMessageId)
                    put("fail_if_not_exists", false)
                })
            }
        }.toString()
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("payload_json", null, payloadJson.toRequestBody(jsonMedia))
            .addFormDataPart("files[0]", safeName, bytes.toRequestBody(mime))
            .build()
        executeJsonWithRateLimit(
            Request.Builder()
                .url("$baseUrl/channels/$channelId/messages")
                .header("Authorization", "Bot $token")
                .header("User-Agent", USER_AGENT)
                .post(body)
                .build(),
        )
    }

    suspend fun downloadAttachment(url: String, maxBytes: Long = MAX_DOWNLOAD_BYTES): ByteArray = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()
        ChannelHttp.await(http, req) { res ->
            if (!res.isSuccessful) throw DiscordApiException(res.code, message = "Discord attachment download failed (${res.code})")
            ChannelHttp.readAtMost(res.body ?: throw IOException("Empty attachment body"), maxBytes, "Attachment")
        }
    }

    /** On rate limit (429), wait once and resend, see [ChannelHttp.retryRateLimited]; how long to wait is given by [DiscordApiException.retryAfterMs]. */
    private suspend fun executeJsonWithRateLimit(req: Request): String = ChannelHttp.retryRateLimited { executeJson(req) }

    private suspend fun executeJson(req: Request): String = ChannelHttp.await(http, req) { res ->
        val raw = res.body?.string().orEmpty()
        if (res.code == 401) throw DiscordAuthException("Discord bot token rejected (401)")
        if (res.code == 429) {
            val retryAfter = runCatching { json.decodeFromString(RateLimitResponse.serializer(), raw).retryAfter }.getOrDefault(1.5)
            throw DiscordApiException(429, message = "Rate limited retry_after=$retryAfter",
                retryAfterMs = (retryAfter * 1000.0).toLong().coerceIn(250L, 15_000L))
        }
        if (!res.isSuccessful) {
            val code = runCatching {
                (json.parseToJsonElement(raw) as? JsonObject)?.get("code")?.toString()?.toIntOrNull()
            }.getOrNull()
            throw DiscordApiException(res.code, code, "Discord API ${res.code}: ${raw.takeWhole(200)}")
        }
        raw
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://discord.com/api/v10"
        const val DEVELOPER_PORTAL_URL = "https://discord.com/developers/applications"
        const val MAX_MESSAGE_CHARS = 2000
        /** Snowflake IDs are ordered numerically (more digits = newer, same digit count compared lexicographically). */
        val SNOWFLAKE_ORDER: Comparator<DiscordMessage> = compareBy({ it.id.length }, { it.id })
        const val MAX_DOWNLOAD_BYTES = 20L * 1024L * 1024L
        private const val USER_AGENT = "DiscordBot (https://github.com/kilvz/Claire, 1.0)"
        private val TOKEN_PATTERN = Regex("^[A-Za-z0-9_-]{20,}\\.[A-Za-z0-9_-]{4,}\\.[A-Za-z0-9_-]{20,}$")

        fun sanitizeToken(raw: String): String {
            val trimmed = raw.trim().trim('"', '\'')
            return if (trimmed.startsWith("Bot ", ignoreCase = true)) trimmed.substring(4).trim() else trimmed
        }

        fun isValidTokenFormat(raw: String): Boolean {
            val cleaned = sanitizeToken(raw)
            return TOKEN_PATTERN.matches(cleaned)
        }

        fun botInviteUrl(applicationId: String): String =
            "https://discord.com/oauth2/authorize?client_id=${applicationId.trim()}&scope=bot"

        fun dmProfileUrl(botUserId: String): String =
            "https://discord.com/users/${botUserId.trim()}"
    }
}
