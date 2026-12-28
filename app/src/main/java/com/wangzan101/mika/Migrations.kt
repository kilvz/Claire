package com.wangzan101.mika

import com.wangzan101.mika.backup.PlainData
import com.wangzan101.mika.chat.PersonalHistoryImport

/**
 * Registry of one-time migrations: settings and data left by old versions are reshaped into what they are now; code that is no longer needed once done is recorded here.
 *
 * Cutoff rule: migrations introduced before [Migrations.CUTOFF](v0.1.40) have been deleted; installs below that version are no longer guaranteed to upgrade directly to the new version;
 * Any new one-time migration added later must be registered here (name, version introduced, file and symbol, how to tell it is done, when it can be deleted).
 * When raising the cutoff, delete entries below the line along with their code and tests, according to [since].
 *
 * Not registered: deserialization for reading old records (old formats of `LegacyNames`, `LegacyEvents`, `TraceFiles`, and the old evidence format of `ChatEvidence`).
 * Those are old formats that must be read long-term, not one-off migrations, so they are not deleted by version.
 *
 * `MigrationRegistryTest` checks that each entry's [file] really contains [symbol], so the table and the code never drift apart.
 */
internal class Migration(
    /** Human-readable name; for [Migrations.Stage.Startup] it is also the step name in startup timing. */
    val name: String,
    /** Release version that introduced it. */
    val since: String,
    /** File holding the implementation (relative to the repo root). */
    val file: String,
    /** Symbol or key name that can be found in [file]. */
    val symbol: String,
    /** Completion marker, or how to decide whether to run it when there is no marker. */
    val doneWhen: String,
    /** When it can be deleted. */
    val removeWhen: String,
    val stage: Migrations.Stage = Migrations.Stage.InPlace,
    /** How a migration invoked through this table runs; [Migrations.Stage.InPlace] ones run on their own read/write paths and are only registered here. */
    val run: (MikaApp.() -> Unit)? = null,
)

internal object Migrations {
    /** Migrations introduced before this version have been deleted. */
    const val CUTOFF = "v0.1.40"

    enum class Stage {
        /** Runs at startup on the main thread, before any storage reads/writes, in table order (`MikaApp.onCreate`). */
        Startup,
        /** Runs after startup in background chores (see `startupChores`). */
        Chore,
        /** Done in place on each read/write path, not invoked through this table. */
        InPlace,
    }

    private const val APP = "app/src/main/java/com/wangzan101/mika"
    private const val CORE = "core/src/main/kotlin/com/wangzan101/mika/core"
    private const val BELOW_SINCE = "when installs below its introduction version no longer upgrade directly (cutoff raised above this version)"

