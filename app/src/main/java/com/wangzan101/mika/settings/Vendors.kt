package com.wangzan101.mika.settings

import com.wangzan101.mika.core.model.VideoBackends
import com.wangzan101.mika.core.search.WebSearchProvider
import com.wangzan101.mika.voice.model.VoiceVendor
import com.wangzan101.mika.voice.model.VoiceVendors

/** What a provider can be used for. Image viewing is a model capability (some models from the same provider can see, some cannot), not listed here. */
enum class Ability { Chat, Image, Video, Listen, Speak, Realtime, Search }

/**
 * Which API this provider uses for images and which models to offer first (per the official docs). When [presets] is not null, only those chat presets' endpoints can generate images
 * (e.g. a plan endpoint can only chat).
 */
data class ImageLine(val protocol: ImageProtocol, val models: List<String>, val presets: List<String>? = null)

/**
 * A provider: name, what it can do, how each is connected. The "Providers" screen only trusts this table: one row per provider, stating what this key can be used for;
 * each purpose (image, video, listen, speak, realtime, search) only lists providers that state they can do it, no longer guessing by API type.
 *
 * Data does not move: chat providers still live in [ProviderStore], voice accounts in the voice catalog, search keys in search settings; this only recognises them as the same provider.
 * - [presets]: this provider's chat presets (ProviderPresets labels); an added provider is recognised by base URL to a preset, then to a provider.
 * - [voice]: this provider's voice account ([VoiceVendors] id). Whether the voice account and chat share the same key: see [VoiceVendor.chatAccounts].
 * - [image], [video]: image and video APIs; video is a [VideoBackends] id.
 * - [search]: web search service.
 * - [separate]: the ones needing a separate account and their own entry (e.g. Volcengine voice needs an App ID and Token).
 * - [keyUrl]: the page to apply for a key.
 */
data class Vendor(
    val id: String,
    val name: String,
    val presets: List<String> = emptyList(),
    val voice: String? = null,
    val image: ImageLine? = null,
    val video: List<String> = emptyList(),
    val search: WebSearchProvider? = null,
    val separate: Set<Ability> = emptySet(),
    val keyUrl: String? = null,
) {
    val voiceVendor: VoiceVendor? get() = voice?.let(VoiceVendors::byId)

    /** Whether this added provider can generate images per [image]: plan endpoints etc. not in [ImageLine.presets] cannot. */
    fun imageFor(p: Provider): ImageLine? = image?.takeIf { line ->
        line.presets == null || ProviderPresets.forBaseUrl(p.baseUrl)?.label in line.presets
    }

    /** What this provider can do, in [Ability] order. Voice is computed from the models built into the voice account (only with listen does it count as able to listen). */
    val abilities: List<Ability> by lazy {
        val v = voiceVendor?.preview.orEmpty()
        buildList {
            if (presets.isNotEmpty()) add(Ability.Chat)
            if (image != null) add(Ability.Image)
            if (video.isNotEmpty()) add(Ability.Video)
            if (v.any { it.stt != null }) add(Ability.Listen)
            if (v.any { it.tts != null }) add(Ability.Speak)
            if (v.any { it.realtime != null }) add(Ability.Realtime)
            if (search != null) add(Ability.Search)
        }
    }

    fun can(a: Ability) = a in abilities

    /** Whether this shares the same key as chat (adding the chat provider is enough, no extra entry). A provider without chat counts every purpose as separate. */
    fun sharesKey(a: Ability): Boolean = presets.isNotEmpty() && a !in separate && when (a) {
        Ability.Listen, Ability.Speak, Ability.Realtime -> voiceVendor?.chatAccounts?.isNotEmpty() == true
        else -> true
    }
}

object Vendors {
    private const val ARK_SEEDANCE = "ark-seedance"
    private const val OPENAI_VIDEOS = "openai-videos"
    private const val DASHSCOPE_WAN = "dashscope-wan"
    private const val MINIMAX_HAILUO = "minimax-hailuo"
    private const val ZHIPU_COGVIDEO = "zhipu-cogvideo"
    private const val SILICONFLOW_VIDEO = "siliconflow-video"
    private const val KLING = "kling"

