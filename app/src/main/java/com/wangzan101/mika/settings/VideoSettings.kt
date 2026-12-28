package com.wangzan101.mika.settings

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The video service and model the user chose; [providerId] is an added provider id, or the [VideoService.id] added on the video page.
 * [backendId] is [com.wangzan101.mika.core.model.VideoBackend.id]: when the provider address later changes and no longer declares this protocol,
 * [VideoProviders.resolve] notices and does not send requests to the wrong place.
 */
data class VideoChoice(val providerId: String, val model: String, val backendId: String)

/**
 * Services added only for video: video-only services and relays. The address need not be official; the protocol is chosen by the user in the form ([backendId]).
 * Not in the conversation provider list; the key is encrypted and stored separately.
 */
data class VideoService(val id: String, val name: String, val baseUrl: String, val backendId: String) {
    companion object {
        const val ID_PREFIX = "video-service-"
    }
}

/**
 * Video generation settings: once a service is chosen and a model filled in, video_generate is offered; [choice] null means "not used".
 * Duration, aspect ratio and resolution are passed to the tool by Claire each time based on the user's words; when unspecified, the fallback values here are used (if the model doesn't support them, the tool falls back to the values it supports);
 * At most [MAX_PER_TASK] per task. None of these are settings anymore.
 */
data class VideoSettingsState(
    val choice: VideoChoice? = null,
    val services: List<VideoService> = emptyList(),
) {
    /** A service is chosen and a model is filled in. */
    val active: Boolean get() = choice != null && choice.model.isNotBlank()

    companion object {
        const val MAX_PER_TASK = 1
        const val DEFAULT_DURATION_SEC = 5
        const val DEFAULT_ASPECT = "16:9"
        const val DEFAULT_RESOLUTION = "720p"
    }
}

class VideoSettings(private val prefs: SharedPreferences, cipher: KeyCipher? = null) {
    private val keys = MediaServiceKeys(prefs, KEYS_KEY, cipher)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<VideoSettingsState> = _state.asStateFlow()

    fun setChoice(choice: VideoChoice?) = update { copy(choice = choice) }

    fun service(id: String): VideoService? = _state.value.services.firstOrNull { it.id == id }

    /** Adds a new video service and selects it; [model] reuses the model name already filled in on the page. */
    fun addService(name: String, baseUrl: String, key: String?, backendId: String, model: String): VideoService {
        val service = VideoService(VideoService.ID_PREFIX + UUID.randomUUID(), name, baseUrl, backendId)
        keys.set(service.id, key)
        update { copy(services = services + service, choice = VideoChoice(service.id, model, backendId)) }
        return service
    }

    fun removeService(id: String) {
        keys.set(id, null)
        update { copy(services = services.filterNot { it.id == id }, choice = choice?.takeIf { it.providerId != id }) }
    }

    fun serviceKey(id: String): String? = keys.get(id)

    private fun update(block: VideoSettingsState.() -> VideoSettingsState) {
        val next = _state.value.block()
        prefs.edit().putString(KEY, encode(next).toString()).apply()
        _state.value = next
    }

    private fun read(): VideoSettingsState {
        val raw = prefs.getString(KEY, null) ?: return VideoSettingsState()
        return runCatching { decode(Json.parseToJsonElement(raw).jsonObject) }.getOrNull() ?: VideoSettingsState()
    }

    private fun encode(state: VideoSettingsState): JsonObject = buildJsonObject {
        state.choice?.let { c ->
            put("providerId", c.providerId)
            put("model", c.model)
            put("protocol", c.backendId)
        }
        put("services", buildJsonArray {
            state.services.forEach { s ->
                add(buildJsonObject {
                    put("id", s.id)
                    put("name", s.name)
                    put("baseUrl", s.baseUrl)
                    put("protocol", s.backendId)
                })
            }
        })
    }

    private fun decode(obj: JsonObject): VideoSettingsState {
        fun str(o: JsonObject, key: String) = (o[key] as? JsonPrimitive)?.contentOrNull
        val providerId = str(obj, "providerId")
        // Whether the protocol is recognized and the provider still matches is up to [VideoProviders.resolve]; read it back as-is here
        val backendId = str(obj, "protocol")
        val choice = if (providerId.isNullOrBlank() || backendId.isNullOrBlank()) null
        else VideoChoice(providerId, str(obj, "model").orEmpty(), backendId)
        val services = (obj["services"] as? JsonArray).orEmpty().mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = str(o, "id") ?: return@mapNotNull null
            val url = str(o, "baseUrl") ?: return@mapNotNull null
            val backend = str(o, "protocol") ?: return@mapNotNull null
            VideoService(id, str(o, "name").orEmpty(), url, backend)
        }
        return VideoSettingsState(choice = choice, services = services)
    }

    companion object {
        private const val KEY = "video_settings"
        /** JSON of "service id → encrypted key"; backup decrypts and re-encrypts each entry per the registry in [com.wangzan101.mika.backup.BackupPrefs]. */
        internal const val KEYS_KEY = "video_service_keys"

        fun get(context: Context) = VideoSettings(
            context.applicationContext.getSharedPreferences(FeatureFlags.PREFS, Context.MODE_PRIVATE),
            KeystoreKeyCipher(),
        )
    }
}
