package com.wangzan101.mika.voice.model

import com.wangzan101.mika.calls.CallVoiceProfile
import com.wangzan101.mika.calls.OpenAiCallProtocol
import com.wangzan101.mika.settings.KeyCipher
import com.wangzan101.mika.settings.VoiceChoice
import com.wangzan101.mika.settings.VoiceSettingsState
import com.wangzan101.mika.voice.DoubaoProtocol
import com.wangzan101.mika.voice.SpeechChoice
import com.wangzan101.mika.voice.TranscribeMethod
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Runtime paths only trust the directory. The rule pinned here: for the same legacy settings, whether migration succeeds, fails, or has run but the persisted directory cannot be read,
 * every entry point resolves the same voice identity (selected model, binding, account and key, call profile); the latter two cases rely on an in-memory projection and do not write to disk.
 */
class LegacyVoiceProjectionTest {
    private class MemoryCredentials : VoiceCredentialBackend {
        val values = mutableMapOf<String, String>()
        var failWrites = false
        override fun read(secretId: String): String? = values[secretId]
        override fun write(secretId: String, value: String): Boolean {
            if (failWrites) return false
            values[secretId] = value
            return true
        }
        override fun delete(secretId: String) { values.remove(secretId) }
    }

    private object ReverseCipher : KeyCipher {
        override fun encrypt(plain: ByteArray): ByteArray = plain.reversedArray()
        override fun decrypt(data: ByteArray): ByteArray = data.reversedArray()
    }

    private class Setup(
        val backend: MemoryVoiceCatalogBackend,
        migrated: Boolean,
        val secrets: MemoryCredentials = MemoryCredentials(),
    ) {
        val catalog = VoiceCatalogStore(backend, migrated = migrated)
        private val store = VoiceCredentialStore(secrets, ReverseCipher)
        private val owned = LegacyAwareCredentials(store)
        val environment = VoiceModelEnvironment(
            catalog = catalog,
            accountResolver = VoiceAccountResolver(FakeVoiceProviderAccountSource(voiceTestProvider("p1")), owned),
            registry = VoiceAdapterRegistry(),
            credentials = owned,
            credentialStore = store,
            legacyCredentials = owned,
        )
    }

    private val legacy = LegacyVoiceSnapshot(
        speech = LegacySpeechSnapshot(
            selection = SpeechChoice.Doubao(DoubaoProtocol.CONCURRENT),
            savedChoices = listOf(SpeechChoice.Provider("p1", "whisper-1", TranscribeMethod.AudioTranscriptions)),
            doubaoCredentials = VoiceCredentials(appId = "doubao-app", accessKey = "doubao-access"),
        ),
        tts = VoiceSettingsState(choice = VoiceChoice("p1", "tts-1", TtsProtocol.OpenAiSpeech, "alloy", 1.25f)),
        realtime = LegacyRealtimeSnapshot(
            profiles = listOf(
                LegacyRealtimeProfileSnapshot(
                    CallVoiceProfile(id = "default", name = "默认实时语音", credentialsConfigured = true, connectionTested = true),
                    VoiceCredentials(appId = "volc-app", accessKey = "volc-access"),
                ),
                LegacyRealtimeProfileSnapshot(
                    CallVoiceProfile(
                        id = "openai", name = "OpenAI", protocol = RealtimeProtocol.OpenAiRealtime,
                        endpoint = OpenAiCallProtocol.ENDPOINT, model = "gpt-realtime", speaker = "marin",
                        credentialsConfigured = true,
                    ),
                    VoiceCredentials(apiKey = "sk-openai"),
                ),
            ),
            activeProfileId = "default",
        ),
    )

    /** Identity seen by each entry point of the run path; keys flattened into strings for comparison (VoiceCredentials is not a data class). */
    private fun identity(environment: VoiceModelEnvironment): List<Any?> {
        fun ResolvedVoiceModel.flat() = listOf(
            service, model, account.credentials.apiKey, account.credentials.appId, account.credentials.accessKey,
            account.credentialsConfigured,
        )
        val selections = environment.catalog.state.value.selections
        val stt = (environment.stt.current() as SttSelection.Model).ref
        val tts = environment.tts.current()!!
        val realtime = environment.realtime.current()!!
        // The unselected legacy profile; its model name may have been swapped for the provider's replacement model, and all three states must match whether or not it was swapped
        val other = environment.catalog.state.value.models.single { it.serviceId == "realtime:openai" }
            .let { VoiceModelRef(it.serviceId, it.id, VoiceCapability.REALTIME) }
        return listOf(
            other,
            selections.stt, selections.tts, selections.realtime, selections.resolvedEngine, selections.resolvedCallEngine,
            environment.stt.requireModel(stt).flat(),
            environment.stt.spec(stt),
            environment.stt.batchModel(),
            environment.tts.requireModel(tts).flat(),
            environment.realtime.requireModel(realtime).flat(),
            environment.realtime.callProfile(),
            environment.realtime.profile(other),
            environment.realtime.requireModel(other).flat(),
            environment.realtime.credentialsConfigured(other),
            environment.realtime.callCredentials().valid,
        )
    }

    private fun migratedOk(): VoiceModelEnvironment {
        val setup = Setup(MemoryVoiceCatalogBackend(), migrated = false)
        setup.environment.migrateLegacy { legacy }
        assertTrue(setup.catalog.state.value.legacyMigrationComplete)
        assertFalse(setup.catalog.state.value.projected)
        return setup.environment
    }

