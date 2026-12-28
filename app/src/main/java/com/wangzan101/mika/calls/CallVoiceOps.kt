package com.wangzan101.mika.calls

import com.wangzan101.mika.R
import com.wangzan101.mika.core.workspace.runCatchingLogged
import com.wangzan101.mika.voice.cascade.CallUse
import com.wangzan101.mika.voice.model.CallEngine
import com.wangzan101.mika.voice.model.RealtimeSelectionController
import com.wangzan101.mika.voice.model.VoiceModelError
import com.wangzan101.mika.voice.model.VoiceModelRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.wangzan101.mika.calls.CallRuntime.Companion.STANDARD_PROFILE_ID

// Call runtime: voice profiles, call voice selection and audio test
fun CallRuntime.activeVoiceProfile(): CallVoiceProfile {
    val config = settings.state.value
    if (standardCalls) {
        val ready = cascade.blocker(CallUse.Phone) == null
        return CallVoiceProfile(id = STANDARD_PROFILE_ID, name = STANDARD_PROFILE_ID, credentialsConfigured = ready, connectionTested = ready)
    }
    val ref = realtimeController.callCurrent()
    if (ref != null) {
        return runCatching { realtimeController.callProfile() }.getOrElse {
            CallVoiceProfile(id = ref.modelId, name = ref.modelId, credentialsConfigured = false, connectionTested = false)
        }
    }
    return CallVoiceProfile(id = config.activeVoiceProfileId, name = app.getString(R.string.calls_voice_default_name), credentialsConfigured = false, connectionTested = false)
}

/**
 * Credentials for "voice task briefing" (AI phone › microphone on the task page) to connect to realtime voice: taken from the catalog model the call actually uses, the same path as the main call
 * (the credential-fetching section in `CallWorkRun.kt`). The profile id from [CallRuntime.activeVoiceProfile] is a catalog model id,
 * not looked up in the legacy profile store.
 */
internal fun briefingCredentials(catalog: () -> RealtimeCredentials?): RealtimeCredentials? =
    // The catalog throws VoiceModelError when no model is selected: collapse to null, UI still prompts to configure first
    try { catalog() } catch (e: CancellationException) { throw e } catch (_: Exception) { null }

/** Standard calls have no realtime voice model; their profile is a placeholder: no credentials to give. */
internal fun CallRuntime.briefingCredentials(): RealtimeCredentials? =
    if (standardCalls) null else briefingCredentials { realtimeController.callCredentials() }

