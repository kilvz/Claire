package com.wangzan101.mika.voice.model

import com.wangzan101.mika.settings.VoiceChoice
import com.wangzan101.mika.voice.BailianProtocol
import com.wangzan101.mika.voice.BailianRegion
import com.wangzan101.mika.voice.FunAsrProtocol
import com.wangzan101.mika.voice.SpeechChoice
import com.wangzan101.mika.voice.TranscribeMethod
import java.security.MessageDigest

/** Catalog entries projected from legacy voice settings, and the secrets of the accounts those entries carry (keyed by credential id). */
class LegacyVoiceProjection internal constructor(
    val snapshot: VoiceCatalogSnapshot,
    val credentials: Map<String, VoiceCredentials>,
) {
    companion object {
        /**
         * "Legacy profile → catalog entry" conversion: a pure function, reads and writes no storage; the same legacy data always yields the same entries and ids.
         * The one-time migration writes its result into the catalog ([LegacyVoiceMigration]); if the migration fails, or the persisted catalog cannot be read,
         * [VoiceModelEnvironment] puts its result into the in-memory catalog; the runtime path still only recognizes [VoiceModel] and binding.
         *
         * When [lenient] is false (used by migration), any non-compliant legacy data throws and the whole migration writes nothing; when true (used by runtime projection), the non-compliant entry is skipped,
         * selections pointing at it fall back to "off / system TTS / none", and the rest stay usable as usual.
         */
        fun of(legacy: LegacyVoiceSnapshot, lenient: Boolean = false): LegacyVoiceProjection {
            val credentials = LinkedHashMap<String, VoiceCredentials>()
            legacy.speech.doubaoCredentials?.let { credentials[migrationSecretId(DOUBAO_SERVICE)] = it }
            legacy.speech.bailianCredentials.forEach { (region, value) ->
                credentials[migrationSecretId(bailianServiceId(region))] = value
            }
            legacy.realtime.profiles.forEach { profile ->
                profile.credentials?.let { credentials[migrationSecretId(realtimeServiceId(profile.profile.id))] = it }
            }
            return LegacyVoiceProjection(CatalogBuilder(legacy, lenient).build(), credentials)
        }

        /** Credential ids the migration assigns to built-in accounts all carry this prefix. */
        const val SECRET_PREFIX = "legacy-migration:"
    }
}

sealed interface MigrationResult {
    data object AlreadyMigrated : MigrationResult
    data object Migrated : MigrationResult
    data class Failed(val error: VoiceModelError) : MigrationResult
}

/** Builds the complete new catalog first, writes owned secrets, then atomically activates it. */
class LegacyVoiceMigration(
    private val source: LegacyVoiceSnapshotSource,
    private val catalog: VoiceCatalogStore,
    private val credentials: VoiceCredentialStore,
) {
    @Synchronized
    fun migrateIfNeeded(): MigrationResult {
        if (catalog.state.value.legacyMigrationComplete) return MigrationResult.AlreadyMigrated
        return try {
            val projection = LegacyVoiceProjection.of(source.readSnapshot())
            projection.credentials.forEach { (secretId, value) -> credentials.save(secretId, value) }
            val written = catalog.replaceAfterMigration(projection.snapshot.copy(legacyMigrationComplete = true))
            check(written) { "Voice catalog write failed" }
            MigrationResult.Migrated
        } catch (error: Exception) {
            MigrationResult.Failed(VoiceModelError.from(error))
        }
    }
}

private class CatalogBuilder(legacy: LegacyVoiceSnapshot, private val lenient: Boolean) {
    private val legacySpeech = legacy.speech
    private val legacyTts = legacy.tts
    private val legacyRealtime = legacy.realtime
    private val services = LinkedHashMap<String, VoiceService>()
    private val models = LinkedHashMap<ModelKey, VoiceModel>()
    private val verifications = mutableListOf<VoiceVerificationRecord>()

    /** In lenient mode, a non-compliant legacy entry only drops that one entry. */
    private inline fun entry(add: () -> Unit) {
        try {
            add()
        } catch (error: VoiceModelError) {
            if (!lenient) throw error
        }
    }

    private fun has(ref: VoiceModelRef): Boolean = models[ModelKey(ref.serviceId, ref.modelId)]?.let {
        when (ref.capability) {
            VoiceCapability.STT -> it.stt != null
            VoiceCapability.TTS -> it.tts != null
            VoiceCapability.REALTIME -> it.realtime != null
        }
    } == true