    @Test fun `migration success, migration failure and a corrupt catalog resolve the same voice identity`() {
        val expected = identity(migratedOk())

        // Migration fails: the directory cannot be written
        val writeFails = Setup(MemoryVoiceCatalogBackend(), migrated = false)
        val onDisk = writeFails.backend.value
        writeFails.backend.failWrites = true
        writeFails.environment.migrateLegacy { legacy }
        assertNotNull(writeFails.environment.migrationError)
        assertFalse(writeFails.catalog.state.value.legacyMigrationComplete)
        assertEquals(expected, identity(writeFails.environment))
        assertEquals("the projection never reaches disk", onDisk, writeFails.backend.value)

        // Migration fails: the secret cannot be stored (the directory was not swapped this time)
        val secretFails = Setup(MemoryVoiceCatalogBackend(), migrated = false, secrets = MemoryCredentials().apply { failWrites = true })
        secretFails.environment.migrateLegacy { legacy }
        assertNotNull(secretFails.environment.migrationError)
        assertEquals(expected, identity(secretFails.environment))
        assertTrue(secretFails.secrets.values.isEmpty())

        // Migration fails: strict reading of legacy settings throws, while lenient reading still succeeds
        val strictReadFails = Setup(MemoryVoiceCatalogBackend(), migrated = false)
        strictReadFails.environment.migrateLegacy(object : LegacyVoiceSnapshotSource {
            override fun readSnapshot(): LegacyVoiceSnapshot = throw IOException("unreadable")
            override fun readForProjection(): LegacyVoiceSnapshot = legacy
        })
        assertNotNull(strictReadFails.environment.migrationError)
        assertEquals(expected, identity(strictReadFails.environment))

        // Migrated, but the persisted catalog is unreadable: identity still works, the error is still reported to the catalog page, and the catalog still rejects writes
        val corrupt = Setup(MemoryVoiceCatalogBackend("not-json {{{"), migrated = true)
        corrupt.environment.migrateLegacy { legacy }
        assertEquals(VoiceCatalogError.ReadFailed, corrupt.catalog.state.value.error)
        assertTrue(corrupt.catalog.state.value.legacyMigrationComplete)
        assertEquals(expected, identity(corrupt.environment))
        assertEquals("not-json {{{", corrupt.backend.value)
        assertEquals(0, corrupt.backend.writes)
        assertFalse(corrupt.environment.tts.select(null))
    }

    @Test fun `the projection is recomputed from the legacy settings and never overrides a migrated catalog`() {
        var current = legacy
        val setup = Setup(MemoryVoiceCatalogBackend(), migrated = false)
        setup.backend.failWrites = true
        setup.environment.migrateLegacy { current }
        assertEquals(RealtimeSelectionController.legacyProfileRef("default", CallVoiceProfile().model), setup.environment.realtime.current())

        // When migration didn't happen, the settings page still edits the legacy settings: after editing, recompute; the runtime path follows and the key is fetched fresh
        current = legacy.copy(
            speech = legacy.speech.copy(selection = SpeechChoice.Off),
            realtime = legacy.realtime.copy(
                profiles = legacy.realtime.profiles.map {
                    if (it.profile.id == "openai") it.copy(credentials = VoiceCredentials(apiKey = "sk-rotated")) else it
                },
                activeProfileId = "openai",
            ),
        )
        setup.environment.projectLegacy()
        assertEquals(SttSelection.Off, setup.environment.stt.current())
        assertEquals("realtime:openai", setup.environment.realtime.current()?.serviceId)
        assertTrue(setup.environment.realtime.credentials().valid)
        assertEquals("sk-rotated", setup.environment.realtime.requireModel(setup.environment.realtime.current()!!).account.credentials.apiKey)

        // Only a successfully migrated catalog is authoritative: later changes to legacy settings leave it untouched
        val ok = Setup(MemoryVoiceCatalogBackend(), migrated = false)
        ok.environment.migrateLegacy { current }
        val before = ok.catalog.state.value
        current = legacy
        ok.environment.projectLegacy()
        assertEquals(before, ok.catalog.state.value)
    }

    @Test fun `a legacy entry that cannot be converted is dropped from the projection but fails the migration`() {
        val broken = legacy.copy(
            speech = LegacySpeechSnapshot(selection = SpeechChoice.FunAsr("not a url")),
        )
        assertTrue(runCatching { LegacyVoiceProjection.of(broken) }.isFailure)

        val projected = LegacyVoiceProjection.of(broken, lenient = true).snapshot
        assertEquals(SttSelection.Off, projected.selections.stt)
        assertEquals(VoiceModelRef("provider:p1", "tts-1", VoiceCapability.TTS), projected.selections.tts)
        assertEquals(RealtimeSelectionController.legacyProfileRef("default", CallVoiceProfile().model), projected.selections.realtime)
    }

    @Test fun `an unmigrated catalog keeps its own entries under the projection`() {
        val setup = Setup(MemoryVoiceCatalogBackend(), migrated = false)
        // What the catalog already holds before migration: the engine chosen for system speech, and whether call thinking uses the fallback chain
        setup.environment.tts.setSystemEngine("com.example.tts")
        setup.catalog.setThinkUseFallbackChain(false)
        setup.backend.failWrites = true

        setup.environment.migrateLegacy { legacy }

        assertEquals("com.example.tts", setup.environment.tts.systemEngine())
        assertFalse(setup.catalog.state.value.selections.thinkUseFallbackChain)
        assertEquals(VoiceModelRef("provider:p1", "tts-1", VoiceCapability.TTS), setup.environment.tts.current())
    }
}
