package com.wangzan101.mika.backup

import android.content.Context
import com.wangzan101.mika.core.workspace.AtomicFiles
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.settings.KeystoreKeyCipher
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.AEADBadTagException

/**
 * Non-secret user data (workflows, lists, memory, personal profile, task summaries, topics, contacts, summaries, call history, plus personas, templates, rules) is stored on disk in plain text,
 * Carried over with Android backup and device migration when switching phones (see `res/xml/data_extraction_rules.xml`).
 *
 * They used to be encrypted with a keystore key too; the key never leaves the device, so after switching phones they can't be decrypted — a total loss. Now:
 * - Storage uses [codec] as its [KeyCipher]: writes plain text; on read it first tries decrypting with the old key (files not yet rewritten), and if that fails or there is no old key on this device, treats it as plain text.
 * - At startup [migrate] rewrites files and preference values that are still ciphertext to plain text in one pass, then deletes the old key; after that reads and writes never touch the keystore.
 * - In-app backup ([BackupEngine]) looks up [cipher] by alias: for these aliases it returns [codec], so export and import are both plain text.
 *
 * Real secrets like API keys, account tokens and proxy passwords are still encrypted with the keystore and are not here.
 */
object PlainData {
    /** File (relative to filesDir) -> the key alias that used to encrypt it. */
    val FILES: Map<String, String> = mapOf(
        "memory/memory.bin" to "mika-memory",
        "memory/profile.bin" to "mika-memory",
        "task_memory/task_memory.bin" to "mika-memory",
        "proactive/topics.bin" to "mika-proactive-topics",
        "proactive/contacts.bin" to "mika-proactive-contacts",
        "proactive/digest.bin" to "mika-proactive-digest",
        "call-history-v2.enc" to "mika-call-history",
    )

    /** Preference file name -> (key, old alias). The value is base64-encoded data (ciphertext before, plain text now). */
    val PREFS: Map<String, Pair<String, String>> = mapOf(
        "mika_call_persona" to ("encrypted_persona_v1" to "mika-call-persona"),
        "mika_call_templates" to ("encrypted_templates_v1" to "mika-call-templates"),
        "mika_call_instructions" to ("encrypted_rules_v1" to "mika-call-instructions"),
        "mika_call_history" to ("encrypted_calls_v1" to "mika-call-history"),
    )

    val ALIASES: Set<String> = FILES.values.toSet() + PREFS.values.map { it.second }

    private const val STATE = "plain_data"
    private const val MIGRATED = "migrated_v1"

    /** The "encryption" used by these stores: see the class doc. [alias] is the key that used to encrypt it, only for reading old files not yet rewritten. */
    fun codec(alias: String): KeyCipher = Codec { legacy(alias) }

    /** In-app backup looks up by alias: plain-text stores get [codec], others still get the keystore key. */
    fun cipher(alias: String): KeyCipher = if (alias in ALIASES) codec(alias) else KeystoreKeyCipher(alias)

    internal class Codec(private val legacy: () -> KeyCipher?) : KeyCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain.copyOf()
        override fun decrypt(data: ByteArray): ByteArray = legacy()?.let { plainOf(data, it) } ?: data.copyOf()
    }

    /** If [legacy] can decrypt it, it's old ciphertext and the decrypted bytes are returned; if not (auth fails, too short to be ciphertext) returns null: it was plain text all along. */
    internal fun plainOf(data: ByteArray, legacy: KeyCipher): ByteArray? {
        // The old format has at least a 12-byte IV and a 16-byte GCM tag. Don't use keystore exceptions to judge length,
        // otherwise files that temporarily can't be decrypted would count as migrated and the old key would be deleted.
        if (data.size < 12 + 16) return null
        return try {
            legacy.decrypt(data)
        } catch (e: AEADBadTagException) {
            null
        }
    }

    private fun legacy(alias: String): KeyCipher? =
        if (keyStore().containsAlias(alias)) KeystoreKeyCipher(alias) else null

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    /**
     * Runs once on the main thread at startup (before other stores read or write): ciphertext is rewritten to plain text, and once every alias is done the old keys are deleted.
     * If something can't be read right now (keystore busy), don't record "done" — try again next startup.
     */
    fun migrate(context: Context) {
        val state = context.getSharedPreferences(STATE, Context.MODE_PRIVATE)
        if (state.getBoolean(MIGRATED, false)) return
        val ks = keyStore()
        var done = true
        for (alias in ALIASES) {
            if (!ks.containsAlias(alias)) continue
            val ok = runCatching { migrateAlias(context, alias, KeystoreKeyCipher(alias)) }.getOrDefault(false)
            if (ok) runCatching { ks.deleteEntry(alias) } else done = false
        }
        if (done) state.edit().putBoolean(MIGRATED, true).apply()
    }

    /** Rewrites files and preference values encrypted with [legacy] to plain text; true if all succeeded. */
    internal fun migrateAlias(context: Context, alias: String, legacy: KeyCipher): Boolean {
        for ((path, a) in FILES) if (a == alias) {
            if (!migrateFile(File(context.filesDir, path), legacy)) return false
        }
        for ((name, entry) in PREFS) if (entry.second == alias) {
            val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val stored = prefs.getString(entry.first, null) ?: continue
            val plain = plainOf(Base64.getMimeDecoder().decode(stored), legacy) ?: continue
            if (!prefs.edit().putString(entry.first, Base64.getEncoder().encodeToString(plain)).commit()) return false
        }
        return true
    }

    /** One file: if it's old ciphertext, atomically rewrite it as plain text; if missing or already plain text, leave it. false if it can't be rewritten. */
    internal fun migrateFile(file: File, legacy: KeyCipher): Boolean {
        if (!file.isFile) return true
        val plain = plainOf(file.readBytes(), legacy) ?: return true
        return AtomicFiles.write(file, plain, durable = true, temp = File(file.parentFile, "${file.name}.plain-tmp"))
    }
}