    fun build(): VoiceCatalogSnapshot {
        addService(SttSelectionController.SYSTEM_STT_SERVICE)
        addModel(SttSelectionController.SYSTEM_STT_MODEL)
        addModel(TtsSelectionController.SYSTEM_TTS_MODEL)
        entry { addChoice(legacySpeech.selection) }
        legacySpeech.savedChoices.forEach { entry { addChoice(it) } }
        if (legacySpeech.doubaoCredentials != null) entry { addService(doubaoService()) }
        entry { addTts(legacyTts.choice) }
        legacyRealtime.profiles.forEach { entry { addRealtime(it) } }
        val stt = try {
            legacySpeech.selection.toSttSelection()
        } catch (error: VoiceModelError) {
            if (!lenient) throw error
            SttSelection.Off
        }
        return VoiceCatalogSnapshot(
            services = services.values.toList(),
            models = models.values.toList(),
            selections = VoiceSelections(
                stt = if (stt is SttSelection.Model && !has(stt.ref)) SttSelection.Off else stt,
                // A fresh install (no legacy TTS selection) defaults to the built-in system TTS; an existing cloud selection is kept as is.
                tts = legacyTts.choice?.ref()?.takeIf(::has) ?: TtsSelectionController.SYSTEM_TTS_REF,
                realtime = legacyRealtime.profiles.firstOrNull {
                    it.profile.id == legacyRealtime.activeProfileId
                }?.let { realtimeRef(it.profile) }?.takeIf(::has),
            ),
            verifications = verifications.filter { has(it.ref) },
        )
    }

    private fun addChoice(choice: SpeechChoice) {
        when (choice) {
            SpeechChoice.Auto, SpeechChoice.System, SpeechChoice.Off -> Unit
            is SpeechChoice.Provider -> {
                addService(providerService(choice.providerId))
                addModel(
                    VoiceModel(
                        serviceId = providerServiceId(choice.providerId),
                        id = choice.model,
                        displayName = choice.model,
                        stt = choice.method.binding(),
                    ),
                )
            }
            is SpeechChoice.Doubao -> {
                addService(doubaoService())
                addModel(
                    VoiceModel(
                        serviceId = DOUBAO_SERVICE,
                        id = DOUBAO_MODEL,
                        displayName = "Doubao Streaming",
                        stt = SttBinding(SttProtocol.DoubaoStreaming, resourceId = choice.resourceId),
                    ),
                )
            }
            is SpeechChoice.FunAsr -> {
                val endpoint = FunAsrProtocol.normalize(choice.url)
                    ?: throw VoiceModelError.IncompleteConfig("Legacy Fun-ASR endpoint is invalid")
                val serviceId = funAsrServiceId(endpoint)
                addService(VoiceService(serviceId, "Fun-ASR", VoiceAccount.None))
                addModel(
                    VoiceModel(
                        serviceId = serviceId,
                        id = FUNASR_MODEL,
                        displayName = "Fun-ASR Streaming",
                        stt = SttBinding(
                            SttProtocol.FunAsrStreaming,
                            endpoint = endpoint,
                            language = choice.language.code,
                        ),
                    ),
                )
            }
            is SpeechChoice.Bailian -> {
                val workspace = BailianProtocol.workspace(choice.workspace)
                    ?: throw VoiceModelError.IncompleteConfig("Legacy Bailian business space is invalid")
                val serviceId = bailianServiceId(choice.region)
                addService(
                    VoiceService(
                        id = serviceId,
                        name = "Bailian ${choice.region.name}",
                        account = VoiceAccount.VoiceOwned(migrationSecretId(serviceId)),
                    ),
                )
                addModel(
                    VoiceModel(
                        serviceId = serviceId,
                        id = choice.model,
                        displayName = choice.model,
                        stt = SttBinding(
                            SttProtocol.BailianStreaming,
                            endpoint = choice.region.endpoint(workspace),
                            region = choice.region.name,
                            businessSpace = workspace,
                            language = choice.language.code,
                        ),
                    ),
                )
            }
        }
    }

    private fun addTts(choice: VoiceChoice?) {
        if (choice == null) return
        addService(providerService(choice.providerId))
        addModel(
            VoiceModel(
                serviceId = providerServiceId(choice.providerId),
                id = choice.model,
                displayName = choice.model,
                tts = TtsBinding(
                    when (choice.protocol) {
                        TtsProtocol.OpenAiSpeech, TtsProtocol.GeminiTts -> choice.protocol
                        // Legacy TTS choices only have these two protocols
                        else -> throw VoiceModelError.IncompleteConfig("Legacy TTS choice has an unsupported protocol")
                    },
                ),
            ),
        )
    }

    private fun addRealtime(snapshot: LegacyRealtimeProfileSnapshot) {
        val profile = snapshot.profile
        val serviceId = realtimeServiceId(profile.id)
        addService(
            VoiceService(
                id = serviceId,
                name = profile.name,
                account = VoiceAccount.VoiceOwned(migrationSecretId(serviceId)),
            ),
        )
        addModel(
            VoiceModel(
                serviceId = serviceId,
                id = profile.model,
                displayName = profile.name,
                realtime = RealtimeBinding(
                    protocol = profile.protocol,
                    endpoint = profile.endpoint,
                    speaker = profile.speaker,
                ),
            ),
        )
        val ref = realtimeRef(profile)
        if (profile.connectionTested) {
            verifications += VoiceVerificationRecord(ref, VoiceVerification.Verified)
        }
        profile.audioVerifications.sorted().forEach { key ->
            verifications += VoiceVerificationRecord(ref, VoiceVerification.Verified, key)
        }
    }

