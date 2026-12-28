package com.wangzan101.mika.about

import android.content.Context

/**
 * Local record of the "ask for Star" dialog: whether Star was tapped, and which version last showed it.
 * Only shown on upgrade; not on a fresh install. Never shown again once Star is tapped.
 */
class StarPromptState(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun starred(): Boolean = prefs.getBoolean(STARRED, false)

    fun markStarred() { prefs.edit().putBoolean(STARRED, true).apply() }

    /** Version number of the last prompt (or recorded on first install); 0 means no record yet. */
    fun lastVersion(): Int = prefs.getInt(LAST_VERSION, 0)

    fun markShown(version: Int) { prefs.edit().putInt(LAST_VERSION, version).apply() }

    private companion object {
        const val PREFS = "star_prompt"
        const val STARRED = "starred"
        const val LAST_VERSION = "last_version"
    }
}

/** Whether to show the dialog (pure function, easy to test). [existingUser] is the "existing user" criterion: a main model is already configured. */
object StarPromptPolicy {
    fun shouldShow(starred: Boolean, lastVersion: Int, currentVersion: Int, existingUser: Boolean): Boolean {
        if (starred) return false
        if (lastVersion == 0) return existingUser // Existing users installing this feature for the first time count as an upgrade, so show it; fresh installs don't
        return currentVersion > lastVersion
    }
}
