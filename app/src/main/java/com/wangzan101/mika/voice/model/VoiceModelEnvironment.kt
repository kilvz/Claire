package com.wangzan101.mika.voice.model

import android.content.Context
import com.wangzan101.mika.settings.ProviderStore
import com.wangzan101.mika.settings.configById
import com.wangzan101.mika.voice.model.adapters.OnDeviceSttAdapter
import com.wangzan101.mika.voice.ondevice.OnDeviceBackends
import com.wangzan101.mika.voice.ondevice.OnDeviceCatalog
import com.wangzan101.mika.voice.ondevice.OnDeviceEngines
import com.wangzan101.mika.voice.ondevice.VoicePackCatalog
import com.wangzan101.mika.voice.ondevice.VoicePackEntry
import com.wangzan101.mika.voice.ondevice.VoicePackStore
import java.io.File

/**
 * Durable marker that the one-time legacy migration has completed. It lives outside the catalog JSON so a
 * corrupt already-migrated snapshot is surfaced as [VoiceCatalogError.ReadFailed] and never silently reset.
 */
interface MigrationMarker {
    fun markComplete()

    /** Removes the durable migration marker; used only by the confirm-guarded catalog repair. */
    fun clear() {}

    object None : MigrationMarker {
        override fun markComplete() {}
    }
}