    private fun addService(service: VoiceService) {
        val existing = services[service.id]
        if (existing == null) {
            services[service.id] = service
        } else if (existing.account != service.account && !lenient) {
            throw VoiceModelError.IncompleteConfig("Conflicting legacy voice accounts")
        }
    }

    private fun addModel(model: VoiceModel) {
        val key = ModelKey(model.serviceId, model.id)
        val existing = models[key]
        if (existing == null) {
            models[key] = model
            return
        }
        if (existing.stt != null && model.stt != null && existing.stt != model.stt ||
            existing.tts != null && model.tts != null && existing.tts != model.tts ||
            existing.realtime != null && model.realtime != null && existing.realtime != model.realtime
        ) {
            // In lenient mode, keep the one registered first (the currently selected one)
            if (lenient) return
            throw VoiceModelError.IncompleteConfig("Conflicting legacy voice model bindings")
        }
        models[key] = existing.copy(
            stt = existing.stt ?: model.stt,
            tts = existing.tts ?: model.tts,
            realtime = existing.realtime ?: model.realtime,
        )
    }
}


private data class ModelKey(val serviceId: String, val modelId: String)

private const val DOUBAO_SERVICE = "stt-doubao"
private const val DOUBAO_MODEL = "doubao"
private const val FUNASR_MODEL = "funasr"

private fun TranscribeMethod.binding(): SttBinding = when (this) {
    TranscribeMethod.AudioTranscriptions -> SttBinding(SttProtocol.AudioTranscriptions)
    TranscribeMethod.ChatInputAudio -> SttBinding(SttProtocol.ChatInputAudio)
    TranscribeMethod.GeminiInline -> SttBinding(SttProtocol.GeminiInline)
    TranscribeMethod.ChatInputAudioUri -> SttBinding(
        SttProtocol.ChatInputAudio,
        chatInputData = ChatInputAudioData.DataUri,
    )
    TranscribeMethod.ChatInputAudioOnly -> SttBinding(
        SttProtocol.ChatInputAudio,
        chatInputData = ChatInputAudioData.DataUri,
        includeTranscriptionInstruction = false,
    )
}

private fun SpeechChoice.toSttSelection(): SttSelection = when (this) {
    SpeechChoice.Auto -> SttSelection.Auto
    SpeechChoice.Off -> SttSelection.Off
    SpeechChoice.System -> SttSelection.Model(VoiceModelRef("android-system", "system-stt", VoiceCapability.STT))
    is SpeechChoice.Provider -> SttSelection.Model(
        VoiceModelRef(providerServiceId(providerId), model, VoiceCapability.STT),
    )
    is SpeechChoice.Doubao -> SttSelection.Model(
        VoiceModelRef("stt-doubao", "doubao", VoiceCapability.STT),
    )
    is SpeechChoice.FunAsr -> {
        val endpoint = FunAsrProtocol.normalize(url)
            ?: throw VoiceModelError.IncompleteConfig("Legacy Fun-ASR endpoint is invalid")
        SttSelection.Model(VoiceModelRef(funAsrServiceId(endpoint), "funasr", VoiceCapability.STT))
    }
    is SpeechChoice.Bailian -> SttSelection.Model(
        VoiceModelRef(bailianServiceId(region), model, VoiceCapability.STT),
    )
}

private fun VoiceChoice.ref() = VoiceModelRef(providerServiceId(providerId), model, VoiceCapability.TTS)

private fun realtimeRef(profile: com.wangzan101.mika.calls.CallVoiceProfile) =
    VoiceModelRef(realtimeServiceId(profile.id), profile.model, VoiceCapability.REALTIME)

private fun doubaoService() = VoiceService(
    id = "stt-doubao",
    name = "Doubao",
    account = VoiceAccount.VoiceOwned(migrationSecretId("stt-doubao")),
)

private fun providerService(providerId: String) = VoiceService(
    id = providerServiceId(providerId),
    name = providerId,
    account = VoiceAccount.ExistingProvider(providerId),
)

private fun providerServiceId(providerId: String) = "provider:$providerId"
private fun bailianServiceId(region: BailianRegion) = "stt-bailian:${region.name.lowercase()}"
private fun realtimeServiceId(profileId: String) = "realtime:$profileId"
private fun migrationSecretId(serviceId: String) = LegacyVoiceProjection.SECRET_PREFIX + serviceId

private fun funAsrServiceId(normalizedUrl: String): String {
    val hash = MessageDigest.getInstance("SHA-256").digest(normalizedUrl.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    return "stt-funasr:$hash"
}
