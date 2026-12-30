package com.wangzan101.mika.voice.model

import com.wangzan101.mika.calls.OpenAiCallProtocol
import com.wangzan101.mika.core.workspace.runCatchingLogged
import com.wangzan101.mika.voice.model.adapters.defaultEndpoint
import com.wangzan101.mika.voice.ondevice.OnDeviceCatalog
import com.wangzan101.mika.voice.ondevice.VoicePackEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.time.LocalDate

/**System/local service and chat service provider accounts are not self-owned voice services that can be deleted. The account type will never be involved in the first two judgments.*/
internal fun canDeleteVoiceService(snapshot: VoiceCatalogSnapshot, serviceId: String): Boolean {
    if (serviceId == SttSelectionController.SYSTEM_STT_SERVICE.id || serviceId == OnDeviceCatalog.SERVICE_ID) {
        return false
    }
    val account = snapshot.services.firstOrNull { it.id == serviceId }?.account
    return account !is VoiceAccount.ExistingProvider
}

interface VoiceCatalogBackend {
    fun read(): String?
    fun write(value: String): Boolean
    /** Removes the persisted snapshot; used only by the confirm-guarded catalog repair. */
    fun clear() {}
}

class VoiceCatalogStore(
    private val backend: VoiceCatalogBackend,
    migrated: Boolean = false,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val mutable = MutableStateFlow(readSnapshot(migrated))
    val state: StateFlow<VoiceCatalogSnapshot> = mutable.asStateFlow()

    /**
     * True when the last catalog change could not be saved (the snapshot is unreadable, the change does not validate, or the
     * write failed). The change is then discarded and [state] stays as it was; pages show a note instead of the app dying.
     */
    private val mutableSaveFailed = MutableStateFlow(false)
    val saveFailed: StateFlow<Boolean> = mutableSaveFailed.asStateFlow()

    @Synchronized
    fun upsertService(service: VoiceService): Boolean = commit { current ->
        val existing = current.services.firstOrNull { it.id == service.id }
        val services = if (existing == null) current.services + service
        else current.services.map { if (it.id == service.id) service else it }
        current.copy(
            services = services,
            verifications = if (existing == service) current.verifications
            else current.verifications.filterNot { it.ref.serviceId == service.id },
        )
    }

    @Synchronized
    fun upsertModel(model: VoiceModel): Boolean = commit { current ->
        val existing = current.models.firstOrNull { it.sameIdentity(model.serviceId, model.id) }
        val models = if (existing == null) current.models + model
        else current.models.map { if (it.sameIdentity(model.serviceId, model.id)) model else it }
        current.copy(
            models = models,
            selections = pruneSelections(current.selections, models),
            verifications = current.verifications.filter { record ->
                if (record.ref.serviceId != model.serviceId || record.ref.modelId != model.id) true
                else verificationIdentity(existing?.binding(record.ref.capability)) == verificationIdentity(model.binding(record.ref.capability))
            },
        )
    }

    /**
     * Replaces every model of [serviceId] with [models] in one snapshot (a list refresh). Verifications stay for
     * models whose binding is unchanged; selections of models that are gone fall back as on delete.
     */
    @Synchronized
    fun replaceModels(serviceId: String, models: List<VoiceModel>): Boolean {
        require(models.all { it.serviceId == serviceId })
        return commit { current ->
            val before = current.models.filter { it.serviceId == serviceId }.associateBy { it.id }
            val all = current.models.filterNot { it.serviceId == serviceId } + models
            val after = models.associateBy { it.id }
            current.copy(
                models = all,
                selections = pruneSelections(current.selections, all),
                verifications = current.verifications.filter { record ->
                    if (record.ref.serviceId != serviceId) return@filter true
                    val next = after[record.ref.modelId] ?: return@filter false
                    verificationIdentity(before[record.ref.modelId]?.binding(record.ref.capability)) ==
                        verificationIdentity(next.binding(record.ref.capability))
                },
            )
        }
    }

    @Synchronized
    fun deleteModel(ref: VoiceModelRef): Boolean = commit { current ->
        //Only delete the model: Even if it is the last model of the service, the service and its key are retained. Deleting the service will explicitly "delete the service".
        val models = current.models.filterNot { it.sameIdentity(ref.serviceId, ref.modelId) }
        current.copy(
            models = models,
            selections = pruneSelections(current.selections, models),
            verifications = current.verifications.filterNot {
                it.ref.serviceId == ref.serviceId && it.ref.modelId == ref.modelId
            },
        )
    }

    /** Installs a voice pack: the on-device service (on first use) and this pack's model are written into the snapshot together. An existing model with the same name is replaced by the new version. */
    @Synchronized
    fun installVoicePack(entry: VoicePackEntry): Boolean {
        val model = OnDeviceCatalog.model(entry)
        return commit { current ->
            val services = if (current.services.any { it.id == OnDeviceCatalog.SERVICE_ID }) {
                current.services.map { if (it.id == OnDeviceCatalog.SERVICE_ID) OnDeviceCatalog.SERVICE else it }
            } else {
                current.services + OnDeviceCatalog.SERVICE
            }
            val existing = current.models.any { it.sameIdentity(model.serviceId, model.id) }
            val models = if (existing) current.models.map { if (it.sameIdentity(model.serviceId, model.id)) model else it }
            else current.models + model
            current.copy(services = services, models = models, selections = pruneSelections(current.selections, models))
        }
    }

    /**
     * Registers on startup: packs whose files are installed but whose model is absent from the snapshot (the last process was killed between commit and registration).
     * It only adds missing models (with the on-device service on first use) and never touches the selection or fallback chains; it writes nothing when nothing is missing or the snapshot cannot be read.
     */
    @Synchronized
    fun restoreVoicePacks(entries: List<VoicePackEntry>): Boolean {
        val current = mutable.value
        if (current.error != null) return false
        val missing = entries.filter { e -> current.models.none { it.sameIdentity(OnDeviceCatalog.SERVICE_ID, e.id) } }
        if (missing.isEmpty()) return true
        return commit { snapshot ->
            val services = if (snapshot.services.any { it.id == OnDeviceCatalog.SERVICE_ID }) snapshot.services
            else snapshot.services + OnDeviceCatalog.SERVICE
            snapshot.copy(services = services, models = snapshot.models + missing.map(OnDeviceCatalog::model))
        }
    }

    /**
     * The user deletes a voice pack: delete its model, and remove it from fallback chains as [deleteModel] does.
     * One deliberate difference from [deleteModel]: when voice input had it selected, the selection returns to "Auto", not "Off".
     * Deleting a model sets the selection to Off so it never silently switches to a paid provider; "Auto" only uses built-in recognition or another on-device pack, which costs nothing and stays on the phone.
     */
    @Synchronized
    fun removeVoicePack(packId: String): Boolean {
        val ref = OnDeviceCatalog.ref(packId)
        return commit { current ->
            val models = current.models.filterNot { it.sameIdentity(ref.serviceId, ref.modelId) }
            val pruned = pruneSelections(current.selections, models)
            val selected = (current.selections.stt as? SttSelection.Model)?.ref == ref
            current.copy(
                models = models,
                selections = if (selected) pruned.copy(stt = SttSelection.Auto) else pruned,
                verifications = current.verifications.filterNot {
                    it.ref.serviceId == ref.serviceId && it.ref.modelId == ref.modelId
                },
            )
        }
    }

    /** Deletes one service with every dependent model, selection and verification in a single snapshot. */
    @Synchronized
    fun deleteService(serviceId: String): Boolean = deleteServices(setOf(serviceId))

    /** Deletes several services atomically; each dependent model, selection and verification goes in the same snapshot. */
    @Synchronized
    fun deleteServices(serviceIds: Set<String>): Boolean {
        val removable = serviceIds.filterTo(mutableSetOf()) { canDeleteVoiceService(mutable.value, it) }
        if (removable.isEmpty()) return false
        return commit { current -> current.withoutVoiceServices(removable) }
    }

    /** When deleting a chat provider, also clear voice services and custom thinking references. On loading an old catalog, repair according to existing config as well. */
    @Synchronized
    internal fun reconcileProviderModels(serviceIds: Set<String> = emptySet(), configExists: (String) -> Boolean) {
        val selections = mutable.value.selections
        val primary = selections.thinkOwnConfigId?.takeIf(configExists)
        val backups = selections.thinkOwnFallbacks.filter { it != primary && configExists(it) }.distinct()
        val promote = primary == null && selections.thinkUseFallbackChain && backups.isNotEmpty()
        val next = selections.copy(
            thinkOwnConfigId = if (promote) backups.first() else primary,
            thinkOwnFallbacks = if (promote) backups.drop(1) else backups,
        )
        if (serviceIds.isEmpty() && next == selections) return
        commit { current ->
            val updated = current.copy(selections = next)
            if (serviceIds.isEmpty()) updated else updated.withoutVoiceServices(serviceIds)
        }
    }

    /**Clear shell logic common to explicit deletion services (user deletion, service provider-linked deletion); credentials do not enter the directory snapshot.*/
    private fun VoiceCatalogSnapshot.withoutVoiceServices(serviceIds: Set<String>): VoiceCatalogSnapshot {
        val models = models.filterNot { it.serviceId in serviceIds }
        return copy(
            services = services.filterNot { it.id in serviceIds },
            models = models,
            selections = pruneSelections(selections, models),
            verifications = verifications.filterNot { it.ref.serviceId in serviceIds },
        )
    }

    /** Drops every verification under a service without touching its models; used when account configuration changes. */
    @Synchronized
    fun invalidateVerification(serviceId: String): Boolean = commit { current ->
        current.copy(verifications = current.verifications.filterNot { it.ref.serviceId == serviceId })
    }

    @Synchronized
    fun setSttSelection(selection: SttSelection): Boolean =
        commit { it.copy(selections = tidyFallbacks(it.selections.copy(stt = selection), it.models)) }

    @Synchronized
    fun setTtsSelection(ref: VoiceModelRef?): Boolean =
        commit { it.copy(selections = tidyFallbacks(it.selections.copy(tts = ref), it.models)) }

    /**
     * Change slot [slot] of the [capability] (STT / TTS) fallback chain; see [VoiceFallbacks.set]. A null [ref] removes
     * that slot. Returns false without changing anything when the slot is out of range, the chain is full, or [ref]
     * cannot join this chain (wrong capability, streaming recognition, or the head itself).
     */
    @Synchronized
    fun setFallback(capability: VoiceCapability, slot: Int, ref: VoiceModelRef?): Boolean {
        val current = mutable.value
        if (ref != null && !fallbackUsable(ref, capability, current.models)) return false
        if (ref != null && ref == primaryOf(current.selections, capability)) return false
        val next = VoiceFallbacks.set(fallbacksOf(current.selections, capability) ?: return false, slot, ref) ?: return false
        return commit { it.copy(selections = tidyFallbacks(withFallbacks(it.selections, capability, next), it.models)) }
    }

    /** Move position [from] to position [to] in a fallback chain; out of range changes nothing and returns false. */
    @Synchronized
    fun moveFallback(capability: VoiceCapability, from: Int, to: Int): Boolean {
        val chain = fallbacksOf(mutable.value.selections, capability) ?: return false
        val next = VoiceFallbacks.moved(chain, from, to) ?: return false
        return commit { it.copy(selections = withFallbacks(it.selections, capability, next)) }
    }

    @Synchronized
    fun setRealtimeSelection(ref: VoiceModelRef?): Boolean =
        commit { it.copy(selections = it.selections.copy(realtime = ref)) }

    /** Null makes calls follow the shared Realtime selection again and drops the call-only voice. */
    @Synchronized
    fun setCallRealtimeSelection(ref: VoiceModelRef?, speaker: String = ""): Boolean =
        commit {
            it.copy(selections = it.selections.copy(callRealtime = ref, callSpeaker = if (ref == null) "" else speaker.trim()))
        }

    /** Engine, think model, turn silence, barge-in and idle hang-up for voice calls. */
    @Synchronized
    fun setCallStyle(
        engine: CallEngine? = null,
        think: ThinkModel? = null,
        silenceMs: Int? = null,
        bargeIn: Boolean? = null,
        idleMinutes: Int? = null,
    ): Boolean = commit {
        val s = it.selections
        it.copy(selections = s.copy(
            engine = engine ?: s.engine,
            think = think ?: s.think,
            silenceMs = (silenceMs ?: s.silenceMs).coerceIn(VoiceSelections.MIN_SILENCE_MS, VoiceSelections.MAX_SILENCE_MS),
            bargeIn = bargeIn ?: s.bargeIn,
            idleMinutes = (idleMinutes ?: s.idleMinutes).let {
                if (it <= VoiceSelections.NEVER_IDLE) VoiceSelections.NEVER_IDLE
                else it.coerceIn(VoiceSelections.MIN_IDLE_MINUTES, VoiceSelections.MAX_IDLE_MINUTES)
            },
        ))
    }

    @Synchronized
    fun setThinkUseFallbackChain(enabled: Boolean) {
        commit { it.copy(selections = it.selections.copy(thinkUseFallbackChain = enabled)) }
    }

    @Synchronized
    fun setThinkOwnModel(configId: String?) {
        val clean = configId?.takeIf { it.isNotBlank() }
        commit {
            val s = it.selections
            val nextFallbacks = if (clean == null) s.thinkOwnFallbacks else s.thinkOwnFallbacks.filter { id -> id != clean }
            it.copy(selections = s.copy(thinkOwnConfigId = clean, thinkOwnFallbacks = nextFallbacks))
        }
    }

    @Synchronized
    fun addThinkFallback(configId: String): Boolean {
        val clean = configId.trim().takeIf { it.isNotEmpty() } ?: return false
        var added = false
        commit {
            val s = it.selections
            if (clean == s.thinkOwnConfigId || clean in s.thinkOwnFallbacks || s.thinkOwnFallbacks.size >= VoiceSelections.MAX_THINK_FALLBACKS) {
                return@commit it
            }
            added = true
            it.copy(selections = s.copy(thinkOwnFallbacks = s.thinkOwnFallbacks + clean))
        }
        return added
    }

    @Synchronized
    fun removeThinkFallback(index: Int) {
        commit {
            val s = it.selections
            if (index !in s.thinkOwnFallbacks.indices) return@commit it
            val next = s.thinkOwnFallbacks.toMutableList().apply { removeAt(index) }
            it.copy(selections = s.copy(thinkOwnFallbacks = next))
        }
    }

    @Synchronized
    fun moveThinkFallback(from: Int, to: Int): Boolean {
        var moved = false
        commit {
            val s = it.selections
            if (from !in s.thinkOwnFallbacks.indices || to !in s.thinkOwnFallbacks.indices || from == to) {
                return@commit it
            }
            val next = s.thinkOwnFallbacks.toMutableList()
            val item = next.removeAt(from)
            next.add(to, item)
            moved = true
            it.copy(selections = s.copy(thinkOwnFallbacks = next))
        }
        return moved
    }

    /**
     * AI phone calls' own engine and listen/speak models. Every argument is the full new value: null follows the
     * voice-call choice. The call voice is dropped when calls follow the shared speak model.
     */
    @Synchronized
    fun setPhoneVoice(engine: CallEngine?, stt: VoiceModelRef?, tts: VoiceModelRef?, ttsVoice: String): Boolean =
        commit {
            it.copy(selections = it.selections.copy(
                callEngine = engine,
                callStt = stt,
                callTts = tts,
                callTtsVoice = if (tts == null) "" else ttsVoice.trim(),
            ))
        }

    @Synchronized
    fun markVerification(ref: VoiceModelRef, status: VoiceVerification, scope: String = ""): Boolean = commit { current ->
        val others = current.verifications.filterNot { it.ref == ref && it.scope == scope }
        current.copy(
            verifications = if (status == VoiceVerification.Unverified) others
            else others + VoiceVerificationRecord(ref, status, scope),
        )
    }

    fun verification(ref: VoiceModelRef, scope: String = ""): VoiceVerification =
        state.value.verifications.firstOrNull { it.ref == ref && it.scope == scope }?.status ?: VoiceVerification.Unverified

    fun requireModel(ref: VoiceModelRef): VoiceModel {
        val model = state.value.models.firstOrNull { it.sameIdentity(ref.serviceId, ref.modelId) }
        requireNotNull(model) { "Voice model is not registered" }
        require(model.binding(ref.capability) != null) { "Voice model does not support ${ref.capability}" }
        return model
    }

    /**
     * Dispose of the models in the catalog that have been offline by the service provider (see [RetiredVoiceModels]): replace those with replacement ids, and replace the selection, backup chain, and verification records accordingly.
     * A capability that expires without a replacement is removed; selections using it are cleared by [pruneSelections], read-aloud falls back to the system voice, and its name is recorded in
     * [VoiceCatalogSnapshot.shutDownNotice] to show once.
     * Which host the request is sent to: the interface address stored in the binding; when empty, borrow the chat account's ([providerBaseUrl] looked up by account id);
     * realtime models fall back to the protocol default address. If the replacement uses another TTS interface, switch the TTS config to the new interface (if the new interface lacks the voice, use the default).
     * If the same service already has the replacement id, merge into that entry: keep existing capabilities and fill in missing ones.
     * Old preset voices that no longer work are also cleared here ([RetiredVoiceModels.withoutPresetVoices]). Write nothing when nothing needs replacing.
     */
    @Synchronized
    fun retireModels(
        providerBaseUrl: (String) -> String?,
        today: LocalDate = LocalDate.now(),
        shutdowns: List<RetiredVoiceModels.Shutdown> = RetiredVoiceModels.shutdowns,
    ) {
        val current = mutable.value
        if (current.error != null) return
        val next = retired(current, providerBaseUrl, today, shutdowns) ?: return
        commit { next }
    }

    /** What [retireModels] replaces [saved] with; null if nothing to replace. Compute only, no write. */
    private fun retired(
        saved: VoiceCatalogSnapshot,
        providerBaseUrl: (String) -> String?,
        today: LocalDate,
        shutdowns: List<RetiredVoiceModels.Shutdown>,
    ): VoiceCatalogSnapshot? {
        val current = saved.copy(models = saved.models.map(RetiredVoiceModels::withoutPresetVoices))
        val services = current.services.associateBy { it.id }
        val retirements = HashMap<Pair<String, String>, RetiredVoiceModels.Retirement>()
        val stops = HashMap<Pair<String, String>, Set<VoiceCapability>>()
        current.models.forEach { model ->
            val service = services[model.serviceId] ?: return@forEach
            val listed = model.capabilities.filter { RetiredVoiceModels.listed(it, model.id, shutdowns) }
            if (listed.isEmpty()) return@forEach
            val hosts = listed.associateWith { requestHost(service, model, it, providerBaseUrl) }
            listed.firstNotNullOfOrNull { RetiredVoiceModels.retirement(hosts[it], it, model.id) }
                ?.let { retirements[model.serviceId to model.id] = it }
            listed.filter { RetiredVoiceModels.shutDown(hosts[it], it, model.id, today, shutdowns) }.toSet()
                .takeIf { it.isNotEmpty() }?.let { stops[model.serviceId to model.id] = it }
        }
        if (retirements.isEmpty() && stops.isEmpty()) return current.takeIf { it != saved }
        val renames = retirements.mapValues { it.value.to }
        fun VoiceModelRef.renamed() = renames[serviceId to modelId]?.let { copy(modelId = it) } ?: this
        fun VoiceModelRef.stopped() = stops[serviceId to modelId]?.contains(capability) == true
        return current.let { snapshot ->
            val models = snapshot.models.mapNotNull { model ->
                val stopped = stops[model.serviceId to model.id].orEmpty()
                val kept = if (stopped.isEmpty()) model else model.copy(
                    stt = model.stt.takeUnless { VoiceCapability.STT in stopped },
                    tts = model.tts.takeUnless { VoiceCapability.TTS in stopped },
                    realtime = model.realtime.takeUnless { VoiceCapability.REALTIME in stopped },
                )
                if (kept.capabilities.isEmpty()) return@mapNotNull null
                val retirement = retirements[model.serviceId to model.id] ?: return@mapNotNull kept
                val next = retirement.to
                kept.copy(
                    id = next,
                    displayName = if (kept.displayName == kept.id) next else kept.displayName,
                    tts = kept.tts?.let { tts -> retirement.ttsProtocol?.let { tts.movedTo(it) } ?: tts },
                )
            }
                // The replacement id already exists in the same service (or several old models map to the same one): merge into one entry, earlier capabilities win, fill in the missing ones
                .groupBy { it.serviceId to it.id }.values
                .map { same -> same.reduce { a, b -> a.copy(stt = a.stt ?: b.stt, tts = a.tts ?: b.tts, realtime = a.realtime ?: b.realtime) } }
            val s = snapshot.selections
            val selections = s.copy(
                stt = (s.stt as? SttSelection.Model)?.let { SttSelection.Model(it.ref.renamed()) } ?: s.stt,
                tts = s.tts?.renamed(),
                realtime = s.realtime?.renamed(),
                callRealtime = s.callRealtime?.renamed(),
                callStt = s.callStt?.renamed(),
                callTts = s.callTts?.renamed(),
                sttFallbacks = s.sttFallbacks.map { it.renamed() },
                ttsFallbacks = s.ttsFallbacks.map { it.renamed() },
            )
            val pruned = pruneSelections(selections, models)
            //The one selected for reading stopped: return to the system to read aloud, and the whole reading is gone.
            val ttsStopped = s.tts?.stopped() == true
            val stoppedNames = snapshot.models.filter { stops.containsKey(it.serviceId to it.id) }.map { it.displayName }
            snapshot.copy(
                models = models,
                selections = if (ttsStopped && pruned.tts == null) pruned.copy(tts = SYSTEM_TTS_REF) else pruned,
                verifications = snapshot.verifications.mapNotNull { record ->
                    val ref = record.ref.renamed()
                    if (ref == record.ref && !ref.stopped()) record
                    else record.copy(ref = ref).takeIf { ref.selectable(models) }
                }.distinctBy { it.ref to it.scope },
                shutDownNotice = (snapshot.shutDownNotice + stoppedNames).distinct(),
            )
        }
    }

    /**The user clears it after seeing the deactivation prompt.*/
    @Synchronized
    fun clearShutDownNotice() {
        if (mutable.value.shutDownNotice.isEmpty()) return
        commit { it.copy(shutDownNotice = emptyList()) }
    }

    private fun requestHost(
        service: VoiceService, model: VoiceModel, capability: VoiceCapability, providerBaseUrl: (String) -> String?,
    ): String? {
        val endpoint = when (capability) {
            VoiceCapability.STT -> model.stt?.endpoint
            VoiceCapability.TTS -> model.tts?.endpoint
            VoiceCapability.REALTIME -> model.realtime?.let { it.endpoint.ifBlank { it.defaultEndpoint() } }
        }.orEmpty().ifBlank { (service.account as? VoiceAccount.ExistingProvider)?.let { providerBaseUrl(it.providerId) }.orEmpty() }
        return RetiredVoiceModels.hostOf(endpoint)
    }

    @Synchronized
    fun replaceAfterMigration(snapshot: VoiceCatalogSnapshot): Boolean =
        commit(allowPreMigrationReplacement = true) { snapshot }

    /**
     * Put the entries projected from legacy settings ([LegacyVoiceProjection]) into the in-memory catalog without writing to disk: when migration failed, or migration succeeded but the persisted catalog can't be read,
     * the runtime path still resolves models from this catalog. Can be called again when legacy settings change; the same legacy data yields the same result.
     * A migrated and readable catalog is left untouched (then the catalog is authoritative); a catalog with an unknown schema ([VoiceCatalogError.UnsupportedSchema]) is also left untouched.
     *
     * When the catalog is readable (not yet migrated), merge into it: services, models, verification records and the dictation/TTS/realtime selections derived from legacy settings follow the projection,
     * other content in the catalog (system model engines, voice packs, other call selections) is kept. When unreadable, use the projection as a whole, with [VoiceCatalogSnapshot.error] as before.
     */
    @Synchronized
    fun overlayLegacy(projection: VoiceCatalogSnapshot, providerBaseUrl: (String) -> String? = { null }) {
        val current = mutable.value
        val next = when {
            current.error == VoiceCatalogError.UnsupportedSchema -> return
            current.error != null -> projection.copy(
                legacyMigrationComplete = current.legacyMigrationComplete,
                error = current.error,
                rawSnapshot = current.rawSnapshot,
                projected = true,
            )
            current.legacyMigrationComplete -> return
            else -> mergeLegacy(current, projection)
        }
        // After a successful migration the catalog replaces models the provider has retired with substitutes ([retireModels]); projected ones are replaced too, just not written to disk
        mutable.value = retired(next, providerBaseUrl, LocalDate.now(), RetiredVoiceModels.shutdowns) ?: next
    }

    private fun mergeLegacy(base: VoiceCatalogSnapshot, projection: VoiceCatalogSnapshot): VoiceCatalogSnapshot {
        // Entries already in the system service catalog win (the user's chosen system TTS engine lives there)
        fun fromLegacy(serviceId: String) =
            serviceId != SYSTEM_STT_REF.serviceId || base.services.none { it.id == serviceId }
        val projectedServices = projection.services.filter { fromLegacy(it.id) }
        val projectedModels = projection.models.filter { fromLegacy(it.serviceId) }
        val services = base.services.filterNot { old -> projectedServices.any { it.id == old.id } } + projectedServices
        val models = base.models.filterNot { old -> projectedModels.any { it.sameIdentity(old.serviceId, old.id) } } +
            projectedModels.map { next ->
                val old = base.models.firstOrNull { it.sameIdentity(next.serviceId, next.id) } ?: return@map next
                old.copy(
                    displayName = next.displayName,
                    stt = next.stt ?: old.stt,
                    tts = next.tts ?: old.tts,
                    realtime = next.realtime ?: old.realtime,
                )
            }
        val legacyServiceIds = projectedServices.mapTo(HashSet()) { it.id }
        return base.copy(
            services = services,
            models = models,
            selections = pruneSelections(
                base.selections.copy(
                    stt = projection.selections.stt,
                    tts = projection.selections.tts,
                    realtime = projection.selections.realtime,
                ),
                models,
            ),
            verifications = base.verifications.filterNot { it.ref.serviceId in legacyServiceIds } +
                projection.verifications.filter { it.ref.serviceId in legacyServiceIds },
            projected = true,
        )
    }

    /**
     * Clears a corrupt, unreadable snapshot and returns the catalog to a clean pre-migration state.
     * Refuses to touch a readable catalog; the repair affordance must never overwrite data silently.
     */
    @Synchronized
    fun resetForRepair() {
        val current = mutable.value
        check(current.error != null) { "Voice catalog is readable; refusing to reset" }
        runCatching { backend.clear() }
        mutable.value = VoiceCatalogSnapshot(legacyMigrationComplete = false)
        mutableSaveFailed.value = false
    }

    /**
     * Writes one snapshot. User-facing failures (an unreadable or invalid snapshot, or a failed write) publish nothing and
     * return false with [saveFailed] set, so a tap never crashes the app; callers keep the previous state.
     */
    private fun commit(
        allowPreMigrationReplacement: Boolean = false,
        transform: (VoiceCatalogSnapshot) -> VoiceCatalogSnapshot,
    ): Boolean {
        val current = mutable.value
        if (current.error != null && !(allowPreMigrationReplacement && !current.legacyMigrationComplete)) {
            mutableSaveFailed.value = true
            return false
        }
        val next = try {
            transform(current).copy(error = null, rawSnapshot = null)
        } catch (_: Exception) {
            mutableSaveFailed.value = true
            return false
        }
        val encoded = try {
            validate(next)
            json.encodeToString(next)
        } catch (_: Exception) {
            mutableSaveFailed.value = true
            return false
        }
        val written = runCatchingLogged("voice catalog write") { backend.write(encoded) }.getOrDefault(false)
        if (!written) {
            mutableSaveFailed.value = true
            return false
        }
        mutable.value = next
        mutableSaveFailed.value = false
        return true
    }

    private fun readSnapshot(migrated: Boolean): VoiceCatalogSnapshot {
        var raw: String? = null
        return try {
            raw = backend.read()
            if (raw == null) return VoiceCatalogSnapshot(legacyMigrationComplete = migrated)
            val root = json.parseToJsonElement(raw).jsonObject
            val unsupported = hasUnsupportedSchema(root)
            val decoded = json.decodeFromJsonElement<VoiceCatalogSnapshot>(
                if (unsupported) withoutUnknownProtocols(root) else root,
            )
            if (!unsupported) validate(decoded)
            decoded.copy(
                error = if (unsupported) VoiceCatalogError.UnsupportedSchema else null,
                rawSnapshot = if (unsupported) raw else null,
            )
        } catch (_: Exception) {
            VoiceCatalogSnapshot(
                legacyMigrationComplete = migrated,
                error = VoiceCatalogError.ReadFailed,
                rawSnapshot = raw,
            )
        }
    }

    private fun validate(snapshot: VoiceCatalogSnapshot) {
        require(snapshot.schemaVersion == 1) { "Unsupported voice catalog schema" }
        require(snapshot.services.all { it.id.isNotBlank() && it.name.isNotBlank() })
        require(snapshot.services.map { it.id }.distinct().size == snapshot.services.size)
        snapshot.services.forEach { service ->
            when (val account = service.account) {
                is VoiceAccount.ExistingProvider -> require(account.providerId.isNotBlank())
                is VoiceAccount.VoiceOwned -> require(account.secretId.isNotBlank())
                VoiceAccount.None -> Unit
            }
        }
        val serviceIds = snapshot.services.mapTo(HashSet()) { it.id }
        require(snapshot.models.all {
            it.serviceId.isNotBlank() && it.id.isNotBlank() && it.displayName.isNotBlank() && it.serviceId in serviceIds
        })
        require(snapshot.models.map { it.serviceId to it.id }.distinct().size == snapshot.models.size)
        validateSelection(snapshot.selections.stt, snapshot.models)
        validateOptionalSelection(snapshot.selections.tts, VoiceCapability.TTS, snapshot.models)
        validateOptionalSelection(snapshot.selections.realtime, VoiceCapability.REALTIME, snapshot.models)
        validateOptionalSelection(snapshot.selections.callRealtime, VoiceCapability.REALTIME, snapshot.models)
        validateOptionalSelection(snapshot.selections.callStt, VoiceCapability.STT, snapshot.models)
        validateOptionalSelection(snapshot.selections.callTts, VoiceCapability.TTS, snapshot.models)
        require(snapshot.verifications.map { it.ref to it.scope }.distinct().size == snapshot.verifications.size)
        snapshot.verifications.forEach { record -> validateRef(record.ref, record.ref.capability, snapshot.models) }
    }

    private fun validateSelection(selection: SttSelection, models: List<VoiceModel>) {
        if (selection is SttSelection.Model) validateRef(selection.ref, VoiceCapability.STT, models)
    }

    private fun validateOptionalSelection(ref: VoiceModelRef?, capability: VoiceCapability, models: List<VoiceModel>) {
        if (ref != null) validateRef(ref, capability, models)
    }

    private fun validateRef(ref: VoiceModelRef, capability: VoiceCapability, models: List<VoiceModel>) {
        require(ref.capability == capability && ref.serviceId.isNotBlank() && ref.modelId.isNotBlank())
        if (ref == SYSTEM_STT_REF || ref == SYSTEM_TTS_REF) return
        require(models.any { it.sameIdentity(ref.serviceId, ref.modelId) && it.binding(capability) != null }) {
            "Voice selection does not resolve to a configured capability"
        }
    }

    private fun fallbacksOf(selections: VoiceSelections, capability: VoiceCapability): List<VoiceModelRef>? = when (capability) {
        VoiceCapability.STT -> selections.sttFallbacks
        VoiceCapability.TTS -> selections.ttsFallbacks
        VoiceCapability.REALTIME -> null
    }

    private fun withFallbacks(selections: VoiceSelections, capability: VoiceCapability, chain: List<VoiceModelRef>): VoiceSelections =
        when (capability) {
            VoiceCapability.STT -> selections.copy(sttFallbacks = chain)
            VoiceCapability.TTS -> selections.copy(ttsFallbacks = chain)
            VoiceCapability.REALTIME -> selections
        }

    private fun primaryOf(selections: VoiceSelections, capability: VoiceCapability): VoiceModelRef? = when (capability) {
        VoiceCapability.STT -> (selections.stt as? SttSelection.Model)?.ref
        VoiceCapability.TTS -> selections.tts
        VoiceCapability.REALTIME -> selections.realtime
    }

    private fun fallbackUsable(ref: VoiceModelRef, capability: VoiceCapability, models: List<VoiceModel>): Boolean =
        ref.capability == capability &&
            models.any { it.sameIdentity(ref.serviceId, ref.modelId) && VoiceFallbacks.eligible(it, capability) }

    /** Deduplicate a fallback chain and drop the head itself plus deleted or ineligible models. When the head becomes streaming recognition the chain is kept but unused (see SttSelectionController.backupsFor). */
    private fun tidyFallbacks(selections: VoiceSelections, models: List<VoiceModel>): VoiceSelections = selections.copy(
        sttFallbacks = VoiceFallbacks.normalized(selections.sttFallbacks, primaryOf(selections, VoiceCapability.STT), VoiceCapability.STT) {
            fallbackUsable(it, VoiceCapability.STT, models)
        },
        ttsFallbacks = VoiceFallbacks.normalized(selections.ttsFallbacks, selections.tts, VoiceCapability.TTS) {
            fallbackUsable(it, VoiceCapability.TTS, models)
        },
    )

    private fun pruneSelections(selections: VoiceSelections, models: List<VoiceModel>): VoiceSelections {
        val stt = (selections.stt as? SttSelection.Model)?.ref
        return tidyFallbacks(selections, models).copy(
            stt = if (stt == null || stt == SYSTEM_STT_REF || stt.selectable(models)) selections.stt else SttSelection.Off,
            tts = selections.tts?.takeIf { it == SYSTEM_TTS_REF || it.selectable(models) },
            realtime = selections.realtime?.takeIf { it.selectable(models) },
            callRealtime = selections.callRealtime?.takeIf { it.selectable(models) },
            callSpeaker = if (selections.callRealtime?.selectable(models) == true) selections.callSpeaker else "",
            callStt = selections.callStt?.takeIf { it.selectable(models) },
            callTts = selections.callTts?.takeIf { it == SYSTEM_TTS_REF || it.selectable(models) },
            callTtsVoice = if (selections.callTts?.let { it == SYSTEM_TTS_REF || it.selectable(models) } == true) selections.callTtsVoice else "",
        )
    }

    private fun VoiceModelRef.selectable(models: List<VoiceModel>): Boolean =
        models.any { it.sameIdentity(serviceId, modelId) && it.binding(capability) != null }

    private fun VoiceModel.sameIdentity(serviceId: String, id: String): Boolean =
        this.serviceId == serviceId && this.id == id

    private fun VoiceModel.binding(capability: VoiceCapability): Any? = when (capability) {
        VoiceCapability.STT -> stt
        VoiceCapability.TTS -> tts
        VoiceCapability.REALTIME -> realtime
    }

    /** Binding fields that determine connection identity; cosmetic fields (Realtime speaker) are ignored. */
    private fun verificationIdentity(binding: Any?): Any? = when (binding) {
        is RealtimeBinding -> RealtimeBinding(binding.protocol, binding.endpoint, speaker = "")
        is TtsBinding -> binding.copy(voice = "", voices = emptyList(), voiceNames = emptyMap())
        else -> binding
    }

    private fun hasUnsupportedSchema(root: JsonObject): Boolean {
        val version = (root["schemaVersion"] as? JsonPrimitive)?.intOrNull ?: 1
        if (version != 1) return true
        val models = root["models"] as? JsonArray ?: return false
        return models.filterIsInstance<JsonObject>().any { model ->
            unknownProtocol(model, "stt", SttProtocol.entries.map { it.name }) ||
                unknownProtocol(model, "tts", TtsProtocol.entries.map { it.name }) ||
                unknownProtocol(model, "realtime", RealtimeProtocol.entries.map { it.name })
        }
    }

    private fun withoutUnknownProtocols(root: JsonObject): JsonObject {
        val models = root["models"] as? JsonArray ?: return root
        val sanitized = models.map { element ->
            val model = element as? JsonObject
            if (model == null) element else {
                val fields = listOf(
                    "stt" to SttProtocol.entries.map { it.name },
                    "tts" to TtsProtocol.entries.map { it.name },
                    "realtime" to RealtimeProtocol.entries.map { it.name },
                )
                JsonObject(model + fields.map { (field, protocols) ->
                    field to if (unknownProtocol(model, field, protocols)) JsonNull else model[field] ?: JsonNull
                })
            }
        }
        return JsonObject(root + ("models" to JsonArray(sanitized)))
    }

    private fun unknownProtocol(model: JsonObject, field: String, protocols: List<String>): Boolean {
        val binding = model[field] as? JsonObject ?: return false
        val protocol = (binding["protocol"] as? JsonPrimitive)?.contentOrNull ?: return false
        return protocol !in protocols
    }

    private companion object {
        val SYSTEM_STT_REF = VoiceModelRef("android-system", "system-stt", VoiceCapability.STT)
        val SYSTEM_TTS_REF = VoiceModelRef("android-system", "system-tts", VoiceCapability.TTS)
    }
}

/**
 * Moves the reading configuration to another protocol: the address becomes the new protocol's default address, and the voice list becomes the new protocol's; if the new protocol has the user's chosen voice, keep it, otherwise switch to the new protocol's default.
 */
internal fun TtsBinding.movedTo(protocol: TtsProtocol): TtsBinding {
    val voices = VoiceVoices.tts(protocol)
    return TtsBinding(
        protocol = protocol,
        endpoint = if (protocol == TtsProtocol.OpenAiRealtimeSpeech) OpenAiCallProtocol.ENDPOINT else "",
        voice = voice.takeIf { it in voices } ?: voices.firstOrNull().orEmpty(),
        voices = voices,
    )
}
