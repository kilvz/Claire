package com.wangzan101.mika.core.run

import java.security.SecureRandom
import kotlin.random.Random
import kotlin.random.asKotlinRandom

/**
 * Pairing code and pairing command used when a message channel binds the owner, shared by all channels:
 * - Code: [length] characters drawn uniformly from [ALPHABET] (with confusing I, O, 0, 1 removed); 6 chars for Discord and Slack, 9 for Telegram (goes into the /start deep link).
 * - Discord, Slack: the settings page tells the user to DM [command] (`!pair code`); on receipt, `!pair`, `/pair`, `pair` with a code or just the code alone are all accepted ([matches]).
 *   After pairing, receiving such a command again ([isPairingCommand]) is not treated as a task.
 * - Telegram: uses the `t.me/<bot>?start=code` deep link, the bot receives `/start code` ([startPayload]); after pairing, `/start` received again is also not treated as a task ([isStartCommand]).
 */
object ChannelPairing {
    const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    /** Command prefix the settings page tells the user to send. */
    const val COMMAND = "!pair"
    /** Pairing code length: 6 for Discord and Slack where the user types it by hand; 9 for Telegram where it goes in the deep link. */
    const val CODE_LENGTH = 6
    const val TELEGRAM_CODE_LENGTH = 9
    const val START = "/start"

    /** Prefixes still handled as pairing commands (not tasks) after pairing: the one the settings page teaches, and the slash form. */
    private val COMMAND_PREFIXES = listOf("$COMMAND ", "/pair ")
    /** The bare form without a symbol that is also accepted when receiving a pairing code. */
    private const val BARE_PREFIX = "pair "

    fun generate(length: Int = CODE_LENGTH, random: Random = SecureRandom().asKotlinRandom()): String =
        buildString(length) { repeat(length) { append(ALPHABET[random.nextInt(ALPHABET.length)]) } }

    /** The command shown on the settings page and copied for the user. */
    fun command(code: String): String = "$COMMAND $code"

    fun isPairingCommand(text: String): Boolean {
        val t = text.trim()
        return COMMAND_PREFIXES.any { t.startsWith(it, ignoreCase = true) }
    }

    /** The pairing code in a message: strips the command prefix (`!pair`, `/pair`, `pair`), no prefix means the whole message; null for an empty message. */
    fun parse(text: String): String? {
        val t = text.trim()
        if (t.isEmpty()) return null
        val prefix = (COMMAND_PREFIXES + BARE_PREFIX).firstOrNull { t.startsWith(it, ignoreCase = true) }
        return if (prefix == null) t else t.substring(prefix.length).trim()
    }

    /** Whether this message carries the code [expected] (case-insensitive). */
    fun matches(text: String, expected: String): Boolean {
        if (expected.isBlank()) return false
        return parse(text)?.equals(expected.trim(), ignoreCase = true) == true
    }

    /** The code in Telegram `/start code` (or `/start@bot code`); null if not /start or no code. */
    fun startPayload(text: String): String? {
        val trimmed = text.trim()
        if (!trimmed.startsWith(START)) return null
        val parts = trimmed.split(Regex("\\s+"), limit = 2)
        val cmd = parts[0]
        if (cmd != START && !cmd.startsWith("$START@")) return null
        return parts.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** A Telegram `/start` (with or without a code) received after pairing is the pairing echo, not a task. */
    fun isStartCommand(text: String): Boolean = startPayload(text) != null || text == START
}
