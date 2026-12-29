package com.wangzan101.mika.settings.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.wangzan101.mika.R
import com.wangzan101.mika.core.search.WebSearchProvider
import com.wangzan101.mika.i18n.tr
import com.wangzan101.mika.settings.GroundingStatus
import com.wangzan101.mika.settings.WebSearchConfig
import com.wangzan101.mika.settings.WebSearchEntry
import com.wangzan101.mika.ui.components.GroupCard
import com.wangzan101.mika.ui.components.GroupLabel
import com.wangzan101.mika.ui.components.ListRow
import com.wangzan101.mika.ui.components.MikaSwitch
import com.wangzan101.mika.ui.components.MikaTextField
import com.wangzan101.mika.ui.components.PageScaffold
import com.wangzan101.mika.ui.components.RadioRow
import com.wangzan101.mika.ui.theme.MikaIcons

/** Text needed by the web search settings; it does not touch the UI, so unit tests test it directly. */
internal object WebSearchCopy {
    /** The provider's name in the UI: a brand name, not translated. */
    fun name(p: WebSearchProvider): String = when (p) {
        WebSearchProvider.Google -> "Google Search"
        WebSearchProvider.You -> "You.com"
        WebSearchProvider.Jina -> "Jina"
        WebSearchProvider.Exa -> "Exa"
        WebSearchProvider.DeepSeek -> "DeepSeek"
        WebSearchProvider.SearXNG -> "SearXNG"
        WebSearchProvider.Ollama -> "Ollama"
        WebSearchProvider.Tavily -> "Tavily"
        WebSearchProvider.Brave -> "Brave Search"
        WebSearchProvider.Serper -> "Serper"
        WebSearchProvider.Perplexity -> "Perplexity Search"
        WebSearchProvider.Zhipu -> "Zhipu Web Search"
    }

    /** The line under the provider row: how it works, what to fill in. */
    fun note(p: WebSearchProvider): String = tr(
        when (p) {
            WebSearchProvider.Google -> R.string.web_search_sub_google
            WebSearchProvider.You -> R.string.web_search_sub_you
            WebSearchProvider.Jina, WebSearchProvider.Exa -> R.string.web_search_sub_key
            WebSearchProvider.DeepSeek -> R.string.web_search_sub_deepseek
            WebSearchProvider.SearXNG -> R.string.web_search_sub_searxng
            WebSearchProvider.Ollama -> R.string.web_search_sub_ollama
            WebSearchProvider.Tavily, WebSearchProvider.Brave, WebSearchProvider.Serper,
            WebSearchProvider.Perplexity, WebSearchProvider.Zhipu -> R.string.web_search_sub_key
        },
    )

    fun groundingUnavailableMessage(grounding: GroundingStatus): String =
        if (grounding.providerName.isNullOrBlank()) {
            tr(R.string.web_search_google_unavailable_none)
        } else {
            tr(R.string.web_search_google_unavailable_provider, grounding.providerName)
        }

    fun keyLabel(p: WebSearchProvider): String = tr(if (p.keyRequired) R.string.web_search_api_key_required else R.string.web_search_api_key)

    /** Only SearXNG needs an address: the URL of its instance. */
    fun endpointLabel(): String = tr(R.string.web_search_searxng_url)

    const val ENDPOINT_PLACEHOLDER = "https://searx.example.org"

    fun problem(
        p: WebSearchProvider,
        why: WebSearchProvider.Problem,
        grounding: GroundingStatus = GroundingStatus(),
    ): String = when (why) {
        WebSearchProvider.Problem.Endpoint -> tr(R.string.web_search_invalid_endpoint)
        WebSearchProvider.Problem.Key -> tr(R.string.web_search_missing_key, name(p))
        WebSearchProvider.Problem.UnsupportedProvider -> groundingUnavailableMessage(grounding)
    }

    /** Where to get a key for the providers that have a key field (their official key pages); You.com works without one, and gives a higher quota with it. */
    fun keyPage(p: WebSearchProvider): String? = when (p) {
        WebSearchProvider.You -> "https://you.com/platform/api-keys"
        WebSearchProvider.Jina -> "https://jina.ai/?sui=apikey"
        WebSearchProvider.Exa -> "https://dashboard.exa.ai/api-keys"
        WebSearchProvider.DeepSeek -> "https://platform.deepseek.com/api_keys"
        WebSearchProvider.Ollama -> "https://ollama.com/settings/keys"
        WebSearchProvider.Tavily -> "https://app.tavily.com/home"
        WebSearchProvider.Brave -> "https://api-dashboard.search.brave.com/app/keys"
        WebSearchProvider.Serper -> "https://serper.dev/dashboard"
        WebSearchProvider.Perplexity -> "https://www.perplexity.ai/account/api/keys"
        WebSearchProvider.Zhipu -> "https://open.bigmodel.cn/usercenter/apikeys"
        else -> null
    }

