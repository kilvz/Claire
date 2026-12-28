package com.wangzan101.mika.cap.web

import android.content.Context
import android.webkit.WebView

/** Site registry and web cache; the registry is the process-wide one (provided by the App, shared by the browser and tab pool). */
object WebSites {
    fun registry(context: Context): SiteRegistry = WebOwner.of(context).webSites

    /**
     * Clear the cache of the mika web configuration. The cache is shared by the whole configuration, so giving one view clears all: if [open] has an open one, use it;
     * otherwise temporarily open an invisible tab with the same configuration to clear it, and close it right after. Call on the main thread.
     */
    fun clearCache(context: Context, open: List<WebView> = emptyList()) {
        open.firstOrNull()?.let {
            runCatching { it.clearCache(true) }
            return
        }
        val tmp = WebTab(context.applicationContext, "clear", "settings")
        try {
            runCatching { tmp.view.clearCache(true) }
        } finally {
            tmp.destroy()
        }
    }
}
