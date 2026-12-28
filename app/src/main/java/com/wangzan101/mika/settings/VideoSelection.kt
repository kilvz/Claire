package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.VideoBackend
import com.wangzan101.mika.core.model.VideoBackends
import com.wangzan101.mika.core.model.VideoCapabilities

/** A provider that can generate video, and the video protocol it declares. */
data class VideoProvider(val provider: Provider, val backend: VideoBackend)

/**
 * The one that generates video: an added provider ([provider] is not null; key and headers come from it),
 * or a service added on the video page ([provider] is null; key comes from [VideoSettings.serviceKey]).
 */
data class VideoTarget(val id: String, val baseUrl: String, val backend: VideoBackend, val provider: Provider? = null) {
    companion object {
        fun of(p: VideoProvider) = VideoTarget(p.provider.id, p.provider.baseUrl, p.backend, p.provider)
    }
}

/**
 * Whether the stored video choice matches the current providers.
 * When it does not match ([Stale]) the choice is not cleared (the user can keep using it after changing the address back), but no generation port is built for tasks, the settings page explains why, and a request is never sent to an address that does not declare this protocol.
 */
sealed interface VideoSelection {
    /** No provider selected yet. */
    data object None : VideoSelection

    /** A usable provider is selected, but no model has been entered yet. */
    data class NoModel(val target: VideoTarget) : VideoSelection

    data class Ready(val target: VideoTarget, val model: String, val capabilities: VideoCapabilities) : VideoSelection

    data class Stale(val reason: Reason) : VideoSelection

    enum class Reason {
        /** The selected provider was deleted. */
        ProviderRemoved,

        /** The provider still exists, but its address changed and it no longer declares the video protocol chosen originally (or this version does not recognize that protocol). */
        NoLongerCompatible,
    }
}

/** Filter providers by [VideoBackends] declarations and verify the stored choice; a pure function that does not touch storage. */
object VideoProviders {
    fun compatible(providers: List<Provider>): List<VideoProvider> =
        providers.mapNotNull { p -> VideoBackends.forBaseUrl(p.baseUrl)?.let { VideoProvider(p, it) } }

    /**
     * [services] are services added on the video page: their URLs need not be official, and the protocol is the one the user chose;
     * added providers still only accept the URLs listed in [VideoBackend.serves].
     */
    fun resolve(choice: VideoChoice?, providers: List<Provider>, services: List<VideoService> = emptyList()): VideoSelection {
        choice ?: return VideoSelection.None
        val target = services.firstOrNull { it.id == choice.providerId }?.let { s ->
            val backend = VideoBackends.of(s.backendId) ?: return VideoSelection.Stale(VideoSelection.Reason.NoLongerCompatible)
            VideoTarget(s.id, s.baseUrl, backend)
        } ?: run {
            val provider = providers.firstOrNull { it.id == choice.providerId }
                ?: return VideoSelection.Stale(VideoSelection.Reason.ProviderRemoved)
            val backend = VideoBackends.of(choice.backendId)?.takeIf { it.serves(provider.baseUrl) }
                ?: return VideoSelection.Stale(VideoSelection.Reason.NoLongerCompatible)
            VideoTarget.of(VideoProvider(provider, backend))
        }
        val model = choice.model.trim()
        if (model.isEmpty()) return VideoSelection.NoModel(target)
        return VideoSelection.Ready(target, model, target.backend.capabilities(model))
    }
}
