package com.wangzan101.mika.eval

import android.content.Context
import android.webkit.WebResourceResponse
import android.webkit.WebStorage
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Mock websites for evaluation (in the test package assets `eval-site/<site>/`): each site has a `<site>.mika-eval.test` domain, loaded only by the browser that the evaluation injects into the task
 * (`EvalHooks.webAssetLoaders`), never over the network. `.test` is a reserved suffix that does not exist on the real internet.
 * Files not found in a site are looked up in `eval-site/shared/`: the `common.js` shared by all sites (records submitted content into the site's web storage) and `log.html` (lists the recorded content,
 * for web_has to verify). Task verification uses `https://<site>.mika-eval.test/log.html`.
 */
object EvalSites {
    const val SUFFIX = ".mika-eval.test"
    val SITES = listOf("shop", "account", "health", "express", "office", "travel")

    val origins = SITES.map { "https://$it$SUFFIX" }

    fun loaders(context: Context): List<WebViewAssetLoader> = SITES.map { site ->
        WebViewAssetLoader.Builder().setDomain("$site$SUFFIX").addPathHandler("/", Files(context, site)).build()
    }

    /** Clear the mock sites' web storage before each task starts: submissions and logins recorded by the previous task or run do not carry over to this task. */
    suspend fun clearStorage() = withContext(Dispatchers.Main) {
        origins.forEach { WebStorage.getInstance().deleteOrigin(it) }
    }

    private class Files(private val context: Context, private val site: String) : WebViewAssetLoader.PathHandler {
        override fun handle(path: String): WebResourceResponse? {
            val name = path.substringBefore('?').ifEmpty { "index.html" }.let { if (it.endsWith("/")) it + "index.html" else it }
            if (".." in name) return null
            val stream = listOf("eval-site/$site/$name", "eval-site/shared/$name")
                .firstNotNullOfOrNull { runCatching { context.assets.open(it) }.getOrNull() } ?: return null
            return WebResourceResponse(mime(name), "utf-8", stream)
        }

        private fun mime(name: String) = when (name.substringAfterLast('.')) {
            "html" -> "text/html"
            "js" -> "text/javascript"
            "css" -> "text/css"
            "svg" -> "image/svg+xml"
            "png" -> "image/png"
            else -> "application/octet-stream"
        }
    }
}