    val all: List<Vendor> = listOf(
        Vendor("deepseek", "DeepSeek", presets = listOf("DeepSeek"), search = WebSearchProvider.DeepSeek,
            keyUrl = "https://platform.deepseek.com/api_keys"),
        Vendor("bailian", "Qwen · Alibaba Cloud Bailian", presets = listOf("Qwen", "Alibaba Cloud Bailian Token Plan"), voice = "bailian",
            image = ImageLine(ImageProtocol.DashScope, listOf("wan2.7-image", "wan2.7-image-pro", "qwen-image-2.0", "qwen-image-2.0-pro"), listOf("Qwen")),
            video = listOf(DASHSCOPE_WAN),
            keyUrl = "https://bailian.console.aliyun.com/?tab=model#/api-key"),
        Vendor("ark", "Volcengine Ark", presets = listOf("Volcengine Ark", "Volcengine Ark Coding Plan", "Volcengine Ark Agent Plan"), voice = "volc",
            image = ImageLine(ImageProtocol.Seedream, listOf("doubao-seedream-5-5-261028"), listOf("Volcengine Ark")),
            video = listOf(ARK_SEEDANCE), separate = setOf(Ability.Listen, Ability.Speak, Ability.Realtime),
            keyUrl = "https://console.volcengine.com/ark/region:ark+cn-beijing/apiKey"),
        Vendor("zhipu", "Zhipu", presets = listOf("Zhipu", "Zhipu Coding Plan"), voice = "zhipu", search = WebSearchProvider.Zhipu,
            image = ImageLine(ImageProtocol.Zhipu, listOf("glm-image", "cogview-4-250304", "cogview-3-flash"), listOf("Zhipu")),
            video = listOf(ZHIPU_COGVIDEO),
            keyUrl = "https://open.bigmodel.cn/usercenter/proj-mgmt/apikeys"),
        Vendor("kimi", "Kimi", presets = listOf("Kimi"), keyUrl = "https://platform.moonshot.cn/console/api-keys"),
        Vendor("siliconflow", "SiliconFlow", presets = listOf("SiliconFlow"), voice = "siliconflow",
            image = ImageLine(ImageProtocol.SiliconFlow, listOf("Qwen/Qwen-Image", "Kwai-Kolors/Kolors", "Qwen/Qwen-Image-Edit-2509")),
            video = listOf(SILICONFLOW_VIDEO),
            keyUrl = "https://cloud.siliconflow.cn/account/ak"),
        Vendor("minimax", "MiniMax", presets = listOf("MiniMax", "MiniMax International"), voice = "minimax",
            image = ImageLine(ImageProtocol.MiniMax, listOf("image-01")), video = listOf(MINIMAX_HAILUO),
            keyUrl = "https://platform.minimaxi.com/user-center/basic-information/interface-key"),
        Vendor("stepfun", "StepFun", presets = listOf("StepFun"), voice = "stepfun", keyUrl = "https://platform.stepfun.com/interface-key"),
        Vendor("hunyuan", "Tencent Hunyuan · Tencent Cloud", presets = listOf("Tencent Hunyuan"), voice = "tencent",
            image = ImageLine(ImageProtocol.OpenAiImages, listOf("hy-image-v3.0", "hy-image-v3.5")),
            video = listOf("hunyuan-video"),
            separate = setOf(Ability.Listen, Ability.Speak, Ability.Realtime)),
        Vendor("qianfan", "Baidu Qianfan", presets = listOf("Baidu Qianfan"),
            image = ImageLine(ImageProtocol.OpenAiImages, listOf("qwen-image", "musesteamer-air-image", "irag-1.0")),
            keyUrl = "https://console.bce.baidu.com/iam/#/iam/apikey/list"),
        Vendor("openai", "OpenAI", presets = listOf("OpenAI"), voice = "openai",
            image = ImageLine(ImageProtocol.OpenAiImages, listOf("gpt-image-1", "gpt-image-1-mini")),
            video = listOf(OPENAI_VIDEOS), keyUrl = "https://platform.openai.com/api-keys"),
        Vendor("gemini", "Google Gemini", presets = listOf("Gemini"), voice = "gemini",
            image = ImageLine(ImageProtocol.GeminiImage, listOf("gemini-2.5-flash-image")),
            search = WebSearchProvider.Google, keyUrl = "https://aistudio.google.com/apikey"),
        Vendor("anthropic", "Anthropic", presets = listOf("Anthropic"), keyUrl = "https://console.anthropic.com/settings/keys"),
        Vendor("xai", "xAI", presets = listOf("xAI"), image = ImageLine(ImageProtocol.Xai, listOf("grok-imagine-image-2.0")),
            video = listOf("xai-videos"), keyUrl = "https://console.x.ai"),
        Vendor("mistral", "Mistral", presets = listOf("Mistral"), voice = "mistral", keyUrl = "https://console.mistral.ai/api-keys"),
        Vendor("groq", "Groq", presets = listOf("Groq"), voice = "groq", keyUrl = "https://console.groq.com/keys"),
        Vendor("openrouter", "OpenRouter", presets = listOf("OpenRouter"), voice = "openrouter",
            image = ImageLine(ImageProtocol.OpenAiImages, listOf("google/gemini-2.5-flash-image", "bytedance-seed/seedream-4.5", "black-forest-labs/flux.2-pro")),
            video = listOf("openrouter-videos"),
            keyUrl = "https://openrouter.ai/settings/keys"),
        Vendor("orcarouter", "OrcaRouter", presets = listOf("OrcaRouter"), voice = "orcarouter",
            image = ImageLine(ImageProtocol.OpenAiImages, listOf("openai/gpt-image-1", "google/imagen-4.0-generate-001", "black-forest-labs/flux-1.1-pro")),
            video = listOf("orcarouter-videos"),
            keyUrl = "https://www.orcarouter.ai/console/token"),
        Vendor("vercel", "Vercel AI Gateway", presets = listOf("Vercel AI Gateway"),
            image = ImageLine(ImageProtocol.OpenAiImages, listOf("openai/gpt-image-2", "bfl/flux-2-pro", "google/gemini-3.1-flash-image-preview")),
            keyUrl = "https://vercel.com/d?to=%2F%5Bteam%5D%2F%7E%2Fai-gateway%2Fapi-keys"),
        Vendor("tokenharbor", "Token Harbor", presets = listOf("Token Harbor"),
            image = ImageLine(ImageProtocol.OpenAiImages, listOf("gpt-image-1", "gpt-image-1-mini")),
            keyUrl = "https://tokenharbor.ai/dashboard/api-keys"),
        Vendor("opencode", "OpenCode", presets = listOf("OpenCode Go", "OpenCode Zen"), keyUrl = "https://opencode.ai/auth"),
        Vendor("perplexity", "Perplexity", presets = listOf("Perplexity"), search = WebSearchProvider.Perplexity, keyUrl = "https://www.perplexity.ai/account/api/keys"),
        Vendor("cerebras", "Cerebras", presets = listOf("Cerebras"), keyUrl = "https://cloud.cerebras.ai/?tab=api-keys"),
        Vendor("together", "Together AI", presets = listOf("Together AI"), voice = "together",
            image = ImageLine(ImageProtocol.OpenAiImages, listOf("black-forest-labs/FLUX.1-schnell", "black-forest-labs/FLUX.1-dev", "black-forest-labs/FLUX.1-kontext-pro")),
            keyUrl = "https://api.together.ai/settings/api-keys"),
        Vendor("fireworks", "Fireworks AI", presets = listOf("Fireworks AI"), keyUrl = "https://fireworks.ai/account/api-keys"),
        Vendor("deepinfra", "DeepInfra", presets = listOf("DeepInfra"), voice = "deepinfra",
            image = ImageLine(ImageProtocol.OpenAiImages, listOf("black-forest-labs/FLUX-1-schnell", "black-forest-labs/FLUX-1-dev", "stabilityai/stable-diffusion-3.5-large")),
            keyUrl = "https://deepinfra.com/dash/api_keys"),
        Vendor("nebius", "Nebius Token Factory", presets = listOf("Nebius Token Factory"), keyUrl = "https://tokenfactory.nebius.com/project/api-keys"),
        Vendor("sambanova", "SambaNova", presets = listOf("SambaNova"), voice = "sambanova", keyUrl = "https://cloud.sambanova.ai/apis"),
        Vendor("cohere", "Cohere", presets = listOf("Cohere"), keyUrl = "https://dashboard.cohere.com/api-keys"),
        Vendor("hyperbolic", "Hyperbolic", presets = listOf("Hyperbolic"), keyUrl = "https://app.hyperbolic.xyz/settings"),
        Vendor("chutes", "Chutes", presets = listOf("Chutes"), keyUrl = "https://chutes.ai/account/access/"),
        Vendor("requesty", "Requesty", presets = listOf("Requesty"), voice = "requesty",
            image = ImageLine(ImageProtocol.OpenAiImages, listOf("openai/gpt-image-1", "google/gemini-2.5-flash-image")),
            keyUrl = "https://app.requesty.ai/api-keys"),
        Vendor("nvidia", "NVIDIA NIM", presets = listOf("NVIDIA NIM"), keyUrl = "https://build.nvidia.com/settings/api-keys"),
        Vendor("zai", "Z.ai", presets = listOf("Z.ai"), keyUrl = "https://z.ai/manage-apikey/apikey-list"),
        Vendor("moonshot", "Moonshot AI", presets = listOf("Moonshot AI"), keyUrl = "https://platform.moonshot.ai/console/api-keys"),
        Vendor("baseten", "Baseten", presets = listOf("Baseten"), keyUrl = "https://app.baseten.co/settings/api_keys"),
        Vendor("cloudflare", "Cloudflare Workers AI", presets = listOf("Cloudflare Workers AI")),
        Vendor("mimo", "Xiaomi MiMo", presets = listOf("Xiaomi MiMo"), voice = "mimo", keyUrl = "https://platform.xiaomimimo.com/"),
        Vendor("xfyun", "iFlytek Spark", presets = listOf("iFlytek Spark"), voice = "xfyun", keyUrl = "https://console.xfyun.cn/"),
        Vendor("azure", VoiceVendors.byId("azure")?.name ?: "Azure", voice = "azure"),
        Vendor("elevenlabs", "ElevenLabs", voice = "elevenlabs"),
        Vendor("deepgram", "Deepgram", voice = "deepgram"),
        Vendor("kling", "Kling", video = listOf(KLING), keyUrl = "https://app.klingai.com/global/dev/api-key"),
        Vendor("you", "You.com", search = WebSearchProvider.You, keyUrl = "https://you.com/platform"),
        Vendor("exa", "Exa", search = WebSearchProvider.Exa, keyUrl = "https://dashboard.exa.ai/api-keys"),
        Vendor("tavily", "Tavily", search = WebSearchProvider.Tavily, keyUrl = "https://app.tavily.com/home"),
        Vendor("brave", "Brave Search", search = WebSearchProvider.Brave, keyUrl = "https://api-dashboard.search.brave.com/app/keys"),
        Vendor("serper", "Serper", search = WebSearchProvider.Serper, keyUrl = "https://serper.dev/dashboard"),
        Vendor("jina", "Jina", search = WebSearchProvider.Jina, keyUrl = "https://jina.ai/api-dashboard"),
        Vendor("ollama-cloud", "Ollama Web Search", search = WebSearchProvider.Ollama, keyUrl = "https://ollama.com/settings/keys"),
    )

    fun byId(id: String?): Vendor? = all.firstOrNull { it.id == id }

    fun byPreset(label: String?): Vendor? = label?.let { l -> all.firstOrNull { l in it.presets } }

    fun byVoice(voiceVendorId: String?): Vendor? = all.firstOrNull { it.voice != null && it.voice == voiceVendorId }

    fun bySearch(p: WebSearchProvider?): Vendor? = all.firstOrNull { it.search != null && it.search == p }

    /** Which chat provider has been added: recognize the preset by URL. Custom URLs (relay, self-hosted) can't be recognized, null. */
    fun of(provider: Provider): Vendor? = byPreset(ProviderPresets.forBaseUrl(provider.baseUrl)?.label)

    /** Providers that can do [a]. */
    fun offering(a: Ability): List<Vendor> = all.filter { it.can(a) }
}
