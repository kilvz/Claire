package com.wangzan101.mika.cap.phone.skydive

import android.content.Context

/** Apps recently opened on the virtual screen during live control (package names, newest first, at most [MAX]), used by the top row of the desktop page without needing extra permissions. */
internal object SkydiveRecents {
    private const val PREFS = "skydive_recents"
    private const val KEY = "packages"
    const val MAX = 8

    fun list(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "").orEmpty().split(',').filter { it.isNotBlank() }

    @Synchronized
    fun add(context: Context, pkg: String) {
        val next = (listOf(pkg) + list(context).filter { it != pkg }).take(MAX)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, next.joinToString(",")).apply()
    }
}
