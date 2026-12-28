package com.wangzan101.mika.core.search

import com.wangzan101.mika.core.net.awaitBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.io.IOException

/**
 *Use HTTP to fetch a page directly without any service. HTML is read into text by [HtmlReader]; plain text, JSON, and XML are given as they are.。
 *Not running scripts: non-2xx, content that is not a web page, and content that requires running a script (or is blocked) are not retrieved. Web_fetch allows the model to use the browser instead.。
 *The short text itself does not count: static pages that are already short will be given as usual, see [needsScripts]。
 */
class DirectFetch(private val client: OkHttpClient = SearchHttp.shared) : WebFetch {
    override suspend fun fetch(url: String): WebFetchResult {
        val target = WebFetch.parseUrl(url)
            ?: return WebFetchResult.Failure("invalid_url", "Enter an HTTP or HTTPS address.")
        val request = Request.Builder().url(target)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "text/html,application/xhtml+xml,text/plain;q=0.9,*/*;q=0.5")
            .get().build()
        return try {
            client.newCall(request).awaitBody(TIMEOUT_SEC) { read(target.toString(), it) }
        } catch (e: IOException) {
            WebFetchResult.Failure("unreachable", "The page could not be reached (${e.javaClass.simpleName}).")
        }
    }

    private fun read(requested: String, response: Response): WebFetchResult {
        val final = response.request.url.toString()
        if (!response.isSuccessful) {
            return WebFetchResult.Failure("http_error", "The page returned HTTP ${response.code}.")
        }
        val body = response.body ?: return WebFetchResult.Failure("no_text", "The page returned no content.")
        val type = body.contentType()
        val mime = type?.let { "${it.type}/${it.subtype}".lowercase() }
        val source = body.source()
        // For anything over the limit, read only the front part: long pages usually have their body up front, and failing the whole page would yield nothing; [WebPage.cut] tells the model what was left unread
        val cut = source.request(MAX_BYTES + 1)
        val bytes = source.buffer.readByteArray(minOf(source.buffer.size, MAX_BYTES))
        return when {
            mime == null || mime == "text/html" || mime == "application/xhtml+xml" -> {
                val doc = Jsoup.parse(bytes.inputStream(), type?.charset()?.name(), final)
                //You should look for signs of script before reading the text: script and noscript will be removed when reading.
                val signs = ScriptSigns(doc.select("noscript").isNotEmpty(), doc.select("script").sumOf { it.data().length })
                val page = HtmlReader.read(doc)
                if (needsScripts(page.text, signs)) {
                    WebFetchResult.Failure(
                        "no_text",
                        "Only ${page.text.length} characters of text came back without running the page's scripts; " +
                            "the page probably needs JavaScript, a sign-in, or blocks plain fetches.",
                    )
                } else {
                    WebFetchResult.Success(WebPage(requested, final, page.title, page.text, page.links, cut))
                }
            }
            mime.startsWith("text/") || mime.endsWith("/json") || mime.endsWith("+json") || mime.endsWith("/xml") || mime.endsWith("+xml") -> {
                val text = String(bytes, type.charset() ?: Charsets.UTF_8).trim()
                if (text.isEmpty()) WebFetchResult.Failure("no_text", "The page returned no text.")
                else WebFetchResult.Success(WebPage(requested, final, "", text, cut = cut))
            }
            else -> WebFetchResult.Failure("unsupported_content", "The address returned $mime, not a readable page.")
        }
    }

    internal data class ScriptSigns(val noscript: Boolean, val inlineScriptChars: Int)

    companion object {
        /**
         * Is the content read out of the text without running the script? There is not a word; or there are too few words, and the page looks like it relies on the script to produce the content.
   * (There is a `<noscript>` prompt, or the inline script is longer than the text,such as the shell of a single-page application or the human-machine verification page). Words with few words but without these signs are inherently short.。
         */
        internal fun needsScripts(text: String, signs: ScriptSigns): Boolean =
            text.isEmpty() || (text.length < MIN_HTML_CHARS && (signs.noscript || signs.inlineScriptChars > text.length))

        /**Only read so many bytes: enough HTML for a long article without pulling down the entire huge file.*/
        private const val MAX_BYTES = 3L * 1024 * 1024
        /**When the HTML is read less than this number of words, look for signs of scripting (see [needsScripts]).*/
        const val MIN_HTML_CHARS = 200
        private const val TIMEOUT_SEC = 30
        /**Many websites reject unrecognized clients: press Chrome on Android to report.*/
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    }
}
