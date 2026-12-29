package com.wangzan101.mika.core.search

/**
 * Which service provides web search. Each provider has its own request style and response format with no common convention, so they are implemented per provider and there is no "custom endpoint":
 * to connect another search, self-host SearXNG (which itself aggregates dozens of search engines), or connect an MCP server that offers a search tool.
 * The hosted services have fixed addresses and only need a key; SearXNG needs the instance address and no key. [wire] is stored in settings and can only be added to; it cannot be renamed or removed.
 */
enum class WebSearchProvider(val wire: String) {
    /** Google Search grounding via Gemini API (`tools: [{googleSearch: {}}]`). */
    Google("google"),
    /** You.com: with no key the free endpoint is used (100 times a day); with a key the paid endpoint is used. */
    You("you"),
    /** Jina search (s.jina.ai): a key is required. */
    Jina("jina"),
    /** Exa search (api.exa.ai): a key is required. */
    Exa("exa"),
    /** DeepSeek search (api.deepseek.com/v1/tools/search): a key is required, and it is the same DeepSeek API Key used for chat. */
    DeepSeek("deepseek"),
    /**Self-built SearXNG instance: fill in the instance address without a key; the instance must turn on JSON output.*/
    SearXNG("searxng"),
    /**Ollama web search (ollama.com/api/web_search): A key is required; when it is selected, web_fetch also reads the page through Ollama first.*/
    Ollama("ollama"),

    /** Tavily search (api.tavily.com/search): a key is required. */
    Tavily("tavily"),

    /** Brave Search API (api.search.brave.com): a key is required. */
    Brave("brave"),

    /** Serper Google Search API (google.serper.dev): a key is required. */
    Serper("serper"),

    /** Perplexity Search API (api.perplexity.ai/search): a key is required. */
    Perplexity("perplexity"),

    /** Zhipu Web Search API (open.bigmodel.cn / api.z.ai): a key is required. */
    Zhipu("zhipu");

    /** Requires the user to enter an address: the instance address of SearXNG. */
    val needsEndpoint: Boolean get() = this == SearXNG

    /** Has a key field. */
    val takesKey: Boolean get() = this != SearXNG && this != Google

    /**If you don’t fill in the key, you can’t use it, and you won’t be allowed to save it.*/
    val keyRequired: Boolean get() = this != You && this != SearXNG && this != Google

    /** Whether this provider can be used given [endpoint], [apiKey] and [groundingAvailable]; null when it can. */
    fun problem(endpoint: String, apiKey: String, groundingAvailable: Boolean = true): Problem? = when {
        this == Google && !groundingAvailable -> Problem.UnsupportedProvider
        needsEndpoint && WebSearch.parseEndpoint(endpoint) == null -> Problem.Endpoint
        keyRequired && apiKey.isBlank() -> Problem.Key
        else -> null
    }

    enum class Problem { Endpoint, Key, UnsupportedProvider }

    companion object {
        /** The value stored in settings; null when it is not recognized. */
        fun of(wire: String?): WebSearchProvider? = entries.firstOrNull { it.wire == wire }
    }
}
