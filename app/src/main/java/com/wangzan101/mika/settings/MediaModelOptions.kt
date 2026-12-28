package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.ListedModel

/** Media kind distinguished by the image or video model selection page. */
enum class MediaKind { Image, Video }

/**
 * Candidate models of one provider on the image / video page:
 * - [primary]: directly shown, selectable models (built-in presets + catalog models matching the capability + currently selected model);
 * - [others]: the remaining models in the provider catalog that are not explicitly excluded; they can be expanded and picked via the search box or "View all", so valid but oddly named models are not hidden by mistake.
 */
data class MediaModelCandidates(
    val primary: List<String>,
    val others: List<String>,
) {
    val allCount: Int get() = primary.size + others.size
    val isEmpty: Boolean get() = primary.isEmpty() && others.isEmpty()
}

/** The model slice actually rendered by the page after applying the search term and expanded state. */
data class MediaVisibleModels(
    val shown: List<String>,
    val hiddenCount: Int,
    val canShowAll: Boolean,
)

/**
 * Builds image / video candidate models from built-in presets and the provider model catalog; pure function, touches no storage or UI.
 * Rules stay consistent with conversation model selection ([ModelOptions]): trust the capability fields explicitly given by the API first, then match by tokenizing the model name,
 * exclude obviously unrelated embedding/rerank/speech/moderation models and the other media kind, but keep the remaining catalog models that are not explicitly excluded in [MediaModelCandidates.others],
 * so custom-named models or endpoint IDs can still be searched, expanded and picked directly.
 */
object MediaModelOptions {
    const val FILTER_FROM = 8
    const val MAX_VISIBLE = 80

    /** Show the search box when the total candidate count exceeds the threshold or a filter is already active, so a leftover filter cannot get stuck after the candidate count drops. */
    fun showFilter(totalSearchable: Int, filter: String): Boolean =
        totalSearchable > FILTER_FROM || filter.isNotEmpty()

    private val TOKEN_SPLIT = Regex("[^a-z0-9]+")

    private val NON_MEDIA_PREFIXES = listOf(
        "embed", "rerank", "tts", "whisper", "transcribe", "speech", "audio", "realtime", "moderation", "ocr", "asr",
    )

    private val IMAGE_EXACT = setOf(
        "image", "images", "imagen", "dall", "flux", "kolors", "cogview", "seedream", "wanx",
        "t2i", "i2i", "sdxl", "sd3", "diffusion", "midjourney", "ideogram", "recraft",
        "kandinsky", "hidream", "jimeng", "irag", "banana",
    )
    private val IMAGE_PREFIXES = listOf("cogview", "seedream", "imagen", "kolors", "dall")

    private val VIDEO_EXACT = setOf(
        "video", "videos", "t2v", "i2v", "v2v", "sora", "veo", "seedance", "hailuo",
        "kling", "ltx", "vidu", "pixverse", "pika", "runway", "skyreels", "mochi",
    )
    private val VIDEO_PREFIXES = listOf("cogvideo", "video")

    private fun tokensOf(id: String): List<String> =
        id.lowercase().split(TOKEN_SPLIT).filter { it.isNotEmpty() }

    private fun looksNonMedia(tokens: List<String>): Boolean =
        tokens.any { part -> NON_MEDIA_PREFIXES.any { part.startsWith(it) } }

    private fun looksImageByName(tokens: List<String>): Boolean =
        tokens.any { it in IMAGE_EXACT || IMAGE_PREFIXES.any { prefix -> it.startsWith(prefix) } }

    private fun looksVideoByName(tokens: List<String>): Boolean =
        tokens.any { it in VIDEO_EXACT || VIDEO_PREFIXES.any { prefix -> it.startsWith(prefix) } }

    /** Whether the model is an image generation model, explicitly or by name. */
    fun isImageCandidate(model: ListedModel): Boolean {
        if (model.imageOutput == true) return true
        if (model.videoOutput == true) return false
        val tokens = tokensOf(model.id)
        if (looksNonMedia(tokens) || looksVideoByName(tokens)) return false
        return looksImageByName(tokens)
    }

    /** Whether the model is a video generation model, explicitly or by name. */
    fun isVideoCandidate(model: ListedModel): Boolean {
        if (model.videoOutput == true) return true
        if (model.imageOutput == true) return false
        val tokens = tokensOf(model.id)
        if (looksNonMedia(tokens)) return false
        if (looksVideoByName(tokens)) return true
        return false
    }