/** Process-owned catalog, account resolver and adapter registry shared by every voice capability and page. */
class VoiceModelEnvironment(
    val catalog: VoiceCatalogStore,
    val accountResolver: VoiceAccountResolver,
    val registry: VoiceAdapterRegistry,
    val credentials: VoiceOwnedAccountSource,
    /** Writable voice-owned credential store; null in tests that never persist owned accounts. */
    val credentialStore: VoiceCredentialStore? = null,
    private val migrationMarker: MigrationMarker = MigrationMarker.None,
    /** Store for on-device voice packs (`filesDir/voice-models`), shared across the app; null in tests that do not need it. */
    val voicePacks: VoicePackStore? = null,
    /** Voice-pack manifest bundled with the APK, read on first use; null in tests that do not need it. */
    val voicePackCatalog: (() -> VoicePackCatalog)? = null,
    /** On-device recognition engines (checks whether the device can run a pack); null in tests that do not need it. */
    val voicePackBackends: OnDeviceBackends? = null,
    /** The layer [accountResolver] gets credentials from; only with it can projected legacy accounts obtain credentials. Null when not needed in tests. */
    private val legacyCredentials: LegacyAwareCredentials? = null,
) {
    /** Set when the one-time legacy migration failed; the catalog page surfaces it while the legacy projection serves. */
    @Volatile
    var migrationError: VoiceModelError? = null
        private set

    /** Retained read-only legacy source: the projection is recomputed from it, and a corrupt catalog repaired from it. */
    @Volatile
    private var legacySource: LegacyVoiceSnapshotSource? = null

    init {
        val initial = catalog.state.value
        if (initial.error == null) {
            if (initial.services.none { it.id == SttSelectionController.SYSTEM_STT_SERVICE.id }) {
                catalog.upsertService(SttSelectionController.SYSTEM_STT_SERVICE)
            }
            val current = catalog.state.value
            val existing = current.models.firstOrNull {
                it.serviceId == SttSelectionController.SYSTEM_STT_MODEL.serviceId && it.id == SttSelectionController.SYSTEM_STT_MODEL.id
            }
            if (existing == null) {
                catalog.upsertModel(SttSelectionController.SYSTEM_STT_MODEL)
            } else if (existing.stt != SttSelectionController.SYSTEM_STT_MODEL.stt) {
                catalog.upsertModel(existing.copy(stt = SttSelectionController.SYSTEM_STT_MODEL.stt))
            }
            val existingTts = catalog.state.value.models.firstOrNull {
                it.serviceId == TtsSelectionController.SYSTEM_TTS_MODEL.serviceId && it.id == TtsSelectionController.SYSTEM_TTS_MODEL.id
            }
            if (existingTts == null) {
                catalog.upsertModel(TtsSelectionController.SYSTEM_TTS_MODEL)
            } else {
                // Built-in bindings are rewritten per current version, keeping only the user-selected engine
                val repaired = TtsSelectionController.SYSTEM_TTS_MODEL.tts!!.copy(engine = existingTts.tts?.engine.orEmpty())
                if (existingTts.tts != repaired) catalog.upsertModel(existingTts.copy(tts = repaired))
            }
            TtsSelectionController(this).ensureDefault()
            retireModels()
        }
    }

    /**Models in the catalog that have been offline by the service provider are replaced with replacement ids, see [VoiceCatalogStore.retireModels].*/
    private fun retireModels() = catalog.retireModels(accountResolver::providerBaseUrl)

    /**
     * Runs the one-time legacy migration. When migration fails (the failure is recorded and retried on next launch), or when it succeeded but the persisted catalog cannot be read,
     * the legacy settings are projected into the in-memory catalog ([projectLegacy]): the run path only knows the catalog, so in both cases it gets the same models and bindings as after a successful migration.
     */
    fun migrateLegacy(source: LegacyVoiceSnapshotSource) {
        legacySource = source
        val store = credentialStore ?: return
        val result = LegacyVoiceMigration(source, catalog, store).migrateIfNeeded()
        when (result) {
            is MigrationResult.Migrated -> {
                migrationMarker.markComplete()
                retireModels()
            }
            is MigrationResult.Failed -> migrationError = result.error
            else -> Unit
        }
        projectLegacy()
    }

    /**
     * Recomputes the projection from the current legacy settings and puts it into the in-memory catalog; writes no storage, so it can be redone on every launch and every legacy settings change.
     * Does nothing when the catalog is already migrated and readable (see [VoiceCatalogStore.overlayLegacy]). Parts of the legacy settings that cannot be read are treated as absent.
     */
    fun projectLegacy() {
        val source = legacySource ?: return
        val state = catalog.state.value
        if (state.error == null && state.legacyMigrationComplete || state.error == VoiceCatalogError.UnsupportedSchema) {
            legacyCredentials?.legacy = null
            return
        }
        val projection = runCatching { LegacyVoiceProjection.of(source.readForProjection(), lenient = true) }.getOrNull() ?: return
        legacyCredentials?.let {
            it.legacyIds = projection.credentials.keys
            it.legacyOnly = !state.legacyMigrationComplete
            it.legacy = { LegacyVoiceProjection.of(source.readForProjection(), lenient = true).credentials }
        }
        catalog.overlayLegacy(projection.snapshot, accountResolver::providerBaseUrl)
    }

    /**
     * Repairs a corrupt, already-migrated catalog: clears the corrupt snapshot and the durable
     * migration marker, resets the catalog to a clean pre-migration state, then re-runs the
     * legacy migration from the retained rollback data. Refuses to touch a readable catalog.
     */
    fun repairCorruptCatalog(): MigrationResult {
        val source = legacySource
            ?: return MigrationResult.Failed(VoiceModelError.IncompleteConfig("Legacy voice data is not available for repair"))
        val store = credentialStore
            ?: return MigrationResult.Failed(VoiceModelError.IncompleteConfig("Voice credential store is unavailable"))
        return try {
            catalog.resetForRepair()
            migrationMarker.clear()
            val result = LegacyVoiceMigration(source, catalog, store).migrateIfNeeded()
            when (result) {
                is MigrationResult.Migrated -> {
                    migrationError = null
                    migrationMarker.markComplete()
                    retireModels()
                }
                is MigrationResult.Failed -> migrationError = result.error
                else -> Unit
            }
            projectLegacy()
            result
        } catch (error: Exception) {
            MigrationResult.Failed(VoiceModelError.from(error))
        }
    }

    /**
     * Re-registers voice packs whose files are installed but whose model is missing from the catalog (the process was
     * killed between the download commit and the catalog write, or the catalog was restored from a backup). Files are
     * only checked for presence; nothing is downloaded. Call off the main thread when possible: the pack manifest may be
     * read on first use.
     */
    fun restoreInstalledVoicePacks(): Boolean {
        val packs = voicePacks ?: return false
        val manifest = runCatching { voicePackCatalog?.invoke() }.getOrNull() ?: return false
        val runnable = { entry: VoicePackEntry ->
            voicePackBackends?.find(entry.backend)?.let { it.supports(entry.family) && it.abiSupported() } == true
        }
        return catalog.restoreVoicePacks(
            manifest.packs.filter { entry -> (!entry.bundled || runnable(entry)) && packs.installedAny(entry) != null },
        )
    }

    val stt: SttSelectionController by lazy { SttSelectionController(this) }

    val tts: TtsSelectionController by lazy { TtsSelectionController(this) }

    val realtime: RealtimeSelectionController by lazy { RealtimeSelectionController(this) }

    companion object {
        /** Voice-pack directory under `filesDir`; backups exclude it. */
        const val VOICE_PACK_DIR = "voice-models"

        @Volatile
        private var shared: VoiceModelEnvironment? = null

        fun get(context: Context): VoiceModelEnvironment = shared ?: synchronized(this) {
            shared ?: create(context.applicationContext).also { shared = it }
        }

        /**
         * Reads Think's referenced ProviderStore config IDs without initializing [VoiceModelEnvironment]
         * (which itself depends on [ProviderStore.get], avoiding a circular `by lazy` deadlock at startup).
         */
        fun referencedThinkConfigIds(context: Context): Set<String> {
            shared?.let { return it.catalog.state.value.selections.referencedProviderConfigIds() }
            val prefs = context.applicationContext.getSharedPreferences("mika_voice_model_catalog", Context.MODE_PRIVATE)
            val raw = prefs.getString("snapshot", null) ?: return emptySet()
            return runCatching {
                kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                    .decodeFromString<VoiceCatalogSnapshot>(raw)
                    .selections
                    .referencedProviderConfigIds()
            }.getOrDefault(emptySet())
        }

        private fun create(context: Context): VoiceModelEnvironment {
            val prefs = context.getSharedPreferences("mika_voice_model_catalog", Context.MODE_PRIVATE)
            val backend = object : VoiceCatalogBackend {
                override fun read(): String? = prefs.getString("snapshot", null)
                override fun write(value: String): Boolean = prefs.edit().putString("snapshot", value).commit()
                override fun clear() {
                    prefs.edit().remove("snapshot").apply()
                }
            }
            val credentials = VoiceCredentialStore.create(context)
            val marker = object : MigrationMarker {
                override fun markComplete() {
                    prefs.edit().putBoolean("migration_complete", true).commit()
                }

                override fun clear() {
                    prefs.edit().remove("migration_complete").apply()
                }
            }
            val backends = OnDeviceBackends()
            val packCatalog by lazy { VoicePackCatalog.load(context, backends::supports) }
            val packCatalogSource = { packCatalog }
            OnDeviceCatalog.familyOf = { id -> packCatalog.entry(id)?.family }
            val packs = VoicePackStore(File(context.filesDir, VOICE_PACK_DIR), assets = context.assets)
            val providers = ProviderStore.get(context)
            val catalog = VoiceCatalogStore(backend, migrated = prefs.getBoolean("migration_complete", false))
            if (catalog.state.value.error == null) {
                catalog.reconcileProviderModels { providers.configById(it) != null }
            }
            val owned = LegacyAwareCredentials(credentials)
            return VoiceModelEnvironment(
                catalog = catalog,
                accountResolver = VoiceAccountResolver(providers, owned),
                registry = VoiceAdapterRegistry(
                    sttAdapters = VoiceAdapterRegistry.defaultSttAdapters() +
                        OnDeviceSttAdapter(packCatalogSource, packs, OnDeviceEngines.shared, backends),
                ),
                credentials = credentials,
                credentialStore = credentials,
                migrationMarker = marker,
                voicePacks = packs,
                voicePackCatalog = packCatalogSource,
                voicePackBackends = backends,
                legacyCredentials = owned,
            )
        }
    }
}
