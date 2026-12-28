package com.wangzan101.mika.skydive

import android.content.Context

/** "Tap the middle to pause" is only taught the first [TIMES] times: each entry into the live control page uses one up. */
internal object SkydiveTeach {
    private const val PREFS = "skydive_ui"
    private const val KEY = "teach_pause_left"
    const val TIMES = 3

    /** Whether to teach this time; if so, use one up. */
    fun take(context: Context): Boolean {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val left = prefs.getInt(KEY, TIMES)
        if (left <= 0) return false
        prefs.edit().putInt(KEY, left - 1).apply()
        return true
    }
}
