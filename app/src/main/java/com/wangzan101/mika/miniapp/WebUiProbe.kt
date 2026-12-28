package com.wangzan101.mika.miniapp

import com.wangzan101.mika.diag.MikaLog
import android.content.Context
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.wangzan101.mika.core.miniapp.MiniAppManifest
import com.wangzan101.mika.core.miniapp.UiProbe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.UUID

/**
 *Test run the new version of the interface (Design Draft §11.3 Step 4): Build a WebView on the main thread without adding a window (typesetting at 360×640 dp)，
 *Write this file into `cacheDir/miniapp-probe/<random>/` and use the fake `window.mika` to load the entry (without touching any small application libraries)，
 *Look at [WAIT_MS] milliseconds. Collection: console ERROR (including uncaught script errors, networking and WebSocket blocked by CSP), 4xx/5xx requests on the two addresses of the applet itself、
 *The failure recorded by the fake bridge (an action not in the list was adjusted), and the error box drawn by the component (`.mk-error`: table, column does not exist, etc.)。
 *After completion, destroy WebView and delete the temporary directory. Each item returned is the original English sentence for the model to read. An empty list is fine.。
 */
class WebUiProbe(context: Context) : UiProbe {
    private val app = context.applicationContext

    override suspend fun probe(manifest: MiniAppManifest, files: Map<String, ByteArray>): List<String> {
        val dir = File(app.cacheDir, "$PROBE_DIR/${UUID.randomUUID()}")
        try {
            withContext(Dispatchers.IO) {
                files.forEach { (path, bytes) -> dir.resolve(path).apply { parentFile?.mkdirs() }.writeBytes(bytes) }
            }
            return withContext(Dispatchers.Main) { run(manifest, dir) }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }
        }
    }

    private suspend fun run(manifest: MiniAppManifest, dir: File): List<String> {
        val errors = mutableListOf<String>()
        val web = WebView(app)
        try {
            val density = app.resources.displayMetrics.density
            val w = (WIDTH_DP * density).toInt()
            val h = (HEIGHT_DP * density).toInt()
            web.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            web.layout(0, 0, w, h)
            MiniAppWebSetup.install(web, PROBE_ID, dir, manifest, bridge = null, probeMode = true)
            //Package level: intercept and jump according to the rules of install, and also note down the failed requests on your own address.
            val inner = web.webViewClient
            web.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                    inner.shouldInterceptRequest(view, request)

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                    inner.shouldOverrideUrlLoading(view, request)

                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) =
                    inner.onPageStarted(view, url, favicon)

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    val host = request.url.host
                    //WebView will fetch /favicon.ico by itself. If the page does not write it, it is not the fault of the page.
                    if (request.url.path == FAVICON) return
                    if (host == MiniAppWebSetup.APP_HOST || host == MiniAppWebSetup.LIB_HOST) {
                        errors += "HTTP ${response.statusCode} ${short(request.url.toString())}"
                    } else if (response.statusCode == 403 && "net" !in manifest.uses) {
                        errors += "blocked request to ${request.url}: the page cannot use the network unless the manifest declares uses: net"
                    }
                }
            }
            web.webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(m: ConsoleMessage): Boolean {
                    if (m.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        //Network connections blocked by CSP (including WebSocket) are also reported here; when net is not declared, tell the model why
                        val hint = if (CSP_MARK in m.message() && "net" !in manifest.uses) NET_HINT else ""
                        errors += "console error: ${m.message()} (${short(m.sourceId())}:${m.lineNumber()})$hint"
                    }
                    return true
                }
            }
            web.loadUrl(MiniAppWebSetup.entryUrl(manifest))
            delay(WAIT_MS)
            errors += collected(web) ?: listOf("the page did not respond within ${WAIT_MS / 1000} s (a script may be stuck in a loop)")
        } finally {
            web.stopLoading()
            web.destroy()
        }
        return errors.distinct()
    }

    /**Fake bridge logged failures and error boxes in components; null if the page is unresponsive.*/
    private suspend fun collected(web: WebView): List<String>? {
        val reply = CompletableDeferred<String?>()
        web.evaluateJavascript(COLLECT) { reply.complete(it) }
        val raw = withTimeoutOrNull(COLLECT_WAIT_MS) { reply.await() } ?: return null
        return runCatching {
            //evaluateJavascript returns JSON: the string from JSON.stringify in JS is then encoded into a JSON string
            val inner = (Json.parseToJsonElement(raw) as JsonPrimitive).content
            (Json.parseToJsonElement(inner) as JsonArray).map { (it as JsonPrimitive).content }
        }.getOrElse {
            MikaLog.w(TAG, "probe result unreadable: $raw", it)
            emptyList()
        }
    }

    private fun short(url: String) = url.removePrefix("https://${MiniAppWebSetup.APP_HOST}/")

    private companion object {
        const val TAG = "MiniAppProbe"
        const val PROBE_ID = "probe"
        const val PROBE_DIR = "miniapp-probe"
        const val FAVICON = "/favicon.ico"
        const val CSP_MARK = "Content Security Policy"
        const val NET_HINT = " (the page cannot use the network unless the manifest declares uses: net)"
        const val WAIT_MS = 3_000L
        const val COLLECT_WAIT_MS = 1_000L
        const val WIDTH_DP = 360
        const val HEIGHT_DP = 640

        val COLLECT = """
            JSON.stringify((window.__mikaProbeErrors || []).map(function (e) { return 'bridge: ' + e; }).concat(
              Array.prototype.filter.call(document.querySelectorAll('.mk-error'), function (el) {
                return !el.hidden && el.textContent.trim();
              }).map(function (el) {
                var c = el.closest('mika-list,mika-form,mika-stat,mika-chart,mika-checklist,mika-calendar,mika-empty,mika-ask,mika-source-badge');
                return (c ? c.localName : 'component') + ': ' + el.textContent.trim();
              })))
        """.trimIndent()
    }
}
