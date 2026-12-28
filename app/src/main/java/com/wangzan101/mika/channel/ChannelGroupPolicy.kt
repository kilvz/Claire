package com.wangzan101.mika.channel

import com.wangzan101.mika.core.run.ChannelPeer
import com.wangzan101.mika.core.workspace.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Three switches for @Claire in group chats and server channels, all off by default (only owner DMs).
 * - [allowGroupMentions]: reply when @Claire in a group (owner only);
 * - [allowAnyone]: others in the group can also @Claire and get a reply;
 * - [allowNonOwnerPhoneTasks]: others can also have Claire use the phone to do things. When off, others can only chat and cannot touch the owner's phone or data.
 */
@Serializable
data class ChannelGroupPolicy(
    val allowGroupMentions: Boolean = false,
    val allowAnyone: Boolean = false,
    val allowNonOwnerPhoneTasks: Boolean = false,
) {
    /** Whether to accept this @Claire message in a group. */
    fun allowsGroupMessage(isOwner: Boolean): Boolean =
        allowGroupMentions && (isOwner || allowAnyone)

    /** Whether this person in a group can have Claire use the phone and the owner's data to do things; if not, they can only chat. */
    fun allowsPhoneTasks(isOwner: Boolean): Boolean =
        isOwner || (allowGroupMentions && allowAnyone && allowNonOwnerPhoneTasks)

    /** If an upper switch is off, lower switches follow. */
    fun normalized(): ChannelGroupPolicy = when {
        !allowGroupMentions -> ChannelGroupPolicy()
        !allowAnyone -> copy(allowNonOwnerPhoneTasks = false)
        else -> this
    }
}

/**
 * Group chat switches and in-group identity checks for a channel, shared by Telegram, Discord, Slack. Switches are stored in [file] under the channel directory,
 * if unreadable, treated as all off. [ownerId] is the bound owner's user id on this platform.
 */
class ChannelGroups(private val file: File, private val ownerId: () -> String?) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val _policy = MutableStateFlow(read())
    val policy: StateFlow<ChannelGroupPolicy> = _policy.asStateFlow()

    @Synchronized fun set(next: ChannelGroupPolicy) {
        val value = next.normalized()
        file.parentFile?.mkdirs()
        AtomicFiles.write(file, json.encodeToString(ChannelGroupPolicy.serializer(), value), durable = true)
        _policy.value = value
    }

    @Synchronized fun clear() {
        file.delete()
        _policy.value = ChannelGroupPolicy()
    }

    /** Whether this peer is the owner: DMs always count (each channel verifies the DM owner itself), in groups check whether the sender is the bound person. */
    fun isOwner(peer: ChannelPeer): Boolean = peer.group == null || peer.peerId == ownerId()

    /** Whether this peer in a group is still accepted (switches can be turned off at any time). DMs are not handled here, returns false. */
    fun accepts(peer: ChannelPeer): Boolean = peer.group != null && _policy.value.allowsGroupMessage(isOwner(peer))

    /** Whether they can use the phone and the owner's data to do things; DMs (owner) always can. */
    fun allowsPhoneTasks(peer: ChannelPeer): Boolean = peer.group == null || _policy.value.allowsPhoneTasks(isOwner(peer))

    /** The peer for [senderId] @Claire in [groupId]; null when the switches disallow accepting. */
    fun peer(channelId: String, senderId: String, groupId: String): ChannelPeer? =
        groupPeer(channelId, senderId, groupId).takeIf(::accepts)

    private fun read(): ChannelGroupPolicy = runCatching {
        if (!file.isFile) ChannelGroupPolicy()
        else json.decodeFromString(ChannelGroupPolicy.serializer(), file.readText()).normalized()
    }.getOrDefault(ChannelGroupPolicy())
}

/** The peer for a person @Claire in a group: replies go to the group, conversations are separated by "group + sender" (see [ChannelPeer]). */
fun groupPeer(channelId: String, senderId: String, groupId: String): ChannelPeer =
    ChannelPeer(channelId, senderId, "$channelId-group_${groupId}_$senderId", group = groupId)

/** Recognises messages in a group that call Claire, the remaining text after removing the @ marker is the task to do. */
object ChannelGroupMentions {
    /**
     * Only @'d in a group with nothing else: after removing the marker there is no text, no image or file, and no quoted message.
     * This is not a task to do; all channels ignore it directly: no persistence, no reply, and no "not supported yet" reply.
     */
    fun isBareMention(body: String, hasAttachments: Boolean, quotesMessage: Boolean): Boolean =
        body.isBlank() && !hasAttachments && !quotesMessage

    /**
     * Discord, Slack's `<@bot id>` (Discord also has `<@!id>`): null when not @'d;
     * when @'d, remove the marker and return the rest of the text; empty string if only @'d or only an image was attached.
     */
    fun extractUserIdMention(text: String, botUserId: String?): String? {
        val id = botUserId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val plainTag = "<@$id>"
        val nickTag = "<@!$id>"
        if (!text.contains(plainTag) && !text.contains(nickTag)) return null
        return collapseWhitespace(text.replace(plainTag, " ").replace(nickTag, " "))
    }

    /**
     * Telegram group's `@bot username`, or a reply to the bot's message: null when neither;
     * if so, return the text after removing @ (may be an empty string).
     */
    fun extractTelegramGroupText(text: String, botUsername: String?, isReplyToBot: Boolean): String? {
        val username = botUsername?.trim()?.removePrefix("@")?.takeIf { it.isNotEmpty() }
        if (username != null) {
            val target = "@$username"
            var pos = 0
            var matched = false
            val out = StringBuilder(text.length)
            while (pos < text.length) {
                val idx = text.indexOf(target, startIndex = pos, ignoreCase = true)
                if (idx < 0) {
                    out.append(text, pos, text.length)
                    break
                }
                val end = idx + target.length
                val beforeOk = idx == 0 || !isIdentChar(text[idx - 1])
                val afterOk = end == text.length || !isIdentChar(text[end])
                if (beforeOk && afterOk) {
                    matched = true
                    out.append(text, pos, idx)
                    out.append(' ')
                    pos = end
                } else {
                    out.append(text, pos, idx + 1)
                    pos = idx + 1
                }
            }
            if (matched) return collapseWhitespace(out.toString())
        }
        return if (isReplyToBot) text.trim() else null
    }

    private fun isIdentChar(c: Char): Boolean =
        c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c == '_'

    /** Consecutive spaces/tabs within a line (preceded by non-whitespace); leading indentation is not included here. */
    private val innerSpaces = Regex("(?<=\\S)[ \\t]{2,}")

    /**
     * Tidy up spaces after removing markers: trim leading/trailing whitespace, collapse consecutive spaces/tabs within a line into one; keep newlines, so requirements written on separate lines aren't squashed into one line.
     * Indentation inside code blocks (between triple-backtick fences) and at the start of each line is left untouched: code and stack traces pasted in the group rely on it for meaning.
     */
    private fun collapseWhitespace(raw: String): String {
        val out = StringBuilder(raw.length)
        var inCode = false
        for (line in raw.split('\n')) {
            if (out.isNotEmpty()) out.append('\n')
            val fence = line.trimStart().startsWith("```")
            when {
                inCode -> {
                    out.append(line)
                    if (fence) inCode = false
                }
                fence -> {
                    inCode = true
                    out.append(line)
                }
                else -> out.append(innerSpaces.replace(line, " "))
            }
        }
        return out.toString().trim()
    }
}