    val all: List<Migration> = listOf(
        // ── Invoked through this table at startup; the order here is the order they run ──
        Migration(
            name = "legacy voice migration", since = "v0.1.51",
            file = "$APP/voice/model/LegacyVoiceMigration.kt", symbol = "fun migrateIfNeeded(",
            doneWhen = "preference `migration_complete` (VoiceModelEnvironment); failures are not recorded and retry on next startup; meanwhile the directory holds a projection of the old settings (`projectLegacy`) and the run path does not distinguish",
            removeWhen = "$BELOW_SINCE; also delete the projection (`LegacyVoiceProjection`, `overlayLegacy`), the old settings page and the branch on the settings page where `migrated` is false",
            stage = Stage.Startup, run = { migrateLegacyVoice() },
        ),
        Migration(
            name = "plain data migration", since = "v0.1.59",
            file = "$APP/backup/PlainData.kt", symbol = "fun migrate(context: Context)",
            doneWhen = "`migrated_v1` in preference `plain_data`; if ciphertext cannot be read right now it is not recorded and retries on next startup",
            removeWhen = "$BELOW_SINCE; also delete the half of `PlainData.codec` that reads old ciphertext",
            stage = Stage.Startup, run = { PlainData.migrate(this) },
        ),
        // ── Invoked through this table in background chores after startup ──
        Migration(
            name = "personal assistant history import", since = "v0.1.59",
            file = "$APP/chat/PersonalHistoryImport.kt", symbol = "object PersonalHistoryImport",
            doneWhen = "no marker: if `files/personal/main-v1.json` (or .bak) exists, move it and delete it afterwards",
            removeWhen = "$BELOW_SINCE, and old backups containing this file are no longer accepted",
            stage = Stage.Chore,
            run = { PersonalHistoryImport.run(filesDir, conversations, getString(R.string.personal_history_title)) },
        ),
        // ── Done in place: registered only ──
        Migration(
            name = "remote task owner: token digest to token slot", since = "v0.1.57",
            file = "$APP/task/RemoteTaskReceipts.kt", symbol = "fun migrateOwner(",
            doneWhen = "no marker: McpSettings and McpUsbSettings each rewrite once when reading the token; repeating has no side effects",
            removeWhen = BELOW_SINCE,
        ),
        Migration(
            name = "device access: virtual display while locked defaults on", since = "v0.1.67",
            file = "$APP/settings/DeviceAccessSettings.kt", symbol = "\"vdl_migrated\"",
            doneWhen = "`vdl_migrated` in the settings file, written on the next save",
            removeWhen = BELOW_SINCE,
        ),
        Migration(
            name = "TTS choice: trim the model typed on the voice page", since = "v0.1.51",
            file = "$APP/settings/VoiceSettings.kt", symbol = "KEY_TTS_ROLE_MIGRATED",
            doneWhen = "preference `voice_tts_role_migrated`",
            removeWhen = BELOW_SINCE,
        ),
        Migration(
            name = "call realtime voice: single credentials to the default profile", since = "v0.1.41",
            file = "$APP/calls/CallVoiceProfiles.kt", symbol = "fun migrateLegacy(",
            doneWhen = "no marker: if the profile store already has a configured default profile, leave it alone; legacy credentials are read by `CallSettings.readLegacyCredentials`",
            removeWhen = "$BELOW_SINCE; delete together with `CallSettings.readLegacyCredentials`",
        ),
        Migration(
            name = "call greeting: old default wording", since = "v0.1.40",
            file = "$APP/calls/CallPolicy.kt", symbol = "fun migrateDefaultGreeting(",
            doneWhen = "no marker: whenever the value read is exactly the old default greeting, replace it with the current default",
            removeWhen = BELOW_SINCE,
        ),
        Migration(
            name = "wechat: image replies queued under the old inbox path", since = "v0.1.40",
            file = "$APP/wechat/WechatChannel.kt", symbol = "LEGACY_IMAGE_PATH",
            doneWhen = "no marker: old entries in the pending ledger without `requireMatchingAsk` are judged by path pattern; no longer needed once old entries are cleared",
            removeWhen = BELOW_SINCE,
        ),
        Migration(
            name = "quote note: old note prefix", since = "v0.1.72",
            file = "$CORE/agent/QuoteMessage.kt", symbol = "LEGACY_NOTE",
            doneWhen = "no marker: the old prefix is recognized when parsing and kept as-is when writing back",
            removeWhen = "when there is no longer any need to edit or resend old messages with quoted notes from before v0.1.72",
        ),
        Migration(
            name = "system animations left off by an earlier run", since = "v0.1.52",
            file = "$APP/task/TaskRecovery.kt", symbol = "suspend fun releaseAnimations(",
            doneWhen = "animation marker in preferences (`AnimationHold`): restored when a task finishes and on recovery",
            removeWhen = "not deleted by version: restoring system animations when a task finishes is still on the product path",
        ),
        // ── Two entries below the cutoff not deleted this time: more than a migration, decided separately ──
        Migration(
            name = "providers: configs without a provider", since = "v0.1.0",
            file = "$APP/settings/ProviderPersistence.kt", symbol = "fun ProviderStore.migrate()",
            doneWhen = "no marker: on load, configs pointing at a nonexistent provider are grouped; also clears Keys belonging to no provider each time",
            removeWhen = "TBD: below the cutoff, but it also cleans up leftover Keys and catches configs pointing at providers that no longer exist",
        ),
        Migration(
            name = "remote task receipts: schema v1 to v2", since = "v0.1.38",
            file = "$APP/task/RemoteTaskReceipts.kt", symbol = "override fun onUpgrade(",
            doneWhen = "SQLite database version number (2)",
            removeWhen = "TBD: below the cutoff, but it is the database version upgrade entry point; tidy it up next time the table schema changes",
        ),
    )

    fun at(stage: Stage): List<Migration> = all.filter { it.stage == stage }
}