    /** Models clearly not belonging to [kind] (embedding/speech/moderation/other media kind, or marked non-chat by the API with no matching media signal). */
    fun isExcluded(kind: MediaKind, model: ListedModel): Boolean {
        if (kind == MediaKind.Image && model.imageOutput == true) return false
        if (kind == MediaKind.Video && model.videoOutput == true) return false
        if (kind == MediaKind.Image && model.videoOutput == true) return true
        if (kind == MediaKind.Video && model.imageOutput == true) return true
        val tokens = tokensOf(model.id)
        if (looksNonMedia(tokens)) return true
        val looksImage = looksImageByName(tokens)
        val looksVideo = looksVideoByName(tokens)
        return when (kind) {
            MediaKind.Image -> looksVideo || (model.chat == false && !looksImage)
            MediaKind.Video -> (looksImage && !looksVideo) || (model.chat == false && !looksVideo)
        }
    }

    /**
     * Merges [recommended] with the provider-listed [listed], preserving order and deduplicating;
     * if the currently selected [selected] is not among the primary candidates, it is promoted into [MediaModelCandidates.primary] and removed from [MediaModelCandidates.others].
     */
    fun resolve(
        kind: MediaKind,
        recommended: List<String>,
        listed: List<ListedModel>,
        selected: String? = null,
    ): MediaModelCandidates {
        val primary = LinkedHashSet<String>()
        recommended.forEach { raw ->
            val id = raw.trim()
            if (id.isNotEmpty()) primary.add(id)
        }
        listed.forEach { model ->
            val id = model.id.trim()
            if (id.isEmpty() || id in primary) return@forEach
            val matched = if (kind == MediaKind.Image) isImageCandidate(model) else isVideoCandidate(model)
            if (matched) primary.add(id)
        }
        val others = LinkedHashSet<String>()
        listed.forEach { model ->
            val id = model.id.trim()
            if (id.isEmpty() || id in primary || isExcluded(kind, model)) return@forEach
            others.add(id)
        }
        val selectedClean = selected?.trim()?.takeIf { it.isNotEmpty() }
        if (selectedClean != null && selectedClean !in primary) {
            primary.add(selectedClean)
            others.remove(selectedClean)
        }
        return MediaModelCandidates(primary.toList(), others.toList())
    }

    /** Computes the actually displayed model list from the search term, expanded state and item limit; the currently selected model stays visible when truncated. */
    fun visible(
        candidates: MediaModelCandidates,
        query: String,
        showAll: Boolean,
        selected: String? = null,
        maxItems: Int = MAX_VISIBLE,
    ): MediaVisibleModels {
        val q = query.trim()
        val selectedClean = selected?.trim()?.takeIf { it.isNotEmpty() }
        if (q.isNotEmpty()) {
            val matched = (candidates.primary + candidates.others).filter { it.contains(q, ignoreCase = true) }
            val shown = takeKeepingSelected(matched, selectedClean, maxItems)
            return MediaVisibleModels(
                shown = shown,
                hiddenCount = (matched.size - shown.size).coerceAtLeast(0),
                canShowAll = false,
            )
        }
        val pool = if (showAll) candidates.primary + candidates.others else candidates.primary
        val shown = takeKeepingSelected(pool, selectedClean, maxItems)
        return MediaVisibleModels(
            shown = shown,
            hiddenCount = (pool.size - shown.size).coerceAtLeast(0),
            canShowAll = !showAll && candidates.others.isNotEmpty(),
        )
    }

    /** Built-in recommended models for the legacy standalone image service: returned when the official address or dedicated protocol dialect matches, left empty for unknown relay addresses. */
    fun presetImageModels(protocol: ImageProtocol, baseUrl: String): List<String> =
        Vendors.byPreset(ProviderPresets.forBaseUrl(baseUrl)?.label)
            ?.image?.takeIf { it.protocol == protocol }?.models
            ?: Vendors.all.firstOrNull { it.image?.protocol == protocol && protocol.dialect != null }?.image?.models
            ?: emptyList()

    private fun takeKeepingSelected(list: List<String>, selected: String?, maxItems: Int): List<String> {
        if (maxItems <= 0) return emptyList()
        if (list.size <= maxItems) return list
        val head = list.take(maxItems)
        if (selected != null && selected !in head && selected in list) {
            return listOf(selected) + head.dropLast(1)
        }
        return head
    }
}