internal suspend fun CallRuntime.loadVoiceProfiles() {
    if (!realtimeController.migrated) {
        // The legacy profile store's own one-time migration (single credentials → default profile); afterwards let the catalog re-project from the new legacy store
        withContext(Dispatchers.IO) {
            try {
                voiceProfiles.migrateLegacy(settings.state.value, settings::readLegacyCredentials)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
        legacyVoiceChanged()
    }
    syncRealtimeState()
}

/** The legacy profile store changed (only still editable when legacy settings weren't migrated into the catalog): the catalog re-projects from it, and calls keep resolving from the catalog. */
internal fun CallRuntime.legacyVoiceChanged() {
    runCatchingLogged("legacy voice projection") { voiceModels.projectLegacy() }
}

/** Mirrors whether the call voice has credentials into [CallSettings] so every gate reads one source. */
internal fun CallRuntime.syncRealtimeState() {
    val ref = callVoiceRef()
    runCatching {
        synchronized(settings) {
            settings.mirrorRealtimeState(
                credentialsConfigured = if (standardCalls) cascade.blocker(CallUse.Phone) == null
                else ref?.let { realtimeController.credentialsConfigured(it) } ?: false,
            )
        }
    }
}

suspend fun CallRuntime.selectVoiceProfile(id: String): CallActionResult = onMain {
    if (work != null || lockedDial != null) return@onMain fail(CallMsg.END_CALL_FIRST())
    if (realtimeController.migrated) {
        val profile = voiceProfiles.get(id) ?: return@onMain fail(CallMsg.VOICE_PROFILE_MISSING())
        val ref = RealtimeSelectionController.legacyProfileRef(id, profile.model)
        realtimeController.select(ref)
        settings.save(settings.state.value.copy(credentialsConfigured = realtimeController.credentialsConfigured(ref)))
        publish()
        return@onMain ok(CallMsg.VOICE_PROFILE_SELECTED(profile.name))
    }
    val profile = voiceProfiles.get(id) ?: return@onMain fail(CallMsg.VOICE_PROFILE_MISSING())
    settings.save(settings.state.value.copy(
        activeVoiceProfileId = profile.id,
        speaker = profile.speaker,
        credentialsConfigured = profile.credentialsConfigured,
    ))
    legacyVoiceChanged()
    publish()
    ok(CallMsg.VOICE_PROFILE_SELECTED(profile.name))
}

/**
 * Selects the realtime voice used for phone calls after migration: when [ref] is null it follows "voice calls", otherwise phone calls use [ref] on their own (optionally with a phone-only voice [speaker]).
 * The credentials mirror is synced by the catalog; changing the model doesn't affect auto-answer.
 */
suspend fun CallRuntime.selectCallVoice(ref: VoiceModelRef?, speaker: String = ""): CallActionResult = onMain {
    if (work != null || lockedDial != null) return@onMain fail(CallMsg.END_CALL_FIRST())
    if (!realtimeController.migrated) return@onMain fail(CallMsg.VOICE_NOT_MIGRATED())
    val before = realtimeController.callCurrent()
    try {
        realtimeController.selectForCalls(ref, speaker)
    } catch (_: VoiceModelError) {
        return@onMain fail(CallMsg.VOICE_MODEL_MISSING())
    }
    val now = realtimeController.callCurrent()
    settings.save(settings.state.value.copy(
        credentialsConfigured = now?.let { realtimeController.credentialsConfigured(it) } ?: false,
    ))
    publish()
    ok(if (now == before) CallMsg.PHONE_VOICE_SAVED() else CallMsg.PHONE_VOICE_CHANGED())
}

/**
 * Phone calls' own engine and listen/speak models ([com.wangzan101.mika.voice.model.VoiceCatalogStore.setPhoneVoice]);
 * a null [engine] with no models makes phone calls follow the voice settings again, realtime choice included.
 */
suspend fun CallRuntime.selectPhoneVoice(engine: CallEngine?, stt: VoiceModelRef?, tts: VoiceModelRef?, ttsVoice: String = ""): CallActionResult = onMain {
    if (work != null || lockedDial != null) return@onMain fail(CallMsg.END_CALL_FIRST())
    if (!realtimeController.migrated) return@onMain fail(CallMsg.VOICE_NOT_MIGRATED())
    val before = standardCalls to callVoiceRef()
    realtimeController.catalog.setPhoneVoice(engine, stt, tts, ttsVoice)
    if (engine == null && stt == null && tts == null) realtimeController.selectForCalls(null)
    syncRealtimeState()
    val changed = (standardCalls to callVoiceRef()) != before
    publish()
    ok(if (changed) CallMsg.PHONE_VOICE_CHANGED() else CallMsg.PHONE_VOICE_SAVED())
}

suspend fun CallRuntime.saveVoiceProfile(profile: CallVoiceProfile, credentials: RealtimeCredentials? = null): CallActionResult = onMain {
    if (work != null || lockedDial != null) return@onMain fail(CallMsg.END_CALL_FIRST())
    if (realtimeController.migrated) {
        val ref = realtimeController.callCurrent() ?: return@onMain fail(CallMsg.PICK_REALTIME_MODEL())
        val model = runCatching { realtimeController.model(ref) }.getOrNull()
            ?: return@onMain fail(CallMsg.VOICE_MODEL_MISSING())
        val binding = model.realtime ?: return@onMain fail(CallMsg.REALTIME_NO_CALL_SUPPORT())
        if (binding.speaker != profile.speaker) {
            realtimeController.catalog.upsertModel(model.copy(realtime = binding.copy(speaker = profile.speaker)))
        }
        publish()
        return@onMain ok(CallMsg.VOICE_PROFILE_SAVED())
    }
    val saved = withContext(Dispatchers.IO) { voiceProfiles.save(profile, credentials) }
    if (settings.state.value.activeVoiceProfileId == saved.id) {
        settings.save(settings.state.value.copy(speaker = saved.speaker, credentialsConfigured = saved.credentialsConfigured))
    }
    legacyVoiceChanged()
    publish()
    ok(CallMsg.VOICE_PROFILE_SAVED())
}

suspend fun CallRuntime.deleteVoiceProfile(id: String): CallActionResult = onMain {
    if (work != null || lockedDial != null) return@onMain fail(CallMsg.END_CALL_FIRST())
    if (realtimeController.migrated) return@onMain fail(CallMsg.DELETE_IN_CATALOG())
    withContext(Dispatchers.IO) { voiceProfiles.delete(id, settings.state.value.activeVoiceProfileId) }
    legacyVoiceChanged()
    publish()
    ok(CallMsg.VOICE_PROFILE_DELETED())
}

suspend fun CallRuntime.testVoiceProfile(id: String): CallActionResult = onMain {
    if (work != null || lockedDial != null) return@onMain fail(CallMsg.END_CALL_FIRST())
    if (realtimeController.migrated) {
        val legacy = voiceProfiles.get(id) ?: return@onMain fail(CallMsg.VOICE_PROFILE_MISSING())
        val ref = RealtimeSelectionController.legacyProfileRef(id, legacy.model)
        val provider = try {
            realtimeController.provider(ref)
        } catch (e: VoiceModelError) {
            return@onMain fail(CallMsg.VOICE_PROFILE_UNAVAILABLE_CHECK())
        }
        realtimeController.markConnectionTested(ref, false)
        publish()
        val result = try {
            val session = provider.connect(CallVoiceProfile(), RealtimeCredentials(), "Connection test. Do not generate speech.")
            session.close()
            realtimeController.markConnectionTested(ref, true)
            if (realtimeController.callCurrent() == ref) publish()
            ok(CallMsg.VOICE_CONNECTED())
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            val reason = (error as? VoiceModelError)?.category?.let { voiceTestFailure(it) } ?: CallMsg.VOICE_CONNECT_FAILED()
            fail(reason)
        }
        return@onMain result
    }
    val profile = voiceProfiles.get(id) ?: return@onMain fail(CallMsg.VOICE_PROFILE_MISSING())
    val credentials = voiceProfiles.credentials(id) ?: return@onMain fail(CallMsg.CONFIGURE_CREDENTIALS_FIRST())
    voiceProfiles.markConnectionTested(id, false)
    legacyVoiceChanged()
    publish()
    try {
        // Tests the profile tapped on the legacy profile page (not necessarily the one in use for calls); connect directly using its protocol
        val session = voiceModels.registry.realtimeProvider(profile.protocol).connect(profile, credentials, "Connection test. Do not generate speech.")
        session.close()
        voiceProfiles.markConnectionTested(id, true)
        legacyVoiceChanged()
        if (settings.state.value.activeVoiceProfileId == id) publish()
        ok(CallMsg.VOICE_CONNECTED())
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        val reason = (error as? RealtimeException)?.kind?.let { voiceTestFailure(it) } ?: CallMsg.VOICE_CONNECT_FAILED()
        fail(reason)
    }
}
