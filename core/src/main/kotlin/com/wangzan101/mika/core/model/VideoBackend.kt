package com.wangzan101.mika.core.model

import okhttp3.OkHttpClient

/**
 *The connection information required to build a video model: address, key, model name, and request header are all taken from the service provider selected by the user.。
 *The key is only placed here and handed over to the adapter. No logs or error text are entered.。
 * [nextKey] 不为 null 时适配器每次请求现取密钥池里的一把;[keyLedger] 是这把密钥被上游拒绝(429/401/403)或用成功时的记账。
 */
class VideoEndpoint(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val http: OkHttpClient,
    val headers: Map<String, String> = emptyMap(),
    val nextKey: (() -> String?)? = null,
    val keyLedger: KeyLedger? = null,
)

/**
 * Declaration of one video generation API (protocol): which provider addresses speak it, what each model can do, and how to build an adapter.
 *
 * Video generation is a provider capability that not every provider has: the settings page lists only providers recognized by [serves], and tasks build a port only for recognized ones.
 * To add a provider: write a [VideoModel] adapter plus a [VideoBackend] and register it in [VideoBackends.all];
 * the tool (`video_generate`), the app-side generation port and tasks do not need changes. The provider must be mainstream and trustworthy (see the project rules).
 */
interface VideoBackend {
    /** Name stored in settings; only append, never rename or remove. */
    val id: String

    /** Example for the model field on the settings page (a model ID from the official documentation). */
    val modelHint: String

    /** 视频模型页直接列出来选的模型(官方文档里的模型 ID);列表外的用户可以手填。 */
    val models: List<String> get() = listOf(modelHint)

    /** 只做视频、没有聊天接口的那几家(如可灵)的官方地址:视频页里单独接它时用;其余为 null。 */
    val defaultBaseUrl: String? get() = null

    /** Whether this provider Base URL speaks this protocol. Only addresses stated in the official documentation are recognized; custom addresses and relays are never recognized. */
    fun serves(baseUrl: String): Boolean

    /** What [model] can do, declared per model from the official documentation; unrecognized models (such as inference endpoint IDs) get the subset that every model supports. */
    fun capabilities(model: String): VideoCapabilities

    fun create(endpoint: VideoEndpoint): VideoModel
}

/** Video generation protocols that are integrated. */
object VideoBackends {
    val all: List<VideoBackend> = listOf(ArkSeedance, OpenAiVideos, DashScopeWan, MiniMaxHailuo, ZhipuCogVideo, SiliconFlowVideo, KlingVideo)

    fun of(id: String?): VideoBackend? = all.firstOrNull { it.id == id }

    /** Which protocol this provider address can use to generate video; null when none is recognized. */
    fun forBaseUrl(baseUrl: String): VideoBackend? = all.firstOrNull { it.serves(baseUrl) }
}