    /** Right side of the row on the settings home: which one is used when on, "Off" when off. */
    fun value(config: WebSearchConfig): String = when {
        !config.enabled -> tr(R.string.state_off)
        config.provider == WebSearchProvider.Google && !config.grounding.available ->
            tr(R.string.web_search_google_unavailable_value)
        else -> name(config.provider)
    }
}

/**
 * Settings › Web search. A master switch at the top; when on, one row per provider below (with a line on how it works), then only what the selected one needs:
 * Hosted ones only need a key (Jina, Exa required), SearXNG only an instance URL, Google Search grounding needs nothing (requires a Gemini main model, otherwise greyed out).
 * What is entered for each provider is stored separately, so switching back and forth loses nothing and never spills into another provider.
 * Save on change: whatever can be saved (nothing required missing) goes straight to [onSave]; when something is missing, say what under that field, don't save, keep the last saved value.
 */
@Composable
fun WebSearchScreen(initial: WebSearchConfig, onSave: (WebSearchConfig) -> Unit, onBack: () -> Unit) {
    var enabled by remember { mutableStateOf(initial.enabled) }
    var provider by remember { mutableStateOf(initial.provider) }
    val entries = remember { mutableStateMapOf<WebSearchProvider, WebSearchEntry>().apply { putAll(initial.entries) } }
    val grounding = initial.grounding
    val entry = entries[provider] ?: WebSearchEntry()
    val config = WebSearchConfig(enabled, provider, entries.toMap(), grounding)
    val problem = config.problem
    LaunchedEffect(config) { if (config != initial && problem == null) onSave(config) }
    val context = androidx.compose.ui.platform.LocalContext.current
    PageScaffold(stringResource(R.string.web_search_title), onBack) {
        GroupCard {
            ListRow(MikaIcons.Search, stringResource(R.string.web_search_title), stringResource(R.string.web_search_sub), first = true) {
                MikaSwitch(
                    enabled,
                    { next ->
                        // First time on, with no You.com key yet: if Gemini is available, start with Google Search grounding, which needs nothing
                        if (!enabled && next && grounding.available &&
                            (provider == WebSearchProvider.Google ||
                                (provider == WebSearchProvider.You && entries[WebSearchProvider.You]?.apiKey.isNullOrBlank()))
                        ) provider = WebSearchProvider.Google
                        enabled = next
                    },
                    Modifier.testTag("web-search-enabled"),
                )
            }
        }
        if (!enabled) return@PageScaffold
        GroupLabel(stringResource(R.string.web_search_provider))
        GroupCard(Modifier.testTag("web-search-provider")) {
            // Unusable ones (Google when the main model isn't Gemini) go last, with a note on how to enable them
            fun usable(p: WebSearchProvider) = p != WebSearchProvider.Google || grounding.available
            WebSearchProvider.entries.sortedBy { !usable(it) }.forEachIndexed { i, p ->
                val usable = usable(p)
                RadioRow(
                    WebSearchCopy.name(p), p == provider, { provider = p },
                    subtitle = if (usable) WebSearchCopy.note(p) else stringResource(R.string.web_search_google_needs_gemini),
                    first = i == 0, enabled = usable,
                    modifier = Modifier.testTag("web-search-provider-${p.wire}"),
                )
            }
        }
        if (provider.needsEndpoint || provider.takesKey) {
            GroupLabel(WebSearchCopy.name(provider))
            GroupCard {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                    if (provider.needsEndpoint) {
                        val error = problem == WebSearchProvider.Problem.Endpoint && entry.endpoint.isNotBlank()
                        MikaTextField(
                            entry.endpoint, { entries[provider] = entry.copy(endpoint = it) },
                            Modifier.fillMaxWidth().testTag("web-search-endpoint"),
                            singleLine = true, isError = error,
                            label = { Text(WebSearchCopy.endpointLabel()) }, placeholder = { Text(WebSearchCopy.ENDPOINT_PLACEHOLDER) },
                            supportingText = if (error) ({ Text(WebSearchCopy.problem(provider, WebSearchProvider.Problem.Endpoint, grounding)) }) else null,
                        )
                    }
                    if (provider.takesKey) {
                        val error = problem == WebSearchProvider.Problem.Key
                        MikaTextField(
                            entry.apiKey, { entries[provider] = entry.copy(apiKey = it) },
                            Modifier.fillMaxWidth().testTag("web-search-key"),
                            singleLine = true, visualTransformation = PasswordVisualTransformation(),
                            isError = error,
                            label = { Text(WebSearchCopy.keyLabel(provider)) },
                            supportingText = if (error) ({ Text(WebSearchCopy.problem(provider, WebSearchProvider.Problem.Key, grounding)) }) else null,
                        )
                        WebSearchCopy.keyPage(provider)?.let { page ->
                            TextButton({ runCatching { com.wangzan101.mika.ui.openInBrowser(context, page) } }, Modifier.testTag("web-search-get-key")) {
                                Text(stringResource(R.string.web_search_get_key))
                            }
                        }
                    }
                }
            }
        }
    }
}
